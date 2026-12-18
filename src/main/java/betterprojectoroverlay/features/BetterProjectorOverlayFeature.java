package betterprojectoroverlay.features;

import arc.Core;
import arc.Events;
import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Fill;
import arc.graphics.g2d.Font;
import arc.graphics.g2d.GlyphLayout;
import arc.graphics.g2d.Lines;
import arc.math.Mathf;
import arc.math.geom.Vec2;
import arc.scene.ui.layout.Scl;
import arc.struct.IntFloatMap;
import arc.struct.IntSet;
import arc.struct.Seq;
import arc.util.Align;
import arc.util.Interval;
import arc.util.Time;
import arc.util.pooling.Pools;
import betterprojectoroverlay.BetterProjectorOverlayMod;
import betterprojectoroverlay.GithubUpdateCheck;
import mdtxcompat.MarkerBridge;
import mindustry.content.Blocks;
import mindustry.core.World;
import mindustry.game.EventType;
import mindustry.gen.Building;
import mindustry.gen.Call;
import mindustry.gen.Groups;
import mindustry.graphics.Layer;
import mindustry.graphics.Pal;
import mindustry.logic.Ranged;
import mindustry.core.UI;
import mindustry.ui.Fonts;
import mindustry.ui.dialogs.SettingsMenuDialog;
import mindustry.world.Block;
import mindustry.world.blocks.defense.OverdriveProjector;
import mindustry.world.consumers.ConsumePower;
import mindustry.world.blocks.power.PowerGraph;

import java.lang.reflect.Method;
import java.util.IdentityHashMap;
import java.util.Locale;

import static mindustry.Vars.control;
import static mindustry.Vars.net;
import static mindustry.Vars.player;
import static mindustry.Vars.renderer;
import static mindustry.Vars.state;
import static mindustry.Vars.tilesize;
import static mindustry.Vars.ui;
import static mindustry.Vars.world;

public class BetterProjectorOverlayFeature {
    private static final String keyEnabled = "bpo-enabled";
    private static final String keyPreviewEnabled = "bpo-preview-enabled";
    private static final String keyMarkerEnabled = "bpo-marker-enabled";
    private static final String keyChatEnabled = "bpo-chat-enabled";
    private static final String keyScanInterval = "bpo-scan-interval";
    private static final String keyPreviewTextScale = "bpo-preview-text-scale";
    private static final String keyPreviewTextAlpha = "bpo-preview-text-alpha";

    private static final Interval interval = new Interval(4);
    private static final int idSettings = 0;
    private static final int idScan = 1;

    private static final float settingsRefreshTime = 0.5f;
    private static final float previewRefreshTicks = 8f;
    private static final float minScanGapTicks = 60f;

    private static final IdentityHashMap<Class<?>, Method> realRangeCache = new IdentityHashMap<>();

    private static float lastScanAt = -1000f;

    private static boolean inited;

    private static boolean enabled;
    private static boolean previewEnabled;
    private static boolean markerEnabled;
    private static boolean chatEnabled;
    private static float scanIntervalSeconds;
    private static float previewTextScale;
    private static float previewTextAlpha;

    private static final PlacementPreview preview = new PlacementPreview();

    private static final IntSet markedPositions = new IntSet();
    private static final IntSet announcedPositions = new IntSet();

    private static final Seq<Building> sourceOverdrives = new Seq<>(false, 64, Building.class);
    private static final Seq<Building> targetProjectors = new Seq<>(false, 128, Building.class);

    private static final IntSet touchedGraphs = new IntSet();
    private static final IntFloatMap graphCurrentBalance = new IntFloatMap();
    private static final IntFloatMap graphDelta = new IntFloatMap();

    private static MarkerBridge xMarkers = MarkerBridge.UNSUPPORTED;

    private static boolean forceRescan = true;
    private static int lastPreviewTile = Integer.MIN_VALUE;
    private static Block lastPreviewBlock;
    private static float nextPreviewComputeAt;

    public static void configureMarkers(MarkerBridge markers) {
        xMarkers = markers == null ? MarkerBridge.UNSUPPORTED : markers;
    }

    public static void init() {
        if (inited) return;
        inited = true;

        Events.on(EventType.ClientLoadEvent.class, e -> {
            Core.settings.defaults(keyEnabled, true);
            Core.settings.defaults(keyPreviewEnabled, true);
            Core.settings.defaults(keyMarkerEnabled, true);
            Core.settings.defaults(keyChatEnabled, false);
            Core.settings.defaults(keyScanInterval, 8);
            Core.settings.defaults(keyPreviewTextScale, 125);
            Core.settings.defaults(keyPreviewTextAlpha, 100);

            refreshSettings();
            forceRescan = true;
        });

        Events.on(EventType.WorldLoadEvent.class, e -> {
            markedPositions.clear();
            announcedPositions.clear();
            touchedGraphs.clear();
            graphCurrentBalance.clear();
            graphDelta.clear();
            forceRescan = true;
            resetPreviewCache();
        });

        Events.on(EventType.BlockBuildEndEvent.class, e -> {
            if (e.tile != null && isOverdriveRelated(e.tile.build)) forceRescan = true;
        });
        Events.on(EventType.BlockDestroyEvent.class, e -> {
            if (e.tile != null && isOverdriveRelated(e.tile.build)) forceRescan = true;
        });
        Events.on(EventType.BuildRotateEvent.class, e -> {
            if (isOverdriveRelated(e.build)) forceRescan = true;
        });
        Events.on(EventType.BuildTeamChangeEvent.class, e -> {
            if (isOverdriveRelated(e.build)) forceRescan = true;
        });
        Events.on(EventType.ConfigEvent.class, e -> {
            if (isOverdriveRelated(e.tile)) forceRescan = true;
        });

        Events.run(EventType.Trigger.update, () -> {
            if (interval.check(idSettings, settingsRefreshTime)) refreshSettings();
            updatePlacementPreview();

            if (!enabled || !markerEnabled) return;
            boolean intervalReady = interval.check(idScan, Math.max(1f, scanIntervalSeconds));
            boolean debounceReady = Time.time - lastScanAt >= minScanGapTicks;
            if ((forceRescan && debounceReady) || intervalReady) {
                forceRescan = false;
                lastScanAt = Time.time;
                scanAndMarkConflicts();
            }
        });

        Events.run(EventType.Trigger.draw, BetterProjectorOverlayFeature::drawPlacementPredictionWorld);
    }

    public static void buildSettings(SettingsMenuDialog.SettingsTable table) {
        table.checkPref(keyEnabled, true);
        table.checkPref(keyPreviewEnabled, true);
        table.checkPref(keyMarkerEnabled, true);
        table.checkPref(keyChatEnabled, false);
        table.sliderPref(keyScanInterval, 8, 1, 30, 1, i -> i + "s");
        table.sliderPref(keyPreviewTextScale, 125, 60, 260, 5, i -> i + "%");
        table.sliderPref(keyPreviewTextAlpha, 100, 20, 100, 5, i -> i + "%");
        if (!BetterProjectorOverlayMod.bekBundled) {
            table.checkPref(GithubUpdateCheck.enabledKey(), true);
            table.checkPref(GithubUpdateCheck.showDialogKey(), true);
        }

        refreshSettings();
    }

    private static void refreshSettings() {
        enabled = Core.settings.getBool(keyEnabled, true);
        previewEnabled = Core.settings.getBool(keyPreviewEnabled, true);
        markerEnabled = Core.settings.getBool(keyMarkerEnabled, true);
        chatEnabled = Core.settings.getBool(keyChatEnabled, false);
        scanIntervalSeconds = Mathf.clamp(Core.settings.getInt(keyScanInterval, 8), 1f, 30f);
        previewTextScale = Mathf.clamp(Core.settings.getInt(keyPreviewTextScale, 125), 60f, 260f) / 100f;
        previewTextAlpha = Mathf.clamp(Core.settings.getInt(keyPreviewTextAlpha, 100), 20f, 100f) / 100f;
    }

    private static void updatePlacementPreview() {
        if (!enabled || !previewEnabled) {
            preview.reset();
            resetPreviewCache();
            return;
        }
        if (state == null || !state.isGame() || world == null || world.isGenerating() || player == null) {
            preview.reset();
            resetPreviewCache();
            return;
        }

        if (control == null || control.input == null) {
            preview.reset();
            resetPreviewCache();
            return;
        }

        Block block = control.input.block;
        if (!(block instanceof OverdriveProjector)) {
            preview.reset();
            resetPreviewCache();
            return;
        }

        if (world == null || world.width() <= 0 || world.height() <= 0) {
            preview.reset();
            resetPreviewCache();
            return;
        }

        // Match InputHandler.tileX/tileY: placement coordinates are calculated from
        // the block center, so an even-sized block's offset is removed before it is
        // converted to a tile coordinate.
        int tx = placementTile(Core.input.mouseWorldX(), block.offset, world.width());
        int ty = placementTile(Core.input.mouseWorldY(), block.offset, world.height());
        int packed = tx + ty * world.width();

        if (packed == lastPreviewTile && block == lastPreviewBlock && Time.time < nextPreviewComputeAt) {
            return;
        }

        lastPreviewTile = packed;
        lastPreviewBlock = block;
        nextPreviewComputeAt = Time.time + previewRefreshTicks;

        computePlacementPreview(tx, ty, (OverdriveProjector) block);
    }

    private static void drawPlacementPredictionWorld() {
        PlacementPreview p = preview;
        if (!p.active) return;

        Color mainColor = p.positive ? Pal.heal : Color.scarlet;

        Draw.z(Layer.overlayUI - 1f);
        Draw.color(mainColor, 0.16f);
        Fill.circle(p.worldX, p.worldY, p.range);
        Draw.color(mainColor);
        Lines.stroke(Scl.scl(1.6f));
        Lines.circle(p.worldX, p.worldY, p.range);
        drawPlacementTextWorld(p, mainColor);
        Draw.reset();
    }

    private static void drawPlacementTextWorld(PlacementPreview p, Color color) {
        Font font = Fonts.outline;
        if (font == null) return;
        float displayScale = renderer == null ? 1f : Math.max(0.0001f, renderer.getDisplayScale());
        float scale = 0.8f * previewTextScale / displayScale;
        if (!Float.isFinite(scale) || scale <= 0f) return;

        GlyphLayout layout = Pools.obtain(GlyphLayout.class, GlyphLayout::new);
        boolean ints = font.usesIntegerPositions();
        float prevScaleX = font.getData().scaleX;
        float prevScaleY = font.getData().scaleY;
        try {
            font.setUseIntegerPositions(false);
            font.getData().setScale(scale);

            String stateText;
            if (p.graphCount <= 0) {
                stateText = Core.bundle.get("bpo.preview.none", "No powered graph in range");
            } else {
                String key = p.positive ? "bpo.preview.positive" : "bpo.preview.negative";
                String sign = Core.bundle.get(key, p.positive ? "Positive after placement" : "Negative after placement");
                stateText = sign + "  " + (p.balance >= 0f ? "+" : "") + UI.formatAmount((long) p.balance) + "/s";
            }

            layout.setText(font, stateText);
            float sx = p.worldX;
            float sy = p.worldY + p.range + Math.max(tilesize * 0.7f, layout.height * 0.7f);

            Draw.z(Layer.overlayUI + 1f);
            float bgAlpha = Mathf.clamp(0.12f + previewTextAlpha * 0.32f, 0.12f, 0.5f);
            Draw.color(0f, 0f, 0f, bgAlpha);
            Fill.rect(sx, sy, layout.width + Scl.scl(12f), layout.height + Scl.scl(8f));
            Draw.color();

            font.setColor(color.r, color.g, color.b, previewTextAlpha);
            font.draw(stateText, sx, sy + layout.height / 2f, 0f, Align.center, false);
        } finally {
            font.getData().setScale(prevScaleX, prevScaleY);
            font.setColor(Color.white);
            font.setUseIntegerPositions(ints);
            Pools.free(layout);
        }
    }

    private static PlacementPreview computePlacementPreview(int tx, int ty, OverdriveProjector projector) {
        preview.reset();

        if (world == null || world.width() <= 0 || world.height() <= 0) return preview;

        // InputHandler uses the same anchor tile plus the block offset when drawing
        // placement overlays. Keep the predicted range centered on that point.
        float placeX = placementWorldCoordinate(tx, projector.offset);
        float placeY = placementWorldCoordinate(ty, projector.offset);
        float range = Math.max(1f, projector.range);
        float boost = Math.max(1f, projector.speedBoost);

        touchedGraphs.clear();
        graphCurrentBalance.clear();
        graphDelta.clear();

        int affectedBuildings = 0;

        for (int i = 0; i < Groups.build.size(); i++) {
            Building b = Groups.build.index(i);
            if (b == null || !b.isValid()) continue;
            if (b.team != player.team()) continue;
            if (!b.block.canOverdrive) continue;
            if (b.power == null || b.power.graph == null) continue;
            if (!Mathf.within(b.x, b.y, placeX, placeY, range)) continue;

            affectedBuildings++;

            PowerGraph graph = b.power.graph;
            int graphId = graph.getID();

            touchedGraphs.add(graphId);
            graphCurrentBalance.put(graphId, graph.getPowerBalance() * 60f);
            graphDelta.put(graphId, graphDelta.get(graphId, 0f) + estimatePowerDeltaPerSecond(b, boost));
        }

        int graphCount = touchedGraphs.size;

        if (graphCount > 0) {
            preview.balance = 0f;
            touchedGraphs.each(id -> {
                float current = graphCurrentBalance.get(id, 0f);
                float delta = graphDelta.get(id, 0f);
                float predicted = current + delta;
                preview.balance += predicted;
            });
            // The candidate is not yet in a graph, so its static demand belongs to
            // the aggregate exactly once whenever there is a graph to evaluate.
            preview.balance -= staticPowerDemandPerSecond(projector);
        } else {
            preview.balance = 0f;
        }

        preview.active = true;
        preview.worldX = placeX;
        preview.worldY = placeY;
        preview.range = range;
        preview.graphCount = graphCount;
        preview.affectedBuildings = affectedBuildings;
        preview.positive = preview.balance >= 0f;

        return preview;
    }

    private static void resetPreviewCache() {
        lastPreviewTile = Integer.MIN_VALUE;
        lastPreviewBlock = null;
        nextPreviewComputeAt = 0f;
    }

    static int placementTile(float cursorWorld, float offset, int worldSize) {
        return Mathf.clamp(World.toTile(cursorWorld - offset), 0, worldSize - 1);
    }

    static float placementWorldCoordinate(int tile, float offset) {
        return tile * tilesize + offset;
    }

    private static float staticPowerDemandPerSecond(OverdriveProjector projector) {
        return staticPowerDemandPerSecond(projector == null ? null : projector.consPower);
    }

    static float staticPowerDemandPerSecond(ConsumePower consPower) {
        return consPower == null ? 0f : consPower.usage * 60f;
    }

    private static float estimatePowerDeltaPerSecond(Building b, float newBoost) {
        float oldScale = Math.max(0.001f, b.timeScale());
        float newScale = Math.max(oldScale, newBoost);
        if (newScale <= oldScale + 0.0001f) return 0f;

        float producedPerSecond = b.getPowerProduction() * 60f * oldScale;
        float consumedPerSecond = 0f;

        if (b.shouldConsumePower && b.block != null && b.block.consPower != null) {
            consumedPerSecond = b.block.consPower.requestedPower(b) * 60f * oldScale;
        }

        float netPerSecond = producedPerSecond - consumedPerSecond;
        float ratio = newScale / oldScale;
        return netPerSecond * (ratio - 1f);
    }

    private static void scanAndMarkConflicts() {
        if (!enabled || !markerEnabled) return;
        if (state == null || !state.isGame() || world == null || world.isGenerating() || player == null) return;

        sourceOverdrives.clear();
        targetProjectors.clear();

        for (int i = 0; i < Groups.build.size(); i++) {
            Building b = Groups.build.index(i);
            if (b == null || !b.isValid()) continue;
            if (b.team != player.team()) continue;

            if (isSourceOverdrive(b)) sourceOverdrives.add(b);
            if (isTargetProjector(b)) targetProjectors.add(b);
        }

        if (sourceOverdrives.isEmpty() || targetProjectors.isEmpty()) return;

        for (int i = 0; i < targetProjectors.size; i++) {
            Building target = targetProjectors.get(i);
            if (target == null || !target.isValid()) continue;
            if (!isCoveredBySource(target)) continue;

            int pos = target.pos();
            int tileX = target.tileX();
            int tileY = target.tileY();

            if (markedPositions.add(pos)) {
                String label = Core.bundle.get("bpo.mark.remove", "Need remove overdrive");
                String text = "[scarlet]" + label + "[] (" + tileX + "," + tileY + ")";
                xMarkers.mark(text, tileX, tileY);
            }

            if (announcedPositions.add(pos)) {
                sendChatAlert(tileX, tileY);
            }
        }
    }

    private static boolean isOverdriveRelated(Building b) {
        return b != null && b.block instanceof OverdriveProjector;
    }

    private static boolean isTargetProjector(Building b) {
        return b.block instanceof OverdriveProjector && b.block != Blocks.overdriveDome;
    }

    private static boolean isSourceOverdrive(Building b) {
        if (!(b.block instanceof OverdriveProjector)) return false;
        if (b.block == Blocks.overdriveDome) return true;
        return isGaobuStyleOverdrive(b.block);
    }

    private static boolean isGaobuStyleOverdrive(Block block) {
        if (!(block instanceof OverdriveProjector)) return false;
        if (block == Blocks.overdriveProjector || block == Blocks.overdriveDome) return false;

        String name = block.name == null ? "" : block.name.toLowerCase(Locale.ROOT);
        String localized = block.localizedName == null ? "" : block.localizedName.toLowerCase(Locale.ROOT);

        if (name.contains("gaobu") || name.contains("gabu") || localized.contains("加布") || localized.contains("高布")) {
            return true;
        }

        // Treat non-vanilla overdrive projectors as compatible sources.
        return true;
    }

    private static boolean isCoveredBySource(Building target) {
        float targetPad = Math.max(0f, target.block.size * tilesize / 2f);

        for (int i = 0; i < sourceOverdrives.size; i++) {
            Building source = sourceOverdrives.get(i);
            if (source == null || !source.isValid()) continue;
            if (source == target) continue;

            float range = realOverdriveRange(source);
            if (range <= 0.001f) continue;

            if (Mathf.within(target.x, target.y, source.x, source.y, range + targetPad)) {
                return true;
            }
        }

        return false;
    }

    private static final Method NULL_METHOD;
    static {
        Method m = null;
        try {
            m = Object.class.getMethod("hashCode");
        } catch (NoSuchMethodException ignored) {
        }
        NULL_METHOD = m;
    }

    private static float realOverdriveRange(Building source) {
        if (source == null || source.block == null) return 0f;
        if (!(source.block instanceof OverdriveProjector)) return 0f;

        Class<?> cls = source.getClass();
        Method realRange = realRangeCache.get(cls);
        if (realRange == null) {
            try {
                realRange = cls.getMethod("realRange");
            } catch (Throwable ignored) {
                realRange = NULL_METHOD;
            }
            realRangeCache.put(cls, realRange);
        }

        if (realRange != NULL_METHOD) {
            try {
                Object out = realRange.invoke(source);
                if (out instanceof Number) {
                    return Math.max(0f, ((Number) out).floatValue());
                }
            } catch (Throwable ignored) {
            }
        }

        if (source instanceof Ranged) {
            return Math.max(0f, ((Ranged) source).range());
        }

        return ((OverdriveProjector) source.block).range;
    }

    private static void sendChatAlert(int tileX, int tileY) {
        if (!chatEnabled) return;
        if (player == null || state == null || !state.isGame()) return;

        String prefix = Core.bundle.get("bpo.chat.remove", "<BPO><Need remove overdrive>");
        String message = prefix + "(" + tileX + "," + tileY + ")";

        if (net != null && net.active()) {
            Call.sendChatMessage(message);
        } else if (ui != null && ui.hudfrag != null) {
            ui.hudfrag.showToast("[scarlet]" + message + "[]");
        }
    }

    private static class PlacementPreview {
        boolean active;
        boolean positive;
        float worldX;
        float worldY;
        float range;
        float balance;
        int graphCount;
        int affectedBuildings;

        void reset() {
            active = false;
            positive = true;
            worldX = 0f;
            worldY = 0f;
            range = 0f;
            balance = Float.POSITIVE_INFINITY;
            graphCount = 0;
            affectedBuildings = 0;
        }
    }

}
