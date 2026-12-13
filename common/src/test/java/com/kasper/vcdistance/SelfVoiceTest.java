package com.kasper.vcdistance;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Hearing yourself: the copy of the microphone frame. */
public class SelfVoiceTest {

    private static short[] tone(double hz, double amplitude) {
        return tone(hz, amplitude, 0);
    }

    /** A frame of a sine that carries on from {@code offset} samples in, so frames join without a step. */
    private static short[] tone(double hz, double amplitude, int offset) {
        short[] pcm = new short[SelfVoice.FRAME];
        for (int i = 0; i < pcm.length; i++) {
            pcm[i] = (short) Math.round(amplitude * Math.sin(2.0 * Math.PI * hz * (i + offset) / VoiceFilter.SAMPLE_RATE));
        }
        return pcm;
    }

    private static double rms(short[] pcm) {
        double sum = 0.0;
        for (short s : pcm) {
            sum += (double) s * s;
        }
        return Math.sqrt(sum / pcm.length);
    }

    /** Runs frames until the filters have settled, returning the last one. */
    private static short[] settled(SelfVoice voice, short[] mic, double volume, boolean whisper, SelfVoice.Surroundings around) {
        short[] out = null;
        for (int i = 0; i < 20; i++) {
            out = voice.process(mic, volume, whisper, around);
        }
        return out;
    }

    @Test
    @DisplayName("The frame that is sent is never changed")
    void micUntouched() {
        short[] mic = tone(200, 8000);
        short[] copy = mic.clone();
        new SelfVoice().process(mic, 1.0, false, SelfVoice.Surroundings.NONE);
        assertArrayEquals(copy, mic);
    }

    @Test
    @DisplayName("Nothing is played when the volume is zero or the frame is empty")
    void silentWhenOff() {
        assertNull(new SelfVoice().process(tone(200, 8000), 0.0, false, SelfVoice.Surroundings.NONE));
        assertNull(new SelfVoice().process(new short[0], 1.0, false, SelfVoice.Surroundings.NONE));
        assertNull(new SelfVoice().process(null, 1.0, false, SelfVoice.Surroundings.NONE));
    }

    @Test
    @DisplayName("In the open you hear nothing: your voice itself is never played")
    void noDirectVoice() {
        SelfVoice voice = new SelfVoice();
        short[] out = settled(voice, tone(1000, 6000), 1.0, false, SelfVoice.Surroundings.NONE);
        assertNull(out);
        assertFalse(voice.hasTail());
    }

    @Test
    @DisplayName("The echo follows the volume and is quieter for a whisper")
    void volumeAndWhisper() {
        SelfVoice.Surroundings around = SelfVoice.Surroundings.of(RoomEstimate.forced(12.0), false, true, 1.0, true, 1.0, true);
        short[] mic = tone(1000, 6000);
        double full = rms(settled(new SelfVoice(), mic, 1.0, false, around));
        double half = rms(settled(new SelfVoice(), mic, 0.5, false, around));
        double whisper = rms(settled(new SelfVoice(), mic, 1.0, true, around));
        assertTrue(full > 1.0);
        assertEquals(0.5, half / full, 0.02);
        assertTrue(whisper < full * 0.6);
    }

    @Test
    @DisplayName("A room adds an echo that goes on after you stop talking, and then ends")
    void roomEcho() {
        RoomEstimate room = RoomEstimate.forced(12.0);
        SelfVoice.Surroundings around = SelfVoice.Surroundings.of(room, false, true, 1.0, true, 1.0, true);
        assertTrue(around.wet() > 0.0);
        SelfVoice voice = new SelfVoice();
        settled(voice, tone(300, 8000, 0), 1.0, false, around);
        assertTrue(voice.hasTail());
        short[] first = voice.tail(around);
        assertNotNull(first, "no tail");
        assertTrue(rms(first) > 1.0, "silent tail");
        int frames = 1;
        while (voice.tail(around) != null || voice.hasTail()) {
            assertTrue(++frames < 1000, "the tail never ends");
        }
        assertFalse(voice.hasTail());
        assertNull(voice.tail(around));
    }

    @Test
    @DisplayName("After the tail has ended, the next words start clean")
    void noGhostAfterTail() {
        RoomEstimate room = RoomEstimate.forced(12.0);
        SelfVoice.Surroundings around = SelfVoice.Surroundings.of(room, false, true, 1.0, true, 1.0, true);
        SelfVoice voice = new SelfVoice();
        settled(voice, tone(300, 8000, 0), 1.0, false, around);
        while (voice.hasTail()) {
            voice.tail(around);
        }
        short[] next = voice.process(new short[SelfVoice.FRAME], 1.0, false, around);
        assertEquals(0.0, rms(next), 0.5);
    }

    @Test
    @DisplayName("Without an echo there is no tail to play")
    void dryHasNoTail() {
        SelfVoice voice = new SelfVoice();
        assertNull(voice.tail(SelfVoice.Surroundings.NONE), "never talked");
        settled(voice, tone(300, 8000, 0), 1.0, false, SelfVoice.Surroundings.NONE);
        assertNull(voice.tail(SelfVoice.Surroundings.NONE));
        assertFalse(voice.hasTail());
    }

    @Test
    @DisplayName("Reset forgets the echo")
    void resetForgets() {
        RoomEstimate room = RoomEstimate.forced(12.0);
        SelfVoice.Surroundings around = SelfVoice.Surroundings.of(room, false, true, 1.0, true, 1.0, true);
        SelfVoice voice = new SelfVoice();
        settled(voice, tone(300, 8000, 0), 1.0, false, around);
        voice.reset();
        assertFalse(voice.hasTail());
        assertNull(voice.tail(around));
        assertEquals(0.0, rms(voice.process(new short[SelfVoice.FRAME], 1.0, false, around)), 0.5);
    }

    @Test
    @DisplayName("With Sound Physics Remastered doing the echo and water, we add none")
    void leavesEffectsToSoundPhysics() {
        RoomEstimate room = RoomEstimate.forced(12.0);
        assertSame(SelfVoice.Surroundings.NONE, SelfVoice.Surroundings.of(room, true, true, 1.0, true, 1.0, false));
    }

    @Test
    @DisplayName("Under water your own voice is dulled")
    void underWater() {
        SelfVoice.Surroundings wet = SelfVoice.Surroundings.of(RoomEstimate.forced(12.0), true, true, 1.0, true, 1.0, true);
        SelfVoice.Surroundings air = SelfVoice.Surroundings.of(RoomEstimate.forced(12.0), false, true, 1.0, true, 1.0, true);
        short[] mic = tone(6000, 6000);
        assertTrue(rms(settled(new SelfVoice(), mic, 1.0, false, wet)) < rms(settled(new SelfVoice(), mic, 1.0, false, air)) * 0.7);
    }

    @Test
    @DisplayName("Loud speech renders wet-only without dry clipping subtraction artifacts")
    void loudSpeechHasNoDryClipping() {
        RoomEstimate room = RoomEstimate.forced(1.0);
        SelfVoice.Surroundings around = SelfVoice.Surroundings.of(room, false, true, 1.0, true, 1.0, true);
        short[] mic = tone(440, 26000);
        short[] echoOnly = new SelfVoice().process(mic, SelfVoice.VOLUME_MAX, false, around);
        assertNotNull(echoOnly);

        short[] expected = new short[SelfVoice.FRAME];
        double gain = SelfVoice.VOLUME_MAX;
        double roomMax = Short.MAX_VALUE - 24000.0;
        for (int i = 0; i < SelfVoice.FRAME; i++) {
            double v = mic[i] * gain;
            double a = Math.abs(v);
            if (a > 24000.0) {
                v = Math.copySign(24000.0 + roomMax * Math.tanh((a - 24000.0) / roomMax), v);
            }
            expected[i] = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, Math.round(v)));
        }
        new Reverb().processWetOnly(expected, room, around.wet(), around.echo());
        assertArrayEquals(expected, echoOnly);
    }

    @Test
    @DisplayName("Canyon echoes stream silent frames continuously through the gap before the cliff repeat")
    void canyonEchoStreamsContinuouslyThroughGap() {
        RoomEstimate cliff = new RoomEstimate(RoomEstimate.Kind.CANYON, 0.2, 25.0,
                Reverb.MIN_DECAY_SECONDS, 0.0, 0.35, 0.0,
                RoomEstimate.Taps.NONE, new RoomEstimate.Taps(new double[]{0.25}, new double[]{0.6}));
        SelfVoice.Surroundings around = SelfVoice.Surroundings.of(cliff, false, true, 1.0, true, 1.0, true);
        assertEquals(0.0, around.wet());
        assertTrue(around.echo() > 0.0);

        SelfVoice voice = new SelfVoice();
        assertNotNull(voice.process(tone(440, 10000, 0), 1.0, false, around));
        assertNotNull(voice.process(tone(440, 10000, SelfVoice.FRAME), 1.0, false, around));

        double maxRepeatRms = 0.0;
        int frames = 0;
        while (voice.hasTail()) {
            short[] frame = voice.tail(around);
            if (frame == null) {
                assertFalse(voice.hasTail());
                break;
            }
            frames++;
            maxRepeatRms = Math.max(maxRepeatRms, rms(frame));
            assertTrue(frames < 200, "canyon tail did not finish in time");
        }
        assertTrue(frames >= 12, "gap before 0.25 s cliff repeat must stream continuously: " + frames);
        assertTrue(maxRepeatRms > 50.0, "cliff repeat was lost: rms=" + maxRepeatRms);
    }

    @Test
    @DisplayName("Normal room without cliff echoes ends its tail promptly after falling silent")
    void normalRoomEndsPromptlyAfterSilence() {
        RoomEstimate tiny = new RoomEstimate(RoomEstimate.Kind.SMALL, 0.9, 2.0,
                Reverb.MIN_DECAY_SECONDS, 0.2, 0.5, 0.0,
                RoomEstimate.Taps.NONE, RoomEstimate.Taps.NONE);
        SelfVoice.Surroundings around = SelfVoice.Surroundings.of(tiny, false, true, 1.0, true, 1.0, true);
        SelfVoice voice = new SelfVoice();
        assertNotNull(voice.process(tone(440, 10000), 1.0, false, around));
        int frames = 0;
        while (voice.hasTail()) {
            short[] frame = voice.tail(around);
            if (frame != null) {
                frames++;
            }
        }
        assertTrue(frames < 35, "expected quick decay without cliff wait, got " + frames + " frames");
    }
}
