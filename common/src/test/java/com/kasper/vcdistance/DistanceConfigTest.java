package com.kasper.vcdistance;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

public class DistanceConfigTest {

    @TempDir
    Path dir;

    @Test
    @DisplayName("First load writes a config file with defaults")
    void firstLoadCreatesFile() {
        Path file = dir.resolve("sub/vc.properties");
        DistanceConfig config = new DistanceConfig(file);
        config.load();
        assertTrue(Files.exists(file));
        assertEquals(DistanceConfig.DEFAULT_MODEL, config.getModel());
        assertTrue(config.isOcclusionEnabled());
    }

    @Test
    @DisplayName("Voice Physics over Sound Physics Remastered: off by default, saved, kept by the interface copy, not by profiles")
    void overSoundPhysics() throws IOException {
        Path file = dir.resolve("spr.properties");
        DistanceConfig a = new DistanceConfig(file);
        a.load();
        assertFalse(a.isOverSoundPhysics());
        assertTrue(Files.readString(file).contains("over_sound_physics=false"));
        a.setOverSoundPhysics(true);
        a.save();
        DistanceConfig b = new DistanceConfig(file);
        b.load();
        assertTrue(b.isOverSoundPhysics());

        DistanceConfig restored = new DistanceConfig(dir.resolve("other.properties"));
        restored.copyInterfaceFrom(b);
        assertTrue(restored.isOverSoundPhysics(), "cancel on the settings screen restores it");
        DistanceConfig profile = new DistanceConfig(dir.resolve("profile.properties"));
        profile.copyFrom(b);
        assertFalse(profile.isOverSoundPhysics(), "a server profile never carries it");
        java.util.Properties props = new java.util.Properties();
        b.writeTo(props, "profile.");
        assertFalse(props.containsKey("profile.over_sound_physics"));
    }

    @Test
    @DisplayName("Hear yourself: off by default, saved and kept in range, kept by the interface copy, not by profiles")
    void hearSelf() throws IOException {
        Path file = dir.resolve("self.properties");
        DistanceConfig a = new DistanceConfig(file);
        a.load();
        assertFalse(a.isHearSelf());
        assertEquals(SelfVoice.DEFAULT_VOLUME, a.getHearSelfVolume());
        assertTrue(Files.readString(file).contains("hear_self=false"));
        a.setHearSelf(true);
        a.setHearSelfVolume(1.2);
        a.save();
        DistanceConfig b = new DistanceConfig(file);
        b.load();
        assertTrue(b.isHearSelf());
        assertEquals(1.2, b.getHearSelfVolume(), 1e-9);

        a.setHearSelfVolume(9.0);
        assertEquals(SelfVoice.VOLUME_MAX, a.getHearSelfVolume(), "kept in range");
        a.setHearSelfVolume(-1.0);
        assertEquals(SelfVoice.VOLUME_MIN, a.getHearSelfVolume(), "kept in range");

        DistanceConfig restored = new DistanceConfig(dir.resolve("other-self.properties"));
        restored.copyInterfaceFrom(b);
        assertTrue(restored.isHearSelf(), "cancel on the settings screen restores it");
        assertEquals(1.2, restored.getHearSelfVolume(), 1e-9);
        DistanceConfig profile = new DistanceConfig(dir.resolve("profile-self.properties"));
        profile.copyFrom(b);
        assertFalse(profile.isHearSelf(), "a server profile never carries it");
        java.util.Properties props = new java.util.Properties();
        b.writeTo(props, "profile.");
        assertFalse(props.containsKey("profile.hear_self"));
        assertFalse(props.containsKey("profile.hear_self_volume"));
    }

    @Test
    @DisplayName("Save and load round-trips every value")
    void roundTrip() {
        Path file = dir.resolve("vc.properties");
        DistanceConfig a = new DistanceConfig(file);
        a.setModel(AttenuationModel.EXPONENTIAL);
        a.setAttenuationFactor(0.42);
        a.setMinVolumeFraction(0.12);
        a.setOpenalReferenceRatio(0.33);
        a.setWhisperMultiplier(1.7);
        a.setOcclusionEnabled(false);
        a.setOcclusionStrength(0.81);
        a.setWallLoudnessEnabled(false);
        a.setMaterialWeight(AcousticMaterial.GLASS, 1.25);
        a.setDirectivityEnabled(false);
        a.setDirectivityStrength(1.35);
        a.setWindEnabled(false);
        a.setWindStrength(0.65);
        a.setMusicPhysics(false);
        a.save();

        DistanceConfig b = new DistanceConfig(file);
        b.load();
        assertEquals(AttenuationModel.EXPONENTIAL, b.getModel());
        assertEquals(0.42, b.getAttenuationFactor(), 1e-4);
        assertEquals(0.12, b.getMinVolumeFraction(), 1e-4);
        assertEquals(0.33, b.getOpenalReferenceRatio(), 1e-4);
        assertEquals(1.7, b.getWhisperMultiplier(), 1e-4);
        assertFalse(b.isOcclusionEnabled());
        assertEquals(0.81, b.getOcclusionStrength(), 1e-4);
        assertFalse(b.isWallLoudnessEnabled());
        assertEquals(1.25, b.getMaterialWeight(AcousticMaterial.GLASS), 1e-4);
        assertFalse(b.isDirectivityEnabled());
        assertEquals(1.35, b.getDirectivityStrength(), 1e-4);
        assertFalse(b.isWindEnabled());
        assertEquals(0.65, b.getWindStrength(), 1e-4);
        assertFalse(b.isMusicPhysics());
        assertEquals(AcousticMaterial.STONE.getDefaultWeight(), b.getMaterialWeight(AcousticMaterial.STONE), 1e-4);
    }

    @Test
    @DisplayName("Broken and out-of-range values fall back or are clamped")
    void brokenValues() throws IOException {
        Path file = dir.resolve("vc.properties");
        Files.writeString(file, String.join("\n",
                "distance_model=nonsense",
                "attenuation_factor=abc",
                "min_volume_fraction=0.9",
                "openal_reference_ratio=-3",
                "whisper_multiplier=NaN",
                "occlusion_enabled=maybe",
                "occlusion_strength=7",
                "material.wool=99"));
        DistanceConfig c = new DistanceConfig(file);
        c.load();
        assertEquals(DistanceConfig.DEFAULT_MODEL, c.getModel());
        assertEquals(DistanceConfig.DEFAULT_ATTENUATION_FACTOR, c.getAttenuationFactor(), 1e-9);
        assertEquals(DistanceConfig.MIN_VOLUME_MAX, c.getMinVolumeFraction(), 1e-9);
        assertEquals(DistanceConfig.REFERENCE_MIN, c.getOpenalReferenceRatio(), 1e-9);
        assertEquals(DistanceConfig.DEFAULT_WHISPER_MULTIPLIER, c.getWhisperMultiplier(), 1e-9);
        assertEquals(DistanceConfig.DEFAULT_OCCLUSION_ENABLED, c.isOcclusionEnabled());
        assertEquals(DistanceConfig.STRENGTH_MAX, c.getOcclusionStrength(), 1e-9);
        assertEquals(AcousticMaterial.MAX_WEIGHT, c.getMaterialWeight(AcousticMaterial.WOOL), 1e-9);
    }

    @Test
    @DisplayName("A 1.1.x config without version is upgraded in place")
    void migratesOldFile() throws IOException {
        Path file = dir.resolve("vc.properties");
        Files.writeString(file, "distance_model=realistic_inverse\nattenuation_factor=0.7\n");
        DistanceConfig c = new DistanceConfig(file);
        c.load();
        assertEquals(AttenuationModel.REALISTIC_INVERSE, c.getModel());
        String text = Files.readString(file);
        assertTrue(text.contains("config_version=16"));
        assertTrue(text.contains("reverb_enabled=true"));
        assertTrue(text.contains("music_physics=true"));
        assertTrue(text.contains("hear_self=false"));
        assertTrue(text.contains("material.stone"));
        assertTrue(text.contains("hud_mode=talking"));
    }

    @Test
    @DisplayName("A config holding the old realism preset (60% zone) moves to the new one; walls stay")
    void adoptsResizedPreset() throws IOException {
        Path file = dir.resolve("vc.properties");
        Files.writeString(file, "config_version=7\ndistance_model=realistic_inverse\nattenuation_factor=0.7\n"
                + "min_volume_fraction=0.05\nopenal_reference_ratio=0.6\nwhisper_multiplier=1.1\n"
                + "occlusion_enabled=true\nocclusion_strength=0.4\n");
        DistanceConfig c = new DistanceConfig(file);
        c.load();
        assertEquals(Preset.REALISTIC, c.getChosenPreset());
        assertEquals(12.0 / 48, c.getOpenalReferenceRatio(), 1e-9);
        assertEquals(0.4, c.getOcclusionStrength(), 1e-9);

        // Own values are left alone
        Files.writeString(file, "config_version=7\ndistance_model=realistic_inverse\nopenal_reference_ratio=0.6\n");
        DistanceConfig own = new DistanceConfig(file);
        own.load();
        assertNull(own.getChosenPreset());
        assertEquals(0.6, own.getOpenalReferenceRatio(), 1e-9);
    }

    @Test
    @DisplayName("The chosen preset and the range it was fitted to are remembered")
    void chosenPreset() throws IOException {
        Path file = dir.resolve("vc.properties");
        DistanceConfig c = new DistanceConfig(file);
        Preset.REALISTIC.apply(c, 64);
        c.setChosenPreset(Preset.REALISTIC, 64);
        c.save();
        DistanceConfig again = new DistanceConfig(file);
        again.load();
        assertEquals(Preset.REALISTIC, again.getChosenPreset());
        assertEquals(64.0, again.getPresetRange(), 1e-9);
        assertTrue(Preset.REALISTIC.matches(again, 64));
        again.setChosenPreset(null, 0);
        assertNull(again.getChosenPreset());
    }

    @Test
    @DisplayName("Materials added later start at their defaults; the ones already set are kept")
    void newMaterialsStartAtDefaults() throws IOException {
        Path file = dir.resolve("vc.properties");
        Files.writeString(file, "config_version=7\nmaterial.stone=1.5\nmaterial.wool=2\n");
        DistanceConfig c = new DistanceConfig(file);
        c.load();
        assertEquals(1.5, c.getMaterialWeight(AcousticMaterial.STONE), 1e-9);
        assertEquals(2.0, c.getMaterialWeight(AcousticMaterial.WOOL), 1e-9);
        for (AcousticMaterial m : new AcousticMaterial[]{AcousticMaterial.METAL, AcousticMaterial.EARTH,
                AcousticMaterial.SOFT, AcousticMaterial.ICE, AcousticMaterial.OTHER}) {
            assertEquals(m.getDefaultWeight(), c.getMaterialWeight(m), 1e-9, m.getId());
        }
        String text = Files.readString(file);
        assertTrue(text.contains("config_version=16"));
        assertTrue(text.contains("material.other="));
    }

    @Test
    @DisplayName("The HUD moves from the old top-left default to the top right once; a later choice stays")
    void movesHudOffOldDefault() throws IOException {
        Path file = dir.resolve("vc.properties");
        Files.writeString(file, "config_version=6\nhud_corner=top_left\n");
        DistanceConfig c = new DistanceConfig(file);
        c.load();
        assertEquals(HudCorner.TOP_RIGHT, c.getHudCorner());

        c.setHudCorner(HudCorner.TOP_LEFT);
        c.save();
        DistanceConfig again = new DistanceConfig(file);
        again.load();
        assertEquals(HudCorner.TOP_LEFT, again.getHudCorner());

        Files.writeString(file, "config_version=6\nhud_corner=bottom_left\n");
        DistanceConfig kept = new DistanceConfig(file);
        kept.load();
        assertEquals(HudCorner.BOTTOM_LEFT, kept.getHudCorner());
    }

    @Test
    @DisplayName("Interface settings persist and are not part of a server profile")
    void interfaceSettings() throws IOException {
        Path file = dir.resolve("vc.properties");
        DistanceConfig c = new DistanceConfig(file);
        c.setHudMode(HudMode.ALWAYS);
        c.setHudCorner(HudCorner.BOTTOM_RIGHT);
        c.setWelcomeShown(true);
        c.save();

        DistanceConfig loaded = new DistanceConfig(file);
        loaded.load();
        assertEquals(HudMode.ALWAYS, loaded.getHudMode());
        assertEquals(HudCorner.BOTTOM_RIGHT, loaded.getHudCorner());
        assertTrue(loaded.isWelcomeShown());

        // Applying a (server) profile keeps the player's interface
        loaded.copyFrom(new DistanceConfig(dir.resolve("other.properties")));
        assertEquals(HudMode.ALWAYS, loaded.getHudMode());
        java.util.Properties p = new java.util.Properties();
        loaded.writeTo(p, "profile.");
        assertFalse(p.stringPropertyNames().stream().anyMatch(k -> k.contains("hud")));
    }

    @Test
    @DisplayName("The file explains every key in English and Russian, in a fixed order")
    void fileIsReadable() throws IOException {
        Path file = dir.resolve("vc.properties");
        DistanceConfig c = new DistanceConfig(file);
        c.setMaterialWeight(AcousticMaterial.WOOL, 2.5);
        c.save();
        String text = Files.readString(file);
        String[] keys = {"config_version=", "distance_model=", "attenuation_factor=", "openal_reference_ratio=",
                "min_volume_fraction=", "whisper_multiplier=", "occlusion_enabled=", "occlusion_strength=",
                "wall_loudness_enabled=", "material.stone=", "material.liquid=", "reverb_enabled=", "reverb_strength=", "underwater_enabled=",
                "weather_enabled=", "diffraction_enabled=", "wind_enabled=", "wind_strength=", "hud_mode=", "hud_corner=", "welcome_shown="};
        int last = -1;
        for (String key : keys) {
            int at = text.indexOf("\n" + key);
            assertTrue(at > last, key + " is missing or out of order");
            last = at;
        }
        // Every key has a comment right above it, and numbers are short
        String[] lines = text.split("\n");
        for (int i = 1; i < lines.length; i++) {
            if (!lines[i].isEmpty() && !lines[i].startsWith("#")) {
                assertTrue(lines[i - 1].startsWith("#"), "no comment above " + lines[i]);
            }
        }
        assertTrue(text.contains("Кривая громкости"));
        assertTrue(text.contains("material.wool=2.5\n"));
        assertTrue(text.contains("attenuation_factor=1.0\n"));
    }

    @Test
    @DisplayName("Copy/restore gives a working cancel snapshot")
    void copyRestore() {
        DistanceConfig c = new DistanceConfig(dir.resolve("vc.properties"));
        DistanceConfig snapshot = c.copy();
        int rev = c.getRevision();
        c.setAttenuationFactor(0.1);
        c.setMaterialWeight(AcousticMaterial.WOOD, 2.0);
        assertNotEquals(rev, c.getRevision());
        c.copyFrom(snapshot);
        assertEquals(DistanceConfig.DEFAULT_ATTENUATION_FACTOR, c.getAttenuationFactor(), 1e-9);
        assertEquals(AcousticMaterial.WOOD.getDefaultWeight(), c.getMaterialWeight(AcousticMaterial.WOOD), 1e-9);
    }

    @Test
    @DisplayName("Setters clamp to the documented ranges")
    void settersClamp() {
        DistanceConfig c = new DistanceConfig(dir.resolve("vc.properties"));
        c.setAttenuationFactor(5);
        c.setWhisperMultiplier(0);
        c.setOcclusionStrength(-1);
        c.setDirectivityStrength(9);
        assertEquals(Directivity.STRENGTH_MAX, c.getDirectivityStrength());
        c.setDirectivityStrength(-1);
        assertEquals(Directivity.STRENGTH_MIN, c.getDirectivityStrength());
        c.setWindStrength(9);
        assertEquals(DistanceConfig.EFFECT_STRENGTH_MAX, c.getWindStrength());
        c.setWindStrength(-1);
        assertEquals(DistanceConfig.EFFECT_STRENGTH_MIN, c.getWindStrength());
        assertEquals(DistanceConfig.ROLLOFF_MAX, c.getAttenuationFactor());
        assertEquals(DistanceConfig.WHISPER_MIN, c.getWhisperMultiplier());
        assertEquals(DistanceConfig.STRENGTH_MIN, c.getOcclusionStrength());
    }
    @Test
    @DisplayName("Resetting one part leaves the others alone")
    void resetPart() {
        DistanceConfig c = new DistanceConfig(dir.resolve("vc.properties"));
        c.setAttenuationFactor(0.3);
        c.setOcclusionStrength(0.9);
        c.setWallLoudnessEnabled(false);
        c.setMaterialWeight(AcousticMaterial.WOOL, 2.5);
        c.setReverbStrength(0.2);
        c.setDirectivityEnabled(false);
        c.setDirectivityStrength(0.5);
        c.setWindEnabled(false);
        c.setWindStrength(0.4);
        c.setMusicPhysics(false);
        c.setHudScale(1.4);

        c.resetPart(DistanceConfig.Part.WALLS);
        assertEquals(DistanceConfig.DEFAULT_OCCLUSION_STRENGTH, c.getOcclusionStrength(), 1e-9);
        assertTrue(c.isWallLoudnessEnabled());
        assertEquals(0.3, c.getAttenuationFactor(), 1e-9);
        assertEquals(2.5, c.getMaterialWeight(AcousticMaterial.WOOL), 1e-9);

        c.resetPart(DistanceConfig.Part.CURVE);
        assertEquals(DistanceConfig.DEFAULT_ATTENUATION_FACTOR, c.getAttenuationFactor(), 1e-9);
        assertEquals(0.2, c.getReverbStrength(), 1e-9);

        c.resetPart(DistanceConfig.Part.MATERIALS);
        assertEquals(AcousticMaterial.WOOL.getDefaultWeight(), c.getMaterialWeight(AcousticMaterial.WOOL), 1e-9);

        assertEquals(0.5, c.getDirectivityStrength(), 1e-9);
        assertEquals(0.4, c.getWindStrength(), 1e-9);
        assertFalse(c.isMusicPhysics());

        c.resetPart(DistanceConfig.Part.EFFECTS);
        assertEquals(DistanceConfig.DEFAULT_REVERB_STRENGTH, c.getReverbStrength(), 1e-9);
        assertEquals(DistanceConfig.DEFAULT_DIRECTIVITY_ENABLED, c.isDirectivityEnabled());
        assertEquals(DistanceConfig.DEFAULT_DIRECTIVITY_STRENGTH, c.getDirectivityStrength(), 1e-9);
        assertEquals(DistanceConfig.DEFAULT_WIND_ENABLED, c.isWindEnabled());
        assertEquals(DistanceConfig.DEFAULT_WIND_STRENGTH, c.getWindStrength(), 1e-9);
        assertTrue(c.isMusicPhysics());
        assertEquals(1.4, c.getHudScale(), 1e-9);

        c.setHudCompact(true);
        c.setHudMode(HudMode.ALWAYS);
        c.resetHud();
        assertEquals(DistanceConfig.DEFAULT_HUD_SCALE, c.getHudScale(), 1e-9);
        assertEquals(DistanceConfig.DEFAULT_HUD_MODE, c.getHudMode());
        assertFalse(c.isHudCompact());
    }

    @Test
    @DisplayName("A preset can set the curve and leave the walls alone")
    void presetWithoutWalls() {
        DistanceConfig c = new DistanceConfig(dir.resolve("vc.properties"));
        c.setOcclusionEnabled(false);
        Preset.ATMOSPHERIC.apply(c, 48.0, false);
        assertFalse(c.isOcclusionEnabled());
        assertTrue(Preset.ATMOSPHERIC.matchesCurve(c, 48.0));
        Preset.ATMOSPHERIC.apply(c, 48.0, true);
        assertTrue(c.isOcclusionEnabled());
        assertTrue(Preset.ATMOSPHERIC.matches(c, 48.0));
    }
}
