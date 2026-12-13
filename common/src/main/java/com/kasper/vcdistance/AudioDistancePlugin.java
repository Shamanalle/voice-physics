package com.kasper.vcdistance;

import de.maxhenkel.voicechat.api.ForgeVoicechatPlugin;
import de.maxhenkel.voicechat.api.Position;
import de.maxhenkel.voicechat.api.ServerPlayer;
import de.maxhenkel.voicechat.api.VoicechatApi;
import de.maxhenkel.voicechat.api.VoicechatClientApi;
import de.maxhenkel.voicechat.api.VoicechatConnection;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.VoicechatServerApi;
import de.maxhenkel.voicechat.api.audiochannel.ClientLocationalAudioChannel;
import de.maxhenkel.voicechat.api.events.ClientEvent;
import de.maxhenkel.voicechat.api.events.ClientReceiveSoundEvent;
import de.maxhenkel.voicechat.api.events.ClientSoundEvent;
import de.maxhenkel.voicechat.api.events.ClientVoicechatConnectionEvent;
import de.maxhenkel.voicechat.api.events.EntitySoundPacketEvent;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import de.maxhenkel.voicechat.api.events.LocationalSoundPacketEvent;
import de.maxhenkel.voicechat.api.events.StaticSoundPacketEvent;
import de.maxhenkel.voicechat.api.events.MicrophonePacketEvent;
import de.maxhenkel.voicechat.api.events.OpenALSoundEvent;
import de.maxhenkel.voicechat.api.events.PlayerDisconnectedEvent;
import de.maxhenkel.voicechat.api.events.VoicechatServerStartedEvent;
import de.maxhenkel.voicechat.api.events.VoicechatServerStoppedEvent;
import org.lwjgl.openal.AL11;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BiPredicate;

/**
 * Simple Voice Chat plugin, on both sides.
 * <p>
 * Client: shapes the OpenAL distance curve of every positional voice and muffles voices heard
 * through walls. Server: muffles voices through walls for players who do not have the addon
 * ({@link ServerWalls}).
 * <p>
 * This class only depends on the SVC API and LWJGL, so the same code runs on every Minecraft
 * version and loader. The Bukkit plugin registers only {@link #registerServerEvents}. World access (raycasts, entity lookups) lives in the glue of each version,
 * which feeds {@link #SPEAKERS} and {@link #SERVER_WALLS} from the game threads.
 */
@ForgeVoicechatPlugin
public class AudioDistancePlugin implements VoicechatPlugin {

    public static final String MOD_ID = "vc-audio-distance";
    public static final double FALLBACK_DISTANCE = 48.0;

    /** The player's own settings (client). */
    public static final DistanceConfig CONFIG = new DistanceConfig();
    public static final SpeakerRegistry SPEAKERS = new SpeakerRegistry();
    /** Client time per tick spent on walls, ways round and the room's echo. */
    public static final PerfMeter CLIENT_PERF = new PerfMeter();
    /** What the client knows about the server it is connected to. */
    public static final ServerLink LINK = new ServerLink();
    /** Players within voice range of the listener (client). */
    public static final NearbyPlayers NEARBY = new NearbyPlayers();
    /** Echo, water and weather around the listener (client). */
    public static final ListenerEnvironment ENVIRONMENT = new ListenerEnvironment();
    /** Server-side settings and wall muffling. */
    public static final ServerSettings SERVER_SETTINGS = new ServerSettings();
    /** Online players for the voice rules, refreshed by the server tick. */
    public static final ServerPlayers PLAYERS = new ServerPlayers();
    public static final ServerWalls SERVER_WALLS = new ServerWalls(SERVER_SETTINGS, PLAYERS);
    /** The addon requirement (require_addon). */
    public static final AddonCheck ADDON_CHECK = new AddonCheck();
    /** Which sound zone each player with the addon was last sent (server). */
    public static final ZoneTracker ZONES = new ZoneTracker();
    public static final ZoneNotices ZONE_NOTICES = new ZoneNotices();
    /** What players chose with /voice: range mode, walls, volumes, the talking line (server). */
    public static final PlayerPrefs PLAYER_PREFS = new PlayerPrefs();
    /** Who spoke a moment ago, for the talking line of players without the addon (server). */
    public static final TalkTracker TALK = new TalkTracker();
    /** Muted players who tried to talk (for the notice above their hotbar). */
    public static final TalkTracker MUTED_TALK = new TalkTracker();
    /** The echo of the place each player stands in, for the server's own echo (server). */
    public static final ServerRooms SERVER_ROOMS = new ServerRooms();

    private static volatile VoicechatApi api;
    private static volatile VoicechatServerApi serverApi;
    private static volatile VoicechatClientApi clientApi;
    /** Set when the installed Simple Voice Chat is too old to report other players' state (before 2.6.1). */
    private static volatile boolean clientStatesUnsupported;
    private static volatile long selfTalkNanos = Long.MIN_VALUE;
    private static volatile boolean selfWhispering;
    /** How long after the last microphone frame you still count as talking. */
    private static final long SELF_TALK_HOLD_NANOS = TimeUnit.MILLISECONDS.toNanos(400);
    private static volatile boolean serverSettingsLoaded;
    /** Your own voice, made from the microphone for you to hear (client). Used only while holding {@link #SELF_LOCK}. */
    private static final SelfVoice SELF_VOICE = new SelfVoice();
    private static final Object SELF_LOCK = new Object();
    private static volatile ClientLocationalAudioChannel selfChannel;
    /** When the next frame of your own voice is due (the microphone's, or the echo's tail); guarded by {@link #SELF_LOCK}. */
    private static long selfNextFrameNanos;
    /** How late the microphone may be before the echo's tail takes over. */
    private static final long SELF_TAIL_GRACE_NANOS = TimeUnit.MILLISECONDS.toNanos(10);
    private static ScheduledExecutorService selfTailTimer;
    private static ScheduledFuture<?> selfTailTask;
    private static volatile boolean occlusionProviderAvailable;

    public enum OcclusionStatus {
        /** Walls are traced and voices are muffled. */
        ACTIVE,
        /** Turned off by the user. */
        OFF,
        /** Sound Physics Remastered handles voice occlusion instead (unless {@code over_sound_physics}). */
        SOUND_PHYSICS,
        /** This build has no world access (Forge/NeoForge lite builds). */
        UNAVAILABLE
    }

    @Override
    public String getPluginId() {
        return MOD_ID;
    }

    @Override
    public void initialize(VoicechatApi voicechatApi) {
        api = voicechatApi;
        if (voicechatApi instanceof VoicechatServerApi server) {
            serverApi = server;
        }
        // The client config is loaded by the client entrypoint or on the first voice frame,
        // so dedicated servers never create it.
        DistanceConfig.LOGGER.info("Voice Physics initialized");
    }

    @Override
    public void registerEvents(EventRegistration registration) {
        // The base event fires after SVC has positioned the source and set its own linear curve;
        // SVC then writes the volume, so the curve goes on in Post, after it.
        registration.registerEvent(OpenALSoundEvent.class, AudioDistancePlugin::onOpenALSound);
        registration.registerEvent(OpenALSoundEvent.Post.class, AudioDistancePlugin::onOpenALSoundPost);
        registration.registerEvent(ClientReceiveSoundEvent.EntitySound.class, AudioDistancePlugin::onEntitySound);
        registration.registerEvent(ClientReceiveSoundEvent.LocationalSound.class, AudioDistancePlugin::onLocationalSound);
        registration.registerEvent(ClientSoundEvent.class, AudioDistancePlugin::onOwnVoice);
        registration.registerEvent(ClientVoicechatConnectionEvent.class, AudioDistancePlugin::onClientConnection);
        registerServerEvents(registration);
    }

    /** Server-side events: wall muffling for players without the addon. */
    public static void registerServerEvents(EventRegistration registration) {
        registration.registerEvent(VoicechatServerStartedEvent.class, e -> {
            serverApi = e.getVoicechat();
            ensureServerSettings();
        });
        registration.registerEvent(VoicechatServerStoppedEvent.class, e -> {
            serverApi = null;
            SERVER_WALLS.clear();
        });
        registration.registerEvent(EntitySoundPacketEvent.class, SERVER_WALLS::onEntitySound);
        registration.registerEvent(LocationalSoundPacketEvent.class, SERVER_WALLS::onLocationalSound);
        registration.registerEvent(StaticSoundPacketEvent.class, SERVER_WALLS::onStaticSound);
        registration.registerEvent(MicrophonePacketEvent.class, SERVER_WALLS::onMicrophone);
        // Only the voice connection closed; leaving the game is reported by the platform glue
        registration.registerEvent(PlayerDisconnectedEvent.class, e -> SERVER_WALLS.releaseListener(e.getPlayerUuid()));
    }

    // -------------------------------------------------------------------------
    // Public state
    // -------------------------------------------------------------------------

    /** The configuration in effect: the server's profile when it is enforced, otherwise the player's own. */
    public static DistanceConfig config() {
        return LINK.effective(CONFIG);
    }

    /** Loads the server settings once (both the server entrypoint and SVC may trigger it first). */
    public static synchronized void ensureServerSettings() {
        if (!serverSettingsLoaded) {
            serverSettingsLoaded = true;
            SERVER_SETTINGS.load();
            PLAYER_PREFS.load(ModEnvironment.configDir().resolve(PlayerPrefs.FILE));
        }
    }

    /** Text of the {@code profile} message for players who have the addon, outside any zone. */
    public static String serverProfileMessage() {
        return serverProfileMessage(null);
    }

    /** Text of the {@code profile} message for a player in {@code zone} ({@code null}: no zone). */
    public static String serverProfileMessage(Zone zone) {
        return serverProfileMessage(zone, false);
    }

    /** As above; {@code admin} shows the player the Server tab. */
    public static String serverProfileMessage(Zone zone, boolean admin) {
        double voice = FALLBACK_DISTANCE;
        double whisper = FALLBACK_DISTANCE / 2.0;
        VoicechatServerApi s = serverApi;
        if (s != null) {
            try {
                voice = s.getVoiceChatDistance();
                whisper = s.getServerConfig().getDouble("whisper_distance", voice / 2.0);
            } catch (Throwable ignored) {
            }
        }
        return LinkProtocol.profile(SERVER_SETTINGS, zone, voice, whisper, admin);
    }

    /** The zone a player is in, from the last refresh of {@link #PLAYERS}, or {@code null}. */
    public static Zone zoneOf(UUID player) {
        return SERVER_SETTINGS.zoneOf(PLAYERS.get(player));
    }

    /**
     * A player's Simple Voice Chat group as {name, type} ("normal", "open", "isolated", or "" when
     * this Simple Voice Chat has no group types), or {@code null} when they are in none.
     */
    public static String[] groupOf(UUID player) {
        VoicechatServerApi s = serverApi;
        if (s == null) {
            return null;
        }
        try {
            VoicechatConnection c = s.getConnectionOf(player);
            de.maxhenkel.voicechat.api.Group g = c == null ? null : c.getGroup();
            if (g == null) {
                return null;
            }
            return new String[]{g.getName(), groupType(g)};
        } catch (Throwable t) {
            return null;
        }
    }

    /** "normal", "open" or "isolated"; "" on Simple Voice Chat versions without group types. */
    public static String groupType(de.maxhenkel.voicechat.api.Group g) {
        try {
            de.maxhenkel.voicechat.api.Group.Type t = g.getType();
            return t == de.maxhenkel.voicechat.api.Group.Type.OPEN ? "open"
                    : t == de.maxhenkel.voicechat.api.Group.Type.ISOLATED ? "isolated" : "normal";
        } catch (Throwable t) {
            return "";
        }
    }

    /** Whether a player has Simple Voice Chat (connected or not), as far as the server knows. */
    public static boolean hasVoiceChat(UUID player) {
        VoicechatServerApi s = serverApi;
        if (s == null) {
            return false;
        }
        try {
            VoicechatConnection c = s.getConnectionOf(player);
            return c != null && (c.isInstalled() || c.isConnected());
        } catch (Throwable t) {
            return false;
        }
    }

    /** Simple Voice Chat's voice range on this server, or 0 when it is not running. */
    public static double serverVoiceDistance() {
        VoicechatServerApi s = serverApi;
        try {
            return s != null ? s.getVoiceChatDistance() : 0.0;
        } catch (Throwable t) {
            return 0.0;
        }
    }

    /** Simple Voice Chat's whisper range on this server, or 0 when it is not running. */
    public static double serverWhisperDistance() {
        VoicechatServerApi s = serverApi;
        try {
            return s != null ? s.getServerConfig().getDouble("whisper_distance", s.getVoiceChatDistance() / 2.0) : 0.0;
        } catch (Throwable t) {
            return 0.0;
        }
    }

    /** How often the server sends {@code nearby} messages, in ticks. */
    public static final int NEARBY_INTERVAL_TICKS = 20;

    /**
     * Text of the {@code nearby} message for one player with the addon: the voice chat state of the
     * players within voice range, closest first. Server main thread.
     *
     * @param player  the receiving player (the platform's player object)
     * @param visible whether the second player may be shown to the first (vanish, spectators)
     * @return the message, or {@code null} when Simple Voice Chat is not running
     */
    public static String nearbyMessage(Object player, BiPredicate<Object, Object> visible) {
        VoicechatServerApi s = serverApi;
        if (s == null || player == null) {
            return null;
        }
        try {
            ServerPlayer self = s.fromServerPlayer(player);
            UUID selfId = self.getUuid();
            double range = s.getVoiceChatDistance();
            List<ServerPlayer> near = new ArrayList<>(s.getPlayersInRange(self.getServerLevel(), self.getPosition(), range,
                    p -> !p.getUuid().equals(selfId) && visible.test(player, p.getPlayer())));
            near.sort(Comparator.comparingDouble(p -> squaredDistance(self, p)));
            Map<UUID, VoiceState> states = new LinkedHashMap<>();
            UUID selfGroup = groupIdOf(s.getConnectionOf(selfId));
            Set<UUID> mates = new HashSet<>();
            Set<UUID> isolated = new HashSet<>();
            for (ServerPlayer p : near) {
                VoicechatConnection c = s.getConnectionOf(p.getUuid());
                states.put(p.getUuid(), c == null ? VoiceState.NO_VOICE_CHAT
                        : VoiceState.of(c.isInstalled(), c.isConnected(), c.isDisabled(), c.isInGroup()));
                UUID group = groupIdOf(c);
                if (group != null && group.equals(selfGroup)) {
                    mates.add(p.getUuid());
                } else if (group != null && "isolated".equals(groupType(c.getGroup()))) {
                    isolated.add(p.getUuid());
                }
            }
            return LinkProtocol.nearby(states, new LinkProtocol.GroupInfo(mates, isolated,
                    selfGroup == null ? -1 : groupMembers(s, selfId, selfGroup, false),
                    selfGroup == null ? -1 : groupMembers(s, selfId, selfGroup, true)));
        } catch (Throwable t) {
            DistanceConfig.LOGGER.debug("Could not list nearby players: {}", t.toString());
            return null;
        }
    }

    /** Id of the connection's group, or {@code null} when it has none (or this Simple Voice Chat cannot tell). */
    private static UUID groupIdOf(VoicechatConnection c) {
        try {
            de.maxhenkel.voicechat.api.Group g = c == null ? null : c.getGroup();
            return g == null ? null : g.getId();
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Other online members of {@code group}, anywhere on the server: those who hear the group
     * ({@code deaf} false) or those who cannot (sound off, disconnected).
     */
    private static int groupMembers(VoicechatServerApi s, UUID self, UUID group, boolean deaf) {
        int n = 0;
        for (ServerPlayers.Info p : PLAYERS.all()) {
            if (p.id().equals(self)) {
                continue;
            }
            VoicechatConnection c = s.getConnectionOf(p.id());
            if (c != null && group.equals(groupIdOf(c))
                    && VoiceState.of(c.isInstalled(), c.isConnected(), c.isDisabled(), true).isProblem() == deaf) {
                n++;
            }
        }
        return n;
    }

    private static double squaredDistance(ServerPlayer a, ServerPlayer b) {
        Position pa = a.getPosition();
        Position pb = b.getPosition();
        double dx = pa.getX() - pb.getX();
        double dy = pa.getY() - pb.getY();
        double dz = pa.getZ() - pb.getZ();
        return dx * dx + dy * dy + dz * dz;
    }

    // -------------------------------------------------------------------------
    // Your own voice and other players' voice chat state (client)
    // -------------------------------------------------------------------------

    private static void captureClientApi(ClientEvent event) {
        if (clientApi == null) {
            try {
                clientApi = event.getVoicechat();
            } catch (Throwable ignored) {
            }
        }
    }

    /** A new voice chat connection gets a new channel for your own voice. */
    private static void onClientConnection(ClientVoicechatConnectionEvent event) {
        captureClientApi(event);
        synchronized (SELF_LOCK) {
            endOwnVoice();
            selfChannel = null;
        }
    }

    /** Microphone frame being sent: you are talking. Never changes the audio that is sent. */
    private static void onOwnVoice(ClientSoundEvent event) {
        captureClientApi(event);
        selfWhispering = event.isWhispering();
        selfTalkNanos = System.nanoTime();
        CONFIG.ensureLoaded();
        playOwnVoice(event, config());
    }

    /**
     * Hear yourself: plays the echo of your own voice back to you. {@link SelfVoice} makes it from the
     * microphone frame; {@link #placeOwnVoice} then puts it inside your head with no
     * distance, and the addon's other handlers leave this channel alone. When the frames stop, the echo's
     * tail goes on by {@link #playOwnTail}.
     */
    private static void playOwnVoice(ClientSoundEvent event, DistanceConfig c) {
        if (!hearingSelf(c)) {
            synchronized (SELF_LOCK) {
                if (SELF_VOICE.hasTail()) {
                    endOwnVoice(); // switched off while the echo was still running
                }
            }
            return;
        }
        try {
            short[] mic = event.getRawAudio();
            if (mic == null || mic.length == 0) {
                return;
            }
            ClientLocationalAudioChannel channel = ownChannel(event.getVoicechat());
            if (channel == null) {
                return;
            }
            SelfVoice.Surroundings around = ownSurroundings(c);
            synchronized (SELF_LOCK) {
                short[] heard = SELF_VOICE.process(mic, c.getHearSelfVolume(), event.isWhispering(), around);
                selfNextFrameNanos = System.nanoTime() + SelfVoice.FRAME_NANOS;
                if (heard != null) {
                    channel.play(heard);
                }
                startOwnTail();
            }
        } catch (Throwable t) {
            DistanceConfig.LOGGER.debug("Failed to play your own voice: {}", t.toString());
        }
    }

    private static boolean hearingSelf(DistanceConfig c) {
        return c.isHearSelf() && c.getHearSelfVolume() > 0.0;
    }

    /** The channel your own voice plays on, made once per connection and kept where you stand. */
    private static ClientLocationalAudioChannel ownChannel(VoicechatClientApi api) {
        ClientLocationalAudioChannel channel = selfChannel;
        if (channel == null) {
            channel = api.createLocationalAudioChannel(SelfVoice.CHANNEL_ID, api.createPosition(0.0, 0.0, 0.0));
            selfChannel = channel;
            if (channel == null) {
                return null;
            }
        }
        // Where you are, so Sound Physics Remastered (which also sees this channel) finds no wall in between
        double[] head = ENVIRONMENT.position();
        if (!Double.isNaN(head[0]) && !Double.isNaN(head[1]) && !Double.isNaN(head[2])) {
            channel.setLocation(api.createPosition(head[0], head[1], head[2]));
        }
        return channel;
    }

    /** What the room and the water do to your own voice, from the settings the other voices use. */
    private static SelfVoice.Surroundings ownSurroundings(DistanceConfig c) {
        // The echo and water are ours unless Sound Physics Remastered does them, as for other voices
        OcclusionStatus status = occlusionStatus();
        boolean ownEffects = status != OcclusionStatus.SOUND_PHYSICS && status != OcclusionStatus.UNAVAILABLE;
        PlaceTuning.Tuning place = c.isPlaceTuning() ? ENVIRONMENT.place() : PlaceTuning.Tuning.NONE;
        return SelfVoice.Surroundings.of(ENVIRONMENT.room(), ENVIRONMENT.isUnderWater(),
                c.isReverbEnabled(), c.getReverbStrength() * place.echo(), c.isUnderwaterEnabled(),
                c.getUnderwaterStrength(), ownEffects);
    }

    /** Starts the timer that plays the echo's tail once the microphone frames stop. Holds {@link #SELF_LOCK}. */
    private static void startOwnTail() {
        if (selfTailTask != null) {
            return;
        }
        if (selfTailTimer == null) {
            selfTailTimer = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "Voice Physics own voice");
                t.setDaemon(true);
                return t;
            });
        }
        selfTailTask = selfTailTimer.scheduleAtFixedRate(AudioDistancePlugin::playOwnTail, 5, 5, TimeUnit.MILLISECONDS);
    }

    /**
     * Timer: once the microphone is late for its next frame, plays the echo's tail in its place, one frame at
     * a time, until it has died away. The room's echo goes on after you stop talking, and Simple Voice Chat
     * sends no frames then.
     */
    private static void playOwnTail() {
        try {
            DistanceConfig c = config();
            VoicechatClientApi api = clientApi;
            synchronized (SELF_LOCK) {
                long now = System.nanoTime();
                if (now - selfNextFrameNanos < SELF_TAIL_GRACE_NANOS) {
                    return; // the microphone is still sending
                }
                if (api == null || !hearingSelf(c)) {
                    endOwnVoice();
                    return;
                }
                ClientLocationalAudioChannel channel = ownChannel(api);
                if (channel == null || !SELF_VOICE.hasTail()) {
                    endOwnVoice();
                    return;
                }
                short[] heard = SELF_VOICE.tail(ownSurroundings(c));
                // Keep to the frame rate; after a stall carry on from now instead of racing to catch up
                selfNextFrameNanos = now - selfNextFrameNanos > 5 * SelfVoice.FRAME_NANOS
                        ? now + SelfVoice.FRAME_NANOS : selfNextFrameNanos + SelfVoice.FRAME_NANOS;
                if (heard != null) {
                    channel.play(heard);
                }
                if (!SELF_VOICE.hasTail()) {
                    endOwnVoice();
                }
            }
        } catch (Throwable t) {
            DistanceConfig.LOGGER.debug("Failed to play the tail of your own voice: {}", t.toString());
        }
    }

    /** Stops the tail timer and forgets the echo. Holds {@link #SELF_LOCK}. */
    private static void endOwnVoice() {
        if (selfTailTask != null) {
            selfTailTask.cancel(false);
            selfTailTask = null;
        }
        SELF_VOICE.reset();
    }

    /**
     * Puts your own voice inside your head: relative to the listener, in the middle, standing still, and
     * not turned down by distance (the channel sits where you stand, about a block from your ears).
     */
    private static void placeOwnVoice(int source) {
        try {
            AL11.alSourcei(source, AL11.AL_SOURCE_RELATIVE, AL11.AL_TRUE);
            AL11.alSource3f(source, AL11.AL_POSITION, 0.0F, 0.0F, 0.0F);
            AL11.alSource3f(source, AL11.AL_VELOCITY, 0.0F, 0.0F, 0.0F);
            AL11.alSourcef(source, AL11.AL_ROLLOFF_FACTOR, 0.0F);
            if (overSoundPhysics()) {
                clearSoundPhysics(source);
            }
            AL11.alGetError();
        } catch (Throwable t) {
            DistanceConfig.LOGGER.debug("Failed to place your own voice on source {}: {}", source, t.toString());
        }
    }

    /** {@code true} while your microphone is sending. */
    public static boolean isSelfTalking(long nowNanos) {
        long t = selfTalkNanos;
        return t != Long.MIN_VALUE && nowNanos - t <= SELF_TALK_HOLD_NANOS;
    }

    /** Name of the Simple Voice Chat group you are in, or {@code null}. */
    /** Type of the Simple Voice Chat group you are in ({@link #groupType}), or {@code null}. */
    public static String selfGroupType() {
        VoicechatClientApi c = clientApi;
        if (c == null) {
            return null;
        }
        try {
            de.maxhenkel.voicechat.api.Group group = c.getGroup();
            return group == null ? null : groupType(group);
        } catch (Throwable t) {
            return null;
        }
    }

    public static String selfGroupName() {
        VoicechatClientApi c = clientApi;
        if (c == null) {
            return null;
        }
        try {
            de.maxhenkel.voicechat.api.Group group = c.getGroup();
            return group == null ? null : group.getName();
        } catch (Throwable t) {
            return null;
        }
    }

    /** Whether your last microphone frame was a whisper. */
    public static boolean isSelfWhispering() {
        return selfWhispering;
    }

    /**
     * Voice chat state of a player: from the server when it has the addon (it also knows who has no
     * voice chat and who is in a group), otherwise from your own Simple Voice Chat (2.6.1+), which
     * knows who is disconnected or has the sound off.
     *
     * @return the state, or {@code null} when neither knows
     */
    public static VoiceState voiceState(UUID player, long nowNanos) {
        VoiceState fromServer = LINK.voiceState(player, nowNanos);
        return fromServer != null ? fromServer : clientVoiceState(player);
    }

    /** {@code true} when {@link #voiceState} can answer for nearby players. */
    public static boolean hasVoiceStates(long nowNanos) {
        return LINK.hasVoiceStates(nowNanos) || clientStatesAvailable();
    }

    private static boolean clientStatesAvailable() {
        VoicechatClientApi c = clientApi;
        if (c == null || clientStatesUnsupported) {
            return false;
        }
        try {
            // Your own voice chat must be connected for the others' state to mean anything
            return !c.isDisconnected();
        } catch (Throwable t) {
            clientStatesUnsupported = true;
            return false;
        }
    }

    private static VoiceState clientVoiceState(UUID player) {
        if (player == null || !clientStatesAvailable()) {
            return null;
        }
        VoicechatClientApi c = clientApi;
        try {
            if (c.isDisconnected(player)) {
                return VoiceState.DISCONNECTED;
            }
            return c.isDisabled(player) ? VoiceState.SOUND_OFF : VoiceState.CONNECTED;
        } catch (Throwable t) {
            clientStatesUnsupported = true;
            return null;
        }
    }

    /** Called by the client glue once it feeds occlusion data from the world. */
    public static void markOcclusionProviderAvailable() {
        occlusionProviderAvailable = true;
    }

    public static OcclusionStatus occlusionStatus() {
        if (!occlusionProviderAvailable) {
            return OcclusionStatus.UNAVAILABLE;
        }
        if (soundPhysicsHandlesVoices()) {
            return OcclusionStatus.SOUND_PHYSICS;
        }
        return config().isOcclusionEnabled() ? OcclusionStatus.ACTIVE : OcclusionStatus.OFF;
    }

    /** Sound Physics Remastered is installed and does the voices' walls, echo and water, as by default. */
    public static boolean soundPhysicsHandlesVoices() {
        return ModEnvironment.isSoundPhysicsPresent() && !CONFIG.isOverSoundPhysics();
    }

    /** Sound Physics Remastered is installed, but the player chose our effects for voices. */
    public static boolean overSoundPhysics() {
        return ModEnvironment.isSoundPhysicsPresent() && CONFIG.isOverSoundPhysics();
    }

    /** Whether our Doppler effect is on: switched on, and not left to the Doppler mod. */
    static boolean ownDoppler(DistanceConfig c) {
        return c.isDopplerEnabled() && c.getDopplerStrength() > 0.0
                && !(ModEnvironment.isDopplerModPresent() && CONFIG.getDopplerMod() == DistanceConfig.DopplerMod.MOD);
    }

    /** The Doppler mod is installed and the player chose ours: the mod's effect is taken off voices. */
    static boolean dopplerModOffVoices() {
        return ModEnvironment.isDopplerModPresent() && CONFIG.getDopplerMod() == DistanceConfig.DopplerMod.OURS;
    }

    /**
     * Client tick: when the voice range differs from the one the chosen preset was fitted to (another
     * server), fits the preset again, as long as the values are still the preset's own.
     */
    public static void followServerRange() {
        DistanceConfig c = CONFIG;
        Preset preset = c.getChosenPreset();
        if (preset == null || !preset.dependsOnRange()) {
            return;
        }
        double range = getServerMaxDistance();
        double fitted = c.getPresetRange();
        if (Math.abs(range - fitted) < 0.01) {
            return;
        }
        if (!preset.matches(c, fitted)) {
            c.setChosenPreset(null, 0.0); // changed by hand since: own values now
            c.save();
            return;
        }
        preset.apply(c, range);
        c.setChosenPreset(preset, range);
        c.save();
        DistanceConfig.LOGGER.info("Preset {} fitted to a voice range of {} blocks", preset.getId(), ConfigWriter.number(range));
    }

    /** Voice distance configured on the connected server, in blocks. */
    public static double getServerMaxDistance() {
        VoicechatApi a = api;
        if (a != null) {
            try {
                double d = a.getVoiceChatDistance();
                if (d > 0.0) {
                    return d;
                }
            } catch (Throwable ignored) {
            }
        }
        return FALLBACK_DISTANCE;
    }

    /**
     * Gain the current curve gives at {@code distance} blocks, for a source whose hearing range
     * is {@code maxDistance}. Mirrors what OpenAL computes for the voice.
     */
    public static double curveGain(double distance, double maxDistance, boolean whispering) {
        if (maxDistance <= 0.0) {
            maxDistance = getServerMaxDistance();
        }
        DistanceConfig c = config();
        double rolloff = effectiveRolloff(c, whispering);
        return AudioPhysics.calculateGain(distance / maxDistance, c.getModel(), rolloff,
                c.getMinVolumeFraction(), c.getOpenalReferenceRatio());
    }

    public static double effectiveRolloff(boolean whispering) {
        return effectiveRolloff(config(), whispering);
    }

    public static double effectiveRolloff(DistanceConfig c, boolean whispering) {
        double rolloff = c.getAttenuationFactor();
        if (whispering) {
            rolloff = Math.min(2.0, rolloff * c.getWhisperMultiplier());
        }
        return rolloff;
    }

    // -------------------------------------------------------------------------
    // OpenAL distance curve
    // -------------------------------------------------------------------------

    /**
     * Places the voice: round a wall it is heard from the doorway. Runs after Simple Voice Chat
     * has set the source's position and before it writes the volume.
     */
    private static void onOpenALSound(OpenALSoundEvent event) {
        if (SelfVoice.CHANNEL_ID.equals(event.getChannelId())) {
            return; // your own voice: no distance, walls or facing
        }
        if (event.getPosition() == null) {
            return; // group / static audio has no distance
        }
        if (noteCategoryAndSkipRadio(event)) {
            return;
        }
        CONFIG.ensureLoaded();
        int source = event.getSource();
        try {
            placeVoice(event, source, config());
        } catch (Throwable t) {
            DistanceConfig.LOGGER.debug("Failed to place source {}: {}", source, t.toString());
        }
    }

    /**
     * Sets the voice's volume from {@link AudioPhysics}, the same curve the graph draws.
     * <p>
     * OpenAL's own distance models cannot draw these curves (its "exponent" model is a power law
     * that never reaches silence), so the source's distance attenuation is turned off (rolloff 0)
     * and the curve multiplies AL_GAIN. This runs in Post: Simple Voice Chat writes AL_GAIN (the
     * speaker's volume) and AL_MAX_GAIN after the base event every frame, so anything set there is
     * overwritten, and reading AL_GAIN here gets this frame's volume. Per-player volume, boosts above
     * 100% and muting keep working, and nothing compounds from frame to frame. Only this source is
     * touched; the context-wide distance model is left alone.
     */
    private static void onOpenALSoundPost(OpenALSoundEvent event) {
        if (SelfVoice.CHANNEL_ID.equals(event.getChannelId())) {
            placeOwnVoice(event.getSource());
            return;
        }
        if (event.getPosition() == null) {
            return;
        }
        SpeakerRegistry.Speaker speaker = SPEAKERS.get(event.getChannelId());
        if (noteCategoryAndSkipRadio(event)) {
            if (speaker != null && speaker.isRolloffZeroed()) {
                speaker.setRolloffZeroed(false);
                try {
                    AL11.alSourcef(event.getSource(), AL11.AL_ROLLOFF_FACTOR, 1.0F);
                    AL11.alGetError();
                } catch (Throwable ignored) {
                }
            }
            return;
        }
        CONFIG.ensureLoaded();
        int source = event.getSource();
        DistanceConfig c = config();
        try {
            float maxDist = AL11.alGetSourcef(source, AL11.AL_MAX_DISTANCE);
            boolean whispering = isWhispering(event, maxDist);
            double range = maxDist > 0F ? maxDist : getServerMaxDistance();
            // After placeVoice the source sits as far away as the way round a wall
            double distance = sourceDistance(source);
            double curve = AudioPhysics.calculateGain(distance / range, c.getModel(),
                    effectiveRolloff(c, whispering), c.getMinVolumeFraction(), c.getOpenalReferenceRatio());

            float volume = AL11.alGetSourcef(source, AL11.AL_GAIN);
            AL11.alSourcef(source, AL11.AL_ROLLOFF_FACTOR, 0.0F);
            if (speaker != null) {
                speaker.setRolloffZeroed(true);
            }
            AL11.alSourcef(source, AL11.AL_GAIN, voiceGain(volume, curve));
            if (overSoundPhysics() && speaker != null) {
                clearSoundPhysics(source);
            }
            if (dopplerModOffVoices()) {
                stillToListener(source);
            }
        } catch (Throwable t) {
            DistanceConfig.LOGGER.debug("Failed to apply OpenAL parameters to source {}: {}", source, t.toString());
        }
        try {
            // Simple Voice Chat logs any OpenAL error it finds on its next call; ours are not its errors
            AL11.alGetError();
        } catch (Throwable ignored) {
        }
    }

    private static final int AL_DIRECT_FILTER = 0x20005;
    private static final int AL_AUXILIARY_SEND_FILTER = 0x20006;
    private static final int MAX_AUX_SENDS = 4;

    /**
     * Takes Sound Physics Remastered's muffling and echo off a voice our own effects handle: it
     * attaches them in the base event, before Post. Simple Voice Chat itself attaches no filters, and
     * the source belongs to this voice alone, so the world's sounds keep its effects. Sources with
     * fewer sends refuse the higher ones, which is harmless.
     */
    private static void clearSoundPhysics(int source) {
        AL11.alSourcei(source, AL_DIRECT_FILTER, 0);
        for (int send = 0; send < MAX_AUX_SENDS; send++) {
            AL11.alSource3i(source, AL_AUXILIARY_SEND_FILTER, 0, send, 0);
        }
    }

    /**
     * Takes OpenAL's Doppler effect (the Doppler mod's) off a voice: the mod gives the source its
     * velocity in the base event, and a source moving with the listener has no Doppler shift. The
     * world's sounds keep it.
     */
    private static void stillToListener(int source) {
        float[] x = new float[1];
        float[] y = new float[1];
        float[] z = new float[1];
        AL11.alGetListener3f(AL11.AL_VELOCITY, x, y, z);
        if (AL11.alGetSourcei(source, AL11.AL_SOURCE_RELATIVE) != AL11.AL_FALSE) {
            x[0] = 0.0F; // relative to the listener already
            y[0] = 0.0F;
            z[0] = 0.0F;
        }
        AL11.alSource3f(source, AL11.AL_VELOCITY, x[0], y[0], z[0]);
    }

    /** The source's gain: the speaker's volume as Simple Voice Chat set it, times the curve. */
    static float voiceGain(float volume, double curve) {
        if (!(volume > 0.0F) || !(curve > 0.0)) {
            return 0.0F; // muted, or past the edge (also NaN)
        }
        return (float) (volume * Math.min(1.0, curve));
    }

    /**
     * Where a voice is heard from. Round a wall, the sound's share that comes through the doorway
     * pulls the voice towards the doorway's direction and away by the extra length of the way
     * round; the direction glides, so walking past a doorway pans smoothly. Directions are taken in
     * world axes, which Simple Voice Chat's OpenAL space shares.
     *
     * @return the distance the volume curve should use, in blocks
     */
    private static double placeVoice(OpenALSoundEvent event, int source, DistanceConfig c) {
        double dist = sourceDistance(source);
        SpeakerRegistry.Speaker speaker = SPEAKERS.get(event.getChannelId());
        if (speaker == null || AL11.alGetSourcei(source, AL11.AL_SOURCE_RELATIVE) != AL11.AL_FALSE || !(dist > 0.01)) {
            return dist;
        }
        SoundBlend blend = speaker.getBlend();
        boolean round = speaker.hasOpening() && c.isDiffractionEnabled() && blend != null && blend.pathShare() > 0.0
                && occlusionStatus() == OcclusionStatus.ACTIVE;
        float[] sx = new float[1];
        float[] sy = new float[1];
        float[] sz = new float[1];
        AL11.alGetSource3f(source, AL11.AL_POSITION, sx, sy, sz);
        float[] lx = new float[1];
        float[] ly = new float[1];
        float[] lz = new float[1];
        AL11.alGetListener3f(AL11.AL_POSITION, lx, ly, lz);
        double[] direct = {(sx[0] - lx[0]) / dist, (sy[0] - ly[0]) / dist, (sz[0] - lz[0]) / dist};
        double[] target = direct;
        double share = 0.0;
        if (round) {
            double[] eye = ENVIRONMENT.position();
            double ox = speaker.getOpeningX() - eye[0];
            double oy = speaker.getOpeningY() - eye[1];
            double oz = speaker.getOpeningZ() - eye[2];
            double len = Math.sqrt(ox * ox + oy * oy + oz * oz);
            if (len > 0.01) {
                share = blend.pathShare();
                double x = direct[0] * (1.0 - share) + ox / len * share;
                double y = direct[1] * (1.0 - share) + oy / len * share;
                double z = direct[2] * (1.0 - share) + oz / len * share;
                double l = Math.sqrt(x * x + y * y + z * z);
                if (l > 1e-6) {
                    target = new double[]{x / l, y / l, z / l};
                }
            } else {
                round = false;
            }
        }
        double[] heard = speaker.glideDirection(direct, target, round, System.nanoTime());
        if (heard == null) {
            return dist;
        }
        double d = dist + (round ? blend.extraDistance() : 0.0);
        AL11.alSource3f(source, AL11.AL_POSITION,
                (float) (lx[0] + heard[0] * d), (float) (ly[0] + heard[1] * d), (float) (lz[0] + heard[2] * d));
        return d;
    }

    /** Distance between the source and the listener, the way OpenAL measures it. */
    private static double sourceDistance(int source) {
        float[] sx = new float[1];
        float[] sy = new float[1];
        float[] sz = new float[1];
        AL11.alGetSource3f(source, AL11.AL_POSITION, sx, sy, sz);
        double dx = sx[0];
        double dy = sy[0];
        double dz = sz[0];
        if (AL11.alGetSourcei(source, AL11.AL_SOURCE_RELATIVE) == AL11.AL_FALSE) {
            float[] lx = new float[1];
            float[] ly = new float[1];
            float[] lz = new float[1];
            AL11.alGetListener3f(AL11.AL_POSITION, lx, ly, lz);
            dx -= lx[0];
            dy -= ly[0];
            dz -= lz[0];
        }
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static boolean isWhispering(OpenALSoundEvent event, float maxDist) {
        if (ModEnvironment.isMusicCategory(event.getCategory())) {
            return false;
        }
        SpeakerRegistry.Speaker speaker = SPEAKERS.get(event.getChannelId());
        if (speaker != null) {
            return !speaker.isMusic() && speaker.getKind() == SpeakerRegistry.Kind.ENTITY && speaker.isWhispering();
        }
        // Unknown channel (e.g. another addon's audio channel): SVC whispers at half the distance
        return maxDist > 0F && maxDist < getServerMaxDistance() * 0.75;
    }

    // -------------------------------------------------------------------------
    // Wall muffling
    // -------------------------------------------------------------------------

    private static void onEntitySound(ClientReceiveSoundEvent.EntitySound event) {
        captureClientApi(event);
        short[] raw = event.getRawAudio();
        if (raw == null || raw.length == 0 || event.getId() == null || SelfVoice.CHANNEL_ID.equals(event.getId())) {
            return;
        }
        CONFIG.ensureLoaded();
        SpeakerRegistry.Speaker speaker = SPEAKERS.onEntityFrame(event.getId(), event.getEntityId(),
                event.isWhispering(), event.getDistance(), raw);
        if (speaker.isSimpleRadio() || (speaker.isMusic() && !config().isMusicPhysics())) {
            return;
        }
        muffle(event, speaker, raw);
    }

    /**
     * Records the channel's Simple Voice Chat volume category on its {@link SpeakerRegistry.Speaker}
     * and tells whether the channel should be left untouched (Simple Radio, or music when
     * {@link DistanceConfig#isMusicPhysics()} is off).
     */
    static boolean noteCategoryAndSkipRadio(OpenALSoundEvent event) {
        String category = event.getCategory();
        SpeakerRegistry.Speaker speaker = SPEAKERS.get(event.getChannelId());
        if (speaker != null) {
            speaker.setCategory(category);
        }
        if (ModEnvironment.isSimpleRadioCategory(category) || (speaker != null && speaker.isSimpleRadio())) {
            return true;
        }
        return (ModEnvironment.isMusicCategory(category) || (speaker != null && speaker.isMusic()))
                && !config().isMusicPhysics();
    }

    private static void onLocationalSound(ClientReceiveSoundEvent.LocationalSound event) {
        short[] raw = event.getRawAudio();
        Position pos = event.getPosition();
        if (raw == null || raw.length == 0 || pos == null || event.getId() == null
                || SelfVoice.CHANNEL_ID.equals(event.getId())) {
            return;
        }
        CONFIG.ensureLoaded();
        SpeakerRegistry.Speaker speaker = SPEAKERS.onLocationalFrame(event.getId(), pos.getX(), pos.getY(), pos.getZ(),
                event.getDistance(), raw);
        // On a channel's first frame OpenALSoundEvent has not reported the category yet (and the
        // client tick has not measured the source either); waiting for it keeps Simple Radio and
        // bypassed music untouched
        if (speaker.isSimpleRadio() || !speaker.isCategoryKnown()
                || (speaker.isMusic() && !config().isMusicPhysics())) {
            return;
        }
        muffle(event, speaker, raw);
    }

    /**
     * Everything done to a voice's audio on the client: the Doppler shift, walls (with how loud the
     * speaker talks), water, weather, wind and the way the speaker faces as one filter, then the echo of
     * the room the listener is in. Never
     * throws; on a failure the voice plays as it came.
     */
    private static void muffle(ClientReceiveSoundEvent event, SpeakerRegistry.Speaker speaker, short[] raw) {
        try {
            DistanceConfig c = config();
            OcclusionStatus status = occlusionStatus();
            EnvironmentEffects.Effect effect = EnvironmentEffects.Effect.NONE;
            SoundBlend blend = null;
            double quiet = 0.0;
            if (status == OcclusionStatus.ACTIVE && speaker.isOcclusionKnown()) {
                // Through the wall and round it through a doorway, both at once
                boolean round = speaker.hasOpening() && c.isDiffractionEnabled();
                double range = speaker.getMaxDistance() > 0.0F ? speaker.getMaxDistance() : getServerMaxDistance();
                boolean whispering = speaker.isWhispering();
                blend = SoundBlend.of(Math.max(0.0, speaker.getDistance()), speaker.getThickness(),
                        round ? speaker.getPathLength() : Double.NaN, speaker.getPathThickness(),
                        c.getOcclusionStrength(), d -> curveGain(d, range, whispering));
                speaker.setBlend(blend);
                effect = new EnvironmentEffects.Effect(blend.muffle(), blend.lossDb());
                // A whisper is lost behind the wall, a shout carries: only a player's voice, a sound from a place or music has no usual level
                if (c.isWallLoudnessEnabled() && speaker.getKind() == SpeakerRegistry.Kind.ENTITY && !speaker.isMusic()) {
                    quiet = VoiceLevel.extraLossDb(blend.lossDb(), speaker.getEffortDb());
                    effect = effect.plus(new EnvironmentEffects.Effect(0.0, quiet));
                }
            } else {
                speaker.setBlend(null);
            }
            speaker.setQuietLossDb((float) quiet);
            // Sound Physics Remastered does its own water and echo unless the player chose ours; weather is ours either way
            boolean ownPhysics = status != OcclusionStatus.SOUND_PHYSICS && status != OcclusionStatus.UNAVAILABLE;
            ListenerEnvironment env = ENVIRONMENT;
            if (ownPhysics && c.isUnderwaterEnabled()) {
                effect = effect.plus(EnvironmentEffects.water(env.isUnderWater(), speaker.isUnderWater(), c.getUnderwaterStrength()));
            }
            if (c.isWeatherEnabled() && speaker.getDistance() >= 0.0) {
                double range = speaker.getMaxDistance() > 0.0F ? speaker.getMaxDistance() : getServerMaxDistance();
                effect = effect.plus(EnvironmentEffects.weather(
                        ListenerEnvironment.worse(env.weather(), speaker.getWeather()), speaker.getDistance() / range,
                        c.getWeatherStrength()));
            }
            // High up under the open sky and in fast flight the wind blows far voices away; ours with Sound Physics Remastered too
            double wind = 0.0;
            if (c.isWindEnabled() && speaker.getDistance() >= 0.0) {
                double range = speaker.getMaxDistance() > 0.0F ? speaker.getMaxDistance() : getServerMaxDistance();
                UUID id = speaker.getChannelId();
                wind = Wind.lossDb(env.windPlace(), speaker.getWindPlace(), env.airflow(), speaker.getAirflow(),
                        speaker.getDistance() / range, c.getWindStrength(),
                        Wind.gust(System.nanoTime(), id.getMostSignificantBits() ^ id.getLeastSignificantBits()));
                effect = effect.plus(new EnvironmentEffects.Effect(0.0, wind));
            }
            speaker.setWindLossDb((float) wind);
            // The place: smoky Nether air, dense jungle, snow
            PlaceTuning.Tuning place = c.isPlaceTuning() ? env.place() : PlaceTuning.Tuning.NONE;
            if (place.air() > 0.0 && speaker.getDistance() >= 0.0) {
                double range = speaker.getMaxDistance() > 0.0F ? speaker.getMaxDistance() : getServerMaxDistance();
                effect = effect.plus(new EnvironmentEffects.Effect(
                        ServerEffects.air(speaker.getDistance() / range).muffle() * place.air(), 0.0));
            }

            // The echo is worked out first: the more of the voice is the room's, the less the speaker's facing shows
            Reverb reverb = speaker.getReverb();
            RoomEstimate room = RoomEstimate.combine(env.room(), speaker.getRoom());
            double wet = 0.0;
            double echo = 0.0;
            if (ownPhysics && c.isReverbEnabled() && room.isAudible()) {
                double[] level = echoLevels(room, speaker, c.getReverbStrength() * place.echo());
                wet = level[0];
                echo = level[1];
            }
            // Turned away: quieter and duller, but only the straight way; round a wall the voice left towards the doorway
            EnvironmentEffects.Effect turned = EnvironmentEffects.Effect.NONE;
            if (c.isDirectivityEnabled() && !speaker.isMusic()) {
                double round = blend != null ? blend.pathShare() : 0.0;
                double indirect = 1.0 - (1.0 - round) * (1.0 - wet);
                turned = Directivity.effect(speaker.getFacing(), c.getDirectivityStrength(), indirect);
                effect = effect.plus(turned);
            }
            speaker.setFacingLossDb((float) turned.lossDb());

            // All stages work on the frame in place; the pitch first, so the echo is of the shifted voice
            boolean changed = false;
            PitchShifter shifter = speaker.getShifter();
            double pitch = !speaker.isMusic() && ownDoppler(c) && speaker.getDistance() >= 0.0
                    ? Doppler.pitch(speaker.getClosingSpeed(), c.getDopplerStrength()) : 1.0;
            // At pitch 1 it only keeps the voice's recent past, for a smooth start
            changed |= shifter.process(raw, pitch, System.nanoTime());
            VoiceFilter filter = speaker.getFilter();
            // Zero targets let an engaged filter glide back open instead of cutting off
            if (effect.muffle() > 0.0 || effect.lossDb() > 0.0 || filter.isEngaged()) {
                filter.process(raw, effect.muffle(), effect.lossDb());
                changed = true;
            }
            if (wet > 0.0 || echo > 0.0 || reverb.isActive()) {
                reverb.process(raw, room, wet, echo);
                changed = true;
            }
            if (changed) {
                event.setRawAudio(raw);
            }
        } catch (Throwable t) {
            DistanceConfig.LOGGER.debug("Voice processing failed for {}: {}", speaker.getChannelId(), t.toString());
        }
    }

    /**
     * How loud the room's echo and the repeats off cliffs are for this voice, 0 - 1 each. A voice
     * next to you stays clear and a far one sounds like the room: the echo share grows with the
     * distance. OpenAL turns the whole voice down with distance, echo included, while in a real room
     * the echo stays about as loud, so far voices get part of that back (at most twice).
     */
    static double[] echoLevels(RoomEstimate room, SpeakerRegistry.Speaker speaker, double strength) {
        double distance = speaker.getDistance();
        double share = room.distanceShare(distance);
        double boost = 1.0;
        if (distance >= 0.0) {
            double range = speaker.getMaxDistance() > 0.0F ? speaker.getMaxDistance() : getServerMaxDistance();
            double curve = curveGain(distance, range, speaker.isWhispering());
            boost = Math.min(2.0, 1.0 / Math.sqrt(Math.max(0.25, curve)));
        }
        double wet = Math.min(1.0, room.wet() * strength * share * boost);
        double echo = room.echoes().isEmpty() ? 0.0 : Math.min(1.0, strength * (0.4 + 0.6 * share) * boost);
        return new double[]{wet, echo};
    }
}
