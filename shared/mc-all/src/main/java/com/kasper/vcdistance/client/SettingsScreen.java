package com.kasper.vcdistance.client;

import com.kasper.vcdistance.compat.Mc;
import com.kasper.vcdistance.compat.Txt;
import com.kasper.vcdistance.compat.Btn;
import com.kasper.vcdistance.compat.Tip;

import com.kasper.vcdistance.AcousticMaterial;
import com.kasper.vcdistance.AdminCommands;
import com.kasper.vcdistance.AttenuationModel;
import com.kasper.vcdistance.AudioDistancePlugin;
import com.kasper.vcdistance.AudioPhysics;
import com.kasper.vcdistance.Bearing;
import com.kasper.vcdistance.BlockRules;
import com.kasper.vcdistance.DistanceConfig;
import com.kasper.vcdistance.Directivity;
import com.kasper.vcdistance.Doppler;
import com.kasper.vcdistance.EnvironmentEffects;
import com.kasper.vcdistance.HudMode;
import com.kasper.vcdistance.LinkProtocol;
import com.kasper.vcdistance.ListenerEnvironment;
import com.kasper.vcdistance.ModEnvironment;
import com.kasper.vcdistance.NearbyPlayers;
import com.kasper.vcdistance.OcclusionModel;
import com.kasper.vcdistance.Preset;
import com.kasper.vcdistance.ProfileCode;
import com.kasper.vcdistance.RoomEstimate;
import com.kasper.vcdistance.SelfVoice;
import com.kasper.vcdistance.SoundBlend;
import com.kasper.vcdistance.SpeakerRegistry;
import com.kasper.vcdistance.VoiceState;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Settings screen, shared by every Minecraft version.
 * <p>
 * Tabs: the distance curve with a live graph, walls (with a preview and the materials), effects
 * (echo, water, rain, corners), the HUD with a preview, a live monitor of the players within voice
 * range, and the server's settings for admins. The part below the tabs scrolls, so nothing is left
 * out on small windows. Every change is heard immediately; "Done" (or Esc) saves, "Cancel" restores
 * what was there when the screen opened.
 * <p>
 * Version subclasses only forward rendering through a {@link Canvas} and switch screens.
 */
public abstract class SettingsScreen extends com.kasper.vcdistance.compat.BaseScreen {

    private static final String K = "gui.vc-audio-distance.";
    private static final int MAX_WIDTH = 420;
    private static final int ROW = 24;
    /** {@link com.kasper.vcdistance.Wind#place} from which the Effects tab calls it a breeze, then a strong wind. */
    private static final double WIND_BREEZE = 0.15;
    private static final double WIND_STRONG = 0.6;
    private static final int GAP = 4;
    /** Pixels per step of the mouse wheel. */
    private static final int SCROLL_STEP = 18;

    private static Tab lastTab = Tab.DISTANCE;
    private static boolean logRequested;
    /** Monitor as a list (false) or a radar seen from above (true); kept while the game runs. */
    private static boolean radarView;

    /** Walk-away preview: where the voice is at each step, as a share of the range. */
    private static final double[] PREVIEW_STEPS = {0.03, 0.12, 0.21, 0.3, 0.39, 0.48, 0.57, 0.66, 0.75, 0.84, 0.92, 0.97};
    private static final int PREVIEW_STEP_TICKS = 10;

    public enum Tab {
        DISTANCE("tab.distance"),
        WALLS("tab.walls"),
        EFFECTS("tab.effects"),
        HUD("tab.hud"),
        MONITOR("tab.monitor"),
        /** Only for server admins, when the server has the addon. */
        SERVER("tab.server");

        private final String key;

        Tab(String key) {
            this.key = key;
        }
    }

    @com.github.bsideup.jabel.Desugar

    private record Example(String key, AcousticMaterial material, int blocks) {
    }

    private static final Example[] EXAMPLES = {
            // Roughly from the weakest to the strongest with the default weights
            new Example("glass", AcousticMaterial.GLASS, 1),
            new Example("leaves", AcousticMaterial.LEAVES, 3),
            new Example("wood", AcousticMaterial.WOOD, 1),
            new Example("earth", AcousticMaterial.EARTH, 1),
            new Example("stone1", AcousticMaterial.STONE, 1),
            new Example("metal", AcousticMaterial.METAL, 1),
            new Example("wool", AcousticMaterial.WOOL, 1),
            new Example("stone2", AcousticMaterial.STONE, 2),
            new Example("stone3", AcousticMaterial.STONE, 3)
    };

    /** A section title, at a content y; its rule runs to {@code lineEnd}. */
    @com.github.bsideup.jabel.Desugar
    private record Heading(Component text, int y, int lineEnd) {
    }

    protected final Screen parent;
    private final DistanceConfig config = AudioDistancePlugin.CONFIG;
    private final DistanceConfig snapshot;
    private Tab tab;

    private int left;
    private int right;
    private int tabsBottom;
    /** The scrolling band between the tabs and the footer, in screen rows. */
    private int viewTop;
    private int viewBottom;
    private int footerY;
    /** Content coordinates: equal to screen rows when nothing is scrolled. */
    private int contentTop;
    private int contentEnd;
    private int scroll;
    private int maxScroll;

    private int graphHeaderY;
    private int graphTop;
    private int graphBottom;
    /** Where a status banner goes on the Walls and Effects tabs. */
    private int statusY;
    private int panelTop;
    private int panelBottom;
    private int materialsHintY = -1;
    private int wallsHintLines = 1;
    private int noZonesY = -1;
    private final List<Heading> headings = new ArrayList<>();
    /** Plain text lines of the Server tab (the latest changes). */
    private final List<Heading> notes = new ArrayList<>();
    /** The block ids of the custom block rules, drawn beside their buttons; the line end is where the text must stop. */
    private final List<Heading> ruleLabels = new ArrayList<>();
    /** What the last click in the custom blocks list said (added, no block in the crosshair...). */
    private Component blockMessage;

    /** Widgets below the tabs, with the content y they were laid out at. */
    private final List<AbstractWidget> scrolled = new ArrayList<>();
    private final List<Integer> scrolledY = new ArrayList<>();
    /** Widgets that change a part of the sound settings the server may lock. */
    private final Map<AbstractWidget, DistanceConfig.Part> editParts = new IdentityHashMap<>();
    private final List<AbstractWidget> lockedWidgets = new ArrayList<>();
    private final List<Button> presetButtons = new ArrayList<>();
    private final List<Preset> presetOrder = new ArrayList<>();
    /** The chosen button of a row of choices (HUD mode, monitor view): marked like the open tab. */
    private final List<Button> chosenButtons = new ArrayList<>();
    private Button activeTabButton;
    private boolean serverChip;
    /** Current walk-away preview step, or -1 when it is not playing. */
    private int previewStep = -1;
    private int previewTicks;
    private Button listenButton;
    /** The footer shows Copy / Paste / Back for the profile code instead of the usual buttons. */
    private boolean codeMode;
    private Button copyButton;
    private Button pasteButton;
    /** Short-lived result shown on the profile code buttons ("copied", "pasted", "not a code"). */
    private String copyFeedback;
    private String pasteFeedback;
    private int codeFeedbackTicks;
    /** Server tab: the zone picked in the list, a zone whose Delete was clicked once, the last reply seen. */
    private static String selectedZone;
    private static String confirmDelete;
    private int seenAdminReplies = -1;

    protected SettingsScreen(Screen parent) {
        super(Txt.translatable(K + "title"));
        this.parent = parent;
        this.config.ensureLoaded();
        this.snapshot = config.copy();
        this.tab = lastTab;
    }

    /** The tab the next settings screen opens on (the in-game tests walk through every tab). */
    public static void openOn(Tab tab) {
        lastTab = tab;
    }

    /** Unfolds every section (the in-game tests shoot the tabs with everything open). */
    public static void unfoldAll() {
        closedSections.clear();
    }

    /** Opens a zone of the Server tab's list, as a click on it does (in-game tests). */
    public static void pickZone(String name) {
        selectedZone = name;
    }

    /** {@code /voicephysics log}: the next settings screen goes straight on to the change log (admins only). */
    public static void openLogNext() {
        logRequested = true;
    }

    /** Scrolls the open tab to its end (in-game tests). */
    public void scrollToEnd() {
        scroll = maxScroll;
        applyScroll();
    }

    /** Scrolls the open tab down by most of a view (in-game tests); false when it already was at the end. */
    public boolean scrollPage() {
        if (scroll >= maxScroll) {
            return false;
        }
        scroll = Math.min(maxScroll, scroll + Math.max(1, viewBottom - viewTop - ROW));
        applyScroll();
        return true;
    }

    /** Shows another screen (the API for this differs between versions). */
    protected abstract void openScreen(Screen screen);

    /** The change log screen of this version; {@code parent} is where its Back goes. */
    protected abstract Screen newLogScreen(Screen parent);

    /** Plays the preview voice (a villager's "hmm") at {@code volume}, 0 - 1. */
    protected abstract void playPreview(float volume);

    protected abstract boolean inWorld();

    /** Text on the system clipboard, or "" (the API for this differs between versions). */
    protected abstract String readClipboard();

    protected abstract void writeClipboard(String text);

    // =========================================================================
    // Layout
    // =========================================================================

    @Override
    protected void init() {
        scrolled.clear();
        scrolledY.clear();
        editParts.clear();
        lockedWidgets.clear();
        presetButtons.clear();
        presetOrder.clear();
        chosenButtons.clear();
        headings.clear();
        notes.clear();
        ruleLabels.clear();
        listenButton = null;
        copyButton = null;
        pasteButton = null;
        activeTabButton = null;
        serverChip = false;
        materialsHintY = -1;
        noZonesY = -1;

        int w = Math.min(this.width - 16, MAX_WIDTH);
        left = (this.width - w) / 2;
        right = left + w;

        // The Server tab only for admins of a server with the addon
        boolean admin = AudioDistancePlugin.LINK.isAdmin();
        if (tab == Tab.SERVER && !admin) {
            tab = Tab.DISTANCE;
        }
        Tab[] tabs = admin ? Tab.values() : java.util.Arrays.copyOf(Tab.values(), Tab.values().length - 1);
        // Equal tabs; when a name would not fit, each tab gets its name's width plus an equal share of the rest
        int free = w - GAP * (tabs.length - 1);
        int[] tabWs = new int[tabs.length];
        int needed = 0;
        boolean cut = false;
        for (int i = 0; i < tabs.length; i++) {
            tabWs[i] = this.font.width(tr(tabs[i].key)) + 10;
            needed += tabWs[i];
            cut |= tabWs[i] > free / tabs.length;
        }
        for (int i = 0; i < tabs.length; i++) {
            tabWs[i] = cut && needed <= free ? tabWs[i] + (free - needed) / tabs.length : free / tabs.length;
        }
        int x = left;
        for (int i = 0; i < tabs.length; i++) {
            Tab t = tabs[i];
            int tabW = i == tabs.length - 1 ? right - x : tabWs[i];
            Button b = Btn.builder(tr(t.key), btn -> switchTab(t)).bounds(x, 22, tabW, 20).build();
            x += tabW + GAP;
            addRenderableWidget(b);
            if (t == tab) {
                activeTabButton = b;
            }
        }
        tabsBottom = 22 + 20;
        viewTop = tabsBottom + 5;
        footerY = this.height - 26;
        viewBottom = footerY - 5;
        contentTop = viewTop + 3;
        contentEnd = contentTop;

        initFooter(w);
        switch (tab) {
            case DISTANCE -> initDistance();
            case WALLS -> initWalls();
            case EFFECTS -> initEffects();
            case HUD -> initHud();
            case MONITOR -> initMonitor();
            case SERVER -> initServer();
        }
        initServerChip(w);
        applyLocks();

        maxScroll = Math.max(0, contentEnd + 4 - viewBottom);
        scroll = Math.max(0, Math.min(scroll, maxScroll));
        applyScroll();
    }

    /** The bottom of a panel that starts at {@code top}: at least {@code natural} tall, or down to the footer. */
    private int stretch(int top, int natural) {
        return Math.max(top + natural, viewBottom - 3);
    }

    /** Adds a widget below the tabs: it scrolls with the content. */
    private <T extends AbstractWidget> T content(T widget) {
        scrolled.add(widget);
        scrolledY.add(Mc.y(widget));
        addRenderableWidget(widget);
        return widget;
    }

    /** Adds a widget that changes {@code part}: it is locked while the server enforces that part. */
    private <T extends AbstractWidget> T edit(T widget, DistanceConfig.Part part) {
        editParts.put(widget, part);
        return content(widget);
    }

    private void applyLocks() {
        for (Map.Entry<AbstractWidget, DistanceConfig.Part> e : editParts.entrySet()) {
            if (AudioDistancePlugin.LINK.isLocked(e.getValue())) {
                AbstractWidget widget = e.getKey();
                widget.active = false;
                Tip.set(widget, tip("locked.tooltip"));
                lockedWidgets.add(widget);
            }
        }
    }

    private void applyScroll() {
        for (int i = 0; i < scrolled.size(); i++) {
            AbstractWidget widget = scrolled.get(i);
            int y = scrolledY.get(i) - scroll;
            Mc.setY(widget, y);
            // A widget cut by the edge of the band is hidden until it scrolls fully into view
            Mc.setVisible(widget, y >= viewTop && y + widget.getHeight() <= viewBottom);
        }
    }

    /** Mouse wheel, Minecraft 1.20.2 and newer. Not annotated: the signature differs in 1.20.1. */
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        return scrollBy(mouseY, scrollY);
    }

    /** Mouse wheel, Minecraft 1.20.1. */
    public boolean mouseScrolled(double mouseX, double mouseY, double amount) {
        return scrollBy(mouseY, amount);
    }

    private boolean scrollBy(double mouseY, double amount) {
        if (maxScroll <= 0 || mouseY < viewTop || mouseY >= viewBottom || amount == 0.0) {
            return false;
        }
        int next = Math.max(0, Math.min(maxScroll, scroll - (int) Math.round(amount * SCROLL_STEP)));
        if (next != scroll) {
            scroll = next;
            applyScroll();
        }
        return true;
    }

    // ---- Footer -------------------------------------------------------------

    /** Reset the tab, profile code, Cancel, Done; on the Server tab only Done (changes apply at once there). */
    private void initFooter(int w) {
        List<Button> buttons = new ArrayList<>();
        if (tab != Tab.SERVER) {
            if (codeMode) {
                copyButton = Btn.builder(tr(copyFeedback != null ? copyFeedback : "code.copy"), b -> copyCode())
                        .tooltip(tip("code.copy.tooltip")).build();
                pasteButton = Btn.builder(tr(pasteFeedback != null ? pasteFeedback : "code.paste"), b -> pasteCode())
                        .tooltip(tip("code.paste.tooltip")).build();
                if (anyLocked()) {
                    pasteButton.active = false;
                    Tip.set(pasteButton, tip("locked.tooltip"));
                }
                buttons.add(copyButton);
                buttons.add(pasteButton);
                buttons.add(Btn.builder(tr("code.back"), b -> {
                    codeMode = false;
                    rebuild();
                }).build());
            } else {
                String resetKey = switch (tab) {
                    case DISTANCE -> "reset.distance.tooltip";
                    case WALLS -> "reset.walls.tooltip";
                    case EFFECTS -> "reset.effects.tooltip";
                    case HUD -> "reset.hud.tooltip";
                    default -> null;
                };
                if (resetKey != null) {
                    Button reset = Btn.builder(tr("reset.tab"), b -> resetTab()).tooltip(tip(resetKey)).build();
                    reset.active = canResetTab();
                    buttons.add(reset);
                }
                buttons.add(Btn.builder(tr("code"), b -> {
                    codeMode = true;
                    rebuild();
                }).tooltip(tip("code.tooltip")).build());
                buttons.add(Btn.builder(tr("cancel"), b -> cancel()).tooltip(tip("cancel.tooltip")).build());
            }
        }
        buttons.add(Btn.builder(tr("done"), b -> saveAndClose()).tooltip(tip("done.tooltip")).build());

        // On the Server tab Done keeps the width of a four-button row; the server's reply goes left of it
        int slots = tab == Tab.SERVER ? 4 : buttons.size();
        for (int i = 0; i < buttons.size(); i++) {
            Button b = buttons.get(i);
            int slot = slots - buttons.size() + i;
            Mc.setX(b, cellX(left, right, slots, slot));
            Mc.setY(b, footerY);
            b.setWidth(cellW(left, right, slots, slot));
            addRenderableWidget(b);
        }
    }

    /** Where cell {@code i} of {@code n} equal cells between {@code x1} and {@code x2} starts; the cells fill the row exactly. */
    private static int cellX(int x1, int x2, int n, int i) {
        return x1 + (x2 - x1 + GAP) * i / n;
    }

    private static int cellW(int x1, int x2, int n, int i) {
        return cellX(x1, x2, n, i + 1) - GAP - cellX(x1, x2, n, i);
    }

    private static boolean anyLocked() {
        for (DistanceConfig.Part part : DistanceConfig.Part.values()) {
            if (AudioDistancePlugin.LINK.isLocked(part)) {
                return true;
            }
        }
        return false;
    }

    private boolean canResetTab() {
        return switch (tab) {
            case DISTANCE -> !AudioDistancePlugin.LINK.isLocked(DistanceConfig.Part.CURVE);
            case WALLS -> !AudioDistancePlugin.LINK.isLocked(DistanceConfig.Part.WALLS)
                    || !AudioDistancePlugin.LINK.isLocked(DistanceConfig.Part.MATERIALS);
            case EFFECTS -> !AudioDistancePlugin.LINK.isLocked(DistanceConfig.Part.EFFECTS);
            default -> true;
        };
    }

    /** Resets what the current tab shows, leaving the parts the server locks alone. */
    private void resetTab() {
        switch (tab) {
            case DISTANCE -> resetUnlocked(DistanceConfig.Part.CURVE);
            case WALLS -> {
                resetUnlocked(DistanceConfig.Part.WALLS);
                resetUnlocked(DistanceConfig.Part.MATERIALS);
            }
            case EFFECTS -> resetUnlocked(DistanceConfig.Part.EFFECTS);
            case HUD -> config.resetHud();
            default -> {
            }
        }
        rebuild();
    }

    private void resetUnlocked(DistanceConfig.Part part) {
        if (!AudioDistancePlugin.LINK.isLocked(part)) {
            config.resetPart(part);
        }
    }

    /** Top-right corner: what the server offers, when it has the addon. */
    private void initServerChip(int w) {
        LinkProtocol.ServerProfile profile = AudioDistancePlugin.LINK.profile();
        if (profile == null || profile.mode() == com.kasper.vcdistance.ServerSettings.ProfileMode.OFF) {
            return;
        }
        serverChip = true;
        if (AudioDistancePlugin.LINK.isSuggested()) {
            Component label = tr("server.apply");
            int bw = Math.min(this.font.width(label) + 16, w / 2);
            addRenderableWidget(Btn.builder(label, b -> {
                config.copyFrom(profile.config());
                rebuild();
            }).bounds(right - bw, 2, bw, 16).tooltip(tip("server.apply.tooltip")).build());
        }
    }

    /** What is heard right now: the server's profile while it is enforced, otherwise the player's settings. */
    private static DistanceConfig shown() {
        return AudioDistancePlugin.config();
    }

    // ---- Distance -----------------------------------------------------------

    private void initDistance() {
        int w = right - left;
        int colW = (w - GAP) / 2;
        int col2 = right - colW;
        int y = contentTop;

        Preset[] presets = Preset.values();
        for (int i = 0; i < presets.length; i++) {
            Preset p = presets[i];
            int x = cellX(left, right, presets.length, i);
            int pw = cellW(left, right, presets.length, i);
            Button b = Btn.builder(Txt.translatable(p.getTranslationKey()), btn -> {
                double range = AudioDistancePlugin.getServerMaxDistance();
                // A preset sets the curve and the walls, but never walls the server locks
                p.apply(config, range, !AudioDistancePlugin.LINK.isLocked(DistanceConfig.Part.WALLS));
                config.setChosenPreset(p, range);
                rebuild();
            }).bounds(x, y, pw, 20).tooltip(Tip.create(Txt.translatable(p.getTooltipKey()))).build();
            presetButtons.add(b);
            presetOrder.add(p);
            edit(b, DistanceConfig.Part.CURVE);
        }
        y += ROW;

        // Header strip above the graph: the summary and legend, and Listen (allowed while the server
        // enforces its profile). One width for both labels so it does not jump when it toggles.
        graphHeaderY = y;
        int lw = Math.max(this.font.width(tr("listen")), this.font.width(tr("listen.stop"))) + 12;
        listenButton = content(Btn.builder(previewStep >= 0 ? tr("listen.stop") : tr("listen"), b -> togglePreview())
                .bounds(right - lw, y, lw, 14).tooltip(tip("listen.tooltip")).build());
        graphTop = y + 17;

        // The fine tuning of the curve, three in a row when the labels fit
        List<AbstractWidget> tuning = new ArrayList<>();
        Button model = Btn.builder(modelLabel(), b -> {
            config.setModel(config.getModel().next());
            b.setMessage(modelLabel());
            Tip.set(b, Tip.create(Txt.translatable(config.getModel().getTooltipKey())));
        }).bounds(left, 0, colW, 20).tooltip(Tip.create(Txt.translatable(shown().getModel().getTooltipKey()))).build();
        tuning.add(model);
        tuning.add(withTip(new RangeSlider(left, 0, colW, 20,
                DistanceConfig.MIN_VOLUME_MIN, DistanceConfig.MIN_VOLUME_MAX, 0.01,
                () -> shown().getMinVolumeFraction(), config::setMinVolumeFraction,
                v -> tr("floor", pct(v))), "floor.tooltip"));
        tuning.add(withTip(new RangeSlider(left, 0, colW, 20,
                DistanceConfig.REFERENCE_MIN, DistanceConfig.REFERENCE_MAX, 0.01,
                () -> shown().getOpenalReferenceRatio(), config::setOpenalReferenceRatio,
                v -> tr("reference", blocks(v * AudioDistancePlugin.getServerMaxDistance()))), "reference.tooltip"));
        int tuningRows = flowRows(tuning, 3);

        // The graph gives way first, so its sliders stay on screen; only below a readable minimum does the tab scroll
        int preferred = Math.max(120, w * 2 / 5);
        int room = viewBottom - graphTop - 6 - (ROW * (1 + tuningRows) - GAP) - 4;
        graphBottom = graphTop + Math.max(60, Math.min(room, preferred));
        int rows = graphBottom + 6;

        // What most players touch: how fast voices fade and how far a whisper carries
        edit(withTip(new RangeSlider(left, rows, colW, 20,
                DistanceConfig.ROLLOFF_MIN, DistanceConfig.ROLLOFF_MAX, 0.01,
                () -> shown().getAttenuationFactor(), config::setAttenuationFactor,
                v -> tr("falloff", pct(v))), "falloff.tooltip"), DistanceConfig.Part.CURVE);

        edit(withTip(new RangeSlider(col2, rows, colW, 20,
                DistanceConfig.WHISPER_MIN, DistanceConfig.WHISPER_MAX, 0.05,
                () -> shown().getWhisperMultiplier(), config::setWhisperMultiplier,
                v -> tr("whisper", pct(v))), "whisper.tooltip"), DistanceConfig.Part.CURVE);

        contentEnd = flow(tuning, DistanceConfig.Part.CURVE, rows + ROW, 3) - GAP;
    }

    // ---- Rows of controls ---------------------------------------------------

    /**
     * Lays {@code widgets} out in rows of up to {@code maxCols} equal cells, fewer when a label would not
     * fit; a shorter last row is stretched over the whole width, so no button stands alone at half width.
     * The widgets are made at any position and registered here ({@code part} locks them like {@link #edit}).
     *
     * @return the y below the rows
     */
    private int flow(List<AbstractWidget> widgets, DistanceConfig.Part part, int y, int maxCols) {
        for (AbstractWidget widget : widgets) {
            if (part != null) {
                edit(widget, part);
            } else {
                content(widget);
            }
        }
        return arrange(widgets, y, maxCols);
    }

    /** Like {@link #flow}, for widgets already registered: only moves them into rows. */
    private int arrange(List<? extends AbstractWidget> widgets, int y, int maxCols) {
        int cols = flowColumns(widgets, maxCols);
        for (int i = 0; i < widgets.size(); i++) {
            AbstractWidget widget = widgets.get(i);
            int row = i / cols;
            int inRow = Math.min(cols, widgets.size() - row * cols);
            place(widget, cellX(left, right, inRow, i % cols), y + row * ROW, cellW(left, right, inRow, i % cols));
        }
        return y + flowRows(widgets, maxCols) * ROW;
    }

    /** Moves a widget; scrolling starts from the place it had when registered, so that moves too. */
    private void place(AbstractWidget widget, int x, int y, int w) {
        Mc.setX(widget, x);
        Mc.setY(widget, y);
        widget.setWidth(w);
        int index = scrolled.indexOf(widget);
        if (index >= 0) {
            scrolledY.set(index, y);
        }
    }

    /**
     * A cell of a row: a button, maybe with small square ones fixed at its sides (− and +, a tick), and the
     * longest label the button can show, so the rows do not change shape when a value is clicked.
     */
    @com.github.bsideup.jabel.Desugar
    private record Cell(AbstractWidget main, AbstractWidget before, AbstractWidget after, Component widest) {
        int sides() {
            return (before != null ? 22 : 0) + (after != null ? 22 : 0);
        }
    }

    private static Cell cell(AbstractWidget widget) {
        return new Cell(widget, null, null, widget.getMessage());
    }

    /**
     * Like {@link #arrange}, for cells, row by row: up to {@code maxCols} to a row while every longest label in
     * it fits; a cell too wide to share a row gets one of its own, and a shorter row is stretched over the width.
     */
    private int arrangeCells(List<Cell> cells, int y, int maxCols) {
        List<Cell> row = new ArrayList<>();
        for (Cell cell : cells) {
            row.add(cell);
            if (row.size() > 1 && (row.size() > maxCols || !rowFits(row))) {
                row.remove(row.size() - 1);
                y = placeRow(row, y);
                row.clear();
                row.add(cell);
            }
        }
        return row.isEmpty() ? y : placeRow(row, y);
    }

    private int placeRow(List<Cell> row, int y) {
        for (int i = 0; i < row.size(); i++) {
            Cell cell = row.get(i);
            int x = cellX(left, right, row.size(), i);
            int cw = cellW(left, right, row.size(), i);
            if (cell.before() != null) {
                place(cell.before(), x, y, 20);
            }
            if (cell.after() != null) {
                place(cell.after(), x + cw - 20, y, 20);
            }
            place(cell.main(), x + (cell.before() != null ? 22 : 0), y, cw - cell.sides());
        }
        return y + ROW;
    }

    private boolean rowFits(List<Cell> row) {
        for (int i = 0; i < row.size(); i++) {
            Cell cell = row.get(i);
            if (this.font.width(cell.widest()) + 18 > cellW(left, right, row.size(), i) - cell.sides()) {
                return false;
            }
        }
        return true;
    }

    /** The wider of two labels. */
    private Component wider(Component a, Component b) {
        return this.font.width(a) >= this.font.width(b) ? a : b;
    }

    private int flowRows(List<? extends AbstractWidget> widgets, int maxCols) {
        int cols = flowColumns(widgets, maxCols);
        return (widgets.size() + cols - 1) / cols;
    }

    private int flowColumns(List<? extends AbstractWidget> widgets, int maxCols) {
        int cols = Math.max(1, Math.min(maxCols, widgets.size()));
        while (cols > 1 && !fits(widgets, cols)) {
            cols--;
        }
        return cols;
    }

    /** Whether every label fits its cell, with room for a digit more (a slider's value grows while dragged). */
    private boolean fits(List<? extends AbstractWidget> widgets, int cols) {
        for (int i = 0; i < widgets.size(); i++) {
            int inRow = Math.min(cols, widgets.size() - i / cols * cols);
            if (this.font.width(widgets.get(i).getMessage()) + 18 > cellW(left, right, inRow, i % cols)) {
                return false;
            }
        }
        return true;
    }

    /** A row of choices, one button each, the chosen one marked; a click picks it. */
    private void choices(Component[] labels, int chosen, java.util.function.IntConsumer pick, String tooltipKey, int y) {
        for (int i = 0; i < labels.length; i++) {
            int index = i;
            Button b = content(Btn.builder(labels[i], btn -> {
                pick.accept(index);
                rebuild();
            }).bounds(cellX(left, right, labels.length, i), y, cellW(left, right, labels.length, i), 20)
                    .tooltip(tip(tooltipKey)).build());
            if (i == chosen) {
                chosenButtons.add(b);
            }
        }
    }

    /** "while talking" as a choice of its own: "While talking". */
    private static Component capitalized(Component text) {
        String s = text.getString();
        return s.isEmpty() ? text : Txt.literal(s.substring(0, 1).toUpperCase(Locale.ROOT) + s.substring(1));
    }

    /** The mark of a square switch: a tick when on, empty when off. */
    private static Component check(boolean on) {
        return on ? Txt.literal("✔") : Txt.empty();
    }

    /**
     * An effect that is switched on or off and has a strength: a square switch, then a slider that says
     * the effect's name and its strength, or "Off" (and stays still) while it is off. {@code shownOn} is
     * what is heard now, {@code mineOn} and {@code setOn} the player's own setting the switch changes;
     * {@code changed} (or null) hears the new state.
     *
     * @return the slider
     */
    private RangeSlider switchSlider(int x, int y, int w, String key, String strengthTipKey,
                                     java.util.function.BooleanSupplier shownOn, java.util.function.BooleanSupplier mineOn,
                                     java.util.function.Consumer<Boolean> setOn, double min, double max, double step,
                                     java.util.function.DoubleSupplier get, java.util.function.DoubleConsumer set,
                                     java.util.function.Consumer<Boolean> changed, DistanceConfig.Part part) {
        boolean[] on = {shownOn.getAsBoolean()};
        RangeSlider slider = new RangeSlider(x + 20 + 2, y, w - 22, 20, min, max, step, get, set,
                v -> tr(key, on[0] ? Txt.literal(pct(v)) : tr("off")));
        slider.active = on[0];
        Tip.set(slider, Tip.create(Txt.empty().append(tr(key + ".tooltip")).append(Txt.literal("\n\n"))
                .append(tr(strengthTipKey))));
        edit(Btn.builder(check(on[0]), b -> {
            setOn.accept(!mineOn.getAsBoolean());
            on[0] = mineOn.getAsBoolean();
            b.setMessage(check(on[0]));
            slider.active = on[0];
            slider.sync();
            if (changed != null) {
                changed.accept(on[0]);
            }
        }).bounds(x, y, 20, 20).tooltip(tip(key + ".tooltip")).build(), part);
        return edit(slider, part);
    }

    // ---- Walls --------------------------------------------------------------

    private void initWalls() {
        int w = right - left;
        int colW = (w - GAP) / 2;
        int y = contentTop;

        // Walls on or off and how strong, then whether a whisper and a shout fare differently behind them
        Button loudness = Btn.builder(onOff("walls.loudness", shown().isWallLoudnessEnabled()), b -> {
            config.setWallLoudnessEnabled(!config.isWallLoudnessEnabled());
            b.setMessage(onOff("walls.loudness", config.isWallLoudnessEnabled()));
        }).tooltip(tip("walls.loudness.tooltip")).build();
        loudness.active = shown().isOcclusionEnabled();
        boolean beside = this.font.width(loudness.getMessage()) + 18 <= colW;
        switchSlider(left, y, beside ? colW : w, "walls.toggle", "strength.tooltip",
                () -> shown().isOcclusionEnabled(), config::isOcclusionEnabled, config::setOcclusionEnabled,
                DistanceConfig.STRENGTH_MIN, DistanceConfig.STRENGTH_MAX, 0.01,
                () -> shown().getOcclusionStrength(), config::setOcclusionStrength,
                on -> loudness.active = on, DistanceConfig.Part.WALLS);
        if (!beside) {
            y += ROW;
        }
        Mc.setX(loudness, beside ? right - colW : left);
        Mc.setY(loudness, y);
        loudness.setWidth(beside ? colW : w);
        edit(loudness, DistanceConfig.Part.WALLS);
        y += ROW;

        statusY = y;
        if (hasStatusBanner()) {
            addSoundPhysicsToggle();
            y += 30;
        }
        panelTop = y;
        wallsHintLines = wrap(tr("walls.hint"), w - 16, 2, t -> this.font.width(t)).size();
        panelBottom = y + 20 + EXAMPLES.length * 14 + 8 + wallsHintLines * 10;
        y = panelBottom + 6;

        // Materials: how much one block of each muffles; a folded section says how many differ from the default
        int changed = 0;
        for (AcousticMaterial m : AcousticMaterial.values()) {
            changed += Math.abs(shown().getMaterialWeight(m) - m.getDefaultWeight()) > 1e-6 ? 1 : 0;
        }
        y = sectionHead("materials", "materials.section", changed == 0 ? tr("materials.default")
                : tr("materials.changed", changed), y);
        if (sectionOpen("materials")) {
            notes.add(new Heading(tr("materials.hint"), y, right));
            materialsHintY = y + 11;
            y += 15 + 10 * wrap(tr("materials.hint_other"), w, 2, t -> this.font.width(t)).size();
            List<AbstractWidget> cells = new ArrayList<>();
            for (AcousticMaterial m : AcousticMaterial.values()) {
                RangeSlider slider = new RangeSlider(left, 0, colW, 20, 0.0, AcousticMaterial.MAX_WEIGHT, 0.05,
                        () -> shown().getMaterialWeight(m), v -> config.setMaterialWeight(m, v),
                        v -> tr("material.value", Txt.translatable(m.getTranslationKey()), pct(v)));
                Tip.set(slider, Tip.create(Txt.translatable(m.getTooltipKey())));
                cells.add(slider);
            }
            Button reset = Btn.builder(tr("materials.reset"), b -> {
                config.resetMaterials();
                rebuild();
            }).bounds(left, 0, colW, 20).tooltip(tip("materials.reset.tooltip")).build();
            reset.active = changed > 0;
            cells.add(reset);
            y = flow(cells, DistanceConfig.Part.MATERIALS, y, 3) + 4;
        } else {
            y += 4;
        }

        // Blocks, often from other mods, that count as a material of their own
        int rules = shown().getBlockRules().size();
        y = sectionHead("myblocks", "blocks.section", Txt.literal(String.valueOf(rules)), y);
        if (sectionOpen("myblocks")) {
            y = initBlockRules(y, w, false, null);
        }
        contentEnd = y - GAP;
    }

    // ---- Custom blocks (the Walls tab, and the Server tab for admins) -------

    /**
     * The list of blocks and block tags that count as a material of their own, with the buttons to add the
     * block you look at or hold, or one typed in, and to change or remove a rule. On the Walls tab it edits
     * the player's own list (locked with the materials); on the Server tab it sends {@code /vcd block ...}.
     *
     * @return the y below the list
     */
    private int initBlockRules(int y, int w, boolean server, java.util.Properties st) {
        BlockRules rules = server ? BlockRules.parse(st.getProperty("block_rules")) : shown().getBlockRules();
        y += 2;
        notes.add(new Heading(tr("blocks.hint"), y, right));
        y += 12;
        int third = (w - GAP * 2) / 3;
        Button look = blockWidget(Btn.builder(tr("blocks.look"), b -> addBlock(BlockPicker.lookedAt(), "blocks.none_looked", rules, server))
                .bounds(left, y, third, 20).tooltip(tip("blocks.look.tooltip")).build(), server, st);
        Button hand = blockWidget(Btn.builder(tr("blocks.hand"), b -> addBlock(BlockPicker.inHand(), "blocks.none_held", rules, server))
                .bounds(left + third + GAP, y, third, 20).tooltip(tip("blocks.hand.tooltip")).build(), server, st);
        Button clear = Btn.builder(tr("blocks.clear"), b -> {
            if (server) {
                AudioDistancePlugin.LINK.sendAdmin("block clear");
            } else {
                config.setBlockRules(BlockRules.EMPTY);
            }
            blockMessage = null;
            rebuild();
        }).bounds(right - third, y, third, 20).tooltip(tip("blocks.clear.tooltip")).build();
        clear.active = !rules.isEmpty();
        blockWidget(clear, server, st);
        y = arrange(java.util.Arrays.asList(look, hand, clear), y, 3);

        int addW = Math.min(third, this.font.width(tr("blocks.add")) + 16);
        EditBox field = new EditBox(this.font, left, y, w - addW - GAP, 20, tr("blocks.field"));
        field.setMaxLength(100);
        Tip.set(field, tip("blocks.field.tooltip"));
        blockWidget(field, server, st);
        blockWidget(Btn.builder(tr("blocks.add"), b -> addBlock(field.getValue(), "blocks.invalid", rules, server))
                .bounds(right - addW, y, addW, 20).tooltip(tip("blocks.add.tooltip")).build(), server, st);
        y += ROW;

        if (blockMessage != null) {
            notes.add(new Heading(blockMessage, y, right));
            y += 12;
        }
        int matW = Math.min(110, w / 3);
        int matX = right - matW - 20 - GAP;
        for (BlockRules.Rule rule : rules.rules()) {
            ruleLabels.add(new Heading(Txt.literal(rule.key()), y + 6, matX - GAP));
            blockWidget(Btn.builder(Txt.translatable(rule.material().getTranslationKey()), b -> {
                AcousticMaterial[] all = AcousticMaterial.values();
                AcousticMaterial next = all[(rule.material().ordinal() + 1) % all.length];
                if (server) {
                    AudioDistancePlugin.LINK.sendAdmin("block add " + rule.key() + " " + next.getId());
                } else {
                    config.setBlockRules(rules.with(rule.key(), next));
                    rebuild();
                }
            }).bounds(matX, y, matW, 20).tooltip(tip("blocks.material.tooltip")).build(), server, st);
            blockWidget(Btn.builder(Txt.literal("×"), b -> {
                if (server) {
                    AudioDistancePlugin.LINK.sendAdmin("block remove " + rule.key());
                } else {
                    config.setBlockRules(rules.without(rule.key()));
                    rebuild();
                }
            }).bounds(right - 20, y, 20, 20).tooltip(tip("blocks.remove.tooltip")).build(), server, st);
            y += ROW;
        }
        if (rules.isEmpty()) {
            notes.add(new Heading(tr("blocks.none"), y, right));
            y += 12;
        }
        return y;
    }

    /** A control of the custom blocks list: locked with the materials on the Walls tab, follows the permissions on the Server tab. */
    private <T extends AbstractWidget> T blockWidget(T widget, boolean server, java.util.Properties st) {
        if (server) {
            boolean wasActive = widget.active;
            content(widget);
            widget.active = wasActive && mayRun(st, "block add");
        } else {
            edit(widget, DistanceConfig.Part.MATERIALS);
        }
        return widget;
    }

    private void addBlock(String text, String noneKey, BlockRules rules, boolean server) {
        String key = text == null || com.kasper.vcdistance.Jv.isBlank(text) ? null : BlockRules.normalize(text);
        if (text == null || com.kasper.vcdistance.Jv.isBlank(text)) {
            blockMessage = tr(noneKey);
        } else if (key == null) {
            blockMessage = tr("blocks.invalid");
        } else if (rules.get(key) != null) {
            blockMessage = tr("blocks.exists", key);
        } else if (rules.size() >= BlockRules.MAX_RULES) {
            blockMessage = tr("blocks.full", BlockRules.MAX_RULES);
        } else {
            if (server) {
                AudioDistancePlugin.LINK.sendAdmin("block add " + key + " stone");
            } else {
                config.setBlockRules(rules.with(key, AcousticMaterial.STONE));
            }
            blockMessage = tr("blocks.added", key);
        }
        rebuild();
    }

    private static boolean hasStatusBanner() {
        AudioDistancePlugin.OcclusionStatus status = AudioDistancePlugin.occlusionStatus();
        return status == AudioDistancePlugin.OcclusionStatus.SOUND_PHYSICS || status == AudioDistancePlugin.OcclusionStatus.UNAVAILABLE
                || AudioDistancePlugin.overSoundPhysics() && status != AudioDistancePlugin.OcclusionStatus.UNAVAILABLE;
    }

    /** With Sound Physics Remastered: whose walls, echo and water voices get. This computer's choice, never locked. */
    private boolean soundPhysicsToggleShown() {
        return ModEnvironment.isSoundPhysicsPresent()
                && AudioDistancePlugin.occlusionStatus() != AudioDistancePlugin.OcclusionStatus.UNAVAILABLE;
    }

    private int soundPhysicsToggleWidth() {
        return Math.min(150, (right - left) / 3);
    }

    /** The switch sits at the right end of the banner. */
    private void addSoundPhysicsToggle() {
        if (!soundPhysicsToggleShown()) {
            return;
        }
        int bw = soundPhysicsToggleWidth();
        content(Btn.builder(onOff("sound_physics.override", config.isOverSoundPhysics()), b -> {
            config.setOverSoundPhysics(!config.isOverSoundPhysics());
            rebuild();
        }).bounds(right - bw - 3, statusY + 3, bw, 20).tooltip(tip("sound_physics.override.tooltip")).build());
    }

    // ---- Effects ------------------------------------------------------------

    private void initEffects() {
        int w = right - left;
        int colW = (w - GAP) / 2;
        int col2 = right - colW;
        DistanceConfig.Part part = DistanceConfig.Part.EFFECTS;
        int y = contentTop;

        // What the place does to a voice: the room, water, weather, wind, corners
        y = heading("effects.section.place", y);
        switchSlider(left, y, colW, "effects.reverb", "effects.reverb.strength.tooltip",
                () -> shown().isReverbEnabled(), config::isReverbEnabled, config::setReverbEnabled,
                DistanceConfig.REVERB_MIN, DistanceConfig.REVERB_MAX, 0.01,
                () -> shown().getReverbStrength(), config::setReverbStrength, null, part);
        switchSlider(col2, y, colW, "effects.water", "effects.water.strength.tooltip",
                () -> shown().isUnderwaterEnabled(), config::isUnderwaterEnabled, config::setUnderwaterEnabled,
                DistanceConfig.EFFECT_STRENGTH_MIN, DistanceConfig.EFFECT_STRENGTH_MAX, 0.05,
                () -> shown().getUnderwaterStrength(), config::setUnderwaterStrength, null, part);
        y += ROW;
        switchSlider(left, y, colW, "effects.weather", "effects.weather.strength.tooltip",
                () -> shown().isWeatherEnabled(), config::isWeatherEnabled, config::setWeatherEnabled,
                DistanceConfig.EFFECT_STRENGTH_MIN, DistanceConfig.EFFECT_STRENGTH_MAX, 0.05,
                () -> shown().getWeatherStrength(), config::setWeatherStrength, null, part);
        // Wind up high and in fast flight
        switchSlider(col2, y, colW, "effects.wind", "effects.wind.strength.tooltip",
                () -> shown().isWindEnabled(), config::isWindEnabled, config::setWindEnabled,
                DistanceConfig.EFFECT_STRENGTH_MIN, DistanceConfig.EFFECT_STRENGTH_MAX, 0.05,
                () -> shown().getWindStrength(), config::setWindStrength, null, part);
        y += ROW;
        List<AbstractWidget> placeToggles = new ArrayList<>();
        placeToggles.add(Btn.builder(onOff("effects.corners", shown().isDiffractionEnabled()), b -> {
            config.setDiffractionEnabled(!config.isDiffractionEnabled());
            b.setMessage(onOff("effects.corners", config.isDiffractionEnabled()));
        }).bounds(left, 0, colW, 20).tooltip(tip("effects.corners.tooltip")).build());
        placeToggles.add(Btn.builder(onOff("effects.place", shown().isPlaceTuning()), b -> {
            config.setPlaceTuning(!config.isPlaceTuning());
            b.setMessage(onOff("effects.place", config.isPlaceTuning()));
        }).bounds(left, 0, colW, 20).tooltip(tip("effects.place.tooltip")).build());
        placeToggles.add(Btn.builder(onOff("effects.music", shown().isMusicPhysics()), b -> {
            config.setMusicPhysics(!config.isMusicPhysics());
            b.setMessage(onOff("effects.music", config.isMusicPhysics()));
        }).bounds(left, 0, colW, 20).tooltip(tip("effects.music.tooltip")).build());
        y = flow(placeToggles, part, y, 3) + 4;

        // What the speaker's motion and facing do; facing is optional and gentle, so last
        y = heading("effects.section.motion", y);
        switchSlider(left, y, colW, "effects.doppler", "effects.doppler.strength.tooltip",
                () -> shown().isDopplerEnabled(), config::isDopplerEnabled, config::setDopplerEnabled,
                Doppler.STRENGTH_MIN, Doppler.STRENGTH_MAX, 0.05,
                () -> shown().getDopplerStrength(), config::setDopplerStrength, null, part);
        switchSlider(col2, y, colW, "effects.facing", "effects.facing.strength.tooltip",
                () -> shown().isDirectivityEnabled(), config::isDirectivityEnabled, config::setDirectivityEnabled,
                Directivity.STRENGTH_MIN, Directivity.STRENGTH_MAX, 0.05,
                () -> shown().getDirectivityStrength(), config::setDirectivityStrength, null, part);
        y += ROW;
        // With the Doppler mod: whose effect voices get. This computer's choice, never locked
        if (ModEnvironment.isDopplerModPresent()) {
            content(Btn.builder(dopplerModLabel(), b -> {
                DistanceConfig.DopplerMod[] all = DistanceConfig.DopplerMod.values();
                config.setDopplerMod(all[(config.getDopplerMod().ordinal() + 1) % all.length]);
                b.setMessage(dopplerModLabel());
            }).bounds(left, y, w, 20).tooltip(tip("effects.doppler.mod.tooltip")).build());
            y += ROW;
        }
        // Hearing yourself: this computer's choice, never locked by the server
        y = heading("effects.section.self", y);
        addHearSelf(left, y, w);
        y += ROW;

        statusY = y + 2;
        if (hasStatusBanner()) {
            addSoundPhysicsToggle();
        }
        panelTop = statusY + (hasStatusBanner() ? 30 : 0);
        panelBottom = stretch(panelTop, 140);
        contentEnd = panelBottom;
    }

    /** Hear yourself: a switch and the volume, the way the effects have them, but never locked by the server. */
    private void addHearSelf(int x, int y, int w) {
        RangeSlider slider = new RangeSlider(x + 22, y, w - 22, 20, SelfVoice.VOLUME_MIN, SelfVoice.VOLUME_MAX, 0.05,
                config::getHearSelfVolume, config::setHearSelfVolume,
                v -> tr("effects.self", config.isHearSelf() ? Txt.literal(pct(v)) : tr("off")));
        slider.active = config.isHearSelf();
        Tip.set(slider, Tip.create(Txt.empty().append(tr("effects.self.tooltip")).append(Txt.literal("\n\n"))
                .append(tr("effects.self.volume.tooltip"))));
        content(Btn.builder(check(config.isHearSelf()), b -> {
            config.setHearSelf(!config.isHearSelf());
            b.setMessage(check(config.isHearSelf()));
            slider.active = config.isHearSelf();
            slider.sync();
        }).bounds(x, y, 20, 20).tooltip(tip("effects.self.tooltip")).build());
        content(slider);
    }

    private Component dopplerModLabel() {
        return tr("effects.doppler.mod", tr("effects.doppler.mod." + config.getDopplerMod().getId()));
    }

    private static Component onOff(String key, boolean on) {
        return tr(key, tr(on ? "on" : "off"));
    }

    // ---- HUD ----------------------------------------------------------------

    /** The HUD's look, with made-up voices in a preview; never locked by the server. */
    private void initHud() {
        int w = right - left;
        int colW = (w - GAP) / 2;
        int col2 = right - colW;
        int y = contentTop;
        DistanceConfig prefs = config;

        // When it shows: one of three, all in sight
        y = heading("hud.section.show", y);
        HudMode[] modes = HudMode.values();
        Component[] modeLabels = new Component[modes.length];
        for (int i = 0; i < modes.length; i++) {
            // "Off" spelt as on every other switch of the screen
            modeLabels[i] = modes[i] == HudMode.OFF ? tr("off") : capitalized(Txt.translatable(modes[i].getTranslationKey()));
        }
        choices(modeLabels, prefs.getHudMode().ordinal(), i -> prefs.setHudMode(modes[i]), "hud.mode.tooltip", y);
        y += ROW + 4;

        // Where and how it looks
        y = heading("hud.section.look", y);
        content(Btn.builder(HudOverlay.cornerLabel(prefs.getHudCorner()), b -> {
            prefs.setHudCorner(prefs.getHudCorner().next());
            b.setMessage(HudOverlay.cornerLabel(prefs.getHudCorner()));
        }).bounds(left, y, colW, 20).tooltip(tip("hud.corner.tooltip")).build());
        content(withTip(new RangeSlider(col2, y, colW, 20,
                DistanceConfig.HUD_SCALE_MIN, DistanceConfig.HUD_SCALE_MAX, 0.05,
                prefs::getHudScale, prefs::setHudScale, v -> tr("hud.scale", pct(v))), "hud.scale.tooltip"));
        y += ROW;
        content(withTip(new RangeSlider(left, y, colW, 20, 0.0, 1.0, 0.05,
                prefs::getHudBackground, prefs::setHudBackground, v -> tr("hud.background", pct(v))), "hud.background.tooltip"));
        content(Btn.builder(onOff("hud.compact", prefs.isHudCompact()), b -> {
            prefs.setHudCompact(!prefs.isHudCompact());
            b.setMessage(onOff("hud.compact", prefs.isHudCompact()));
        }).bounds(col2, y, colW, 20).tooltip(tip("hud.compact.tooltip")).build());
        y += ROW + 4;

        // Easier to read: colors apart for color blindness, more contrast, marks for the direction
        y = heading("hud.section.access", y);
        List<AbstractWidget> access = new ArrayList<>();
        access.add(Btn.builder(colorsLabel(), b -> {
            prefs.setColorblind(!prefs.isColorblind());
            b.setMessage(colorsLabel());
        }).tooltip(tip("colors.tooltip")).build());
        access.add(Btn.builder(onOff("hud.contrast", prefs.isHudContrast()), b -> {
            prefs.setHudContrast(!prefs.isHudContrast());
            b.setMessage(onOff("hud.contrast", prefs.isHudContrast()));
        }).tooltip(tip("hud.contrast.tooltip")).build());
        access.add(Btn.builder(onOff("hud.markers", prefs.isHudMarkers()), b -> {
            prefs.setHudMarkers(!prefs.isHudMarkers());
            b.setMessage(onOff("hud.markers", prefs.isHudMarkers()));
        }).tooltip(tip("hud.markers.tooltip")).build());
        y = flow(access, null, y, 3);

        panelTop = y + 2;
        panelBottom = stretch(panelTop, 110);
        contentEnd = panelBottom;
    }

    private Component colorsLabel() {
        return tr("colors", tr(config.isColorblind() ? "colors.colorblind" : "colors.normal"));
    }

    // ---- Monitor ------------------------------------------------------------

    private void initMonitor() {
        choices(new Component[]{capitalized(tr("monitor.view.list")), capitalized(tr("monitor.view.radar"))},
                radarView ? 1 : 0, i -> radarView = i == 1, "monitor.view.tooltip", contentTop);
        panelTop = contentTop + ROW + 2;
        panelBottom = stretch(panelTop, 170);
        contentEnd = panelBottom;
    }

    // =========================================================================
    // Server tab (admins)
    // =========================================================================

    private static final String[] SERVER_MODES = {"off", "suggest", "enforce"};
    private static final String[] SERVER_PRESETS = {"custom", "vanilla", "realistic", "clear", "stealth"};
    private static final String[] SERVER_REQUIRE = {"off", "suggest", "warn", "kick"};
    private static final String[] SERVER_SNEAK = {"1", "0.7", "0.5", "0.3"};
    private static final String[] SERVER_MEGAPHONE_RANGE = {"2", "2.5", "3", "4"};
    /** How much of the walls' muffling an eavesdropper keeps (/vcd eavesdrop factor). */
    private static final String[] SERVER_EAVESDROP = {"0.1", "0.3", "0.5", "0.75", "1"};
    private static final String[] ZONE_RANGE = {"-", "0.4", "2", "3"};
    private static final String[] ZONE_WALLS = {"-", "0", "0.5", "1"};
    private static final String[] ZONE_ECHO = {"-", "off", "0.5", "0.9"};
    private static final String MEGAPHONE = "minecraft:goat_horn";
    /** What {@code /vcd lock} cycles through on the Server tab. */
    private static final String[] SERVER_LOCKS = {"all", "curve,walls,materials", "curve", "none"};

    private static java.util.Properties serverState() {
        LinkProtocol.AdminReply reply = AudioDistancePlugin.LINK.adminReply();
        return reply == null ? null : reply.state();
    }

    /** The value after {@code current} in {@code values}, comparing numbers as numbers. */
    private static String next(String[] values, String current) {
        for (int i = 0; i < values.length; i++) {
            if (same(values[i], current)) {
                return values[(i + 1) % values.length];
            }
        }
        // A value set elsewhere (0.85 in the file): go on to the next step above it
        try {
            double v = Double.parseDouble(current);
            for (String value : values) {
                if (Double.parseDouble(value) > v) {
                    return value;
                }
            }
        } catch (NumberFormatException | NullPointerException ignored) {
            // not a number list
        }
        return values[0];
    }

    private static boolean same(String a, String b) {
        if (a == null || b == null) {
            return a == b;
        }
        try {
            return Math.abs(Double.parseDouble(a) - Double.parseDouble(b)) < 0.005;
        } catch (NumberFormatException e) {
            return a.equalsIgnoreCase(b);
        }
    }

    private Button serverButton(Component label, String tooltip, int x, int y, int w, String command) {
        Button b = Btn.builder(label, btn -> AudioDistancePlugin.LINK.sendAdmin(command)).bounds(x, y, w, 20).build();
        if (tooltip != null) {
            Tip.set(b, tip(tooltip));
        }
        b.active = mayRun(serverState(), command);
        return content(b);
    }

    /** Whether the player may run {@code command} on the server; servers before 2.5.0 send no permissions (yes). */
    private static boolean mayRun(java.util.Properties st, String command) {
        if (st == null) {
            return true;
        }
        String[] a = command.trim().split("\\s+");
        String permission = AdminCommands.permissionFor(a[0], a.length > 1 ? a[1] : "");
        return permission == null || !"false".equals(st.getProperty("allows." + permission));
    }

    /** A toggle: "on" or "off" sent after {@code command}. */
    private Button serverToggle(String key, java.util.Properties st, String property, String fallback, int x, int y, int w,
                                String command) {
        boolean on = "true".equalsIgnoreCase(st.getProperty(property, fallback));
        return serverButton(tr(key, tr(on ? "on" : "off")), key + ".tooltip", x, y, w, command + (on ? " off" : " on"));
    }

    /** A toggle as a cell, placed later by {@link #arrangeCells}. */
    private Cell toggleCell(String key, java.util.Properties st, String property, String fallback, String command) {
        return new Cell(serverToggle(key, st, property, fallback, left, 0, 20, command), null, null,
                wider(tr(key, tr("on")), tr(key, tr("off"))));
    }

    /** A button as a cell, placed later by {@link #arrangeCells}. */
    private Cell buttonCell(Component label, String tooltip, String command) {
        return cell(serverButton(label, tooltip, left, 0, 20, command));
    }

    private static Component presetName(String name) {
        return switch (name == null ? "custom" : name) {
            case "vanilla" -> Txt.translatable(Preset.VANILLA.getTranslationKey());
            case "realistic" -> Txt.translatable(Preset.REALISTIC.getTranslationKey());
            case "clear" -> Txt.translatable(Preset.CLEAR.getTranslationKey());
            case "stealth" -> Txt.translatable(Preset.ATMOSPHERIC.getTranslationKey());
            default -> tr("server.preset.custom");
        };
    }

    private static Component lockedName(String locked) {
        return switch (locked) {
            case "all" -> tr("server.locked.all");
            case "none" -> tr("server.locked.none");
            case "curve" -> tr("server.locked.curve");
            case "curve,walls,materials", "curve,walls" -> tr("server.locked.curve_walls");
            default -> Txt.literal(locked);
        };
    }

    /** Server tab sections the admin has closed; kept while the game runs. Groups and the addon requirement start closed. */
    private static final java.util.Set<String> closedSections = new java.util.HashSet<>(com.kasper.vcdistance.Jv.listOf(
            "groups", "addon", "blocks", "extras", "megaphone", "materials", "myblocks"));

    private static boolean sectionOpen(String id) {
        return !closedSections.contains(id);
    }

    /**
     * A section's title as a button that folds it; a folded section says what it is set to. Returns the y
     * of the section's first row.
     */
    private int sectionHead(String id, String key, Component summary, int y) {
        boolean open = sectionOpen(id);
        Component label = Txt.literal(open ? "▾ " : "▸ ").append(tr(key));
        if (!open && summary != null) {
            label = label.copy().append(Txt.literal("  ·  ")).append(summary);
        }
        content(Btn.builder(label, b -> {
            if (!closedSections.remove(id)) {
                closedSections.add(id);
            }
            rebuild();
        }).bounds(left, y, right - left, 16).tooltip(tip("server.section.fold")).build());
        return y + 20;
    }

    /** A section title, then the section's first row. */
    private int heading(String key, int y) {
        headings.add(new Heading(tr(key), y, right));
        return y + 13;
    }

    /** The plugin's extras, as {@code /vcd extras} names them. */
    private static final String[] EXTRAS = {"radio", "speakers", "eavesdrop", "sculk", "doorway", "integrations"};

    /**
     * A strength in 10% steps: − and + either side of the value (0 = off), {@code key} says what it is. The
     * value in {@code st} is a share (1 = 100%). Still while {@code enabled} is false (what it tunes is off).
     */
    private Cell strengthCell(String key, java.util.Properties st, String property, int maxPct, String command, boolean enabled) {
        int value = (int) Math.round(parse(st.getProperty(property, "0")) * 100.0);
        int down = Math.max(0, (value + 9) / 10 * 10 - 10);
        int up = Math.min(maxPct, value / 10 * 10 + 10);
        Component shown = value == 0 ? tr("off") : Txt.literal(value + "%");
        Button minus = serverButton(Txt.literal("−"), key + ".tooltip", left, 0, 20,
                down == 0 ? command + " off" : command + " " + down + "%");
        minus.active &= enabled && value > 0;
        Button main = serverButton(tr(key, shown), key + ".tooltip", left, 0, 20, command + " " + up + "%");
        main.active &= enabled && value < maxPct;
        Button plus = serverButton(Txt.literal("+"), key + ".tooltip", left, 0, 20, command + " " + up + "%");
        plus.active &= enabled && value < maxPct;
        return new Cell(main, minus, plus, wider(tr(key, tr("off")), tr(key, Txt.literal(maxPct + "%"))));
    }

    /** One of the plugin's extras, on or off. */
    private Cell extraCell(String extra, java.util.Properties st) {
        return toggleCell("server.extras." + extra, st, "server_" + extra, "false", "extras " + extra);
    }

    private void initServer() {
        java.util.Properties st = serverState();
        int w = right - left;
        // Two columns at most: the labels ("Spectators apart: On") are too long for three
        int y = contentTop;
        if (st == null) {
            contentEnd = contentTop + 40;
            return;
        }

        // Profile: how it reaches players, which sound, what they cannot change, whether they need the addon
        String mode = st.getProperty("profile_mode", "off");
        String preset = st.getProperty("profile_preset", "custom");
        String locked = st.getProperty("profile_locked", "all");
        String require = st.getProperty("require_addon", "off");
        y = sectionHead("profile", "server.section.profile", tr("server.mode." + mode), y);
        if (sectionOpen("profile")) {
            y = arrangeCells(java.util.Arrays.asList(
                    buttonCell(tr("server.profile", tr("server.mode." + mode)), "server.profile.tooltip",
                            "profile " + next(SERVER_MODES, mode)),
                    buttonCell(tr("server.preset", presetName(preset)), "server.preset.tooltip",
                            "preset " + next(SERVER_PRESETS, preset)),
                    buttonCell(tr("server.locked", lockedName(locked)), "server.locked.tooltip",
                            "lock " + next(SERVER_LOCKS, locked)),
                    buttonCell(tr("server.require", tr("server.require." + require)), "server.require.tooltip",
                            "require " + next(SERVER_REQUIRE, require)),
                    toggleCell("server.music", st, "music_physics", "true", "effects music")), y, 2);
        }
        y += 4;

        // Walls: − and + in 5% steps either side of the value, and whisper against shout
        int wallsPct = (int) Math.round(parse(st.getProperty("walls_strength", "0")) * 100.0);
        Component wallsShown = wallsPct == 0 ? tr("off") : Txt.literal(wallsPct + "%");
        y = sectionHead("walls", "server.section.walls", wallsShown, y);
        if (sectionOpen("walls")) {
            int down = Math.max(0, (wallsPct + 4) / 5 * 5 - 5);
            int up = Math.min(100, wallsPct / 5 * 5 + 5);
            Button minus = serverButton(Txt.literal("−"), "server.walls.tooltip", left, y, 20,
                    down == 0 ? "walls off" : "walls " + down);
            minus.active &= wallsPct > 0;
            Button walls = serverButton(tr("server.walls", wallsShown), "server.walls.tooltip", left, y, 20, "walls " + up);
            walls.active &= wallsPct < 100;
            Button plus = serverButton(Txt.literal("+"), "server.walls.tooltip", left, y, 20, "walls " + up);
            plus.active &= wallsPct < 100;
            Cell loudness = toggleCell("server.wall_loudness", st, "wall_loudness", "true", "walls loudness");
            loudness.main().active &= wallsPct > 0;
            y = arrangeCells(java.util.Arrays.asList(new Cell(walls, minus, plus,
                    wider(tr("server.walls", tr("off")), tr("server.walls", Txt.literal("100%")))), loudness), y, 2);
        }
        y += 4;

        // What the server does for players who have plain Simple Voice Chat
        String[] forPlain = {"server_walls", "server_effects", "server_air", "server_curve"};
        int plainOn = 0;
        for (String property : forPlain) {
            plainOn += "true".equals(st.getProperty(property)) ? 1 : 0;
        }
        y = sectionHead("addon", "server.section.addon", Txt.literal(plainOn + "/" + forPlain.length), y);
        if (sectionOpen("addon")) {
            boolean effectsOn = "true".equals(st.getProperty("server_effects"));
            y = arrangeCells(java.util.Arrays.asList(
                    toggleCell("server.server_walls", st, "server_walls", "false", "serverwalls"),
                    toggleCell("server.effects", st, "server_effects", "false", "effects"),
                    toggleCell("server.effects.air", st, "server_air", "false", "effects air"),
                    toggleCell("server.effects.curve", st, "server_curve", "false", "effects curve")), y, 2);
            // The strengths only matter while the server adds the effects
            y = arrangeCells(java.util.Arrays.asList(
                    strengthCell("server.effects.water", st, "water_strength", 150, "effects water", effectsOn),
                    strengthCell("server.effects.weather", st, "weather_strength", 150, "effects weather", effectsOn),
                    strengthCell("server.effects.echo", st, "echo_strength", 100, "effects echo", effectsOn),
                    strengthCell("server.effects.wind", st, "wind_strength", 150, "effects wind", effectsOn),
                    strengthCell("server.effects.doppler", st, "doppler_strength", 300, "effects doppler", effectsOn),
                    strengthCell("server.effects.facing", st, "directivity_strength", 150, "effects facing", effectsOn)), y, 2);
        }
        y += 4;

        // Game rules
        String sneak = st.getProperty("sneak_range_multiplier", "1");
        y = sectionHead("rules", "server.section.rules", tr("server.sneak", pct(parse(sneak))), y);
        if (sectionOpen("rules")) {
            y = arrangeCells(java.util.Arrays.asList(
                    buttonCell(tr("server.sneak", pct(parse(sneak))), "server.sneak.tooltip", "rule sneak " + next(SERVER_SNEAK, sneak)),
                    toggleCell("server.dead", st, "dead_players_silent", "false", "rule dead"),
                    toggleCell("server.spectators", st, "spectators_hear_only_spectators", "false", "rule spectators"),
                    toggleCell("server.monitor", st, "allow_monitor", "true", "monitor")), y, 2);
        }
        y += 4;

        // The megaphone: an item that makes the voice carry further, furthest ahead
        String megaphone = st.getProperty("megaphone_item", "");
        boolean megaphoneOn = !megaphone.isEmpty();
        Component megaphoneName = !megaphoneOn ? tr("off")
                : MEGAPHONE.equals(megaphone) ? Txt.translatable("item.minecraft.goat_horn") : Txt.literal(megaphone);
        y = sectionHead("megaphone", "server.section.megaphone", megaphoneName, y);
        if (sectionOpen("megaphone")) {
            Cell item = buttonCell(tr("server.megaphone", megaphoneName), "server.megaphone.tooltip",
                    "rule megaphone " + (megaphoneOn ? "off" : MEGAPHONE));
            Cell sound = toggleCell("server.megaphone_sound", st, "megaphone_sound", "true", "rule megaphone_sound");
            String range = st.getProperty("megaphone_multiplier", "2.5");
            // The file keeps "2.5000"; the button says ×2.5
            String rangeShown = new java.math.BigDecimal(String.valueOf(parse(range))).stripTrailingZeros().toPlainString();
            Cell reach = buttonCell(tr("server.megaphone_range", rangeShown), "server.megaphone_range.tooltip",
                    "rule megaphone_range " + next(SERVER_MEGAPHONE_RANGE, range));
            Cell direction = toggleCell("server.megaphone_direction", st, "megaphone_direction", "true", "rule megaphone_direction");
            sound.main().active &= megaphoneOn;
            reach.main().active &= megaphoneOn;
            direction.main().active &= megaphoneOn;
            y = arrangeCells(java.util.Arrays.asList(item, sound, reach, direction), y, 2);
        }
        y += 4;

        // Rules inside Simple Voice Chat groups
        y = sectionHead("groups", "server.section.groups", null, y);
        if (sectionOpen("groups")) {
            y = arrangeCells(java.util.Arrays.asList(
                    toggleCell("server.group.dead", st, "group_dead_silent", "false", "group dead"),
                    toggleCell("server.group.spectators", st, "group_spectators_apart", "false", "group spectators"),
                    toggleCell("server.group.zones", st, "group_isolated_zones", "false", "group zones"),
                    toggleCell("server.group.open_range", st, "open_group_range", "true", "group open_range")), y, 2);
        }
        y += 4;

        // The plugin's extras: only the Paper/Folia plugin has them
        if ("true".equals(st.getProperty("plugin"))) {
            int extrasOn = 0;
            for (String extra : EXTRAS) {
                extrasOn += "true".equals(st.getProperty("server_" + extra)) ? 1 : 0;
            }
            y = sectionHead("extras", "server.section.extras", Txt.literal(extrasOn + "/" + EXTRAS.length), y);
            if (sectionOpen("extras")) {
                notes.add(new Heading(tr("server.extras.hint"), y, right));
                y += 13;
                // The eavesdrop item: a switch, and how much of the walls' muffling the eavesdropper keeps
                boolean eavesdrop = "true".equals(st.getProperty("server_eavesdrop"));
                String factor = st.getProperty("eavesdrop_factor", "0.3");
                Button tick = serverButton(check(eavesdrop), "server.extras.eavesdrop.tooltip", left, y, 20,
                        "extras eavesdrop " + (eavesdrop ? "off" : "on"));
                Button share = serverButton(eavesdrop ? tr("server.extras.factor", pct(parse(factor)))
                                : tr("server.extras.eavesdrop", tr("off")), "server.extras.factor.tooltip", left, y, 20,
                        "eavesdrop factor " + next(SERVER_EAVESDROP, factor));
                share.active &= eavesdrop;
                y = arrangeCells(java.util.Arrays.asList(extraCell("radio", st), extraCell("speakers", st),
                        new Cell(share, tick, null, wider(tr("server.extras.factor", "100%"), tr("server.extras.eavesdrop", tr("off")))),
                        extraCell("sculk", st), extraCell("doorway", st), extraCell("integrations", st)), y, 2);
            }
            y += 4;
        }

        // Blocks (often from other mods) that count as a material of their own
        BlockRules serverRules = BlockRules.parse(st.getProperty("block_rules"));
        y = sectionHead("blocks", "blocks.section", Txt.literal(String.valueOf(serverRules.size())), y);
        if (sectionOpen("blocks")) {
            y = initBlockRules(y, w, true, st);
        }
        y += 4;

        y = initZones(st, y, w, (w - GAP * 2) / 3);
        y = initLog(st, y + 4, w);
        contentEnd = y;
    }

    /** The latest changes to the settings, who made them, and a button that takes the last one back. */
    private int initLog(java.util.Properties st, int y, int w) {
        boolean any = st.getProperty("log.0") != null;
        int undo = (int) parse(st.getProperty("undo", "0"));
        if (!any && undo <= 0) {
            return y;
        }
        int undoW = Math.min(w / 3, this.font.width(tr("server.log.undo")) + 16);
        int openW = Math.min(w / 3, this.font.width(tr("server.log.open")) + 16);
        int buttons = openW + (undo > 0 ? undoW + GAP : 0);
        headings.add(new Heading(tr("server.section.log"), y + 6, right - buttons - 8));
        Button open = content(Btn.builder(tr("server.log.open"), btn -> openScreen(newLogScreen(this)))
                .bounds(right - openW, y, openW, 20).tooltip(tip("server.log.open.tooltip")).build());
        open.active = mayRun(st, "log");
        if (undo > 0) {
            serverButton(tr("server.log.undo"), "server.log.undo.tooltip", right - openW - GAP - undoW, y, undoW, "undo");
        }
        y += ROW;
        java.time.format.DateTimeFormatter time = java.time.format.DateTimeFormatter.ofPattern("dd.MM HH:mm")
                .withZone(java.time.ZoneId.systemDefault());
        for (int i = 0; st.getProperty("log." + i) != null; i++) {
            String[] e = st.getProperty("log." + i).split("\\|", 4);
            if (e.length < 4) {
                continue;
            }
            String when;
            try {
                when = time.format(java.time.Instant.parse(e[0]));
            } catch (RuntimeException ex) {
                when = "";
            }
            Component who = "@console".equals(e[1]) ? tr("server.log.console") : Txt.literal(e[1]);
            Component line = Txt.literal(when + "  ").append(who).append(Txt.literal("  "))
                    .append("true".equals(e[2]) ? tr("server.log.undone", e[3]) : Txt.literal(e[3]));
            notes.add(new Heading(line, y, right));
            y += 11;
        }
        return y + 4;
    }

    /** Zones: a list to pick from, and the picked zone's settings right under it. */
    private int initZones(java.util.Properties st, int y, int w, int third) {
        List<String[]> zones = new ArrayList<>();
        for (int i = 0; st.getProperty("zone." + i) != null; i++) {
            String[] z = st.getProperty("zone." + i).split("\\|", -1);
            if (z.length >= 11) {
                zones.add(z);
            }
        }
        int used = zones.size() + 1;
        java.util.Set<String> names = new java.util.HashSet<>();
        for (String[] z : zones) {
            names.add(z[1]);
        }
        while (names.contains("zone-" + used)) {
            used++;
        }
        // The title, then whether zone names show in the action bar, then a new zone where you stand
        Component create = tr("server.zone.create");
        int createW = this.font.width(create) + 16;
        boolean noticesOn = "true".equalsIgnoreCase(st.getProperty("zone_notices", "true"));
        Component notices = tr("server.notices", tr(noticesOn ? "on" : "off"));
        int noticesW = this.font.width(wider(tr("server.notices", tr("on")), tr("server.notices", tr("off")))) + 16;
        Button noticesButton = serverButton(notices, "server.notices.tooltip", left, y, noticesW,
                "notices " + (noticesOn ? "off" : "on"));
        Button createButton = serverButton(create, "server.zone.create.tooltip", left, y, createW,
                "zone create zone-" + used + " 8");
        if (this.font.width(tr("server.zones")) + 40 + noticesW + GAP + createW <= w) {
            headings.add(new Heading(tr("server.zones"), y + 6, right - createW - noticesW - GAP - 8));
            place(noticesButton, right - createW - GAP - noticesW, y, noticesW);
            place(createButton, right - createW, y, createW);
            y += ROW;
        } else {
            y = arrange(java.util.Arrays.asList(noticesButton, createButton), heading("server.zones", y), 2);
        }
        // A box between two corners: where you stand and where you look
        if (mayRun(st, "zone pos1")) {
            y = arrange(java.util.Arrays.asList(
                    serverButton(tr("server.zone.pos1"), "server.zone.pos1.tooltip", left, y, third, "zone pos1"),
                    serverButton(tr("server.zone.pos2"), "server.zone.pos2.tooltip", left, y, third, "zone pos2 look"),
                    serverButton(tr("server.zone.create_corners"), "server.zone.create_corners.tooltip", left, y, third,
                            "zone create zone-" + used)), y, 3);
        }
        if (zones.isEmpty()) {
            noZonesY = y + 2;
            return y + 14;
        }

        LinkProtocol.ServerProfile profile = AudioDistancePlugin.LINK.profile();
        String here = profile == null ? null : profile.zone();
        int x2 = left + third + GAP;
        int x3 = right - third;
        for (String[] z : zones) {
            String name = z[1];
            // Commands name claims "claim:steve" (a player may share a world's name)
            String ref = "claim".equals(z[0]) ? "claim:" + name : name;
            boolean picked = name.equals(selectedZone);
            Component label = zoneLabel(z);
            if (name.equals(here)) {
                label = Txt.empty().append(label).append(Txt.literal(" · ")).append(tr("server.zone.here"));
            }
            Component line = Txt.literal(picked ? "▾ " : "▸ ").append(label);
            Component shownLine = fit(this.font::width, line, w - 8);
            Button zoneButton = content(Btn.builder(shownLine, btn -> {
                selectedZone = name.equals(selectedZone) ? null : name;
                confirmDelete = null;
                rebuild();
            }).bounds(left, y, w, 20).build());
            if (shownLine != line) {
                Tip.set(zoneButton, Tip.create(label));
            }
            y += 22;
            if (!picked) {
                continue;
            }
            List<AbstractWidget> zoneRow = new ArrayList<>();
            zoneRow.add(serverButton(tr("server.zone.range", "-".equals(z[6]) ? tr("server.default") : Txt.literal("×" + z[6])),
                    "server.zone.range.tooltip", left, y, third,
                    "zone set " + ref + " range_multiplier " + zoneValue(next(ZONE_RANGE, z[6]))));
            zoneRow.add(serverButton(tr("server.zone.walls", "-".equals(z[7]) ? tr("server.default") : Txt.literal(pct(parse(z[7])))),
                    "server.zone.walls.tooltip", x2, y, third,
                    "zone set " + ref + " walls " + zoneValue(next(ZONE_WALLS, z[7]))));
            zoneRow.add(serverButton(tr("server.zone.echo", "-".equals(z[8]) ? tr("server.default")
                            : "off".equals(z[8]) ? tr("off") : Txt.literal(pct(parse(z[8])))),
                    "server.zone.echo.tooltip", x3, y, third,
                    "zone set " + ref + " echo " + zoneValue(next(ZONE_ECHO, z[8]))));
            boolean isolated = "true".equalsIgnoreCase(z[9]);
            zoneRow.add(serverButton(tr("server.zone.isolated", tr(isolated ? "on" : "off")), "server.zone.isolated.tooltip",
                    left, y, third, "zone set " + ref + " isolated " + (isolated ? "off" : "on")));
            // Only a box has borders to draw
            Button show = serverButton(tr("server.zone.show"), "server.zone.show.tooltip", x2, y, third, "zone show " + ref);
            show.active = "box".equals(z[0]);
            zoneRow.add(show);
            boolean confirm = name.equals(confirmDelete);
            zoneRow.add(content(Btn.builder(tr(confirm ? "server.zone.delete.confirm" : "server.zone.delete"), btn -> {
                if (name.equals(confirmDelete)) {
                    confirmDelete = null;
                    selectedZone = null;
                    AudioDistancePlugin.LINK.sendAdmin("zone delete " + ref + " confirm");
                } else {
                    confirmDelete = name;
                    rebuild();
                }
            }).bounds(x3, y, third, 20).tooltip(tip("server.zone.delete.tooltip")).build()));
            zoneRow.get(zoneRow.size() - 1).active = mayRun(st, "zone delete");
            y = arrange(zoneRow, y, 3);
            if ("box".equals(z[0])) {
                // Go there, and a new name
                Button tp = serverButton(tr("server.zone.tp"), "server.zone.tp.tooltip", left, y, third, "zone tp " + ref);
                EditBox field = content(new EditBox(this.font, x2, y, third, 20, tr("server.zone.rename")));
                field.setMaxLength(32);
                field.setValue(name);
                Tip.set(field, tip("server.zone.rename.tooltip"));
                Button rename = content(Btn.builder(tr("server.zone.rename"), btn -> {
                    String to = field.getValue().trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_\\-]", "");
                    if (!to.isEmpty() && !to.equals(name)) {
                        selectedZone = to;
                        AudioDistancePlugin.LINK.sendAdmin("zone rename " + ref + " " + to);
                    }
                }).bounds(x3, y, third, 20).tooltip(tip("server.zone.rename.tooltip")).build());
                rename.active = mayRun(st, "zone rename");
                field.active = rename.active;
                y = arrange(java.util.Arrays.asList(tp, field, rename), y, 3);
            }
            y += 4;
        }
        return y;
    }

    private static String zoneValue(String v) {
        return "-".equals(v) ? "default" : v;
    }

    private static double parse(String v) {
        try {
            return Double.parseDouble(v);
        } catch (NumberFormatException | NullPointerException e) {
            return 0.0;
        }
    }

    /** "Box stage · range ×2 · isolated" for the zone list. */
    private static Component zoneLabel(String[] z) {
        List<Component> parts = new ArrayList<>();
        if (!"-".equals(z[6])) {
            parts.add(tr("server.zone.range", Txt.literal("×" + z[6])));
        }
        if (!"-".equals(z[4])) {
            parts.add(tr("server.zone.voice", blocks(parse(z[4]))));
        }
        if (!"-".equals(z[7])) {
            parts.add(tr("server.zone.walls", Txt.literal(pct(parse(z[7])))));
        }
        if (!"-".equals(z[8])) {
            parts.add(tr("server.zone.echo", "off".equals(z[8]) ? tr("off") : Txt.literal(pct(parse(z[8])))));
        }
        if ("true".equalsIgnoreCase(z[9])) {
            parts.add(tr("server.zone.isolated_short"));
        }
        if (!"-".equals(z[3])) {
            parts.add(presetName(z[3]));
        }
        Component label = Txt.empty().append(tr("server.kind." + z[0])).append(Txt.literal(" " + z[1]));
        for (Component p : parts) {
            label = Txt.empty().append(label).append(Txt.literal(" · ")).append(p);
        }
        return label;
    }

    private void paintServer(Canvas c) {
        LinkProtocol.AdminReply reply = AudioDistancePlugin.LINK.adminReply();
        if (reply == null) {
            c.centered(tr("server.loading"), (left + right) / 2, contentTop + 16, Palette.TEXT_DIM);
            return;
        }
        if (noZonesY >= 0) {
            c.text(fit(c, tr("server.zones.none"), right - left), left + 1, noZonesY, Palette.TEXT_MUTED);
        }
    }

    /** Section titles with a rule after them, on every tab. */
    private void paintHeadings(Canvas c) {
        for (Heading h : headings) {
            c.text(h.text(), left + 1, h.y(), Palette.ACCENT_LINE);
            int lineX = left + c.width(h.text()) + 8;
            if (lineX < h.lineEnd()) {
                c.hLine(lineX, h.lineEnd(), h.y() + 4, Palette.PANEL_BORDER);
            }
        }
    }

    /** The muted lines and the block ids of the lists (the Server tab and the custom blocks of the Walls tab). */
    private void paintNotes(Canvas c) {
        for (Heading n : notes) {
            c.text(fit(c, n.text(), right - left - 2), left + 1, n.y() + 1, Palette.TEXT_MUTED);
        }
        for (Heading label : ruleLabels) {
            c.text(fit(c, label.text(), label.lineEnd() - left - 2), left + 1, label.y() - 1, Palette.TEXT);
        }
    }

    /** The server's answer to the last change ("Saved ..."), or a hint, left of Done in the footer. */
    private void paintServerStatus(Canvas c) {
        LinkProtocol.AdminReply reply = AudioDistancePlugin.LINK.adminReply();
        java.util.List<String> lines = reply == null ? com.kasper.vcdistance.Jv.listOf() : reply.lines();
        Component status = lines.isEmpty() || lines.get(0).startsWith("Voice Physics")
                ? tr("server.hint") : Txt.literal(lines.get(lines.size() - 1));
        int w = right - left;
        int doneW = (w - GAP * 3) / 4;
        // Two lines when it does not fit in one: the footer is 20 high
        int lines2 = wrap(status, w - doneW - GAP - 2, 2, c::width).size();
        paragraph(c, status, left + 1, footerY + (lines2 > 1 ? 1 : 6), w - doneW - GAP - 2, 2, Palette.TEXT_MUTED, false);
    }

    // =========================================================================
    // Profile code
    // =========================================================================

    private void copyCode() {
        try {
            writeClipboard(ProfileCode.encode(shown()));
            showCodeFeedback("code.copied", null);
        } catch (Throwable t) {
            DistanceConfig.LOGGER.debug("Could not copy the profile code: {}", t.toString());
            showCodeFeedback("code.failed", null);
        }
    }

    private void pasteCode() {
        String text;
        try {
            text = readClipboard();
        } catch (Throwable t) {
            text = "";
        }
        if (ProfileCode.decode(text, config)) {
            config.setChosenPreset(null, 0.0);
            showCodeFeedback(null, "code.pasted");
            rebuild();
        } else {
            showCodeFeedback(null, "code.invalid");
        }
    }

    private void showCodeFeedback(String copy, String paste) {
        copyFeedback = copy;
        pasteFeedback = paste;
        codeFeedbackTicks = 40;
        if (copyButton != null) {
            copyButton.setMessage(tr(copy != null ? copy : "code.copy"));
        }
        if (pasteButton != null) {
            pasteButton.setMessage(tr(paste != null ? paste : "code.paste"));
        }
    }

    // =========================================================================
    // Walk-away preview
    // =========================================================================

    private void togglePreview() {
        if (previewStep >= 0) {
            stopPreview();
            return;
        }
        previewStep = 0;
        previewTicks = 0;
        playPreviewStep();
        if (listenButton != null) {
            listenButton.setMessage(tr("listen.stop"));
        }
    }

    private void stopPreview() {
        previewStep = -1;
        if (listenButton != null) {
            listenButton.setMessage(tr("listen"));
        }
    }

    private void playPreviewStep() {
        DistanceConfig shown = shown();
        double gain = AudioPhysics.calculateGain(PREVIEW_STEPS[previewStep], shown.getModel(),
                shown.getAttenuationFactor(), shown.getMinVolumeFraction(), shown.getOpenalReferenceRatio());
        if (gain > 0.005) {
            try {
                playPreview((float) gain);
            } catch (Throwable t) {
                DistanceConfig.LOGGER.debug("Preview sound failed: {}", t.toString());
            }
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (logRequested) {
            logRequested = false;
            if (AudioDistancePlugin.LINK.isAdmin()) {
                // Back leaves the settings too: the log was asked for, not the settings
                openScreen(newLogScreen(parent));
                return;
            }
        }
        if (tab == Tab.SERVER && AudioDistancePlugin.LINK.adminReplyCount() != seenAdminReplies) {
            seenAdminReplies = AudioDistancePlugin.LINK.adminReplyCount();
            rebuild();
        }
        if (codeFeedbackTicks > 0 && --codeFeedbackTicks == 0) {
            showCodeFeedback(null, null);
            codeFeedbackTicks = 0;
        }
        if (previewStep < 0) {
            return;
        }
        if (++previewTicks >= PREVIEW_STEP_TICKS) {
            previewTicks = 0;
            previewStep++;
            if (previewStep >= PREVIEW_STEPS.length) {
                stopPreview();
            } else {
                playPreviewStep();
            }
        }
    }

    private void switchTab(Tab t) {
        previewStep = -1;
        if (t != tab) {
            scroll = 0;
        }
        tab = t;
        lastTab = t;
        confirmDelete = null;
        blockMessage = null;
        if (t == Tab.SERVER) {
            // Fresh settings from the server; the tab fills in when the reply arrives
            AudioDistancePlugin.LINK.sendAdmin("status");
        }
        rebuild();
    }

    private void rebuild() {
        clearWidgets();
        init();
    }

    // =========================================================================
    // Closing
    // =========================================================================

    private void cancel() {
        config.copyFrom(snapshot);
        config.copyInterfaceFrom(snapshot);
        openScreen(parent);
    }

    private void saveAndClose() {
        config.save();
        openScreen(parent);
    }

    @Override
    public void onClose() {
        // Esc keeps the changes, like vanilla option screens
        saveAndClose();
    }

    // =========================================================================
    // Painting
    // =========================================================================

    /** Draws everything that is not a widget. Called by the version subclass after the widgets. */
    protected void paint(Canvas c, int mouseX, int mouseY) {
        Palette.useColorblind(config.isColorblind());
        if (serverChip) {
            c.text(this.title, left, 8, Palette.TEXT);
            if (AudioDistancePlugin.LINK.isEnforced()) {
                boolean lockedHere = !lockedWidgets.isEmpty() || tab == Tab.MONITOR || tab == Tab.SERVER;
                c.right(tr(lockedHere ? "server.enforced" : "server.enforced.free"), right, 8,
                        lockedHere ? Palette.WARN : Palette.TEXT_MUTED);
            }
        } else {
            c.centered(this.title, this.width / 2, 8, Palette.TEXT);
        }
        // The open tab and the preset that matches the sound: framed and underlined
        if (activeTabButton != null) {
            mark(c, activeTabButton);
        }
        for (int i = 0; i < presetButtons.size(); i++) {
            Button b = presetButtons.get(i);
            if (Mc.visible(b) && presetOrder.get(i).matches(shown(), AudioDistancePlugin.getServerMaxDistance())) {
                mark(c, b);
            }
        }

        // The scrolling band: content coordinates, cut at the band's edges
        Canvas band = new ScrollCanvas(c, scroll, viewTop, viewBottom);
        boolean inBand = mouseY >= viewTop && mouseY < viewBottom;
        int my = inBand ? mouseY + scroll : Integer.MIN_VALUE / 2;
        switch (tab) {
            case DISTANCE -> paintDistance(band, mouseX, my);
            case WALLS -> paintWalls(band);
            case EFFECTS -> paintEffects(band);
            case HUD -> paintHud(band);
            case MONITOR -> paintMonitor(band, mouseX, my);
            case SERVER -> paintServer(band);
        }
        paintHeadings(band);
        paintNotes(band);
        for (Button b : chosenButtons) {
            if (Mc.visible(b)) {
                mark(c, b);
            }
        }
        // A square switch has no room for the padlock; the slider beside it shows one
        for (AbstractWidget widget : lockedWidgets) {
            if (Mc.visible(widget) && widget.getWidth() > 24) {
                lockIcon(c, Mc.x(widget) + widget.getWidth() - 11, Mc.y(widget) + (widget.getHeight() - 8) / 2);
            }
        }
        if (maxScroll > 0) {
            paintScrollbar(c);
        }
        if (tab == Tab.SERVER) {
            paintServerStatus(c);
        }
    }

    private static void mark(Canvas c, AbstractWidget b) {
        int x1 = Mc.x(b);
        int y1 = Mc.y(b);
        int x2 = x1 + b.getWidth();
        int y2 = y1 + b.getHeight();
        c.frame(x1 - 1, y1 - 1, x2 + 1, y2 + 1, 0x00000000, Palette.withAlpha(Palette.ACCENT, 0xC0));
        c.fill(x1 + 2, y2 + 1, x2 - 2, y2 + 3, Palette.ACCENT);
    }

    /** A small padlock on a control the server locks. */
    private static void lockIcon(Canvas c, int x, int y) {
        int color = Palette.WARN;
        c.fill(x + 2, y, x + 5, y + 1, color);
        c.fill(x + 1, y + 1, x + 2, y + 3, color);
        c.fill(x + 5, y + 1, x + 6, y + 3, color);
        c.fill(x, y + 3, x + 7, y + 8, color);
        c.fill(x + 3, y + 5, x + 4, y + 7, 0xFF000000);
    }

    /** A thin bar right of the content: where the visible band is in the whole tab. */
    private void paintScrollbar(Canvas c) {
        int x = Math.min(this.width - 3, right + 3);
        int trackH = viewBottom - viewTop;
        int total = trackH + maxScroll;
        int thumbH = Math.max(16, trackH * trackH / total);
        int thumbY = viewTop + (int) Math.round((double) (trackH - thumbH) * scroll / maxScroll);
        c.fill(x, viewTop, x + 2, viewBottom, 0x30FFFFFF);
        c.fill(x, thumbY, x + 2, thumbY + thumbH, Palette.withAlpha(Palette.TEXT, 0xB0));
    }

    // ---- Distance -----------------------------------------------------------

    private void paintDistance(Canvas c, int mouseX, int mouseY) {
        int x1 = left;
        int x2 = right;
        int headerY = graphHeaderY + 3;
        int y1 = graphTop;
        int y2 = graphBottom;

        double maxDist = AudioDistancePlugin.getServerMaxDistance();
        DistanceConfig shown = shown();
        AttenuationModel model = shown.getModel();
        double rolloff = shown.getAttenuationFactor();
        double floor = shown.getMinVolumeFraction();
        double ref = shown.getOpenalReferenceRatio();

        // Header: plain-language summary + legend. Every curve ends at the edge volume, so the
        // summary names the loudness halfway through the fade, where the curves differ.
        double middle = ref + (1.0 - ref) / 2.0;
        Component summary = rolloff <= 0.001
                ? tr("summary.flat", blocks(maxDist))
                : tr("summary.curve", blocks(ref * maxDist), pct(AudioPhysics.calculateGain(middle, model, rolloff, floor, ref)), blocks(middle * maxDist));
        Component voice = tr("legend.voice");
        Component whisper = tr("legend.whisper");
        int legendW = c.width(voice) + c.width(whisper) + 36;
        int headRight = listenButton != null ? Mc.x(listenButton) - 8 : x2;
        boolean legend = c.width(summary) + legendW + 14 <= headRight - x1;
        c.text(fit(c, summary, (legend ? headRight - legendW : headRight) - x1 - 2), x1 + 1, headerY, Palette.TEXT_DIM);
        if (legend) {
            int lx = headRight - c.width(whisper);
            c.text(whisper, lx, headerY, Palette.TEXT_DIM);
            c.dashedHLine(lx - 12, lx - 3, headerY + 4, 2, Palette.WHISPER);
            lx -= 16 + c.width(voice);
            c.text(voice, lx, headerY, Palette.TEXT_DIM);
            c.fill(lx - 12, headerY + 3, lx - 3, headerY + 5, Palette.ACCENT_LINE);
        }

        c.frame(x1, y1, x2, y2, Palette.PANEL, Palette.PANEL_BORDER);
        // Volume scale on the left, distance scale along the bottom
        int scaleW = c.width(Txt.literal("100%")) + 4;
        int px1 = x1 + 4 + scaleW;
        int px2 = x2 - 8;
        int py1 = y1 + 8;
        int py2 = y2 - 13;
        int pw = px2 - px1;
        int ph = py2 - py1;
        if (pw < 40 || ph < 14) {
            return;
        }

        for (int i = 1; i <= 4; i++) {
            int gy = py2 - ph * i / 4;
            if (i < 4) {
                c.hLine(px1, px2, gy, Palette.GRID);
                c.vLine(px1 + pw * i / 4, py1, py2, Palette.GRID);
            }
            if (i % 2 == 0 || ph >= 60) {
                c.right(Txt.literal((25 * i) + "%"), px1 - 3, gy - 3, Palette.TEXT_MUTED);
            }
        }
        // Full-volume zone: shaded, with its edge marked
        int refX = px1 + (int) Math.round(ref * pw);
        c.fill(px1, py1, refX, py2, Palette.ACCENT_ZONE);
        if (ref > 0.0 && refX < px2) {
            c.dashedVLine(refX, py1, py2, 2, Palette.withAlpha(Palette.ACCENT, 0x70));
        }
        c.hLine(px1, px2 + 1, py2, Palette.PANEL_BORDER);

        // Voice curve: filled area + line
        int prevY = -1;
        for (int i = 0; i <= pw; i++) {
            double g = AudioPhysics.calculateGain((double) i / pw, model, rolloff, floor, ref);
            int y = py2 - (int) Math.round(g * ph);
            int x = px1 + i;
            if (i < pw) {
                c.fill(x, y, x + 1, py2, Palette.ACCENT_AREA);
            }
            int top = prevY < 0 ? y : Math.min(prevY, y);
            int bottom = prevY < 0 ? y : Math.max(prevY, y);
            c.fill(x, top, x + 1, bottom + 1, Palette.ACCENT_LINE);
            prevY = y;
        }

        // Whisper curve over the whisper range, dashed along its length so steep parts stay dashed too
        double whisperRolloff = AudioDistancePlugin.effectiveRolloff(true);
        int whisperEnd = Math.max(1, (int) Math.round(AudioDistancePlugin.LINK.whisperShare() * pw));
        prevY = -1;
        int run = 0;
        for (int i = 0; i <= whisperEnd; i++) {
            double g = AudioPhysics.calculateGain((double) i / whisperEnd, model, whisperRolloff, floor, ref);
            int y = py2 - (int) Math.round(g * ph);
            int x = px1 + i;
            int from = prevY < 0 ? y : prevY;
            int dir = y >= from ? 1 : -1;
            for (int yy = from; ; yy += dir) {
                if ((run++ / 4) % 2 == 0) {
                    c.fill(x, yy, x + 1, yy + 1, Palette.WHISPER);
                }
                if (yy == y) {
                    break;
                }
            }
            prevY = y;
        }
        // Where the whisper range ends, on the distance scale
        c.fill(px1 + whisperEnd, py2 + 1, px1 + whisperEnd + 1, py2 + 4, Palette.WHISPER);

        // Walk-away preview: where the voice is now
        if (previewStep >= 0) {
            double f = PREVIEW_STEPS[previewStep];
            double g = AudioPhysics.calculateGain(f, model, rolloff, floor, ref);
            int sx = px1 + (int) Math.round(f * pw);
            int sy = py2 - (int) Math.round(g * ph);
            c.vLine(sx, py1, py2, Palette.withAlpha(Palette.ACCENT, 0xA0));
            c.fill(sx - 2, sy - 2, sx + 3, sy + 3, 0xFF000000);
            c.fill(sx - 1, sy - 1, sx + 2, sy + 2, Palette.ACCENT_LINE);
            badge(c, tr("listen.at", blocks(f * maxDist), pct(g)), sx, sy - 17 >= y1 + 2 ? sy - 17 : sy + 5);
        }

        if (floor > 0.0) {
            int fy = py2 - (int) Math.round(floor * ph);
            c.dashedHLine(px1, px2, fy, 3, Palette.withAlpha(Palette.FLOOR, 0xB0));
            Component label = tr("floor_label", pct(floor));
            c.text(label, px2 - c.width(label) - 2, Math.max(py1, fy - 10), Palette.FLOOR);
        }

        // Axis in blocks; a middle mark that would run into the last label is left out
        Component lastMark = tr("blocks", blocks(maxDist));
        int lastLeft = px2 + 1 - c.width(lastMark);
        for (int i = 0; i <= 4; i++) {
            int x = px1 + pw * i / 4;
            int ly = py2 + 3;
            if (i == 0) {
                c.text(Txt.literal("0"), x, ly, Palette.TEXT_MUTED);
            } else if (i == 4) {
                c.right(lastMark, x + 1, ly, Palette.TEXT_MUTED);
            } else {
                Component mark = Txt.literal(blocks(maxDist * i / 4.0));
                if (x + (c.width(mark) + 1) / 2 + 4 <= lastLeft) {
                    c.centered(mark, x, ly, Palette.TEXT_MUTED);
                }
            }
        }

        // People you hear right now, as dots on the curve
        SpeakerRegistry.Speaker hovered = null;
        int hoverX = 0;
        int hoverY = 0;
        List<SpeakerRegistry.Speaker> dots = AudioDistancePlugin.LINK.isMonitorAllowed()
                ? AudioDistancePlugin.SPEAKERS.active(System.nanoTime()) : com.kasper.vcdistance.Jv.listOf();
        for (SpeakerRegistry.Speaker s : dots) {
            if (s.getDistance() < 0.0) {
                continue;
            }
            double f = Math.min(1.0, s.getDistance() / maxDist);
            double g = AudioDistancePlugin.curveGain(s.getDistance(), s.getMaxDistance(), s.isWhispering());
            int sx = px1 + (int) Math.round(f * pw);
            int sy = py2 - (int) Math.round(g * ph);
            int color = s.isWhispering() ? Palette.WHISPER
                    : (s.getFilter().getDisplayLossDb() > 1.0F ? Palette.MUFFLED : Palette.TEXT);
            c.fill(sx - 2, sy - 2, sx + 3, sy + 3, 0xFF000000);
            c.fill(sx - 1, sy - 1, sx + 2, sy + 2, color);
            if (Math.abs(mouseX - sx) <= 4 && Math.abs(mouseY - sy) <= 4) {
                hovered = s;
                hoverX = sx;
                hoverY = sy;
            }
        }

        if (hovered != null) {
            double g = AudioDistancePlugin.curveGain(hovered.getDistance(), hovered.getMaxDistance(), hovered.isWhispering());
            badge(c, tr("inspect.speaker", speakerName(hovered), blocks(hovered.getDistance()), pct(g)),
                    hoverX, hoverY - 17 >= y1 + 2 ? hoverY - 17 : hoverY + 5);
        } else if (mouseX >= px1 && mouseX <= px2 && mouseY >= py1 && mouseY <= py2) {
            double f = (double) (mouseX - px1) / pw;
            double g = AudioPhysics.calculateGain(f, model, rolloff, floor, ref);
            int gy = py2 - (int) Math.round(g * ph);
            c.vLine(mouseX, py1, py2, 0x66FFFFFF);
            c.fill(mouseX - 1, gy - 1, mouseX + 2, gy + 2, 0xFFFFFFFF);
            int badgeY = gy - 17 >= y1 + 2 ? gy - 17 : Math.min(py2 - 12, gy + 5);
            badge(c, tr("inspect", blocks(f * maxDist), pct(g)), mouseX, badgeY);
        }
    }

    // ---- Walls --------------------------------------------------------------

    /**
     * A note above a panel when Sound Physics Remastered does the job (or the player chose ours over
     * it), or this build cannot.
     */
    private void paintStatusBanner(Canvas c, String soundPhysicsKey) {
        if (!hasStatusBanner()) {
            return;
        }
        AudioDistancePlugin.OcclusionStatus status = AudioDistancePlugin.occlusionStatus();
        String key = status == AudioDistancePlugin.OcclusionStatus.SOUND_PHYSICS ? soundPhysicsKey
                : status == AudioDistancePlugin.OcclusionStatus.UNAVAILABLE ? "status.unavailable"
                : "status.sound_physics_override";
        // Ours over Sound Physics is a choice, not a warning
        int tone = key.equals("status.sound_physics_override") ? Palette.ACCENT : Palette.WARN;
        int y = statusY;
        int textW = right - left - 12 - (soundPhysicsToggleShown() ? soundPhysicsToggleWidth() + 6 : 0);
        c.frame(left, y, right, y + 26, Palette.withAlpha(tone, 0x30), Palette.withAlpha(tone, 0x90));
        c.text(fit(c, tr(key), textW), left + 6, y + 4, tone);
        c.text(fit(c, tr(key + ".detail"), textW), left + 6, y + 14, Palette.TEXT_DIM);
    }

    private void paintWalls(Canvas c) {
        paintStatusBanner(c, "status.sound_physics");
        DistanceConfig shown = shown();
        boolean on = shown.isOcclusionEnabled();
        int y = panelTop;
        c.frame(left, y, right, panelBottom, Palette.PANEL, Palette.PANEL_BORDER);
        Component header = on ? tr("walls.preview") : tr("walls.preview_off");
        c.text(fit(c, header, right - left - 12), left + 6, y + 5, on ? Palette.TEXT_DIM : Palette.TEXT_MUTED);

        int labelW = 0;
        int levelW = 0;
        for (Example e : EXAMPLES) {
            labelW = Math.max(labelW, c.width(tr("walls.example." + e.key)));
        }
        for (String level : WALL_LEVELS) {
            levelW = Math.max(levelW, c.width(tr(level)));
        }
        labelW = Math.min(labelW, (right - left) * 2 / 5);
        levelW = Math.min(levelW + 4, (right - left) / 3);
        int barX1 = left + 8 + labelW + 8;
        int barX2 = right - 8 - levelW;
        if (barX2 - barX1 < 30) {
            barX2 = right - 8;
            levelW = 0;
        }

        double strength = shown.getOcclusionStrength();
        int rowY = y + 20;
        for (Example e : EXAMPLES) {
            double thickness = e.blocks * shown.getMaterialWeight(e.material);
            double muffle = OcclusionModel.muffle(thickness, strength);
            double loss = OcclusionModel.lossDb(thickness, strength);
            double gain = OcclusionModel.dbToGain(-loss);
            int alpha = on ? 0xFF : 0x70;

            c.text(fit(c, tr("walls.example." + e.key), labelW), left + 8, rowY, Palette.withAlpha(Palette.TEXT, alpha));
            c.fill(barX1, rowY + 1, barX2, rowY + 8, 0x22FFFFFF);
            int filled = barX1 + (int) Math.round(gain * (barX2 - barX1));
            c.fill(barX1, rowY + 1, filled, rowY + 8, Palette.withAlpha(Palette.mix(Palette.ACCENT, Palette.MUFFLED, muffle), alpha));
            if (levelW > 0) {
                c.right(fit(c, tr(wallLevel(loss)), levelW - 4), right - 8, rowY, Palette.withAlpha(Palette.TEXT_DIM, alpha));
            }
            rowY += 14;
        }
        paragraph(c, tr("walls.hint"), left + 8, panelBottom - 4 - wallsHintLines * 10, right - left - 16, 2,
                Palette.TEXT_MUTED, false);

        if (materialsHintY >= 0) {
            paragraph(c, tr("materials.hint_other"), left + 1, materialsHintY, right - left, 2, Palette.TEXT_MUTED, false);
        }
    }

    /** How a voice sounds behind a wall that takes {@code lossDb} away, in words. */
    private static final String[] WALL_LEVELS = {"walls.level.clear", "walls.level.slight", "walls.level.muffled",
            "walls.level.strong", "walls.level.faint"};

    private static String wallLevel(double lossDb) {
        if (lossDb < 1.5) {
            return WALL_LEVELS[0];
        }
        if (lossDb < 5.0) {
            return WALL_LEVELS[1];
        }
        if (lossDb < 10.0) {
            return WALL_LEVELS[2];
        }
        return lossDb < 18.0 ? WALL_LEVELS[3] : WALL_LEVELS[4];
    }

    // ---- Effects ------------------------------------------------------------

    /** What the surroundings do to voices right now. */
    private void paintEffects(Canvas c) {
        paintStatusBanner(c, "effects.sound_physics");
        AudioDistancePlugin.OcclusionStatus status = AudioDistancePlugin.occlusionStatus();
        int y = panelTop;
        int bottom = panelBottom;
        c.frame(left, y, right, bottom, Palette.PANEL, Palette.PANEL_BORDER);
        int x = left + 8;
        int w = right - left - 16;
        if (!inWorld()) {
            c.centered(tr("effects.no_world"), (left + right) / 2, (y + bottom) / 2 - 4, Palette.TEXT_DIM);
            return;
        }
        DistanceConfig shown = shown();
        ListenerEnvironment env = AudioDistancePlugin.ENVIRONMENT;
        c.text(tr("effects.now"), x, y + 5, Palette.TEXT_DIM);
        int rowY = y + 20;

        // Echo: what kind of place you are in and what it does to voices
        RoomEstimate room = env.room();
        boolean reverbOn = shown.isReverbEnabled() && status != AudioDistancePlugin.OcclusionStatus.SOUND_PHYSICS;
        double level = (room.wet() > 0.0 ? room.wet() : room.echoes().loudest()) * shown.getReverbStrength();
        c.text(fit(c, Txt.translatable(room.kind().getTranslationKey()), w), x, rowY,
                reverbOn && room.isAudible() ? Palette.TEXT : Palette.TEXT_MUTED);
        rowY += 12;
        Component detail = null;
        if (!room.echoes().isEmpty()) {
            detail = tr("effects.room.repeat", String.format(Locale.ROOT, "%.2f", room.echoes().delays()[0]));
        } else if (room.wet() > 0.0) {
            detail = tr("effects.room.detail", String.format(Locale.ROOT, "%.1f", room.decaySeconds()), blocks(room.meanFree()));
        }
        if (detail != null) {
            c.text(fit(c, detail, w), x, rowY, Palette.TEXT_DIM);
            rowY += 12;
        }
        int barRight = right - 8 - c.width(Txt.literal("100%")) - 4;
        c.fill(x, rowY + 1, barRight, rowY + 7, 0x22FFFFFF);
        c.fill(x, rowY + 1, x + (int) Math.round(Math.min(1.0, reverbOn ? level : 0.0) * (barRight - x)), rowY + 7,
                Palette.withAlpha(Palette.ACCENT, reverbOn ? 0xFF : 0x70));
        c.right(Txt.literal(pct(reverbOn ? level : 0.0)), right - 8, rowY, Palette.TEXT_DIM);
        rowY += 16;

        // Water
        boolean waterOn = shown.isUnderwaterEnabled() && status != AudioDistancePlugin.OcclusionStatus.SOUND_PHYSICS;
        c.text(fit(c, tr(env.isUnderWater() ? "effects.water.under" : "effects.water.dry"), w), x, rowY,
                env.isUnderWater() && waterOn ? Palette.ACCENT_LINE : Palette.TEXT_MUTED);
        rowY += 14;

        // Weather
        EnvironmentEffects.Weather weather = env.weather();
        String weatherKey = "effects.weather." + weather.name().toLowerCase(Locale.ROOT);
        c.text(fit(c, tr(weatherKey), w), x, rowY,
                weather != EnvironmentEffects.Weather.CLEAR && shown.isWeatherEnabled() ? Palette.WARN : Palette.TEXT_MUTED);
        rowY += 14;

        // Wind: the height and the weather, or the air rushing past in flight
        double flow = env.airflow();
        double wind = Math.max(env.windPlace(), flow);
        String windKey = wind < WIND_BREEZE ? "effects.wind.calm"
                : flow >= env.windPlace() ? "effects.wind.flight"
                : wind < WIND_STRONG ? "effects.wind.breeze" : "effects.wind.strong";
        c.text(fit(c, tr(windKey), w), x, rowY,
                wind >= WIND_BREEZE && shown.isWindEnabled() ? Palette.WARN : Palette.TEXT_MUTED);
        rowY += 14;

        // Corners: voices that come round a wall right now
        int round = 0;
        for (SpeakerRegistry.Speaker sp : AudioDistancePlugin.SPEAKERS.active(System.nanoTime())) {
            if (sp.isHeardRound()) {
                round++;
            }
        }
        boolean cornersOn = shown.isDiffractionEnabled() && status == AudioDistancePlugin.OcclusionStatus.ACTIVE;
        c.text(fit(c, round > 0 ? tr("effects.corners.now", round) : tr("effects.corners.none"), w), x, rowY,
                round > 0 && cornersOn ? Palette.ACCENT_LINE : Palette.TEXT_MUTED);
        rowY += 14;

        int hintLines = wrap(tr("effects.hint"), w, 2, c::width).size();
        if (rowY + 12 + hintLines * 10 <= bottom - 4) {
            paragraph(c, tr("effects.hint"), x, bottom - 4 - hintLines * 10, w, 2, Palette.TEXT_MUTED, false);
        } else if (rowY + 22 <= bottom - 4) {
            c.text(fit(c, tr("effects.hint"), w), x, bottom - 14, Palette.TEXT_MUTED);
        }
    }

    // ---- HUD ----------------------------------------------------------------

    private void paintHud(Canvas c) {
        c.frame(left, panelTop, right, panelBottom, Palette.PANEL, Palette.PANEL_BORDER);
        if (config.getHudMode() == HudMode.OFF) {
            c.centered(fit(c, tr("hud.preview.off"), right - left - 12), (left + right) / 2,
                    (panelTop + panelBottom) / 2 - 4, Palette.TEXT_MUTED);
            return;
        }
        c.centered(fit(c, tr("hud.preview"), right - left - 12), (left + right) / 2,
                (panelTop + panelBottom) / 2 - 4, Palette.withAlpha(Palette.TEXT_MUTED, 0x80));
        HudOverlay.paintPreview(c, left + 1, panelTop + 1, right - 1, panelBottom - 1);
    }

    // ---- Monitor ------------------------------------------------------------

    private void paintMonitor(Canvas c, int mouseX, int mouseY) {
        int top = panelTop;
        int bottom = panelBottom;
        c.frame(left, top, right, bottom, Palette.PANEL, Palette.PANEL_BORDER);
        int midX = (left + right) / 2;
        if (!inWorld()) {
            c.centered(tr("monitor.no_world"), midX, (top + bottom) / 2 - 4, Palette.TEXT_DIM);
            return;
        }

        AudioDistancePlugin.OcclusionStatus status = AudioDistancePlugin.occlusionStatus();
        boolean wallsActive = status == AudioDistancePlugin.OcclusionStatus.ACTIVE;
        double maxDist = AudioDistancePlugin.getServerMaxDistance();
        int y = top + 6;
        c.text(tr("monitor.walls", tr("monitor.status." + status.name().toLowerCase(Locale.ROOT))), left + 6, y,
                wallsActive ? Palette.GOOD : Palette.TEXT_MUTED);
        c.right(tr("monitor.range", blocks(maxDist)), right - 6, y, Palette.TEXT_MUTED);
        LinkProtocol.ServerProfile serverProfile = AudioDistancePlugin.LINK.profile();
        Component serverLine = serverProfile == null
                ? tr("monitor.server.none")
                : tr("monitor.server.addon", tr("monitor.server.mode." + serverProfile.mode().getId()));
        y += 11;
        // The addon spaces its work out when it gets busy; say so only then
        int busyW = 0;
        if (AudioDistancePlugin.CLIENT_PERF.isBusy()) {
            Component busy = tr("monitor.busy");
            busyW = c.width(busy) + 12;
            c.right(busy, right - 6, y, Palette.WARN);
        }
        c.text(fit(c, serverLine, right - left - 12 - busyW), left + 6, y, Palette.TEXT_MUTED);

        if (!AudioDistancePlugin.LINK.isMonitorAllowed()) {
            c.centered(tr("monitor.off_by_server"), midX, (y + bottom) / 2, Palette.TEXT_DIM);
            return;
        }
        long now = System.nanoTime();
        List<NearbyPlayers.Row> rows = NearbyPlayers.rows(AudioDistancePlugin.SPEAKERS.active(now),
                AudioDistancePlugin.NEARBY.players(), id -> AudioDistancePlugin.voiceState(id, now));
        // Without any source of voice chat states only who is talking is known
        int footer = AudioDistancePlugin.hasVoiceStates(now) ? 0 : 12;
        if (footer > 0) {
            c.text(fit(c, tr("monitor.states_unknown"), right - left - 12), left + 6, bottom - 13, Palette.TEXT_MUTED);
        }
        if (radarView) {
            paintRadar(c, rows, y + 14, bottom - 4 - footer, maxDist, wallsActive, mouseX, mouseY);
            return;
        }
        if (rows.isEmpty()) {
            int cy = (y + bottom) / 2 - 4;
            c.centered(tr("monitor.empty"), midX, cy, Palette.TEXT_DIM);
            paragraph(c, tr("monitor.empty_hint"), midX, cy + 12, right - left - 12, 2, Palette.TEXT_MUTED, true);
            return;
        }

        int wallsRight = right - 8;
        int wallsW = c.width(tr("monitor.col.walls"));
        for (String level : WALL_LEVELS) {
            wallsW = Math.max(wallsW, c.width(tr(level)));
        }
        wallsW = Math.min(wallsW, (right - left) / 5);
        int loudRight = wallsRight - wallsW - 10;
        int loudW = Math.max(60, Math.min(120, (right - left) / 4));
        int loudLeft = loudRight - loudW;
        int distRight = loudLeft - 10;
        int arrowW = c.width(Txt.literal("↗")) + 3;
        int distW = Math.max(c.width(tr("monitor.col.distance")), c.width(tr("blocks", "000")) + arrowW);
        int nameLeft = left + 16;
        int nameW = distRight - distW - 10 - nameLeft;

        int hy = y + 16;
        c.text(tr("monitor.col.name"), nameLeft, hy, Palette.TEXT_MUTED);
        c.right(tr("monitor.col.distance"), distRight, hy, Palette.TEXT_MUTED);
        c.text(tr("monitor.col.loudness"), loudLeft, hy, Palette.TEXT_MUTED);
        c.right(tr("monitor.col.walls"), wallsRight, hy, Palette.TEXT_MUTED);
        c.hLine(left + 6, right - 6, hy + 11, Palette.PANEL_BORDER);

        int rowY = hy + 16;
        int shownRows = 0;
        NearbyPlayers.Row hoveredRow = null;
        int hoveredY = 0;
        for (NearbyPlayers.Row row : rows) {
            if (rowY + 10 > bottom - 4 - footer) {
                c.text(tr("monitor.more", rows.size() - shownRows), nameLeft, rowY - 2, Palette.TEXT_MUTED);
                break;
            }
            if (row.isTalking() && mouseX >= left && mouseX < right && mouseY >= rowY - 1 && mouseY < rowY + 11) {
                hoveredRow = row;
                hoveredY = rowY;
            }
            // Distance and, after it, an arrow towards the player
            String arrow = Bearing.arrow(row.bearing());
            if (!arrow.isEmpty()) {
                c.right(Txt.literal(arrow), distRight, rowY, Palette.TEXT_DIM);
            }
            int numRight = distRight - arrowW;
            if (row.isTalking()) {
                paintTalkingRow(c, row, rowY, wallsActive, nameLeft, nameW, numRight, loudLeft, loudRight, wallsRight, wallsW);
            } else {
                paintSilentRow(c, row, rowY, nameLeft, nameW, numRight, loudLeft, wallsRight);
            }
            rowY += 13;
            shownRows++;
        }
        if (hoveredRow != null) {
            badge(c, fit(c, whyQuiet(hoveredRow.speaker(), wallsActive), right - left - 12), midX, hoveredY - 14);
        }
    }

    /**
     * Why a voice is as loud as it is, in a line: how far the voice is and what the curve makes of it,
     * then what takes more away (the wall, the longer way round, the whisper, a voice too quiet for the
     * wall, the speaker's facing, the wind).
     */
    private Component whyQuiet(SpeakerRegistry.Speaker s, boolean wallsActive) {
        List<Component> parts = new ArrayList<>();
        if (s.getDistance() >= 0.0) {
            double curve = AudioDistancePlugin.curveGain(s.getDistance(), s.getMaxDistance(), s.isWhispering());
            parts.add(tr("monitor.why.distance", blocks(s.getDistance()), blocks(s.getMaxDistance()), pct(curve)));
        }
        if (s.isWhispering()) {
            parts.add(tr("monitor.why.whisper"));
        }
        float lossDb = wallsActive ? s.getFilter().getDisplayLossDb() : 0.0F;
        if (lossDb >= 1.5F) {
            parts.add(tr("monitor.why.wall", tr(wallLevel(lossDb))));
        }
        SoundBlend blend = wallsActive ? s.getBlend() : null;
        if (blend != null && blend.extraDistance() >= 1.0) {
            parts.add(tr("monitor.why.round", blocks(blend.extraDistance())));
        }
        float quietDb = wallsActive ? s.getQuietLossDb() : 0.0F;
        if (quietDb >= 1.0F) {
            parts.add(tr("monitor.why.quiet", String.format(Locale.ROOT, "%.0f", quietDb)));
        }
        float facingDb = s.getFacingLossDb();
        if (facingDb >= 1.0F) {
            parts.add(tr("monitor.why.facing", String.format(Locale.ROOT, "%.0f", facingDb)));
        }
        float windDb = s.getWindLossDb();
        if (windDb >= 1.0F) {
            parts.add(tr("monitor.why.wind", String.format(Locale.ROOT, "%.0f", windDb)));
        }
        if (parts.size() == 1 || (parts.size() == 2 && s.isWhispering() && lossDb < 1.5F && facingDb < 1.0F && windDb < 1.0F)) {
            parts.add(tr("monitor.why.clear"));
        }
        net.minecraft.network.chat.MutableComponent line = Txt.empty();
        for (int i = 0; i < parts.size(); i++) {
            line.append(i == 0 ? parts.get(i) : Txt.literal("  ·  ").append(parts.get(i)));
        }
        return line;
    }

    /** Top-down view: you in the middle looking up, the voice and whisper ranges as rings. */
    private void paintRadar(Canvas c, List<NearbyPlayers.Row> rows, int y1, int y2, double maxDist,
                            boolean wallsActive, int mouseX, int mouseY) {
        int size = Math.min(right - left - 16, y2 - y1 - 4);
        if (size < 40) {
            return;
        }
        int radius = size / 2 - 2;
        int cx = (left + right) / 2;
        int cy = y1 + size / 2 + 2;

        ring(c, cx, cy, radius, Palette.withAlpha(Palette.ACCENT, 0x90));
        ring(c, cx, cy, (int) Math.round(radius * AudioDistancePlugin.LINK.whisperShare()), Palette.withAlpha(Palette.WHISPER, 0x70));
        c.hLine(cx - radius, cx + radius + 1, cy, Palette.GRID);
        c.vLine(cx, cy - radius, cy + radius + 1, Palette.GRID);
        c.right(tr("blocks", blocks(maxDist)), cx + radius, cy - radius, Palette.TEXT_MUTED);
        // You, facing up
        c.fill(cx - 2, cy - 2, cx + 3, cy + 3, Palette.TEXT);
        c.centered(Txt.literal("↑"), cx, cy - 12, Palette.TEXT_DIM);

        NearbyPlayers.Row hovered = null;
        int hoverX = 0;
        int hoverY = 0;
        for (NearbyPlayers.Row row : rows) {
            if (row.distance() < 0.0 || Double.isNaN(row.bearing())) {
                continue;
            }
            double r = Math.min(1.0, row.distance() / maxDist) * radius;
            double a = Math.toRadians(row.bearing());
            int px = cx + (int) Math.round(Math.sin(a) * r);
            int py = cy - (int) Math.round(Math.cos(a) * r);
            int color;
            if (row.isTalking()) {
                // Shape as well as color: square talking, cross whispering, diamond behind a wall
                SpeakerRegistry.Speaker s = row.speaker();
                boolean muffled = wallsActive && s.getFilter().getDisplayLossDb() > 1.0F;
                color = s.isWhispering() ? Palette.WHISPER : (muffled ? Palette.MUFFLED : Palette.GOOD);
                if (s.isWhispering()) {
                    c.fill(px - 4, py - 1, px + 5, py + 2, 0xFF000000);
                    c.fill(px - 1, py - 4, px + 2, py + 5, 0xFF000000);
                    c.fill(px - 3, py, px + 4, py + 1, color);
                    c.fill(px, py - 3, px + 1, py + 4, color);
                } else if (muffled) {
                    for (int d = -3; d <= 3; d++) {
                        int half = 3 - Math.abs(d);
                        c.fill(px - half - 1, py + d, px + half + 2, py + d + 1, 0xFF000000);
                    }
                    for (int d = -2; d <= 2; d++) {
                        int half = 2 - Math.abs(d);
                        c.fill(px - half, py + d, px + half + 1, py + d + 1, color);
                    }
                } else {
                    c.fill(px - 3, py - 3, px + 4, py + 4, 0xFF000000);
                    c.fill(px - 2, py - 2, px + 3, py + 3, color);
                }
            } else {
                color = stateColor(row.state());
                c.fill(px - 2, py - 2, px + 3, py + 3, 0xFF000000);
                c.frame(px - 2, py - 2, px + 3, py + 3, 0x00000000, color);
            }
            Component name = row.isTalking() ? speakerName(row.speaker())
                    : Txt.literal(row.name() != null ? row.name() : "?");
            c.text(fit(c, name, 70), px + 5, py - 4, row.isTalking() ? Palette.TEXT : Palette.TEXT_MUTED);
            if (Math.abs(mouseX - px) <= 4 && Math.abs(mouseY - py) <= 4) {
                hovered = row;
                hoverX = px;
                hoverY = py;
            }
        }
        if (hovered != null) {
            Component state = hovered.isTalking()
                    ? tr(hovered.speaker().isWhispering() ? "monitor.whisper" : "monitor.talking")
                    : tr("monitor.state." + (hovered.state() == null ? "silent" : hovered.state().getTranslationKey()));
            Component name = hovered.isTalking() ? speakerName(hovered.speaker())
                    : Txt.literal(hovered.name() != null ? hovered.name() : "?");
            badge(c, tr("monitor.radar.badge", name, blocks(hovered.distance()), state), hoverX, hoverY - 17);
        }
        if (rows.isEmpty()) {
            c.centered(tr("monitor.empty"), cx, cy + radius / 2, Palette.TEXT_DIM);
        }
        paintRadarLegend(c, left + 8, cx - radius - 8, y2);
    }

    /** What the marks mean, in the free space left of the radar (skipped when there is none). */
    private void paintRadarLegend(Canvas c, int x, int maxX, int bottom) {
        int w = maxX - x;
        if (w < 50) {
            return;
        }
        Component[] labels = {tr("monitor.talking"), tr("monitor.whisper"), tr("hud.walls"),
                tr("monitor.state.silent"), tr("monitor.legend.voice_ring"), tr("monitor.legend.whisper_ring")};
        int[] colors = {Palette.GOOD, Palette.WHISPER, Palette.MUFFLED, Palette.TEXT_MUTED,
                Palette.ACCENT, Palette.WHISPER};
        int y = bottom - labels.length * 11;
        for (int i = 0; i < labels.length; i++) {
            // The same shapes as on the radar
            int mx = x + 2;
            int my = y + 4;
            if (i == 1) {
                c.fill(mx - 2, my, mx + 3, my + 1, colors[i]);
                c.fill(mx, my - 2, mx + 1, my + 3, colors[i]);
            } else if (i == 2) {
                for (int d = -2; d <= 2; d++) {
                    int half = 2 - Math.abs(d);
                    c.fill(mx - half, my + d, mx + half + 1, my + d + 1, colors[i]);
                }
            } else if (i == 3) {
                c.frame(x, y + 2, x + 5, y + 7, 0x00000000, colors[i]);
            } else if (i >= 4) {
                c.hLine(x, x + 6, y + 4, Palette.withAlpha(colors[i], 0xC0));
            } else {
                c.fill(x, y + 2, x + 5, y + 7, colors[i]);
            }
            c.text(fit(c, labels[i], w - 9), x + 9, y, Palette.TEXT_DIM);
            y += 11;
        }
    }

    private static void ring(Canvas c, int cx, int cy, int radius, int argb) {
        if (radius < 2) {
            return;
        }
        int steps = Math.max(24, (int) (radius * 6.3));
        for (int i = 0; i < steps; i++) {
            double a = 2.0 * Math.PI * i / steps;
            int x = cx + (int) Math.round(Math.cos(a) * radius);
            int y = cy + (int) Math.round(Math.sin(a) * radius);
            c.fill(x, y, x + 1, y + 1, argb);
        }
    }

    private void paintTalkingRow(Canvas c, NearbyPlayers.Row row, int rowY, boolean wallsActive, int nameLeft, int nameW,
                                 int distRight, int loudLeft, int loudRight, int wallsRight, int wallsW) {
        SpeakerRegistry.Speaker s = row.speaker();
        boolean talking = s.getLevelDb() > -50.0F;
        c.fill(left + 7, rowY + 2, left + 11, rowY + 6, talking ? Palette.GOOD : Palette.withAlpha(Palette.TEXT_MUTED, 0x80));

        // A tag after the name: whispering, or a state that means they will not hear you back
        Component tag = null;
        int tagColor = Palette.WHISPER;
        if (s.isWhispering()) {
            tag = tr("monitor.whisper");
        } else if (row.state() != null && row.state().isProblem()) {
            tag = tr("monitor.state." + row.state().getTranslationKey());
            tagColor = Palette.WARN;
        }
        Component name = speakerName(s);
        if (tag != null) {
            int tagW = c.width(tag) + 4;
            Component fitted = fit(c, name, nameW - tagW);
            c.text(fitted, nameLeft, rowY, Palette.TEXT);
            c.text(tag, nameLeft + c.width(fitted) + 4, rowY, tagColor);
        } else {
            c.text(fit(c, name, nameW), nameLeft, rowY, Palette.TEXT);
        }

        c.right(s.getDistance() >= 0.0 ? tr("blocks", blocks(s.getDistance())) : Txt.literal("—"),
                distRight, rowY, Palette.TEXT_DIM);

        float lossDb = wallsActive ? s.getFilter().getDisplayLossDb() : 0.0F;
        // Round a wall the voice is as loud as the longer way round
        SoundBlend blend = wallsActive ? s.getBlend() : null;
        double heardAt = blend != null ? s.getDistance() + blend.extraDistance() : s.getDistance();
        double gain = s.getDistance() >= 0.0
                ? AudioDistancePlugin.curveGain(heardAt, s.getMaxDistance(), s.isWhispering()) * OcclusionModel.dbToGain(-lossDb)
                : 0.0;
        Component pctText = Txt.literal(pct(gain));
        int barRight = loudRight - c.width(Txt.literal("100%")) - 4;
        c.fill(loudLeft, rowY + 1, barRight, rowY + 7, 0x22FFFFFF);
        int fill = loudLeft + (int) Math.round(Math.min(1.0, gain) * (barRight - loudLeft));
        double muffle = wallsActive ? s.getFilter().getDisplayMuffle() : 0.0;
        c.fill(loudLeft, rowY + 1, fill, rowY + 7, Palette.mix(Palette.ACCENT, Palette.MUFFLED, muffle));
        c.right(pctText, loudRight, rowY, Palette.TEXT_DIM);

        if (lossDb >= 1.5F) {
            c.right(fit(c, tr(wallLevel(lossDb)), wallsW), wallsRight, rowY, Palette.MUFFLED);
        } else {
            c.right(Txt.literal("—"), wallsRight, rowY, Palette.TEXT_MUTED);
        }
    }

    /** A nearby player who is not talking: their voice chat state takes the loudness and walls columns. */
    private void paintSilentRow(Canvas c, NearbyPlayers.Row row, int rowY, int nameLeft, int nameW,
                                int distRight, int loudLeft, int wallsRight) {
        VoiceState state = row.state();
        int color = stateColor(state);
        // Hollow marker: in range, not talking
        c.frame(left + 7, rowY + 2, left + 11, rowY + 6, 0x00000000, Palette.withAlpha(color, 0xC0));
        String name = row.name();
        c.text(fit(c, Txt.literal(name != null ? name : row.playerId().toString().substring(0, 8)), nameW),
                nameLeft, rowY, Palette.TEXT_DIM);
        c.right(tr("blocks", blocks(row.distance())), distRight, rowY, Palette.TEXT_DIM);
        Component text = tr("monitor.state." + (state == null ? "silent" : state.getTranslationKey()));
        c.text(fit(c, text, wallsRight - loudLeft), loudLeft, rowY, color);
    }

    private static int stateColor(VoiceState state) {
        if (state == null || state == VoiceState.CONNECTED) {
            return Palette.TEXT_MUTED;
        }
        return switch (state) {
            case GROUP -> Palette.WHISPER;
            case NO_VOICE_CHAT -> Palette.BAD;
            default -> Palette.WARN;
        };
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private void badge(Canvas c, Component text, int centerX, int y) {
        int w = c.width(text) + 8;
        int x = Math.max(left + 2, Math.min(right - 2 - w, centerX - w / 2));
        c.frame(x, y, x + w, y + 12, Palette.BADGE, Palette.BADGE_BORDER);
        c.text(text, x + 4, y + 2, Palette.TEXT);
    }

    private Component modelLabel() {
        return tr("model.label", Txt.translatable(shown().getModel().getTranslationKey()));
    }

    private static Component speakerName(SpeakerRegistry.Speaker s) {
        String name = s.getDisplayName();
        if (name != null && !name.isEmpty()) {
            return Txt.literal(name);
        }
        if (s.getKind() == SpeakerRegistry.Kind.LOCATIONAL) {
            return tr("monitor.source");
        }
        String id = s.getEntityId() != null ? s.getEntityId().toString() : s.getChannelId().toString();
        return Txt.literal(id.substring(0, 8));
    }

    /** Shortens a text with an ellipsis so it fits into {@code maxWidth} pixels. */
    private static Component fit(Canvas c, Component text, int maxWidth) {
        return fit(c::width, text, maxWidth);
    }

    private static Component fit(java.util.function.ToIntFunction<Component> width, Component text, int maxWidth) {
        if (maxWidth <= 0) {
            return Txt.empty();
        }
        if (width.applyAsInt(text) <= maxWidth) {
            return text;
        }
        String s = text.getString();
        for (int len = s.length() - 1; len > 0; len--) {
            Component candidate = Txt.literal(s.substring(0, len).trim() + "…");
            if (width.applyAsInt(candidate) <= maxWidth) {
                return candidate;
            }
        }
        return Txt.literal("…");
    }

    /**
     * Breaks a text into at most {@code maxLines} lines of {@code maxWidth} pixels; what does not fit
     * into the last line ends with an ellipsis.
     */
    private static List<Component> wrap(Component text, int maxWidth, int maxLines, java.util.function.ToIntFunction<Component> width) {
        List<Component> lines = new ArrayList<>();
        String[] words = keepCommandsWhole(text.getString().split(" "));
        StringBuilder line = new StringBuilder();
        int i = 0;
        while (i < words.length && lines.size() < maxLines - 1) {
            String next = line.length() == 0 ? words[i] : line + " " + words[i];
            if (line.length() > 0 && width.applyAsInt(Txt.literal(next)) > maxWidth) {
                lines.add(Txt.literal(line.toString()));
                line.setLength(0);
            } else {
                line.setLength(0);
                line.append(next);
                i++;
            }
        }
        StringBuilder rest = new StringBuilder(line);
        for (; i < words.length; i++) {
            rest.append(rest.length() == 0 ? "" : " ").append(words[i]);
        }
        if (rest.length() > 0) {
            Component last = Txt.literal(rest.toString());
            if (width.applyAsInt(last) > maxWidth) {
                String t = rest.toString();
                for (int len = t.length() - 1; len > 0; len--) {
                    last = Txt.literal(t.substring(0, len).trim() + "…");
                    if (width.applyAsInt(last) <= maxWidth) {
                        break;
                    }
                }
            }
            lines.add(last);
        }
        return lines;
    }

    /** A command and its first word stay on one line: "/vcd help" is never split into "/vcd" and "help". */
    private static String[] keepCommandsWhole(String[] words) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < words.length; i++) {
            if (words[i].length() > 1 && words[i].startsWith("/") && i + 1 < words.length) {
                out.add(words[i] + " " + words[++i]);
            } else {
                out.add(words[i]);
            }
        }
        return out.toArray(new String[0]);
    }

    /** Draws a wrapped text from {@code y} down, one line every 10 pixels; returns the y under it. */
    private static int paragraph(Canvas c, Component text, int x, int y, int maxWidth, int maxLines, int argb, boolean centered) {
        for (Component line : wrap(text, maxWidth, maxLines, c::width)) {
            if (centered) {
                c.centered(line, x, y, argb);
            } else {
                c.text(line, x, y, argb);
            }
            y += 10;
        }
        return y;
    }

    private static <T extends AbstractWidget> T withTip(T widget, String key) {
        Tip.set(widget, tip(key));
        return widget;
    }

    private static Tip tip(String key) {
        return Tip.create(tr(key));
    }

    private static Component tr(String key, Object... args) {
        return Txt.translatable(K + key, args);
    }

    private static String pct(double v) {
        return Math.round(v * 100.0) + "%";
    }

    private static String blocks(double v) {
        return v < 10.0 && Math.abs(v - Math.rint(v)) > 0.05
                ? String.format(Locale.ROOT, "%.1f", v)
                : String.valueOf(Math.round(v));
    }
}
