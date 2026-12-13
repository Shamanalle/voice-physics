package com.kasper.vcdistance;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;

/**
 * Configuration of the addon, stored in {@code config/vc-audio-distance.properties}.
 * <p>
 * Values are read by the audio threads on every voice frame and written by the settings screen,
 * so every field is volatile and every setter clamps to the valid range.
 */
public final class DistanceConfig {

    public static final AddonLog LOGGER = new AddonLog("VC-AudioDistance");

    /** 3: the file is written with a comment for every key; 4: interface section; 5: echo, water, weather; 6: sound around corners;
     * 7: the HUD moves from the top left (under Simple Voice Chat's group list) to the top right;
     * 8: more materials (metal, earth, soft, ice, other); 9: HUD size, background, compact, colorblind colors;
     * 10: over_sound_physics; 11: Doppler effect; 12: voice direction; 13: quiet voices behind walls; 15: music_physics;
     * 16: hear_self, hear_self_volume. */
    private static final int CONFIG_VERSION = 16;
    private static final String FILE_NAME = "vc-audio-distance.properties";

    // -------------------------------------------------------------------------
    // Ranges
    // -------------------------------------------------------------------------
    public static final double ROLLOFF_MIN = 0.0;
    public static final double ROLLOFF_MAX = 1.0;
    public static final double MIN_VOLUME_MIN = 0.0;
    public static final double MIN_VOLUME_MAX = 0.5;
    public static final double REFERENCE_MIN = 0.05;
    public static final double REFERENCE_MAX = 1.0;
    public static final double WHISPER_MIN = 0.5;
    public static final double WHISPER_MAX = 2.0;
    public static final double STRENGTH_MIN = 0.0;
    public static final double STRENGTH_MAX = 1.0;
    public static final double REVERB_MIN = 0.0;
    public static final double REVERB_MAX = 1.0;

    // -------------------------------------------------------------------------
    // Defaults (first launch and the "Reset" button):
    // Simple Voice Chat's own distance curve plus wall muffling.
    // -------------------------------------------------------------------------
    public static final AttenuationModel DEFAULT_MODEL = AttenuationModel.LINEAR;
    public static final double DEFAULT_ATTENUATION_FACTOR = 1.0;
    public static final double DEFAULT_MIN_VOLUME_FRACTION = 0.0;
    public static final double DEFAULT_OPENAL_REFERENCE_RATIO = 0.5;
    public static final double DEFAULT_WHISPER_MULTIPLIER = 1.0;
    public static final boolean DEFAULT_OCCLUSION_ENABLED = true;
    public static final double DEFAULT_OCCLUSION_STRENGTH = 0.60;
    /** A whisper is lost behind a wall sooner than a shout, as in life: on by default. */
    public static final boolean DEFAULT_WALL_LOUDNESS_ENABLED = true;
    public static final boolean DEFAULT_REVERB_ENABLED = true;
    public static final double DEFAULT_REVERB_STRENGTH = 0.60;
    public static final boolean DEFAULT_UNDERWATER_ENABLED = true;
    public static final boolean DEFAULT_WEATHER_ENABLED = true;
    /** How strong water and weather are: 1 = as measured in 2.4.0, up to half again as strong. */
    public static final double DEFAULT_UNDERWATER_STRENGTH = 1.0;
    public static final double DEFAULT_WEATHER_STRENGTH = 1.0;
    public static final double EFFECT_STRENGTH_MIN = 0.0;
    public static final double EFFECT_STRENGTH_MAX = 1.5;
    public static final boolean DEFAULT_DIFFRACTION_ENABLED = true;
    public static final boolean DEFAULT_PLACE_TUNING = true;
    /** The Doppler effect is off unless switched on: a moving voice changing pitch surprises people. */
    public static final boolean DEFAULT_DOPPLER_ENABLED = false;
    public static final double DEFAULT_DOPPLER_STRENGTH = 1.0;
    /** A voice is quieter and duller behind the speaker's head, as in life: on by default. */
    public static final boolean DEFAULT_DIRECTIVITY_ENABLED = false;
    public static final double DEFAULT_DIRECTIVITY_STRENGTH = 0.5;
    /** Wind high up under the open sky and in fast flight blows far voices away: on by default. */
    public static final boolean DEFAULT_WIND_ENABLED = true;
    public static final double DEFAULT_WIND_STRENGTH = 1.0;
    /** Whether music discs, jukeboxes, note blocks, goat horns and AudioPlayer sounds get walls, echo and the distance curve. */
    public static final boolean DEFAULT_MUSIC_PHYSICS = true;

    private volatile AttenuationModel model = DEFAULT_MODEL;
    private volatile double attenuationFactor = DEFAULT_ATTENUATION_FACTOR;
    private volatile double minVolumeFraction = DEFAULT_MIN_VOLUME_FRACTION;
    private volatile double openalReferenceRatio = DEFAULT_OPENAL_REFERENCE_RATIO;
    private volatile double whisperMultiplier = DEFAULT_WHISPER_MULTIPLIER;
    private volatile boolean occlusionEnabled = DEFAULT_OCCLUSION_ENABLED;
    private volatile double occlusionStrength = DEFAULT_OCCLUSION_STRENGTH;
    private volatile boolean wallLoudnessEnabled = DEFAULT_WALL_LOUDNESS_ENABLED;
    private volatile boolean reverbEnabled = DEFAULT_REVERB_ENABLED;
    private volatile double reverbStrength = DEFAULT_REVERB_STRENGTH;
    private volatile boolean underwaterEnabled = DEFAULT_UNDERWATER_ENABLED;
    private volatile boolean weatherEnabled = DEFAULT_WEATHER_ENABLED;
    private volatile double underwaterStrength = DEFAULT_UNDERWATER_STRENGTH;
    private volatile double weatherStrength = DEFAULT_WEATHER_STRENGTH;
    private volatile boolean diffractionEnabled = DEFAULT_DIFFRACTION_ENABLED;
    private volatile boolean placeTuning = DEFAULT_PLACE_TUNING;
    private volatile boolean dopplerEnabled = DEFAULT_DOPPLER_ENABLED;
    private volatile double dopplerStrength = DEFAULT_DOPPLER_STRENGTH;
    private volatile boolean directivityEnabled = DEFAULT_DIRECTIVITY_ENABLED;
    private volatile double directivityStrength = DEFAULT_DIRECTIVITY_STRENGTH;
    private volatile boolean windEnabled = DEFAULT_WIND_ENABLED;
    private volatile double windStrength = DEFAULT_WIND_STRENGTH;
    private volatile boolean musicPhysics = DEFAULT_MUSIC_PHYSICS;
    private final double[] materialWeights = new double[AcousticMaterial.values().length];
    /** Blocks and block tags with a material of their own; replaced as a whole, never changed in place. */
    private volatile BlockRules blockRules = BlockRules.EMPTY;

    // Interface: only ever read from the player's own file, never part of a server profile
    public static final HudMode DEFAULT_HUD_MODE = HudMode.TALKING;
    /** Top right: Simple Voice Chat's own group list sits in the top left. */
    public static final HudCorner DEFAULT_HUD_CORNER = HudCorner.TOP_RIGHT;
    private volatile HudMode hudMode = DEFAULT_HUD_MODE;
    private volatile HudCorner hudCorner = DEFAULT_HUD_CORNER;
    private volatile boolean welcomeShown;
    private volatile double hudScale = DEFAULT_HUD_SCALE;
    private volatile double hudBackground = DEFAULT_HUD_BACKGROUND;
    private volatile boolean hudCompact;
    private volatile boolean hudContrast;
    private volatile boolean hudMarkers;
    private volatile boolean colorblind;
    private volatile boolean overSoundPhysics;
    private volatile boolean hearSelf;
    private volatile double hearSelfVolume = SelfVoice.DEFAULT_VOLUME;
    private volatile DopplerMod dopplerMod = DopplerMod.MOD;
    /** The preset last picked ("" = own values) and the voice range it was fitted to. */
    private volatile String presetId = "";
    private volatile double presetRange;

    private volatile int revision;
    private final Path path;
    private volatile boolean loaded;

    public DistanceConfig() {
        this(null);
    }

    /**
     * @param path file to use, or {@code null} to resolve the loader's config directory lazily
     */
    public DistanceConfig(Path path) {
        this.path = path;
        resetMaterials();
    }

    // -------------------------------------------------------------------------
    // Accessors
    // -------------------------------------------------------------------------

    public AttenuationModel getModel() {
        return model;
    }

    public void setModel(AttenuationModel model) {
        this.model = model == null ? DEFAULT_MODEL : model;
        changed();
    }

    /** OpenAL rolloff factor: 0 = no falloff, 1 = full falloff. */
    public double getAttenuationFactor() {
        return attenuationFactor;
    }

    public void setAttenuationFactor(double value) {
        attenuationFactor = clamp(value, ROLLOFF_MIN, ROLLOFF_MAX);
        changed();
    }

    /** Volume floor at the edge of hearing range, relative to the speaker's volume. */
    public double getMinVolumeFraction() {
        return minVolumeFraction;
    }

    public void setMinVolumeFraction(double value) {
        minVolumeFraction = clamp(value, MIN_VOLUME_MIN, MIN_VOLUME_MAX);
        changed();
    }

    /** Fraction of the hearing distance at which the falloff begins (AL_REFERENCE_DISTANCE). */
    public double getOpenalReferenceRatio() {
        return openalReferenceRatio;
    }

    public void setOpenalReferenceRatio(double value) {
        openalReferenceRatio = clamp(value, REFERENCE_MIN, REFERENCE_MAX);
        changed();
    }

    /** Rolloff multiplier applied while the speaker whispers. */
    public double getWhisperMultiplier() {
        return whisperMultiplier;
    }

    public void setWhisperMultiplier(double value) {
        whisperMultiplier = clamp(value, WHISPER_MIN, WHISPER_MAX);
        changed();
    }

    public boolean isOcclusionEnabled() {
        return occlusionEnabled;
    }

    public void setOcclusionEnabled(boolean value) {
        occlusionEnabled = value;
        changed();
    }

    public double getOcclusionStrength() {
        return occlusionStrength;
    }

    public void setOcclusionStrength(double value) {
        occlusionStrength = clamp(value, STRENGTH_MIN, STRENGTH_MAX);
        changed();
    }

    /** How loud the speaker talks counts behind a wall: a whisper is lost, a shout carries ({@link VoiceLevel}). */
    public boolean isWallLoudnessEnabled() {
        return wallLoudnessEnabled;
    }

    public void setWallLoudnessEnabled(boolean value) {
        wallLoudnessEnabled = value;
        changed();
    }

    /** Echo in caves and halls. */
    public boolean isReverbEnabled() {
        return reverbEnabled;
    }

    public void setReverbEnabled(boolean value) {
        reverbEnabled = value;
        changed();
    }

    public double getReverbStrength() {
        return reverbStrength;
    }

    public void setReverbStrength(double value) {
        reverbStrength = clamp(value, REVERB_MIN, REVERB_MAX);
        changed();
    }

    /** Dull, quiet voices under water. */
    public boolean isUnderwaterEnabled() {
        return underwaterEnabled;
    }

    public void setUnderwaterEnabled(boolean value) {
        underwaterEnabled = value;
        changed();
    }

    /** Rain and thunder cover far voices. */
    public boolean isWeatherEnabled() {
        return weatherEnabled;
    }

    public void setWeatherEnabled(boolean value) {
        weatherEnabled = value;
        changed();
    }

    /** How dull and quiet voices get under water, 0 - 1.5 (1 = the usual). */
    public double getUnderwaterStrength() {
        return underwaterStrength;
    }

    public void setUnderwaterStrength(double value) {
        underwaterStrength = clamp(value, EFFECT_STRENGTH_MIN, EFFECT_STRENGTH_MAX);
        changed();
    }

    /** How much rain and thunder cover far voices, 0 - 1.5 (1 = the usual). */
    public double getWeatherStrength() {
        return weatherStrength;
    }

    public void setWeatherStrength(double value) {
        weatherStrength = clamp(value, EFFECT_STRENGTH_MIN, EFFECT_STRENGTH_MAX);
        changed();
    }

    /** A voice coming closer sounds higher, one moving away lower. */
    public boolean isDopplerEnabled() {
        return dopplerEnabled;
    }

    public void setDopplerEnabled(boolean value) {
        dopplerEnabled = value;
        changed();
    }

    /** How strong the Doppler effect is, 0 - 3 (1 = as in air). */
    public double getDopplerStrength() {
        return dopplerStrength;
    }

    public void setDopplerStrength(double value) {
        dopplerStrength = clamp(value, Doppler.STRENGTH_MIN, Doppler.STRENGTH_MAX);
        changed();
    }

    /** A speaker turned away sounds quieter and duller. */
    public boolean isDirectivityEnabled() {
        return directivityEnabled;
    }

    public void setDirectivityEnabled(boolean value) {
        directivityEnabled = value;
        changed();
    }

    /** How strong the voice direction is, 0 - 1.5 (1 = as measured on real speakers). */
    public double getDirectivityStrength() {
        return directivityStrength;
    }

    public void setDirectivityStrength(double value) {
        directivityStrength = clamp(value, Directivity.STRENGTH_MIN, Directivity.STRENGTH_MAX);
        changed();
    }

    /** High up under the open sky, and in fast flight, the wind blows far voices away. */
    public boolean isWindEnabled() {
        return windEnabled;
    }

    public void setWindEnabled(boolean value) {
        windEnabled = value;
        changed();
    }

    /** How strong the wind is, 0 - 1.5 (1 = the usual). */
    public double getWindStrength() {
        return windStrength;
    }

    public void setWindStrength(double value) {
        windStrength = clamp(value, EFFECT_STRENGTH_MIN, EFFECT_STRENGTH_MAX);
        changed();
    }

    /** Voices behind a wall come round through a nearby doorway: less muffled, from its direction. */
    public boolean isDiffractionEnabled() {
        return diffractionEnabled;
    }

    public void setDiffractionEnabled(boolean value) {
        diffractionEnabled = value;
        changed();
    }

    /** Echo and far voices follow the place: deep caves ring more, the Nether is smoky, jungles and snow swallow sound. */
    public boolean isPlaceTuning() {
        return placeTuning;
    }

    public void setPlaceTuning(boolean value) {
        placeTuning = value;
        changed();
    }

    /** Whether music discs, jukeboxes, note blocks, goat horns and AudioPlayer sounds get walls, echo and the distance curve. */
    public boolean isMusicPhysics() {
        return musicPhysics;
    }

    public void setMusicPhysics(boolean value) {
        musicPhysics = value;
        changed();
    }

    public double getMaterialWeight(AcousticMaterial material) {
        synchronized (materialWeights) {
            return materialWeights[material.ordinal()];
        }
    }

    public void setMaterialWeight(AcousticMaterial material, double weight) {
        synchronized (materialWeights) {
            materialWeights[material.ordinal()] = clamp(weight, 0.0, AcousticMaterial.MAX_WEIGHT);
        }
        changed();
    }

    public void resetMaterials() {
        synchronized (materialWeights) {
            for (AcousticMaterial m : AcousticMaterial.values()) {
                materialWeights[m.ordinal()] = m.getDefaultWeight();
            }
        }
        blockRules = BlockRules.EMPTY;
        changed();
    }

    /** The blocks and tags that count as a material of their own (an immutable list). */
    public BlockRules getBlockRules() {
        return blockRules;
    }

    public void setBlockRules(BlockRules rules) {
        blockRules = rules == null ? BlockRules.EMPTY : rules;
        changed();
    }

    // ---- Interface (not part of a server profile, not touched by copyFrom) ----

    public HudMode getHudMode() {
        return hudMode;
    }

    public void setHudMode(HudMode mode) {
        hudMode = mode == null ? DEFAULT_HUD_MODE : mode;
        changed();
    }

    public HudCorner getHudCorner() {
        return hudCorner;
    }

    public void setHudCorner(HudCorner corner) {
        hudCorner = corner == null ? DEFAULT_HUD_CORNER : corner;
        changed();
    }

    /** {@code true} once the first-join hint was shown. */
    public boolean isWelcomeShown() {
        return welcomeShown;
    }

    public void setWelcomeShown(boolean shown) {
        welcomeShown = shown;
        changed();
    }

    public static final double DEFAULT_HUD_SCALE = 1.0;
    public static final double HUD_SCALE_MIN = 0.5;
    public static final double HUD_SCALE_MAX = 2.0;
    public static final double DEFAULT_HUD_BACKGROUND = 0.55;

    /** Size of the voice HUD, 0.5 - 1.5. */
    public double getHudScale() {
        return hudScale;
    }

    public void setHudScale(double scale) {
        hudScale = clamp(scale, HUD_SCALE_MIN, HUD_SCALE_MAX);
        changed();
    }

    /** Opacity of the HUD's background, 0 (none) - 1. */
    public double getHudBackground() {
        return hudBackground;
    }

    public void setHudBackground(double opacity) {
        hudBackground = clamp(opacity, 0.0, 1.0);
        changed();
    }

    /** One line per voice group instead of a line per voice. */
    public boolean isHudCompact() {
        return hudCompact;
    }

    public void setHudCompact(boolean compact) {
        hudCompact = compact;
        changed();
    }

    /** High contrast: a solid black panel with white text, for low vision. */
    public boolean isHudContrast() {
        return hudContrast;
    }

    public void setHudContrast(boolean on) {
        hudContrast = on;
        changed();
    }

    /** Who is talking, with an arrow to their side, in a line above the hotbar (like subtitles). */
    public boolean isHudMarkers() {
        return hudMarkers;
    }

    public void setHudMarkers(boolean on) {
        hudMarkers = on;
        changed();
    }

    /** Colors told apart with red-green color blindness, and marks that differ in shape too. */
    public boolean isColorblind() {
        return colorblind;
    }

    public void setColorblind(boolean on) {
        colorblind = on;
        changed();
    }

    /**
     * With Sound Physics Remastered installed: our walls, echo and water handle voices anyway, and
     * its effects are taken off voices (it keeps the world's sounds). Off by default. A choice of
     * this computer, never part of a server profile.
     */
    public boolean isOverSoundPhysics() {
        return overSoundPhysics;
    }

    public void setOverSoundPhysics(boolean on) {
        overSoundPhysics = on;
        changed();
    }

    /**
     * Hear the echo of your own voice from the place you stand in (never the direct voice itself).
     * A choice of this computer, never part of a server profile. Off by default: without headphones the
     * speakers feed back into the microphone.
     */
    public boolean isHearSelf() {
        return hearSelf;
    }

    public void setHearSelf(boolean on) {
        hearSelf = on;
        changed();
    }

    /** How loud the echo of your own voice is, {@link SelfVoice#VOLUME_MIN} - {@link SelfVoice#VOLUME_MAX} (default 0.5). */
    public double getHearSelfVolume() {
        return hearSelfVolume;
    }

    public void setHearSelfVolume(double value) {
        hearSelfVolume = clamp(value, SelfVoice.VOLUME_MIN, SelfVoice.VOLUME_MAX);
        changed();
    }

    /**
     * With the Doppler mod installed: whose Doppler effect voices get. A choice of this computer,
     * never part of a server profile.
     */
    public DopplerMod getDopplerMod() {
        return dopplerMod;
    }

    public void setDopplerMod(DopplerMod mode) {
        dopplerMod = mode == null ? DopplerMod.MOD : mode;
        changed();
    }

    /** Whose Doppler effect voices get when the Doppler mod is installed too. */
    public enum DopplerMod {
        /** Ours only; the mod's is taken off voices (it keeps the world's sounds). */
        OURS("ours"),
        /** The mod's only; ours is off. */
        MOD("mod"),
        /** Both at once. */
        BOTH("both");

        private final String id;

        DopplerMod(String id) {
            this.id = id;
        }

        public String getId() {
            return id;
        }

        public static DopplerMod fromId(String id, DopplerMod fallback) {
            if (id != null) {
                for (DopplerMod m : values()) {
                    if (m.id.equalsIgnoreCase(id.trim())) {
                        return m;
                    }
                }
            }
            return fallback;
        }
    }

    /** The preset last picked, or {@code null} for own values. */
    public Preset getChosenPreset() {
        return Preset.byId(presetId);
    }

    /** Voice range (blocks) the chosen preset was fitted to. */
    public double getPresetRange() {
        return presetRange;
    }

    /** Remembers the preset just applied for a voice range of {@code range} blocks ({@code null}: own values). */
    public void setChosenPreset(Preset preset, double range) {
        presetId = preset == null ? "" : preset.getId();
        presetRange = preset == null ? 0.0 : range;
        changed();
    }

    /** Copies the interface settings (HUD, chosen preset); {@link #copyFrom} leaves them alone. */
    public void copyInterfaceFrom(DistanceConfig other) {
        hudMode = other.hudMode;
        hudCorner = other.hudCorner;
        welcomeShown = other.welcomeShown;
        presetId = other.presetId;
        presetRange = other.presetRange;
        hudScale = other.hudScale;
        hudBackground = other.hudBackground;
        hudCompact = other.hudCompact;
        hudContrast = other.hudContrast;
        hudMarkers = other.hudMarkers;
        colorblind = other.colorblind;
        overSoundPhysics = other.overSoundPhysics;
        hearSelf = other.hearSelf;
        hearSelfVolume = other.hearSelfVolume;
        dopplerMod = other.dopplerMod;
        changed();
    }

    /** Incremented on every change; lets caches and UI detect edits cheaply. */
    public int getRevision() {
        return revision;
    }

    // -------------------------------------------------------------------------
    // Bulk operations
    // -------------------------------------------------------------------------

    /** Restores first-launch defaults, including material weights. */
    public void applyDefaults() {
        model = DEFAULT_MODEL;
        attenuationFactor = DEFAULT_ATTENUATION_FACTOR;
        minVolumeFraction = DEFAULT_MIN_VOLUME_FRACTION;
        openalReferenceRatio = DEFAULT_OPENAL_REFERENCE_RATIO;
        whisperMultiplier = DEFAULT_WHISPER_MULTIPLIER;
        occlusionEnabled = DEFAULT_OCCLUSION_ENABLED;
        occlusionStrength = DEFAULT_OCCLUSION_STRENGTH;
        wallLoudnessEnabled = DEFAULT_WALL_LOUDNESS_ENABLED;
        reverbEnabled = DEFAULT_REVERB_ENABLED;
        reverbStrength = DEFAULT_REVERB_STRENGTH;
        underwaterEnabled = DEFAULT_UNDERWATER_ENABLED;
        weatherEnabled = DEFAULT_WEATHER_ENABLED;
        underwaterStrength = DEFAULT_UNDERWATER_STRENGTH;
        weatherStrength = DEFAULT_WEATHER_STRENGTH;
        diffractionEnabled = DEFAULT_DIFFRACTION_ENABLED;
        placeTuning = DEFAULT_PLACE_TUNING;
        dopplerEnabled = DEFAULT_DOPPLER_ENABLED;
        dopplerStrength = DEFAULT_DOPPLER_STRENGTH;
        directivityEnabled = DEFAULT_DIRECTIVITY_ENABLED;
        directivityStrength = DEFAULT_DIRECTIVITY_STRENGTH;
        windEnabled = DEFAULT_WIND_ENABLED;
        windStrength = DEFAULT_WIND_STRENGTH;
        musicPhysics = DEFAULT_MUSIC_PHYSICS;
        resetMaterials();
    }

    /** Restores the defaults of one part of the sound settings. */
    public void resetPart(Part part) {
        switch (part) {
            case CURVE -> {
                model = DEFAULT_MODEL;
                attenuationFactor = DEFAULT_ATTENUATION_FACTOR;
                minVolumeFraction = DEFAULT_MIN_VOLUME_FRACTION;
                openalReferenceRatio = DEFAULT_OPENAL_REFERENCE_RATIO;
                whisperMultiplier = DEFAULT_WHISPER_MULTIPLIER;
                presetId = "";
                presetRange = 0.0;
            }
            case WALLS -> {
                occlusionEnabled = DEFAULT_OCCLUSION_ENABLED;
                occlusionStrength = DEFAULT_OCCLUSION_STRENGTH;
                wallLoudnessEnabled = DEFAULT_WALL_LOUDNESS_ENABLED;
            }
            case MATERIALS -> resetMaterials();
            case EFFECTS -> {
                reverbEnabled = DEFAULT_REVERB_ENABLED;
                reverbStrength = DEFAULT_REVERB_STRENGTH;
                underwaterEnabled = DEFAULT_UNDERWATER_ENABLED;
                weatherEnabled = DEFAULT_WEATHER_ENABLED;
                underwaterStrength = DEFAULT_UNDERWATER_STRENGTH;
                weatherStrength = DEFAULT_WEATHER_STRENGTH;
                diffractionEnabled = DEFAULT_DIFFRACTION_ENABLED;
                placeTuning = DEFAULT_PLACE_TUNING;
                dopplerEnabled = DEFAULT_DOPPLER_ENABLED;
                dopplerStrength = DEFAULT_DOPPLER_STRENGTH;
                directivityEnabled = DEFAULT_DIRECTIVITY_ENABLED;
                directivityStrength = DEFAULT_DIRECTIVITY_STRENGTH;
                windEnabled = DEFAULT_WIND_ENABLED;
                windStrength = DEFAULT_WIND_STRENGTH;
                musicPhysics = DEFAULT_MUSIC_PHYSICS;
            }
        }
        changed();
    }

    /** Restores the HUD's defaults: mode, corner, size, background, compact and colors. */
    public void resetHud() {
        hudMode = DEFAULT_HUD_MODE;
        hudCorner = DEFAULT_HUD_CORNER;
        hudScale = DEFAULT_HUD_SCALE;
        hudBackground = DEFAULT_HUD_BACKGROUND;
        hudCompact = false;
        hudContrast = false;
        hudMarkers = false;
        colorblind = false;
        changed();
    }

    public DistanceConfig copy() {
        DistanceConfig c = new DistanceConfig(path);
        c.copyFrom(this);
        c.copyInterfaceFrom(this);
        return c;
    }

    /** Copies the sound settings (everything a server profile holds), not the interface. */
    public void copyFrom(DistanceConfig other) {
        model = other.model;
        attenuationFactor = other.attenuationFactor;
        minVolumeFraction = other.minVolumeFraction;
        openalReferenceRatio = other.openalReferenceRatio;
        whisperMultiplier = other.whisperMultiplier;
        occlusionEnabled = other.occlusionEnabled;
        occlusionStrength = other.occlusionStrength;
        wallLoudnessEnabled = other.wallLoudnessEnabled;
        reverbEnabled = other.reverbEnabled;
        reverbStrength = other.reverbStrength;
        underwaterEnabled = other.underwaterEnabled;
        weatherEnabled = other.weatherEnabled;
        underwaterStrength = other.underwaterStrength;
        weatherStrength = other.weatherStrength;
        diffractionEnabled = other.diffractionEnabled;
        placeTuning = other.placeTuning;
        dopplerEnabled = other.dopplerEnabled;
        dopplerStrength = other.dopplerStrength;
        directivityEnabled = other.directivityEnabled;
        directivityStrength = other.directivityStrength;
        windEnabled = other.windEnabled;
        windStrength = other.windStrength;
        musicPhysics = other.musicPhysics;
        for (AcousticMaterial m : AcousticMaterial.values()) {
            double w = other.getMaterialWeight(m);
            synchronized (materialWeights) {
                materialWeights[m.ordinal()] = w;
            }
        }
        blockRules = other.blockRules;
        changed();
    }

    /** A part of the sound settings that a server can lock while it enforces its profile. */
    public enum Part {
        /** Curve: model, falloff, full-volume distance, edge volume, whisper falloff. */
        CURVE("curve"),
        /** Walls on or off, their strength and whether loudness counts; locking them locks {@link #MATERIALS} too. */
        WALLS("walls"),
        /** How much each material muffles (the walls' own percentages, so locked with them). */
        MATERIALS("materials"),
        /** Echo, water, weather, voices round corners, the Doppler effect and the voice direction. */
        EFFECTS("effects");

        private final String id;

        Part(String id) {
            this.id = id;
        }

        public String getId() {
            return id;
        }

        public static Part fromId(String id) {
            if (id != null) {
                String s = id.trim().toLowerCase(Locale.ROOT);
                for (Part p : values()) {
                    if (p.id.equals(s)) {
                        return p;
                    }
                }
            }
            return null;
        }

        /**
         * Parses "all", "none" or a list like "curve, walls"; walls bring their materials along.
         *
         * @return the parts, or {@code null} when the text has an unknown part
         */
        public static java.util.EnumSet<Part> parseSet(String text) {
            String s = text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
            if (s.isEmpty() || s.equals("all")) {
                return java.util.EnumSet.allOf(Part.class);
            }
            java.util.EnumSet<Part> set = java.util.EnumSet.noneOf(Part.class);
            if (s.equals("none")) {
                return set;
            }
            for (String item : s.split("[,\\s]+")) {
                if (item.isEmpty()) {
                    continue;
                }
                Part p = fromId(item);
                if (p == null) {
                    return null;
                }
                set.add(p);
            }
            if (set.contains(WALLS)) {
                // Fixed walls with blocks every player weighs as they like are not fixed walls
                set.add(MATERIALS);
            }
            return set;
        }

        /** "all", "none" or the parts joined by commas. */
        public static String format(java.util.Set<Part> parts) {
            if (parts.size() == values().length) {
                return "all";
            }
            if (parts.isEmpty()) {
                return "none";
            }
            StringBuilder b = new StringBuilder();
            for (Part p : values()) {
                if (parts.contains(p)) {
                    b.append(b.length() == 0 ? "" : ",").append(p.id);
                }
            }
            return b.toString();
        }
    }

    /** Copies one part of the sound settings from {@code other}. */
    public void copyPart(Part part, DistanceConfig other) {
        switch (part) {
            case CURVE -> {
                model = other.model;
                attenuationFactor = other.attenuationFactor;
                minVolumeFraction = other.minVolumeFraction;
                openalReferenceRatio = other.openalReferenceRatio;
                whisperMultiplier = other.whisperMultiplier;
            }
            case WALLS -> {
                occlusionEnabled = other.occlusionEnabled;
                occlusionStrength = other.occlusionStrength;
                wallLoudnessEnabled = other.wallLoudnessEnabled;
            }
            case MATERIALS -> {
                for (AcousticMaterial m : AcousticMaterial.values()) {
                    double w = other.getMaterialWeight(m);
                    synchronized (materialWeights) {
                        materialWeights[m.ordinal()] = w;
                    }
                }
                blockRules = other.blockRules;
            }
            case EFFECTS -> {
                reverbEnabled = other.reverbEnabled;
                reverbStrength = other.reverbStrength;
                underwaterEnabled = other.underwaterEnabled;
                weatherEnabled = other.weatherEnabled;
                underwaterStrength = other.underwaterStrength;
                weatherStrength = other.weatherStrength;
                diffractionEnabled = other.diffractionEnabled;
                placeTuning = other.placeTuning;
                dopplerEnabled = other.dopplerEnabled;
                dopplerStrength = other.dopplerStrength;
                directivityEnabled = other.directivityEnabled;
                directivityStrength = other.directivityStrength;
                windEnabled = other.windEnabled;
                windStrength = other.windStrength;
                musicPhysics = other.musicPhysics;
            }
        }
        changed();
    }

    // -------------------------------------------------------------------------
    // Persistence
    // -------------------------------------------------------------------------

    public Path getPath() {
        return path != null ? path : ModEnvironment.configDir().resolve(FILE_NAME);
    }

    /** Loads the config once; later calls are no-ops. */
    public void ensureLoaded() {
        if (loaded) {
            return;
        }
        synchronized (this) {
            if (!loaded) {
                load();
            }
        }
    }

    public synchronized void load() {
        loaded = true;
        Path file = getPath();
        if (!Files.exists(file)) {
            save();
            return;
        }
        Properties props;
        try {
            props = ConfigWriter.load(file);
        } catch (IOException e) {
            LOGGER.error("Failed to read {}, using defaults: {}", file, e.getMessage());
            return;
        }
        readFrom(props, "");
        hudMode = HudMode.fromId(props.getProperty("hud_mode"), DEFAULT_HUD_MODE);
        hudCorner = HudCorner.fromId(props.getProperty("hud_corner"), DEFAULT_HUD_CORNER);
        welcomeShown = parseBoolean(props, "welcome_shown", false);
        hudScale = clamp(parseDouble(props, "hud_scale", DEFAULT_HUD_SCALE), HUD_SCALE_MIN, HUD_SCALE_MAX);
        hudBackground = clamp(parseDouble(props, "hud_background", DEFAULT_HUD_BACKGROUND), 0.0, 1.0);
        hudCompact = parseBoolean(props, "hud_compact", false);
        hudContrast = parseBoolean(props, "hud_contrast", false);
        hudMarkers = parseBoolean(props, "hud_markers", false);
        colorblind = parseBoolean(props, "colorblind", false);
        overSoundPhysics = parseBoolean(props, "over_sound_physics", false);
        hearSelf = parseBoolean(props, "hear_self", false);
        hearSelfVolume = clamp(parseDouble(props, "hear_self_volume", SelfVoice.DEFAULT_VOLUME),
                SelfVoice.VOLUME_MIN, SelfVoice.VOLUME_MAX);
        dopplerMod = DopplerMod.fromId(props.getProperty("doppler_mod"), DopplerMod.MOD);
        presetId = props.getProperty("preset", "").trim().toLowerCase(java.util.Locale.ROOT);
        presetRange = clamp(parseDouble(props, "preset_range", 0.0), 0.0, 10000.0);
        if (parseDouble(props, "config_version", 1) < 7 && hudCorner == HudCorner.TOP_LEFT) {
            hudCorner = HudCorner.TOP_RIGHT;
        }

        LOGGER.info("Configuration loaded: model={}, rolloff={}, floor={}, reference={}, whisper={}, walls={} ({})",
                model.getId(), attenuationFactor, minVolumeFraction, openalReferenceRatio, whisperMultiplier,
                occlusionEnabled, occlusionStrength);

        int version = (int) parseDouble(props, "config_version", 1);
        if (version < 8) {
            adoptResizedPreset();
        }
        if (version < CONFIG_VERSION) {
            save();
        }
    }

    /**
     * Up to 1.5 the realism, clear and stealth presets kept full volume over a fixed share of the
     * range (60%, 80%, 35%). A config still holding one of those moves to the preset as it is now.
     */
    private void adoptResizedPreset() {
        Object[][] old = {
                {Preset.REALISTIC, AttenuationModel.REALISTIC_INVERSE, 0.70, 0.05, 0.60, 1.10},
                {Preset.CLEAR, AttenuationModel.LINEAR, 0.35, 0.25, 0.80, 0.90},
                {Preset.ATMOSPHERIC, AttenuationModel.EXPONENTIAL, 1.00, 0.00, 0.35, 1.40}
        };
        for (Object[] o : old) {
            if (model == o[1]
                    && Math.abs(attenuationFactor - (double) o[2]) < 0.005
                    && Math.abs(minVolumeFraction - (double) o[3]) < 0.005
                    && Math.abs(openalReferenceRatio - (double) o[4]) < 0.005
                    && Math.abs(whisperMultiplier - (double) o[5]) < 0.005) {
                Preset preset = (Preset) o[0];
                // Only the curve moves; walls stay as they are
                boolean walls = occlusionEnabled;
                double strength = occlusionStrength;
                preset.apply(this, AudioDistancePlugin.FALLBACK_DISTANCE);
                occlusionEnabled = walls;
                occlusionStrength = strength;
                setChosenPreset(preset, AudioDistancePlugin.FALLBACK_DISTANCE);
                return;
            }
        }
    }

    public synchronized void save() {
        ConfigWriter w = new ConfigWriter()
                .title("Voice Physics - client settings",
                        "Easier to change in game: voice chat settings (V) -> \"Voice Physics...\".",
                        "The voice and whisper range itself is set by the server (Simple Voice Chat).",
                        "",
                        "Voice Physics - настройки клиента",
                        "Удобнее менять в игре: настройки голосового чата (V) -> «Voice Physics…».",
                        "Сама дальность голоса и шёпота задаётся на сервере (Simple Voice Chat).")
                .comment("Format version, do not change. / Версия формата, не меняйте.")
                .value("config_version", CONFIG_VERSION);
        w.section("Distance curve", "Кривая громкости");
        writeCurve(w, "");
        w.section("Walls", "Стены");
        writeWalls(w, "");
        writeMaterials(w, "");
        w.section("Echo, water, weather, corners", "Эхо, вода, погода, углы");
        writeEffects(w, "");
        w.comment("With Sound Physics Remastered installed, use the walls, echo and water of Voice Physics for voices anyway;",
                        "its effects are taken off voices, and it keeps handling the world's sounds. Default false (it handles voices).",
                        "Если установлен Sound Physics Remastered, всё равно использовать стены, эхо и воду Voice Physics для голосов;",
                        "его эффекты снимаются с голосов, а звуки мира он обрабатывает как раньше. По умолчанию false (голоса обрабатывает он).")
                .value("over_sound_physics", overSoundPhysics)
                .comment("Hear the echo of your own voice from the place you stand in, never the direct voice itself. Use headphones: on speakers the",
                        "microphone picks the sound up again. Default false.",
                        "Слышать эхо собственного голоса от окружающего пространства, но не сам голос. Нужны наушники: из колонок",
                        "звук снова попадает в микрофон. По умолчанию false.")
                .value("hear_self", hearSelf)
                .comment("How loud the echo of your own voice is, 0 - 1.5. Default 0.5.",
                        "Насколько громко звучит эхо вашего голоса, 0 - 1.5. По умолчанию 0.5.")
                .value("hear_self_volume", hearSelfVolume)
                .comment("With the Doppler mod installed, whose Doppler effect voices get: ours, mod (default), both.",
                        "\"ours\" takes the mod's effect off voices (it keeps the world's sounds), \"mod\" turns ours off.",
                        "Если установлен мод Doppler, чей эффект Доплера у голосов: ours (наш), mod (мода, по умолчанию), both (оба).",
                        "\"ours\" снимает эффект мода с голосов (звуки мира он обрабатывает как раньше), \"mod\" выключает наш.")
                .value("doppler_mod", dopplerMod.getId());
        w.section("Interface", "Интерфейс");
        w.comment("Voice HUD on screen: off, talking (while someone nearby or you talk), always. Default talking.",
                        "HUD голоса на экране: off (выкл.), talking (пока кто-то рядом или вы говорите), always (всегда). По умолчанию talking.")
                .value("hud_mode", hudMode.getId())
                .comment("Corner of the voice HUD: top_left, top_right, bottom_left, bottom_right. Default top_right.",
                        "Угол экрана для HUD: top_left, top_right, bottom_left, bottom_right. По умолчанию top_right.")
                .value("hud_corner", hudCorner.getId())
                .comment("Size of the voice HUD, 0.5 - 2. Default 1.0.", "Размер HUD, 0.5 - 2. По умолчанию 1.0.")
                .value("hud_scale", hudScale)
                .comment("Opacity of the HUD's background, 0 (none) - 1. Default 0.55.",
                        "Непрозрачность фона HUD, 0 (без фона) - 1. По умолчанию 0.55.")
                .value("hud_background", hudBackground)
                .comment("Compact HUD: one line for everyone talking. Default false.",
                        "Компактный HUD: одна строка на всех говорящих. По умолчанию false.")
                .value("hud_compact", hudCompact)
                .comment("High contrast HUD: a solid black panel with white text, for low vision. Default false.",
                        "HUD с высокой контрастностью: сплошная чёрная панель и белый текст, для слабого зрения. По умолчанию false.")
                .value("hud_contrast", hudContrast)
                .comment("Direction markers: who is talking, with an arrow to their side, in a line above the hotbar (like subtitles). Default false.",
                        "Маркеры направления: кто говорит, со стрелкой в его сторону, в строке над хотбаром (как субтитры). По умолчанию false.")
                .value("hud_markers", hudMarkers)
                .comment("Colors for color blindness (blue / orange instead of green / red) and marks that differ in shape. Default false.",
                        "Цвета для дальтоников (синий / оранжевый вместо зелёного / красного) и метки разной формы. По умолчанию false.")
                .value("colorblind", colorblind)
                .comment("The first-join hint was shown. / Подсказка при первом входе уже показана.")
                .value("welcome_shown", welcomeShown)
                .comment("The preset picked on the settings screen: default, realistic, high_audibility, atmospheric; empty = own values.",
                        "Presets that set the full-volume zone in blocks are fitted again when a server's voice range differs,",
                        "as long as you did not change the values yourself.",
                        "Пресет, выбранный в настройках: default, realistic, high_audibility, atmospheric; пусто = свои значения.",
                        "Пресеты с зоной полной громкости в блоках подгоняются заново, когда у сервера другая дальность голоса,",
                        "если вы не меняли значения сами.")
                .value("preset", presetId)
                .comment("Voice range (blocks) the preset was fitted to. / Дальность голоса (в блоках), под которую подогнан пресет.")
                .value("preset_range", presetRange);
        w.save(getPath());
    }

    /** The distance curve keys, each with its explanation (shared by the client and server files). */
    void writeCurve(ConfigWriter w, String prefix) {
        w.comment("Shape of the curve: linear (as in Simple Voice Chat), realistic_inverse (natural, 1/r),",
                        "exponential (fades fast).",
                        "Форма кривой: linear (как в Simple Voice Chat), realistic_inverse (естественная, 1/r),",
                        "exponential (быстро затихает).")
                .value(prefix + "distance_model", model.getId())
                .comment("How strongly voices fade with distance, 0 - 1. Lower: voices carry further. Default 1.0.",
                        "Насколько сильно голос затихает с расстоянием, 0 - 1. Меньше - голос слышно дальше. По умолчанию 1.0.")
                .value(prefix + "attenuation_factor", attenuationFactor)
                .comment("Share of the range heard at full volume, 0.05 - 1. 0.5: the first half of the range. Default 0.5.",
                        "Доля дальности, где слышно в полную громкость, 0.05 - 1. 0.5 - первая половина дальности. По умолчанию 0.5.")
                .value(prefix + "openal_reference_ratio", openalReferenceRatio)
                .comment("Volume at the edge of the range, 0 - 0.5. 0.1 = 10%, 0 = silence. Default 0.",
                        "Громкость на краю слышимости, 0 - 0.5. 0.1 = 10%, 0 = тишина. По умолчанию 0.")
                .value(prefix + "min_volume_fraction", minVolumeFraction)
                .comment("How much faster whispers fade, 0.5 - 2. 1 = like normal speech. Default 1.0.",
                        "Во сколько раз быстрее затихает шёпот, 0.5 - 2. 1 = как обычная речь. По умолчанию 1.0.")
                .value(prefix + "whisper_multiplier", whisperMultiplier);
    }

    private void writeWalls(ConfigWriter w, String prefix) {
        w.comment("Muffle voices behind walls: true / false. Default true.",
                        "Глушить голоса за стенами: true / false. По умолчанию true.")
                .value(prefix + "occlusion_enabled", occlusionEnabled)
                .comment("How strongly walls muffle, 0 - 1. Default 0.6.",
                        "Насколько сильно глушат стены, 0 - 1. По умолчанию 0.6.")
                .value(prefix + "occlusion_strength", occlusionStrength)
                .comment("How loud the speaker talks counts behind a wall: a whisper is lost there, a shout carries through: true / false. Default true.",
                        "За стеной важно, как громко говорят: шёпот там теряется, крик проходит: true / false. По умолчанию true.")
                .value(prefix + "wall_loudness_enabled", wallLoudnessEnabled);
    }

    /** Echo, water and weather keys with their explanations (shared by the client and server files). */
    void writeEffects(ConfigWriter w, String prefix) {
        w.comment("Echo in caves and halls: true / false. Default true.",
                        "Эхо в пещерах и залах: true / false. По умолчанию true.")
                .value(prefix + "reverb_enabled", reverbEnabled)
                .comment("How strong the echo is, 0 - 1. Default 0.6.",
                        "Сила эха, 0 - 1. По умолчанию 0.6.")
                .value(prefix + "reverb_strength", reverbStrength)
                .comment("Voices are dull and quiet when you or the speaker are under water: true / false. Default true.",
                        "Голоса глухие и тихие, когда вы или говорящий под водой: true / false. По умолчанию true.")
                .value(prefix + "underwater_enabled", underwaterEnabled)
                .comment("How strong that is, 0 - 1.5 (1 = the usual, 1.5 = half again as dull and quiet). Default 1.",
                        "Насколько сильно, 0 - 1.5 (1 - обычно, 1.5 - в полтора раза глуше и тише). По умолчанию 1.")
                .value(prefix + "underwater_strength", underwaterStrength)
                .comment("Rain and thunder cover far voices under the open sky: true / false. Default true.",
                        "Дождь и гроза заглушают дальние голоса под открытым небом: true / false. По умолчанию true.")
                .value(prefix + "weather_enabled", weatherEnabled)
                .comment("How strong that is, 0 - 1.5 (1 = the usual). Default 1.",
                        "Насколько сильно, 0 - 1.5 (1 - обычно). По умолчанию 1.")
                .value(prefix + "weather_strength", weatherStrength)
                .comment("Voices behind a wall come round through a nearby doorway or window: less muffled, from its direction. Default true.",
                        "Голоса за стеной обходят её через ближайший проём или окно: глушатся меньше и слышны с его стороны. По умолчанию true.")
                .value(prefix + "diffraction_enabled", diffractionEnabled)
                .comment("Echo and far voices follow the place: deep caves ring more, the Nether is smoky, jungles and snow swallow sound. Default true.",
                        "Эхо и дальние голоса зависят от места: глубокие пещеры звучат гулче, в Незере дымно, джунгли и снег глушат звук. По умолчанию true.")
                .value(prefix + "place_tuning", placeTuning)
                .comment("Doppler effect: a voice coming closer sounds higher, one moving away lower (elytra, boats, minecarts): true / false. Default false.",
                        "Эффект Доплера: приближающийся голос звучит выше, удаляющийся ниже (элитры, лодки, вагонетки): true / false. По умолчанию false.")
                .value(prefix + "doppler_enabled", dopplerEnabled)
                .comment("How strong it is, 0 - 3 (1 = as in air, where running barely changes a voice). Default 1.",
                        "Насколько сильно, 0 - 3 (1 - как в воздухе, где бег почти не меняет голос). По умолчанию 1.")
                .value(prefix + "doppler_strength", dopplerStrength)
                .comment("Voice direction: a speaker turned away from you sounds quieter and duller, as in life. Optional and gentle by default: true / false. Default false.",
                        "Направленность голоса: говорящий, отвернувшийся от вас, звучит тише и глуше, как в жизни. Дополнительно и мягко: true / false. По умолчанию false.")
                .value(prefix + "directivity_enabled", directivityEnabled)
                .comment("How strong it is, 0 - 1.5 (1 = as measured: about 5 dB quieter right behind, the highs lose more; 0.5 is gentle). Default 0.5.",
                        "Насколько сильно, 0 - 1.5 (1 - как в измерениях: прямо сзади примерно на 5 дБ тише, высокие теряются сильнее; 0.5 - мягко). По умолчанию 0.5.")
                .value(prefix + "directivity_strength", directivityStrength)
                .comment("Wind: high up under the open sky (from about y 90, the most on peaks and in a storm) and in fast flight, far voices are blown away: true / false. Default true.",
                        "Ветер: высоко под открытым небом (примерно с высоты 90, сильнее всего на вершинах и в грозу) и в быстром полёте дальние голоса сдувает: true / false. По умолчанию true.")
                .value(prefix + "wind_enabled", windEnabled)
                .comment("How strong it is, 0 - 1.5 (1 = up to about 6 dB quieter at the edge of the range in a full wind, gusts come and go). Default 1.",
                        "Насколько сильно, 0 - 1.5 (1 - в сильный ветер на краю дальности до примерно 6 дБ тише, порывы то сильнее, то слабее). По умолчанию 1.")
                .value(prefix + "wind_strength", windStrength)
                .comment("Music and jukeboxes: apply walls, echo, water, weather and the distance curve to music discs, note blocks, goat horns and AudioPlayer sounds; false leaves them untouched: true / false. Default true.",
                        "Музыка и проигрыватели: применять стены, эхо, воду, погоду и кривую громкости к пластинкам, нотным блокам, козьим рогам и звукам AudioPlayer; false оставляет их без изменений: true / false. По умолчанию true.")
                .value(prefix + "music_physics", musicPhysics);
    }

    /** Per-material weights with their explanations (shared by the client and server files). */
    void writeMaterials(ConfigWriter w, String prefix) {
        w.comment("How much one block of each material muffles, 0 - 3. Stone = 1.0; 2.0 = like two stone blocks.",
                "Насколько глушит один блок каждого материала, 0 - 3. Камень = 1.0; 2.0 = как два блока камня.");
        for (AcousticMaterial m : AcousticMaterial.values()) {
            w.comment(m.getDescription())
                    .value(prefix + "material." + m.getId(), getMaterialWeight(m));
        }
        w.comment("Blocks and block tags that count as a material of their own, e.g. blocks from other mods: id=material or #tag=material, separated by commas.",
                        "A block's own id wins over a tag. Materials: " + materialIds() + ". Example: create:andesite_casing=metal,#c:glass_blocks=glass",
                        "Блоки и теги блоков, которые считаются отдельным материалом, например блоки из других модов: id=материал или #тег=материал через запятую.",
                        "Id самого блока сильнее тега. Материалы: " + materialIds() + ". Пример: create:andesite_casing=metal,#c:glass_blocks=glass")
                .value(prefix + "block_rules", blockRules.serialize());
    }

    private static String materialIds() {
        StringBuilder sb = new StringBuilder();
        for (AcousticMaterial m : AcousticMaterial.values()) {
            sb.append(sb.length() == 0 ? "" : ", ").append(m.getId());
        }
        return sb.toString();
    }

    /** Writes every setting under {@code prefix} (e.g. {@code "profile."}), for the client-server protocol. */
    public void writeTo(Properties props, String prefix) {
        props.setProperty(prefix + "distance_model", model.getId());
        props.setProperty(prefix + "attenuation_factor", format(attenuationFactor));
        props.setProperty(prefix + "min_volume_fraction", format(minVolumeFraction));
        props.setProperty(prefix + "openal_reference_ratio", format(openalReferenceRatio));
        props.setProperty(prefix + "whisper_multiplier", format(whisperMultiplier));
        props.setProperty(prefix + "occlusion_enabled", String.valueOf(occlusionEnabled));
        props.setProperty(prefix + "occlusion_strength", format(occlusionStrength));
        props.setProperty(prefix + "wall_loudness_enabled", String.valueOf(wallLoudnessEnabled));
        props.setProperty(prefix + "reverb_enabled", String.valueOf(reverbEnabled));
        props.setProperty(prefix + "reverb_strength", format(reverbStrength));
        props.setProperty(prefix + "underwater_enabled", String.valueOf(underwaterEnabled));
        props.setProperty(prefix + "weather_enabled", String.valueOf(weatherEnabled));
        props.setProperty(prefix + "underwater_strength", format(underwaterStrength));
        props.setProperty(prefix + "weather_strength", format(weatherStrength));
        props.setProperty(prefix + "diffraction_enabled", String.valueOf(diffractionEnabled));
        props.setProperty(prefix + "place_tuning", String.valueOf(placeTuning));
        props.setProperty(prefix + "doppler_enabled", String.valueOf(dopplerEnabled));
        props.setProperty(prefix + "doppler_strength", format(dopplerStrength));
        props.setProperty(prefix + "directivity_enabled", String.valueOf(directivityEnabled));
        props.setProperty(prefix + "directivity_strength", format(directivityStrength));
        props.setProperty(prefix + "wind_enabled", String.valueOf(windEnabled));
        props.setProperty(prefix + "wind_strength", format(windStrength));
        props.setProperty(prefix + "music_physics", String.valueOf(musicPhysics));
        for (AcousticMaterial m : AcousticMaterial.values()) {
            props.setProperty(prefix + "material." + m.getId(), format(getMaterialWeight(m)));
        }
        props.setProperty(prefix + "block_rules", blockRules.serialize());
    }

    /** Reads every setting under {@code prefix}; missing or broken values fall back to the defaults. */
    public void readFrom(Properties props, String prefix) {
        model = AttenuationModel.fromId(props.getProperty(prefix + "distance_model"), DEFAULT_MODEL);
        attenuationFactor = clamp(parseDouble(props, prefix + "attenuation_factor", DEFAULT_ATTENUATION_FACTOR), ROLLOFF_MIN, ROLLOFF_MAX);
        minVolumeFraction = clamp(parseDouble(props, prefix + "min_volume_fraction", DEFAULT_MIN_VOLUME_FRACTION), MIN_VOLUME_MIN, MIN_VOLUME_MAX);
        openalReferenceRatio = clamp(parseDouble(props, prefix + "openal_reference_ratio", DEFAULT_OPENAL_REFERENCE_RATIO), REFERENCE_MIN, REFERENCE_MAX);
        whisperMultiplier = clamp(parseDouble(props, prefix + "whisper_multiplier", DEFAULT_WHISPER_MULTIPLIER), WHISPER_MIN, WHISPER_MAX);
        occlusionEnabled = parseBoolean(props, prefix + "occlusion_enabled", DEFAULT_OCCLUSION_ENABLED);
        occlusionStrength = clamp(parseDouble(props, prefix + "occlusion_strength", DEFAULT_OCCLUSION_STRENGTH), STRENGTH_MIN, STRENGTH_MAX);
        wallLoudnessEnabled = parseBoolean(props, prefix + "wall_loudness_enabled", DEFAULT_WALL_LOUDNESS_ENABLED);
        reverbEnabled = parseBoolean(props, prefix + "reverb_enabled", DEFAULT_REVERB_ENABLED);
        reverbStrength = clamp(parseDouble(props, prefix + "reverb_strength", DEFAULT_REVERB_STRENGTH), REVERB_MIN, REVERB_MAX);
        underwaterEnabled = parseBoolean(props, prefix + "underwater_enabled", DEFAULT_UNDERWATER_ENABLED);
        weatherEnabled = parseBoolean(props, prefix + "weather_enabled", DEFAULT_WEATHER_ENABLED);
        underwaterStrength = clamp(parseDouble(props, prefix + "underwater_strength", DEFAULT_UNDERWATER_STRENGTH),
                EFFECT_STRENGTH_MIN, EFFECT_STRENGTH_MAX);
        weatherStrength = clamp(parseDouble(props, prefix + "weather_strength", DEFAULT_WEATHER_STRENGTH),
                EFFECT_STRENGTH_MIN, EFFECT_STRENGTH_MAX);
        diffractionEnabled = parseBoolean(props, prefix + "diffraction_enabled", DEFAULT_DIFFRACTION_ENABLED);
        placeTuning = parseBoolean(props, prefix + "place_tuning", DEFAULT_PLACE_TUNING);
        dopplerEnabled = parseBoolean(props, prefix + "doppler_enabled", DEFAULT_DOPPLER_ENABLED);
        dopplerStrength = clamp(parseDouble(props, prefix + "doppler_strength", DEFAULT_DOPPLER_STRENGTH),
                Doppler.STRENGTH_MIN, Doppler.STRENGTH_MAX);
        directivityEnabled = parseBoolean(props, prefix + "directivity_enabled", DEFAULT_DIRECTIVITY_ENABLED);
        directivityStrength = clamp(parseDouble(props, prefix + "directivity_strength", DEFAULT_DIRECTIVITY_STRENGTH),
                Directivity.STRENGTH_MIN, Directivity.STRENGTH_MAX);
        windEnabled = parseBoolean(props, prefix + "wind_enabled", DEFAULT_WIND_ENABLED);
        windStrength = clamp(parseDouble(props, prefix + "wind_strength", DEFAULT_WIND_STRENGTH),
                EFFECT_STRENGTH_MIN, EFFECT_STRENGTH_MAX);
        musicPhysics = parseBoolean(props, prefix + "music_physics", DEFAULT_MUSIC_PHYSICS);
        synchronized (materialWeights) {
            for (AcousticMaterial m : AcousticMaterial.values()) {
                materialWeights[m.ordinal()] = clamp(parseDouble(props, prefix + "material." + m.getId(), m.getDefaultWeight()), 0.0, AcousticMaterial.MAX_WEIGHT);
            }
        }
        blockRules = BlockRules.parse(props.getProperty(prefix + "block_rules"));
        changed();
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private void changed() {
        revision++;
    }

    static String format(double value) {
        return String.format(Locale.ROOT, "%.4f", value);
    }

    static double parseDouble(Properties props, String key, double fallback) {
        String val = props.getProperty(key);
        if (val == null) {
            return fallback;
        }
        try {
            double d = Double.parseDouble(val.trim());
            return Double.isFinite(d) ? d : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    static boolean parseBoolean(Properties props, String key, boolean fallback) {
        String val = props.getProperty(key);
        if (val == null) {
            return fallback;
        }
        String v = val.trim();
        if (v.equalsIgnoreCase("true")) {
            return true;
        }
        if (v.equalsIgnoreCase("false")) {
            return false;
        }
        return fallback;
    }

    static double clamp(double val, double min, double max) {
        if (Double.isNaN(val)) {
            return min;
        }
        return Math.max(min, Math.min(max, val));
    }
}
