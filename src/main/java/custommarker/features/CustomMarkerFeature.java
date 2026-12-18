package custommarker.features;

import arc.Core;
import arc.Events;
import arc.func.Prov;
import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Fill;
import arc.graphics.g2d.Font;
import arc.graphics.g2d.GlyphLayout;
import arc.graphics.g2d.Lines;
import arc.input.KeyBind;
import arc.input.KeyCode;
import arc.math.Mathf;
import arc.math.geom.Circle;
import arc.math.geom.Vec2;
import arc.scene.Element;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.scene.event.Touchable;
import arc.scene.style.TextureRegionDrawable;
import arc.scene.ui.TextButton;
import arc.scene.ui.TextField;
import arc.scene.ui.layout.Scl;
import arc.scene.ui.layout.Table;
import arc.struct.Seq;
import arc.util.Align;
import arc.util.Strings;
import arc.util.Time;
import arc.util.Tmp;
import arc.util.pooling.Pools;
import bektools.profiler.NeonProfiler;
import bektools.ui.RbmStyle;
import bektools.ui.VscodeSettingsStyle;
import mdtxcompat.MarkerBridge;
import mdtxcompat.OverlayUiBridge;
import mindustry.game.EventType;
import mindustry.gen.Call;
import mindustry.gen.Icon;
import mindustry.gen.Tex;
import mindustry.graphics.Layer;
import mindustry.graphics.Pal;
import mindustry.ui.Fonts;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;
import mindustry.ui.dialogs.SettingsMenuDialog;
import mindustry.core.World;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static mindustry.Vars.control;
import static mindustry.Vars.headless;
import static mindustry.Vars.net;
import static mindustry.Vars.player;
import static mindustry.Vars.state;
import static mindustry.Vars.tilesize;
import static mindustry.Vars.ui;
import static mindustry.Vars.world;

public class CustomMarkerFeature {
    private static final String panelName = "custommarker-panel";
    private static final String overlayButtonName = "custommarker-overlay-button";
    private static final String overlayWindowName = "custommarker-mark-button";
    private static final String chatListWindowName = "custommarker-chatmarks";

    private static final String keyEnabled = "cm-enabled";
    private static final String keyOverlayWindowVisible = "cm-overlay-window-visible";
    private static final String keyTemplateInit = "cm-templates-init";
    private static final String keyTemplates = "cm-templates";

    private static final int templateCount = 5;
    private static final int maxChatMarks = 300;
    private static final float markCooldown = 30f;
    private static final float overlaySyncIntervalTicks = 30f;
    private static final Color panelBackgroundColor = Color.valueOf("141414");

    private static final String[] defaultFirst = {"Mark", "Gather", "Attack", "Defend", "What"};
    private static final String[] defaultSecondEn = {"Mark", "Gather", "Attack", "Defend", "Question"};
    private static final String[] defaultSecondZh = {"标记", "集合", "攻击", "防御", "问号"};
    private static final Color[] markerColors = {
        Color.valueOf("f6d495"),
        Color.valueOf("7dd9c4"),
        Color.valueOf("ff9b71"),
        Color.valueOf("9ad06b"),
        Color.valueOf("ffcc66")
    };

    private static final KeyBind keyShowPanel = KeyBind.add("cm-open-panel", KeyCode.unset, "custommarker");
    private static final KeyBind keyPickLocation = KeyBind.add("cm-pick-location", KeyCode.unset, "custommarker");

    private static final String[] firstParts = new String[templateCount];
    private static final String[] secondParts = new String[templateCount];

    private static final Vec2 panelWorld = new Vec2();
    private static final Pattern coordPattern = Pattern.compile("\\((-?\\d+)\\s*,\\s*(-?\\d+)\\)");
    private static final Pattern templatedMarkerPattern = Pattern.compile("^\\s*<([^<>]*)><([^<>]*)>\\((-?\\d+)\\s*,\\s*(-?\\d+)\\)\\s*$");
    private static final Seq<ChatMarkEntry> chatMarks = new Seq<>();

    private static boolean panelVisible;
    private static boolean chatMarksDirty;
    private static float nextMarkAllowedAt;
    private static float nextAttachTryAt;
    private static float nextOverlaySyncAt;
    private static float lastChatCaptureAt;
    private static String lastCapturedKey = "";
    private static boolean chatModeAccessorsInitialized;
    private static Field chatModeField;
    private static Method chatModeNormalizedPrefixMethod;

    private static boolean enabled;
    private static boolean overlayWindowVisible;
    private static boolean inited;

    private static MarkerPanel panelElement;
    private static Table fallbackOverlayHost;
    private static Table markHitter;

    private static MarkerBridge xMarkers = MarkerBridge.UNSUPPORTED;
    private static final NativeMarkers nativeMarkers = new NativeMarkers();
    private static final VanillaPingMarkers vanillaPingMarkers = new VanillaPingMarkers();
    private static OverlayUiBridge xOverlayUi = OverlayUiBridge.UNSUPPORTED;
    private static OverlayUiBridge.OverlayWindowHandle xOverlayWindow;
    private static OverlayUiBridge.OverlayWindowHandle xChatListWindow;
    private static boolean lastOverlayVisible;
    private static ChatMarksWindow chatMarksWindowContent;

    public static void configureCompat(OverlayUiBridge overlayUi, MarkerBridge markers) {
        xOverlayUi = overlayUi == null ? OverlayUiBridge.UNSUPPORTED : overlayUi;
        xMarkers = markers == null ? MarkerBridge.UNSUPPORTED : markers;
        xOverlayWindow = null;
        xChatListWindow = null;
        lastOverlayVisible = false;
        nextOverlaySyncAt = 0f;
    }

    public static void init() {
        if (inited) return;
        inited = true;

        Events.on(EventType.ClientLoadEvent.class, e -> {
            Core.settings.defaults(keyEnabled, true);
            Core.settings.defaults(keyOverlayWindowVisible, true);
            Core.settings.defaults(keyTemplateInit, false);

            ensureTemplateDefaults();
            reloadRuntimeSettings();
            reloadTemplatesFromSettings();
            nativeMarkers.tryInit();
            vanillaPingMarkers.tryInit();
            ensureUiAttached();
        });

        Events.on(EventType.WorldLoadEvent.class, e -> {
            closePanel();
            removeMarkHitter();
            clearChatMarks();
            lastCapturedKey = "";
            lastChatCaptureAt = 0f;
        });

        Events.on(EventType.ClientChatEvent.class, e -> {
            String selfName = player == null ? "You" : player.name;
            captureChatMarks(e.message, selfName);
        });
        Events.on(EventType.PlayerChatEvent.class, e -> {
            String senderName = e.player == null ? "Unknown" : e.player.name;
            captureChatMarks(e.message, senderName);
        });

        Events.run(EventType.Trigger.update, CustomMarkerFeature::update);
    }

    public static void buildSettings(SettingsMenuDialog.SettingsTable table) {
        table.pref(new RbmStyle.IconCheckSetting(keyEnabled, true, Icon.mapSmall, null));
        table.pref(new RbmStyle.ActionButtonSetting("cm-edit-templates", Icon.edit, CustomMarkerFeature::showTemplateEditor));
        table.pref(new RbmStyle.ActionButtonSetting("cm-reset-templates", Icon.refreshSmall, CustomMarkerFeature::confirmResetTemplatesToDefaults));

        reloadRuntimeSettings();
        reloadTemplatesFromSettings();
    }

    private static void update() {
        try(NeonProfiler.Scope ignored = NeonProfiler.timeRoot("CM", "Update", "update", NeonProfiler.threadMain)){
        reloadRuntimeSettings();

        if(!enabled){
            closePanel();
            removeMarkHitter();
            syncOverlayButtonWindow(false);
            return;
        }

        guardChatWindowScrollFocus();

        if (Time.time >= nextAttachTryAt) {
            nextAttachTryAt = Time.time + 60f;
            ensureUiAttached();
        }
        if (Time.time >= nextOverlaySyncAt) {
            nextOverlaySyncAt = Time.time + overlaySyncIntervalTicks;
            syncOverlayWindowStateFromOverlayUi();
        }
        syncOverlayButtonWindow(false);

        if (!canUseMarkerUi()) {
            closePanel();
            removeMarkHitter();
            return;
        }

        if (Core.scene != null && (Core.scene.hasField() || Core.scene.hasDialog())) return;

        if (keyShowPanel.value.key != KeyCode.unset && Core.input.keyTap(keyShowPanel)) {
            showPanelAtMouse();
        }
        if (keyPickLocation.value.key != KeyCode.unset && Core.input.keyTap(keyPickLocation)) {
            toggleMarkHitterUI();
        }
        }
    }

    private static void guardChatWindowScrollFocus() {
        if (Core.scene == null || chatMarksWindowContent == null) return;

        Element scrollFocus = Core.scene.getScrollFocus();
        if (scrollFocus == null || !scrollFocus.isDescendantOf(chatMarksWindowContent)) return;

        Vec2 stagePos = Core.scene.screenToStageCoordinates(Tmp.v1.set(Core.input.mouseX(), Core.input.mouseY()));
        Element hover = Core.scene.hit(stagePos.x, stagePos.y, true);
        if (hover == null || !hover.isDescendantOf(chatMarksWindowContent)) {
            clearSceneUiFocus();
        }
    }

    private static void reloadRuntimeSettings() {
        enabled = Core.settings.getBool(keyEnabled, true);
        overlayWindowVisible = Core.settings.getBool(keyOverlayWindowVisible, true);
    }

    private static void syncOverlayWindowStateFromOverlayUi() {
        if (xOverlayWindow == null || xOverlayWindow.asElement() == null || !xOverlayUi.isSupported()) return;
        if (!enabled) return;

        Boolean visible = xOverlayWindow.getEnabled();
        if (visible == null || visible == overlayWindowVisible) return;

        overlayWindowVisible = visible;
        lastOverlayVisible = visible;
        Core.settings.put(keyOverlayWindowVisible, visible);
    }

    private static boolean canUseMarkerUi() {
        if (headless) return false;
        if (ui == null || ui.hudGroup == null || ui.hudfrag == null) return false;
        if (!ui.hudfrag.shown) return false;
        if (state == null || !state.isGame()) return false;
        if (world == null || world.isGenerating()) return false;
        return Core.camera != null;
    }

    private static void ensureUiAttached() {
        if (ui == null || ui.hudGroup == null) return;

        Element existingPanel = ui.hudGroup.find(panelName);
        if (existingPanel instanceof MarkerPanel) {
            panelElement = (MarkerPanel) existingPanel;
        } else {
            if (existingPanel != null) existingPanel.remove();
            panelElement = new MarkerPanel();
            panelElement.name = panelName;
            ui.hudGroup.addChildAt(0, panelElement);
        }

        ensureOverlayButtonAttached();
        ensureChatListWindowAttached();
    }

    private static void ensureOverlayButtonAttached() {
        if (xOverlayUi.isSupported()) {
            removeFallbackOverlayHost();

            if (xOverlayWindow == null) {
                xOverlayWindow = xOverlayUi.registerWindow(
                    overlayWindowName,
                    createOverlayButtonContent(),
                    () -> true
                );
                if (xOverlayWindow != null) {
                    xOverlayWindow.configure(true, false);
                    Boolean visible = xOverlayWindow.getEnabled();
                    if (visible != null) {
                        overlayWindowVisible = visible;
                        lastOverlayVisible = visible;
                        Core.settings.put(keyOverlayWindowVisible, visible);
                    }
                }
            }
            return;
        }

        Element existing = ui.hudGroup.find(overlayButtonName);
        if (existing instanceof Table) {
            fallbackOverlayHost = (Table) existing;
        } else {
            if (existing != null) existing.remove();
            fallbackOverlayHost = createFallbackOverlayHost();
            ui.hudGroup.addChild(fallbackOverlayHost);
            fallbackOverlayHost.toFront();
        }

        if (fallbackOverlayHost != null) {
            fallbackOverlayHost.visible = desiredOverlayVisible() && canUseMarkerUi();
        }
    }

    private static void ensureChatListWindowAttached() {
        if (!xOverlayUi.isSupported()) return;
        if (xChatListWindow != null) return;

        chatMarksWindowContent = new ChatMarksWindow();
        xChatListWindow = xOverlayUi.registerWindow(
            chatListWindowName,
            chatMarksWindowContent,
            () -> state != null && state.isGame()
        );
        if (xChatListWindow != null) {
            xChatListWindow.configure(false, true);
        }
    }

    private static void removeFallbackOverlayHost() {
        if (fallbackOverlayHost != null) {
            fallbackOverlayHost.remove();
            fallbackOverlayHost = null;
        }
    }

    private static Table createFallbackOverlayHost() {
        Table host = new Table();
        host.name = overlayButtonName;
        host.setFillParent(true);
        host.touchable = Touchable.childrenOnly;
        host.bottom().left();
        host.add(createOverlayButtonContent()).pad(6f);
        host.update(() -> host.visible = desiredOverlayVisible() && canUseMarkerUi() && !xOverlayUi.isSupported());
        return host;
    }

    private static Table createOverlayButtonContent() {
        Table content = new Table(VscodeSettingsStyle.cardBackground());
        content.defaults().size(mindustry.Vars.iconMed + 6f).pad(1f);

        Table trigger = new Table();
        trigger.touchable = Touchable.enabled;
        trigger.background(VscodeSettingsStyle.headerBackground());
        trigger.image(Icon.mapSmall).size(mindustry.Vars.iconMed - 4f).color(VscodeSettingsStyle.accentColor());
        trigger.addListener(new InputListener() {
            @Override
            public boolean touchDown(InputEvent event, float x, float y, int pointer, KeyCode button) {
                onOverlayButtonPressed();
                event.stop();
                return false;
            }
        });

        content.add(trigger).tooltip("@cm.overlay.tooltip");
        return content;
    }

    private static void onOverlayButtonPressed() {
        if (!canUseMarkerUi()) return;

        // Defer to next frame; toggling OverlayUI during the same touch event can invalidate the button actor.
        Core.app.post(() -> {
            if (!canUseMarkerUi()) return;

            xOverlayUi.closeEditorIfOpen();
            if (markHitter == null) {
                markHitter = createMarkHitter();
            }
            if (markHitter.parent == null) {
                ui.hudGroup.addChildAt(0, markHitter);
            }
        });
    }

    private static boolean desiredOverlayVisible() {
        return enabled && overlayWindowVisible;
    }

    private static void syncOverlayButtonWindow(boolean force) {
        if (xOverlayWindow == null || xOverlayWindow.asElement() == null) return;

        boolean visible = desiredOverlayVisible();
        if (!force && visible == lastOverlayVisible) return;
        lastOverlayVisible = visible;
        xOverlayWindow.setEnabledAndPinned(visible, visible);
    }

    private static void showPanelAtMouse() {
        if (!canUseMarkerUi()) return;
        panelWorld.set(Core.input.mouseWorldX(), Core.input.mouseWorldY());
        panelVisible = true;
        removeMarkHitter();
    }

    private static void closePanel() {
        panelVisible = false;
    }

    private static void toggleMarkHitterUI() {
        if (!canUseMarkerUi()) return;

        if (markHitter == null) {
            markHitter = createMarkHitter();
        }

        if (markHitter.parent == null) {
            ui.hudGroup.addChildAt(0, markHitter);
        } else {
            markHitter.remove();
        }
    }

    private static Table createMarkHitter() {
        Table t = new Table();
        t.setFillParent(true);
        t.touchable = Touchable.enabled;
        t.background(((TextureRegionDrawable) Tex.whiteui).tint(0.07f, 0.12f, 0.18f, 0.45f));
        t.center().add("@cm.pickmode.tip", Styles.outlineLabel);
        t.addListener(new InputListener() {
            @Override
            public boolean touchDown(InputEvent event, float x, float y, int pointer, KeyCode button) {
                showPanelAtMouse();
                Core.app.post(CustomMarkerFeature::removeMarkHitter);
                event.stop();
                return false;
            }
        });
        return t;
    }

    private static void removeMarkHitter() {
        if (markHitter != null) {
            markHitter.remove();
        }
    }

    private static void confirmClearChatMarks() {
        if (chatMarks.isEmpty()) return;
        if (ui == null) {
            clearChatMarks();
            return;
        }
        ui.showConfirm(
            "@confirm",
            Core.bundle.get("cm.chatmarks.clear.confirm", "Clear all captured chat coordinate markers?"),
            CustomMarkerFeature::clearChatMarks
        );
    }

    private static void clearChatMarks() {
        chatMarks.clear();
        chatMarksDirty = true;
        if (chatMarksWindowContent != null) {
            chatMarksWindowContent.rebuildIfNeeded();
        }
    }

    private static void captureChatMarks(String message, String senderName) {
        if (message == null || message.isEmpty()) return;

        String stripped = Strings.stripColors(message).trim();
        if (stripped.isEmpty()) return;
        String sender = Strings.stripColors(senderName == null ? "Unknown" : senderName).trim();
        if (sender.isEmpty()) sender = "Unknown";

        // Sending in multiplayer can fire both ClientChatEvent and PlayerChatEvent for the same line.
        String dedupeKey = sender + "|" + stripped;
        if (dedupeKey.equals(lastCapturedKey) && Time.time - lastChatCaptureAt <= 30f) return;
        lastCapturedKey = dedupeKey;
        lastChatCaptureAt = Time.time;

        Matcher matcher = coordPattern.matcher(stripped);
        boolean changed = false;
        while (matcher.find()) {
            int x, y;
            try {
                x = Integer.parseInt(matcher.group(1));
                y = Integer.parseInt(matcher.group(2));
            } catch (Throwable ignored) {
                continue;
            }

            String coordText = "(" + x + "," + y + ")";
            chatMarks.add(new ChatMarkEntry(x, y, coordText, sender));
            changed = true;

            if (chatMarks.size > maxChatMarks) {
                chatMarks.remove(0);
            }
        }

        if (changed) {
            chatMarksDirty = true;
            if (chatMarksWindowContent != null) {
                chatMarksWindowContent.rebuildIfNeeded();
            }
        }
    }

    private static void focusChatMark(ChatMarkEntry entry) {
        if (entry == null) return;
        if (!canUseMarkerUi()) return;
        if (control == null || control.input == null) return;

        float wx = entry.tileX * tilesize + tilesize / 2f;
        float wy = entry.tileY * tilesize + tilesize / 2f;

        float minx = tilesize / 2f;
        float miny = tilesize / 2f;
        float maxx = Math.max(minx, world.unitWidth() - tilesize / 2f);
        float maxy = Math.max(miny, world.unitHeight() - tilesize / 2f);
        wx = Mathf.clamp(wx, minx, maxx);
        wy = Mathf.clamp(wy, miny, maxy);

        control.input.panCamera(Tmp.v1.set(wx, wy));

        String markText = "<CM><Saved>(" + entry.tileX + "," + entry.tileY + ")";
        dispatchMarkerCompat(markText, entry.tileX, entry.tileY);

        // Run twice to survive late focus re-assignments from click handlers.
        Core.app.post(() -> Core.app.post(CustomMarkerFeature::clearSceneUiFocus));
    }

    private static void clearSceneUiFocus() {
        if (Core.scene == null) return;
        if (chatMarksWindowContent != null) {
            Core.scene.unfocus(chatMarksWindowContent);
        }
        Core.scene.setScrollFocus(null);
        Core.scene.setKeyboardFocus(null);
        Core.scene.cancelTouchFocus();
    }

    private static void tryInitChatModeAccessors() {
        if (chatModeAccessorsInitialized) return;
        chatModeAccessorsInitialized = true;
        if (ui == null || ui.chatfrag == null) return;

        try {
            chatModeField = ui.chatfrag.getClass().getDeclaredField("mode");
            chatModeField.setAccessible(true);
            chatModeNormalizedPrefixMethod = chatModeField.getType().getMethod("normalizedPrefix");
        } catch (Throwable ignored) {
            chatModeField = null;
            chatModeNormalizedPrefixMethod = null;
        }
    }

    private static String currentChatPrefix() {
        if (ui == null || ui.chatfrag == null) return "";
        tryInitChatModeAccessors();
        if (chatModeField == null || chatModeNormalizedPrefixMethod == null) return "";

        try {
            Object mode = chatModeField.get(ui.chatfrag);
            if (mode == null) return "";
            Object prefix = chatModeNormalizedPrefixMethod.invoke(mode);
            return prefix instanceof String ? (String)prefix : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static void sendChatMessageCompat(String message) {
        if (message == null || message.isEmpty()) return;
        Call.sendChatMessage(currentChatPrefix() + message);
    }

    private static void dispatchMarkerCompat(String message, int tileX, int tileY) {
        xMarkers.mark(message, tileX, tileY);
        nativeMarkers.tryMark(message, tileX, tileY);
        vanillaPingMarkers.tryPing(message, tileX, tileY);
    }

    private static void markCurrent(int index) {
        if (!canUseMarkerUi()) return;
        if (index < 0 || index >= templateCount) return;

        if (Time.time < nextMarkAllowedAt) {
            if (ui != null) {
                ui.announce(Core.bundle.get("cm.toast.cooldown", "Please do not mark too frequently."));
            }
            return;
        }
        nextMarkAllowedAt = Time.time + markCooldown;

        int tileX = World.toTile(panelWorld.x);
        int tileY = World.toTile(panelWorld.y);
        String message = formatMarkerMessage(index, tileX, tileY);

        if (net != null && net.active()) {
            sendChatMessageCompat(message);
        } else if (ui != null && ui.hudfrag != null) {
            ui.hudfrag.showToast("[accent]" + message + "[]");
        }

        dispatchMarkerCompat(message, tileX, tileY);

        // Ensure wheel focus returns to world zoom after marker interactions.
        Core.app.post(() -> Core.app.post(CustomMarkerFeature::clearSceneUiFocus));
    }

    private static boolean isChineseLocale() {
        Locale locale = Core.bundle == null ? null : Core.bundle.getLocale();
        return locale != null && "zh".equalsIgnoreCase(locale.getLanguage());
    }

    private static String defaultFirstPart(int index) {
        return defaultFirst[Mathf.clamp(index, 0, defaultFirst.length - 1)];
    }

    private static String defaultSecondPart(int index) {
        int i = Mathf.clamp(index, 0, defaultSecondEn.length - 1);
        return isChineseLocale() ? defaultSecondZh[i] : defaultSecondEn[i];
    }

    private static String formatMarkerMessage(int index, int x, int y) {
        String first = sanitizeToken(firstParts[index], defaultFirstPart(index));
        String second = sanitizeToken(secondParts[index], defaultSecondPart(index));
        return "<" + first + "><" + second + ">(" + x + "," + y + ")";
    }

    private static void ensureTemplateDefaults() {
        if (Core.settings.getBool(keyTemplateInit, false) && Core.settings.has(keyTemplates)) return;
        saveTemplateEntries(defaultTemplateEntries());
        Core.settings.put(keyTemplateInit, true);
    }

    private static void confirmResetTemplatesToDefaults() {
        confirmResetTemplates(CustomMarkerFeature::resetTemplatesToDefaults);
    }

    private static void confirmResetTemplates(Runnable onConfirm) {
        if (ui == null) {
            onConfirm.run();
            return;
        }
        ui.showConfirm(
            "@confirm",
            Core.bundle.get("cm.templates.reset.confirm", "Reset all custom marker templates to defaults?"),
            onConfirm
        );
    }

    private static void resetTemplatesToDefaults() {
        saveTemplateEntries(defaultTemplateEntries());
        reloadTemplatesFromSettings();
        if (ui != null && ui.hudfrag != null) {
            ui.hudfrag.showToast(Core.bundle.get("cm.toast.templates-reset", "Marker templates reset to defaults."));
        }
    }

    private static Seq<String> defaultTemplateEntries() {
        Seq<String> out = new Seq<>();
        for (int i = 0; i < templateCount; i++) {
            out.add(encodeEntry(defaultFirstPart(i), defaultSecondPart(i)));
        }
        return out;
    }

    private static void reloadTemplatesFromSettings() {
        Seq<String> entries = normalizeTemplateEntries(loadTemplateEntries());
        saveTemplateEntries(entries);

        for (int i = 0; i < templateCount; i++) {
            String[] pair = decodeEntry(entries.get(i));
            firstParts[i] = sanitizeToken(pair[0], defaultFirstPart(i));
            secondParts[i] = sanitizeToken(pair[1], defaultSecondPart(i));
        }
    }

    private static Seq<String> normalizeTemplateEntries(Seq<String> entries) {
        Seq<String> out = new Seq<>();
        for (int i = 0; i < templateCount; i++) {
            String first = defaultFirstPart(i);
            String second = defaultSecondPart(i);

            if (entries != null && i < entries.size) {
                String[] pair = decodeEntry(entries.get(i));
                if (!pair[0].isEmpty()) first = pair[0];
                if (!pair[1].isEmpty()) second = pair[1];
            }
            out.add(encodeEntry(first, second));
        }
        return out;
    }

    private static Seq<String> loadTemplateEntries() {
        try {
            return Core.settings.getJson(keyTemplates, Seq.class, String.class, Seq::new);
        } catch (Throwable ignored) {
            return new Seq<>();
        }
    }

    private static void saveTemplateEntries(Seq<String> entries) {
        Core.settings.putJson(keyTemplates, String.class, entries);
    }

    private static String encodeEntry(String first, String second) {
        return sanitizeToken(first, "") + "|" + sanitizeToken(second, "");
    }

    private static String[] decodeEntry(String entry) {
        if (entry == null) return new String[]{"", ""};
        int split = entry.indexOf('|');
        if (split < 0) return new String[]{entry.trim(), ""};
        return new String[]{entry.substring(0, split).trim(), entry.substring(split + 1).trim()};
    }

    private static String sanitizeToken(String text, String fallback) {
        String out = text == null ? "" : text.trim();
        if (out.isEmpty()) out = fallback;
        out = out.replace("\n", " ")
            .replace("\r", " ")
            .replace("<", "")
            .replace(">", "")
            .replace("(", "")
            .replace(")", "");
        return out.trim();
    }

    private static void showTemplateEditor() {
        BaseDialog dialog = new BaseDialog(Core.bundle.get("cm.templates.title", "Custom marker templates"));
        dialog.closeOnBack();
        dialog.cont.background(VscodeSettingsStyle.panelBackground());
        dialog.cont.margin(8f);

        reloadTemplatesFromSettings();

        String[] firstEdit = new String[templateCount];
        String[] secondEdit = new String[templateCount];
        TextField[] firstFields = new TextField[templateCount];
        TextField[] secondFields = new TextField[templateCount];

        for (int i = 0; i < templateCount; i++) {
            firstEdit[i] = firstParts[i];
            secondEdit[i] = secondParts[i];
        }

        dialog.cont.table(VscodeSettingsStyle.sectionHeaderBackground(), header -> {
            header.left().margin(8f);
            header.add(Core.bundle.get("cm.templates.col.first", "First content")).color(VscodeSettingsStyle.accentColor()).growX().left().pad(6f);
            header.add(Core.bundle.get("cm.templates.col.second", "Second content")).color(VscodeSettingsStyle.accentColor()).growX().left().pad(6f);
        }).growX().row();

        float sceneW = Core.scene != null ? Core.scene.getWidth() : Core.graphics.getWidth();
        float sceneH = Core.scene != null ? Core.scene.getHeight() : Core.graphics.getHeight();

        dialog.cont.pane(Styles.noBarPane, body -> {
            body.defaults().growX().pad(4f);
            for (int i = 0; i < templateCount; i++) {
                final int index = i;
                body.table(VscodeSettingsStyle.hudCardBackground(), line -> {
                    line.left().margin(6f);
                    line.add((index + 1) + ".").width(28f).color(VscodeSettingsStyle.accentColor());

                    firstFields[index] = line.field(firstEdit[index], VscodeSettingsStyle.flatFieldStyle(), text -> firstEdit[index] = text).growX().height(34f).get();
                    firstFields[index].setMessageText(Core.bundle.get("cm.templates.first.hint", "First content in <...>"));

                    line.add(" ").width(8f);

                    secondFields[index] = line.field(secondEdit[index], VscodeSettingsStyle.flatFieldStyle(), text -> secondEdit[index] = text).growX().height(34f).get();
                    secondFields[index].setMessageText(Core.bundle.get("cm.templates.second.hint", "Second content in <...>"));
                }).growX().row();
            }
        }).grow().maxHeight(Math.min(440f, sceneH * 0.75f)).row();

        boolean narrow = sceneW < 560f;
        float btnWidth = narrow
            ? Math.min(220f, Math.max(120f, (sceneW - 48f) / 2f))
            : Math.min(220f, Math.max(140f, (sceneW - 64f) / 3f));
        dialog.buttons.defaults().size(btnWidth, 54f).pad(4f);
        dialog.buttons.button("@back", Icon.left, VscodeSettingsStyle.flatButtonStyle(), dialog::hide);
        dialog.buttons.button("@cm.templates.reset", Icon.refresh, VscodeSettingsStyle.flatButtonStyle(), () -> {
            confirmResetTemplates(() -> {
                for (int i = 0; i < templateCount; i++) {
                    String first = defaultFirstPart(i);
                    String second = defaultSecondPart(i);
                    firstFields[i].setText(first);
                    secondFields[i].setText(second);
                    firstEdit[i] = first;
                    secondEdit[i] = second;
                }
            });
        });
        if (narrow) dialog.buttons.row();
        dialog.buttons.button("@cm.templates.save", Icon.ok, VscodeSettingsStyle.flatButtonStyle(), () -> {
            Seq<String> out = new Seq<>();
            for (int i = 0; i < templateCount; i++) {
                String first = sanitizeToken(firstFields[i].getText(), defaultFirstPart(i));
                String second = sanitizeToken(secondFields[i].getText(), defaultSecondPart(i));
                out.add(encodeEntry(first, second));
            }
            saveTemplateEntries(out);
            reloadTemplatesFromSettings();
            dialog.hide();
        }).colspan(narrow ? 2 : 1);

        dialog.show();
    }

    private static void drawLabel(float x, float y, String text, Color color) {
        Font font = Fonts.outline;
        if (font == null) return;
        float targetScale = 0.8f / Math.max(0.0001f, Scl.scl(1f));
        if (!Float.isFinite(targetScale) || targetScale <= 0f) return;

        GlyphLayout layout = Pools.obtain(GlyphLayout.class, GlyphLayout::new);
        boolean ints = font.usesIntegerPositions();
        float prevScaleX = font.getData().scaleX;
        float prevScaleY = font.getData().scaleY;
        try {
            font.setUseIntegerPositions(false);
            font.getData().setScale(targetScale);

            layout.setText(font, text);

            font.setColor(color);
            font.draw(text, x, y + layout.height / 2f, 0f, Align.center, false);
        } finally {
            font.getData().setScale(prevScaleX, prevScaleY);
            font.setColor(Color.white);
            font.setUseIntegerPositions(ints);
            Pools.free(layout);
        }
    }

    private static class MarkerPanel extends Element {
        private final Circle outer = new Circle(0f, 0f, Scl.scl(120f));
        private final Circle inner = new Circle(0f, 0f, Scl.scl(60f));

        MarkerPanel() {
            touchable = Touchable.enabled;

            addListener(new InputListener() {
                @Override
                public boolean touchDown(InputEvent event, float x, float y, int pointer, KeyCode button) {
                    if (!panelVisible) return false;

                    if (inner.contains(x, y)) {
                        markCurrent(0);
                    } else if (outer.contains(x, y)) {
                        int sectors = templateCount - 1;
                        int selected = Mathf.round(Mathf.angle(x, y) / 360f * sectors) % sectors;
                        markCurrent(1 + selected);
                    }

                    closePanel();
                    event.stop();
                    return true;
                }
            });
        }

        @Override
        public void updateVisibility() {
            visible = panelVisible && enabled && canUseMarkerUi();
        }

        @Override
        public void act(float delta) {
            super.act(delta);
            if (!panelVisible) return;
            Vec2 projected = Core.camera.project(Tmp.v1.set(panelWorld));
            setPosition(projected.x, projected.y);
        }

        @Override
        public void draw() {
            if (!visible) return;

            float outerRadius = outer.radius;
            float innerRadius = inner.radius;
            int sectors = templateCount - 1;

            Draw.z(Layer.overlayUI + 1f);
            Draw.color(panelBackgroundColor, 0.9f);
            Fill.circle(x, y, outerRadius);

            Draw.color(VscodeSettingsStyle.accentColor());
            Lines.stroke(Scl.scl(1.2f));
            Lines.circle(x, y, outerRadius);
            Lines.circle(x, y, innerRadius);

            for (int i = 0; i < sectors; i++) {
                Lines.lineAngle(x, y, 360f * (i - 0.5f) / sectors, outerRadius - innerRadius, innerRadius);
            }

            drawLabel(
                x,
                y,
                secondParts[0] + "\n(" + World.toTile(panelWorld.x) + "," + World.toTile(panelWorld.y) + ")",
                markerColors[0]
            );

            for (int i = 0; i < sectors; i++) {
                float angle = 360f * i / sectors;
                Vec2 center = Tmp.v1.trns(angle, (outerRadius + innerRadius) / 2f).add(x, y);
                drawLabel(center.x, center.y, secondParts[1 + i], markerColors[1 + i]);
            }

            Draw.reset();
        }

        @Override
        public Element hit(float x, float y, boolean touchable) {
            return this;
        }
    }

    private static class ChatMarkEntry {
        final int tileX;
        final int tileY;
        final String coordText;
        final String senderName;

        ChatMarkEntry(int tileX, int tileY, String coordText, String senderName) {
            this.tileX = tileX;
            this.tileY = tileY;
            this.coordText = coordText;
            this.senderName = senderName;
        }
    }

    private static class ChatMarksWindow extends Table {
        private final Table list = new Table();

        ChatMarksWindow() {
            super(VscodeSettingsStyle.panelBackground());
            margin(6f);
            touchable = Touchable.childrenOnly;
            defaults().growX().left().minWidth(0f);

            table(VscodeSettingsStyle.headerBackground(), header -> {
                header.left().defaults().left();
                header.margin(6f);
                header.add("@cm.chatmarks.title").color(VscodeSettingsStyle.accentColor()).padRight(8f);
                header.button(Icon.trashSmall, Styles.clearNonei, mindustry.Vars.iconMed, CustomMarkerFeature::confirmClearChatMarks)
                    .tooltip("@cm.chatmarks.clear");
            }).growX().row();

            list.left().top();
            list.defaults().growX().padTop(2f).minWidth(0f);

            pane(Styles.noBarPane, body -> body.add(list).growX().top().left())
                .grow()
                .minWidth(240f)
                .minHeight(120f)
                .maxHeight(420f)
                .padTop(6f)
                .row();

            // Let OverlayUI resize this window freely without snap-back.
            add(new PreferAnySize()).grow().row();
            rebuildIfNeeded();
        }

        void rebuildIfNeeded() {
            if (!chatMarksDirty) return;
            chatMarksDirty = false;

            list.clearChildren();
            if (chatMarks.isEmpty()) {
                list.add("@cm.chatmarks.empty").color(Color.lightGray).left().pad(6f).row();
                return;
            }

            for (int i = chatMarks.size - 1; i >= 0; i--) {
                ChatMarkEntry entry = chatMarks.get(i);
                String buttonText = entry.coordText + "  " + entry.senderName;
                TextButton button = new TextButton(buttonText, Styles.flatt);
                button.getLabel().setWrap(true);
                button.getLabelCell().growX().minWidth(0f).left().pad(3f);
                button.clicked(() -> focusChatMark(entry));
                list.add(button).growX().minHeight(42f).left().row();
            }
        }

        @Override
        public void act(float delta) {
            super.act(delta);
            rebuildIfNeeded();
        }
    }

    private static class PreferAnySize extends Element {
        @Override
        public float getMinWidth() {
            return 0f;
        }

        @Override
        public float getPrefWidth() {
            return getWidth();
        }

        @Override
        public float getMinHeight() {
            return 0f;
        }

        @Override
        public float getPrefHeight() {
            return getHeight();
        }
    }

    private static class NativeMarkers {
        private static final float markerLifetime = 1800f;
        private static final float pointRadius = 6f;
        private static final float pointStroke = 11f;
        private static final float textYOffset = 14f;

        private boolean initialized;
        private boolean available;
        private Constructor<?> pointMarkerCtor;
        private Constructor<?> textMarkerCtor;
        private Method createMarker;
        private Method removeMarker;
        private Field minimapField;
        private int nextMarkerSeq = 1;

        void tryInit() {
            if (initialized) return;
            initialized = true;

            try {
                Class<?> objectiveMarker = Class.forName("mindustry.game.MapObjectives$ObjectiveMarker");
                Class<?> pointMarker = Class.forName("mindustry.game.MapObjectives$PointMarker");
                Class<?> textMarker = Class.forName("mindustry.game.MapObjectives$TextMarker");
                Class<?> callClass = Class.forName("mindustry.gen.Call");

                pointMarkerCtor = pointMarker.getConstructor(int.class, int.class, float.class, float.class, Color.class);
                textMarkerCtor = textMarker.getConstructor(String.class, float.class, float.class);
                createMarker = callClass.getMethod("createMarker", int.class, objectiveMarker);
                removeMarker = callClass.getMethod("removeMarker", int.class);
                minimapField = objectiveMarker.getField("minimap");
                available = true;
            } catch (Throwable ignored) {
                available = false;
            }
        }

        void tryMark(String message, int tileX, int tileY) {
            if (!available || createMarker == null || removeMarker == null) return;

            String label = buildLabel(message);
            float worldX = tileX * tilesize;
            float worldY = tileY * tilesize;
            int pointId = nextMarkerId();
            int textId = pointId + 1;
            boolean textCreated = false;

            try {
                Object pointMarker = pointMarkerCtor.newInstance(Math.round(worldX), Math.round(worldY), pointRadius, pointStroke, resolveColor(message));
                minimapField.setBoolean(pointMarker, true);
                createMarker.invoke(null, pointId, pointMarker);

                if (!label.isEmpty()) {
                    Object textMarker = textMarkerCtor.newInstance(label, worldX, worldY + textYOffset);
                    createMarker.invoke(null, textId, textMarker);
                    textCreated = true;
                }

                boolean finalTextCreated = textCreated;
                Time.run(markerLifetime, () -> {
                    tryRemove(pointId);
                    if (finalTextCreated) {
                        tryRemove(textId);
                    }
                });
            } catch (Throwable ignored) {
                available = false;
            }
        }

        private void tryRemove(int markerId) {
            if (!available || removeMarker == null) return;

            try {
                removeMarker.invoke(null, markerId);
            } catch (Throwable ignored) {
                available = false;
            }
        }

        private int nextMarkerId() {
            int playerPart = player == null ? 0 : (player.id & 1023);
            int id = (playerPart << 20) | (nextMarkerSeq++ << 1);
            if (nextMarkerSeq >= (1 << 19)) {
                nextMarkerSeq = 1;
            }
            return Math.max(id, 2);
        }

        private Color resolveColor(String message) {
            int index = resolveTemplateIndex(message);
            return markerColors[Mathf.clamp(index, 0, markerColors.length - 1)].cpy();
        }

        private int resolveTemplateIndex(String message) {
            if (message == null) return 0;

            String trimmed = message.trim();
            for (int i = 0; i < templateCount; i++) {
                String first = sanitizeToken(firstParts[i], defaultFirstPart(i));
                String second = sanitizeToken(secondParts[i], defaultSecondPart(i));
                if (trimmed.startsWith("<" + first + "><" + second + ">")) {
                    return i;
                }
            }

            String lower = trimmed.toLowerCase(Locale.ROOT);
            if (lower.contains("<gather>") || trimmed.contains("集合")) return 1;
            if (lower.contains("<attack>") || trimmed.contains("攻击")) return 2;
            if (lower.contains("<defend>") || trimmed.contains("防御")) return 3;
            if (lower.contains("<what>") || lower.contains("<question>") || trimmed.contains("问号")) return 4;
            return 0;
        }

        private String buildLabel(String message) {
            if (message == null) return "";

            Matcher matcher = templatedMarkerPattern.matcher(message.trim());
            if (matcher.matches()) {
                String second = sanitizeLabel(matcher.group(2));
                if (!second.isEmpty()) return second;
                return sanitizeLabel(matcher.group(1));
            }

            String plain = coordPattern.matcher(message).replaceAll("");
            plain = plain.replace('<', ' ').replace('>', ' ').trim();
            plain = sanitizeLabel(plain);
            return plain.length() > 24 ? plain.substring(0, 24) : plain;
        }

        private String sanitizeLabel(String text) {
            return text == null ? "" : text.replace('\n', ' ').replace('\r', ' ').trim();
        }
    }

    private static class VanillaPingMarkers {
        private boolean initialized;
        private boolean available;
        private Method pingLocation;

        void tryInit() {
            if (initialized) return;
            initialized = true;

            try {
                pingLocation = Call.class.getMethod("pingLocation", mindustry.gen.Player.class, float.class, float.class, String.class);
                available = true;
            } catch (Throwable ignored) {
                available = false;
                pingLocation = null;
            }
        }

        void tryPing(String message, int tileX, int tileY) {
            if (!available || pingLocation == null) return;
            if (net == null || !net.active() || player == null) return;

            try {
                float worldX = tileX * tilesize;
                float worldY = tileY * tilesize;
                String label = nativeMarkers.buildLabel(message);
                pingLocation.invoke(null, player, worldX, worldY, label.isEmpty() ? null : label);
            } catch (Throwable ignored) {
                available = false;
                pingLocation = null;
            }
        }
    }
}
