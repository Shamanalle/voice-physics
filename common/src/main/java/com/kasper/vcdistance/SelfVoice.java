package com.kasper.vcdistance;

import java.util.UUID;

/**
 * The echo of your own voice. Only what the place gives back is played, never the voice itself, so in the
 * open you hear nothing. Works on a copy of the microphone frame, so what other players hear is untouched.
 * <p>
 * Simple Voice Chat only hands over frames while you talk, so the caller keeps calling {@link #tail} once
 * they stop. Not thread-safe: the caller lets one thread at a time in.
 */
public final class SelfVoice {

    /** The channel id of the played-back voice; the addon's own handlers leave this source alone. */
    public static final UUID CHANNEL_ID = UUID.fromString("5e1f0a1c-7b6d-4c1e-9a53-0b7f0c1d2e3f");

    public static final double VOLUME_MIN = 0.0;
    public static final double VOLUME_MAX = 1.5;
    public static final double DEFAULT_VOLUME = 0.5;

    /** Samples in a frame: 20 ms at 48 kHz, what Simple Voice Chat sends and plays. */
    public static final int FRAME = 960;
    public static final long FRAME_NANOS = 20_000_000L;

    /** A whisper is about 6 dB quieter to its speaker too. */
    private static final double WHISPER_GAIN = 0.5;
    /** Your own voice is dulled under water, less than a voice from outside. */
    private static final double WATER_SHARE = 0.5;
    /** How much of the room's echo reaches you from your own voice (the others' grows with distance). */
    private static final double ROOM_SHARE = 0.55;
    private static final double ECHO_SHARE = 0.7;
    /** Above this the sound is rounded off towards the limit instead of cut flat. */
    private static final double KNEE = 24000.0;
    /** The tail is over after this many silent frames in a row in a normal room (~160 ms). */
    private static final int QUIET_FRAMES_TO_END = 8;
    /** With cliff repeats, wait longer (~1.3 s) so distant echoes up to 1.2 s away are never cut off. */
    private static final int QUIET_FRAMES_ECHO_TO_END = 65;
    /** Whatever happens, the tail ends after this many frames (5.5 s: the longest echo, plus a margin). */
    private static final int MAX_TAIL_FRAMES = 275;
    /** A frame whose loudness (RMS) is below this is considered silent when checking whether a tail has died away. */
    private static final double QUIET_RMS = 1.0;

    private final Reverb reverb = new Reverb();
    private final VoiceFilter water = new VoiceFilter();
    /** The gain of the last frame's end (NaN: none yet), so a change glides over one frame. */
    private double gain = Double.NaN;
    private boolean tailing;
    private boolean tailHasEchoes;
    private int tailFrames;
    private int quietFrames;

    /**
     * What the room does to your voice, from the same settings the other voices use.
     *
     * @param room    the space around you
     * @param wet     level of the room's echo and reflections, 0 - 1
     * @param echo    level of the repeats off far cliffs, 0 - 1
     * @param muffle  how much the water dulls the voice, 0 - 1
     * @param lossDb  how much quieter the water makes it, in dB
     */
    @com.github.bsideup.jabel.Desugar
    public record Surroundings(RoomEstimate room, double wet, double echo, double muffle, double lossDb) {

        public static final Surroundings NONE = new Surroundings(RoomEstimate.OPEN, 0.0, 0.0, 0.0, 0.0);

        /**
         * @param room            the space around you
         * @param underWater      your head is under water
         * @param reverbOn        the echo setting is on
         * @param reverbStrength  the echo setting's strength (with the place's tuning)
         * @param waterOn         the water setting is on
         * @param waterStrength   the water setting's strength
         * @param ownEffects      the addon's own echo and water apply (not Sound Physics Remastered's)
         */
        public static Surroundings of(RoomEstimate room, boolean underWater, boolean reverbOn, double reverbStrength,
                                      boolean waterOn, double waterStrength, boolean ownEffects) {
            if (!ownEffects) {
                return NONE;
            }
            double wet = 0.0;
            double echo = 0.0;
            if (reverbOn && room != null && room.isAudible()) {
                wet = Math.min(1.0, room.wet() * reverbStrength * ROOM_SHARE);
                echo = room.echoes().isEmpty() ? 0.0 : Math.min(1.0, reverbStrength * ECHO_SHARE);
            }
            EnvironmentEffects.Effect dull = EnvironmentEffects.Effect.NONE;
            if (waterOn) {
                dull = EnvironmentEffects.water(underWater, underWater, waterStrength * WATER_SHARE);
            }
            return new Surroundings(room == null ? RoomEstimate.OPEN : room, wet, echo, dull.muffle(), dull.lossDb());
        }
    }

    /**
     * Makes the voice you hear from a microphone frame.
     *
     * @param mic        the frame as it goes to the others; not changed
     * @param volume     {@link #VOLUME_MIN} - {@link #VOLUME_MAX}, the player's setting
     * @param whispering the frame is a whisper
     * @return a new frame, or {@code null} when there is nothing to play
     */
    public short[] process(short[] mic, double volume, boolean whispering, Surroundings around) {
        if (mic == null || mic.length == 0 || !(volume > 0.0)) {
            return null;
        }
        if (around == null) {
            around = Surroundings.NONE;
        }
        if (!(around.wet() > 0.0 || around.echo() > 0.0 || reverb.isActive())) {
            if (tailing || water.isEngaged() || !Double.isNaN(gain)) {
                reset();
            }
            return null;
        }
        double target = Math.min(VOLUME_MAX, volume) * (whispering ? WHISPER_GAIN : 1.0);
        tailing = true;
        if (!around.room().echoes().isEmpty()) {
            tailHasEchoes = true;
        }
        tailFrames = 0;
        quietFrames = 0;
        return render(mic, target, around);
    }

    /**
     * The next frame of the echo after you stopped talking: call it once per {@link #FRAME_NANOS} until
     * it gives {@code null}, at which point the echo has died away and the state is clean for your next words.
     *
     * @return a new frame, or {@code null} when there is nothing (more) to play
     */
    public short[] tail(Surroundings around) {
        if (!tailing) {
            return null;
        }
        if (around == null) {
            around = Surroundings.NONE;
        }
        if (!around.room().echoes().isEmpty()) {
            tailHasEchoes = true;
        }
        short[] out = render(new short[FRAME], Double.isNaN(gain) ? 0.0 : gain, around);
        tailFrames++;
        quietFrames = rms(out) < QUIET_RMS ? quietFrames + 1 : 0;
        int quietLimit = tailHasEchoes ? QUIET_FRAMES_ECHO_TO_END : QUIET_FRAMES_TO_END;
        // Without an echo running there is nothing that can still come; with one, keep feeding silent frames across pre-delay or cliff gaps
        if (!reverb.isActive() || quietFrames >= quietLimit || tailFrames >= MAX_TAIL_FRAMES) {
            reset();
            return null;
        }
        return out;
    }

    /** {@code true} while {@link #tail} still has something to give. */
    public boolean hasTail() {
        return tailing;
    }

    /** Forgets everything: the echo, the filters and the gain. */
    public void reset() {
        reverb.reset();
        water.reset();
        gain = Double.NaN;
        tailing = false;
        tailHasEchoes = false;
        tailFrames = 0;
        quietFrames = 0;
    }

    private short[] render(short[] in, double targetGain, Surroundings around) {
        int n = in.length;
        short[] out = new short[n];
        double from = Double.isNaN(gain) ? targetGain : gain;
        double step = (targetGain - from) / n;
        for (int i = 0; i < n; i++) {
            out[i] = clip(limit(in[i] * (from + step * (i + 1))));
        }
        gain = targetGain;
        if (around.muffle() > 0.0 || around.lossDb() > 0.0 || water.isEngaged()) {
            water.process(out, around.muffle(), around.lossDb());
        }
        if (around.wet() > 0.0 || around.echo() > 0.0 || reverb.isActive()) {
            reverb.processWetOnly(out, around.room(), around.wet(), around.echo());
        }
        return out;
    }

    /** Rounds loud peaks off towards the limit; below {@link #KNEE} nothing changes. */
    private static double limit(double v) {
        double a = Math.abs(v);
        if (a <= KNEE) {
            return v;
        }
        double room = Short.MAX_VALUE - KNEE;
        return Math.copySign(KNEE + room * Math.tanh((a - KNEE) / room), v);
    }

    private static double rms(short[] pcm) {
        double sum = 0.0;
        for (short s : pcm) {
            sum += (double) s * s;
        }
        return Math.sqrt(sum / pcm.length);
    }

    private static short clip(double v) {
        long s = Math.round(v);
        return (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, s));
    }
}
