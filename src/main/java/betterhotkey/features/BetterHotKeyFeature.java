package betterhotkey.features;

import arc.Core;
import arc.Events;
import arc.func.Cons;
import arc.graphics.Color;
import arc.input.KeyBind;
import arc.input.KeyCode;
import arc.scene.Group;
import arc.scene.Element;
import arc.scene.ui.ImageButton;
import arc.scene.ui.Label;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.scene.style.TextureRegionDrawable;
import arc.scene.ui.CheckBox;
import arc.scene.ui.TextButton;
import arc.scene.ui.TextField;
import arc.scene.ui.layout.Cell;
import arc.scene.ui.layout.Table;
import arc.struct.ObjectMap;
import arc.struct.ObjectSet;
import arc.struct.Seq;
import arc.util.Strings;
import arc.util.Align;
import arc.util.Time;
import mindustry.Vars;
import mindustry.game.EventType;
import mindustry.content.Blocks;
import mindustry.gen.Icon;
import mindustry.input.InputHandler;
import mindustry.type.Category;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;
import mindustry.ui.dialogs.SettingsMenuDialog;
import mindustry.world.blocks.environment.Cliff;
import mindustry.world.blocks.environment.Floor;
import mindustry.world.blocks.environment.Prop;
import mindustry.world.blocks.environment.RemoveOre;
import mindustry.world.blocks.environment.RemoveWall;
import mindustry.world.Block;

import java.lang.reflect.Field;
import java.util.Locale;

import static mindustry.Vars.content;
import static mindustry.Vars.control;
import static mindustry.Vars.player;
import static mindustry.Vars.state;
import static mindustry.Vars.ui;

public class BetterHotKeyFeature {
    private static final String keyEnabled = "bhk-enabled";
    private static final String keyKeepOrder = "bhk-keep-order";
    private static final String keyCustomEnabled = "bhk-custom-enabled";
    private static final String keySkipTerrainHotkeys = "bhk-skip-terrain-hotkeys";
    private static final String keySkipTerrainIgnoreList = "bhk-skip-terrain-ignore-list";
    private static final String keyShowIconHotkeys = "bhk-show-icon-hotkeys";
    private static final String keyMenuColumns = "bhk-menu-columns";
    private static final String keyIconHotkeyColor = "bhk-icon-hotkey-color";
    private static final String keyBadgeFontScale = "bhk-badge-font-scale";
    private static final String legacyKeyInfoFontScale = "bhk-info-font-scale";
    private static final String keyGroups = "bhk-groups";

    private static final long comboTimeoutMs = 700L;
    private static final float defaultBadgeFontScale = 0.38f;

    private static boolean inited;
    private static boolean enabled;
    private static boolean keepOrder;
    private static boolean customEnabled;
    private static boolean skipTerrainHotkeys;
    private static boolean showIconHotkeys;
    private static int menuColumns;
    private static float badgeFontScale;

    private static final Color defaultIconHotkeyColor = Color.valueOf("ff4d4d");
    private static final Color iconHotkeyColor = new Color(defaultIconHotkeyColor);

    private static final Seq<String> skipTerrainIgnoreNames = new Seq<>();
    private static final ObjectSet<String> skipTerrainIgnoreSet = new ObjectSet<>();

    private static final Seq<GroupConfig> groups = new Seq<>();
    private static final Seq<CompiledBinding> compiledBindings = new Seq<>();
    private static final Seq<KeyCode> watchedKeys = new Seq<>();
    private static final Seq<KeyCode> tappedKeys = new Seq<>();
    private static boolean compiledDirty = true;

    private static boolean categoryCacheDirty = true;
    private static final ObjectMap<Category, Seq<Block>> categoryBlocksWithTerrainCache = new ObjectMap<>();
    private static final ObjectMap<Category, Seq<Block>> categoryBlocksSkipTerrainCache = new ObjectMap<>();

    private static int lastBadgeCellFingerprint = -1;
    private static Category lastBadgeCategory;
    private static int lastBadgeSettingsFingerprint;
    private static int lastKeepOrderFingerprint = -1;
    private static Category lastKeepOrderCategory;
    private static int lastKeepOrderSettingsFingerprint;

    private static final Seq<KeyCode> pendingKeys = new Seq<>();
    private static long pendingAt;

    private static boolean reflectReady;
    private static Field fieldBlockTable;
    private static Field fieldCurrentCategory;
    private static Field fieldSelectedBlocks;
    private static Field fieldBlockSelectEnd;
    private static Field fieldBlockSelectSeq;
    private static Field fieldBlockSelectSeqMillis;
    private static Field fieldBlockSelect;

    private static boolean updateHooked;
    private static Block queuedBlock;
    private static Block deferredRemapBlock;

    private static boolean suppressSkipTerrainThisFrame;

    // Used to detect vanilla number-combo progress and to only remap once per tap.
    private static long lastHandledBlockSelectSeqMillis;
    private static int lastHandledBlockSelectSeq = -1;
    private static boolean lastHandledBlockSelectEnd;


    private static Table bhkInfoRow;
    private static Label bhkInfoCustom;
    private static Label bhkInfoNumber;
    private static Label bhkInfoOccupied;

    private static Field fieldTopTable;
    private static Field fieldMenuHoverBlock;

    private static final String nameVanillaHeaderLabel = "bhk-vanilla-header-label";
    private static final String nameBuildHotkeyBadge = "bhk-block-hotkey-badge";

    public static void init() {
        if (inited) return;
        inited = true;

        Core.settings.defaults(keyEnabled, true);
        Core.settings.defaults(keyKeepOrder, true);
        Core.settings.defaults(keyCustomEnabled, true);
        Core.settings.defaults(keySkipTerrainHotkeys, false);
        Core.settings.defaults(keyShowIconHotkeys, true);
        Core.settings.defaults(keyMenuColumns, 0);
        Core.settings.defaults(keyIconHotkeyColor, "ff4d4d");
        Core.settings.defaults(keyBadgeFontScale, Strings.fixed(defaultBadgeFontScale, 2));

        loadGroups();
        loadSkipTerrainIgnoreList();
        refreshSettings();

        Events.on(EventType.ClientLoadEvent.class, e -> {
            loadGroups();
            loadSkipTerrainIgnoreList();
            refreshSettings();
            rebuildCompiledBindings();
        });

        Events.on(EventType.WorldLoadEvent.class, e -> {
            clearPendingSequence();
            deferredRemapBlock = null;
            lastHandledBlockSelectSeqMillis = 0L;
            lastHandledBlockSelectSeq = -1;
            lastHandledBlockSelectEnd = false;
            categoryCacheDirty = true;
        });

        Events.on(EventType.UnlockEvent.class, e -> {
            categoryCacheDirty = true;
        });

        // Hook update after the UI is fully created.
        // This ensures vanilla build-menu hotkeys run first, then this mod can override.
        Events.on(EventType.ClientLoadEvent.class, e -> {
            if (updateHooked) return;
            updateHooked = true;

            // Flush queued selections after the vanilla build-menu code has processed inputs.
            Events.run(EventType.Trigger.uiDrawEnd, () -> {
                if (enabled && skipTerrainHotkeys) {
                    remapTerrainNumberHotkeysAfterVanilla();
                    sanitizeInvalidPlacementSelection();
                }

                Block b = queuedBlock;
                queuedBlock = null;
                if (b != null) {
                    selectBlock(b);
                }

                if (enabled) {
                    decorateBuildMenuInfo();
                }

                updateBuildMenuHotkeyBadges();
            });

            Events.run(EventType.Trigger.update, () -> {
                refreshSettings();
                if (!enabled) {
                    clearPendingSequence();
                    deferredRemapBlock = null;
                    return;
                }

                if (deferredRemapBlock != null) {
                    Block block = deferredRemapBlock;
                    deferredRemapBlock = null;
                    selectBlock(block);
                }

                suppressSkipTerrainThisFrame = false;

                if (state != null && state.rules != null && state.isGame()) {
                    state.rules.hideBannedBlocks = false;
                }

                if (keepOrder || menuColumns > 0) {
                    keepBannedBlocksInOriginalOrder();
                }

                if (customEnabled) {
                    updateCustomHotkeys();
                } else {
                    clearPendingSequence();
                }
            });
        });
    }

    public static void buildSettings(SettingsMenuDialog.SettingsTable table) {
        table.pref(new CenteredCheckSetting(keyEnabled, true, null));
        table.pref(new CenteredCheckSetting(keyKeepOrder, true, null));
        table.pref(new CenteredCheckSetting(keyCustomEnabled, true, null));
        table.pref(new CenteredCheckSetting(keySkipTerrainHotkeys, false, null));
        table.pref(new CenteredCheckSetting(keyShowIconHotkeys, true, null));

        table.pref(new SettingsMenuDialog.SettingsTable.Setting("bhk-open-display-config") {
            @Override
            public void add(SettingsMenuDialog.SettingsTable t) {
                TextButton b = t.button(title, BetterHotKeyFeature::showDisplayConfigDialog).growX().margin(14f).pad(6f).center().get();
                b.getLabel().setAlignment(Align.center);
                b.getLabelCell().growX().align(Align.center);
                t.row();
            }
        });

        table.pref(new SettingsMenuDialog.SettingsTable.Setting("bhk-open-ignore-list") {
            @Override
            public void add(SettingsMenuDialog.SettingsTable t) {
                TextButton b = t.button(title, BetterHotKeyFeature::showSkipTerrainIgnoreDialog).growX().margin(14f).pad(6f).center().get();
                b.getLabel().setAlignment(Align.center);
                b.getLabelCell().growX().align(Align.center);
                t.row();
            }
        });

        table.pref(new SettingsMenuDialog.SettingsTable.Setting("bhk-open-config") {
            @Override
            public void add(SettingsMenuDialog.SettingsTable t) {
                TextButton b = t.button(title, BetterHotKeyFeature::showConfigDialog).growX().margin(14f).pad(6f).center().get();
                b.getLabel().setAlignment(Align.center);
                b.getLabelCell().growX().align(Align.center);
                t.row();
            }
        });

        table.pref(new SettingsMenuDialog.SettingsTable.Setting("bhk-reset-config") {
            @Override
            public void add(SettingsMenuDialog.SettingsTable t) {
                TextButton b = t.button(title, () -> {
                    Runnable doReset = () -> {
                        groups.clear();
                        groups.add(defaultGroup());
                        saveGroups();
                        compiledDirty = true;
                    };
                    if (Vars.ui != null) {
                        Vars.ui.showConfirm(
                            Core.bundle.get("bhk.reset.confirm.title", title),
                            Core.bundle.get("bhk.reset.confirm.message"),
                            doReset
                        );
                    } else {
                        doReset.run();
                    }
                }).growX().margin(14f).pad(6f).center().get();
                b.getLabel().setAlignment(Align.center);
                b.getLabelCell().growX().align(Align.center);
                t.row();
            }
        });

        loadGroups();
        loadSkipTerrainIgnoreList();
        refreshSettings();
        rebuildCompiledBindings();
    }

    private static void loadSkipTerrainIgnoreList() {
        skipTerrainIgnoreNames.clear();
        skipTerrainIgnoreSet.clear();

        Seq<String> names = Core.settings.getJson(keySkipTerrainIgnoreList, Seq.class, String.class, Seq::new);
        for (String s : names) {
            if (s == null) continue;
            String t = s.trim();
            if (t.isEmpty()) continue;
            if (skipTerrainIgnoreSet.add(t)) {
                skipTerrainIgnoreNames.add(t);
            }
        }
    }

    private static void saveSkipTerrainIgnoreList() {
        Core.settings.putJson(keySkipTerrainIgnoreList, String.class, skipTerrainIgnoreNames);
        categoryCacheDirty = true;
    }

    private static void refreshSettings() {
        enabled = Core.settings.getBool(keyEnabled, true);
        keepOrder = Core.settings.getBool(keyKeepOrder, true);
        customEnabled = Core.settings.getBool(keyCustomEnabled, true);
        skipTerrainHotkeys = Core.settings.getBool(keySkipTerrainHotkeys, false);
        showIconHotkeys = Core.settings.getBool(keyShowIconHotkeys, true);
        menuColumns = Math.max(0, Core.settings.getInt(keyMenuColumns, 0));
        iconHotkeyColor.set(parseStoredColor(Core.settings.getString(keyIconHotkeyColor, "ff4d4d"), defaultIconHotkeyColor));
        String storedBadgeFontScale = Core.settings.getString(keyBadgeFontScale, null);
        if (storedBadgeFontScale == null) {
            storedBadgeFontScale = Core.settings.getString(legacyKeyInfoFontScale, Strings.fixed(defaultBadgeFontScale, 2));
        }
        badgeFontScale = parseStoredBadgeFontScale(storedBadgeFontScale);
    }

    private static void applyLabelFontScale(Label label, float scale) {
        if (label == null) return;
        label.setFontScale(toRenderableFontScale(scale));
        label.invalidateHierarchy();
    }

    private static void loadGroups() {
        groups.clear();

        Seq<String> lines = Core.settings.getJson(keyGroups, Seq.class, String.class, Seq::new);
        GroupConfig current = null;

        for (String line : lines) {
            if (line == null || line.isEmpty()) continue;
            String[] parts = line.split("\\|", -1);
            if (parts.length == 0) continue;

            if ("G".equals(parts[0])) {
                if (parts.length < 3) continue;
                GroupConfig g = new GroupConfig();
                g.name = unescape(parts[1]);
                g.enabled = "1".equals(parts[2]);
                groups.add(g);
                current = g;
            } else if ("B".equals(parts[0])) {
                if (current == null) continue;
                BindingConfig b = parseBinding(parts);
                if (b != null) current.bindings.add(b);
            }
        }

        if (groups.isEmpty()) {
            groups.add(defaultGroup());
            saveGroups();
        }

        compiledDirty = true;
    }

    private static void saveGroups() {
        Seq<String> lines = new Seq<>();

        for (GroupConfig g : groups) {
            lines.add("G|" + escape(g.name) + "|" + (g.enabled ? "1" : "0"));
            for (BindingConfig b : g.bindings) {
                lines.add("B|" + escape(b.blockName) + "|" + escape(b.firstKey) + "|" + escape(b.secondKey) + "|" + escape(b.thirdKey) + "|" + escape(b.note));
            }
        }

        Core.settings.putJson(keyGroups, String.class, lines);
        compiledDirty = true;
    }

    private static GroupConfig defaultGroup() {
        GroupConfig g = new GroupConfig();
        g.name = Core.bundle.getOrNull("bhk.default.group") != null ? Core.bundle.get("bhk.default.group") : "Default Group";
        g.enabled = true;
        return g;
    }

    private static void rebuildCompiledBindings() {
        if (!compiledDirty) return;
        compiledDirty = false;

        compiledBindings.clear();
        watchedKeys.clear();
        ObjectSet<KeyCode> unique = new ObjectSet<>();

        for (GroupConfig g : groups) {
            if (g == null || !g.enabled) continue;

            for (BindingConfig b : g.bindings) {
                if (b == null || b.blockName == null || b.blockName.isEmpty()) continue;

                Block block = findBlockByName(b.blockName);
                KeyCode first = parseKeyCode(b.firstKey);
                KeyCode second = parseKeyCode(b.secondKey);
                KeyCode third = parseKeyCode(b.thirdKey);

                if (block == null || first == null || second == null) continue;
                if (!isCaptureKeyCandidate(first) || !isCaptureKeyCandidate(second)) continue;
                if (!isEmptyKey(b.thirdKey) && !isCaptureKeyCandidate(third)) continue;

                CompiledBinding out = new CompiledBinding();
                out.groupName = g.name;
                out.block = block;
                out.first = first;
                out.second = second;
                out.third = third;
                compiledBindings.add(out);

                if (unique.add(first)) watchedKeys.add(first);
                if (unique.add(second)) watchedKeys.add(second);
                if (third != null && unique.add(third)) watchedKeys.add(third);
            }
        }
    }

    private static void updateCustomHotkeys() {
        if (state == null || !state.isGame() || player == null || control == null || control.input == null) {
            clearPendingSequence();
            return;
        }
        if (ui == null || ui.hudfrag == null || !ui.hudfrag.shown) {
            clearPendingSequence();
            return;
        }
        if (ui.chatfrag != null && ui.chatfrag.shown()) {
            clearPendingSequence();
            return;
        }
        if (ui.consolefrag != null && ui.consolefrag.shown()) {
            clearPendingSequence();
            return;
        }
        if (Core.scene != null && (Core.scene.hasDialog() || Core.scene.hasField())) {
            clearPendingSequence();
            return;
        }

        rebuildCompiledBindings();
        if (compiledBindings.isEmpty()) {
            clearPendingSequence();
            return;
        }

        tappedKeys.clear();
        for (KeyCode key : watchedKeys) {
            if (key == null || key == KeyCode.unset) continue;
            if (Core.input.keyTap(key)) tappedKeys.add(key);
        }

        if (pendingKeys.size > 0 && Time.timeSinceMillis(pendingAt) > comboTimeoutMs) {
            clearPendingSequence();
        }

        if (tappedKeys.isEmpty()) return;

        for (KeyCode key : tappedKeys) {
            handleCustomHotkeyKey(key);
        }
    }

    private static void handleCustomHotkeyKey(KeyCode key) {
        if (key == null || key == KeyCode.unset) return;

        // Prefer continuing the current prefix. This makes shared prefixes deterministic:
        // an exact two-key match can fire immediately while its three-key extension remains possible.
        if (pendingKeys.size > 0 && hasContinuation(pendingKeys, key)) {
            pendingKeys.add(key);
            pendingAt = Time.millis();
            markCustomHotkeyKey(key);

            CompiledBinding exact = findExactBinding(pendingKeys);
            if (exact != null) {
                queueSelectBlock(exact.block);
                if (pendingKeys.size >= 3) {
                    clearPendingSequence();
                }
            }
            return;
        }

        // An unrelated key does not cancel the current prefix. A key that starts another
        // binding, however, starts that binding afresh.
        if (isFirstKey(key)) {
            pendingKeys.clear();
            pendingKeys.add(key);
            pendingAt = Time.millis();
            markCustomHotkeyKey(key);
        }
    }

    private static void clearPendingSequence() {
        pendingKeys.clear();
        pendingAt = 0L;
    }

    private static void markCustomHotkeyKey(KeyCode key) {
        if (isNumberKeyCode(key)) {
            suppressSkipTerrainThisFrame = true;
        }
    }

    private static boolean hasContinuation(Seq<KeyCode> prefix, KeyCode next) {
        for (CompiledBinding binding : compiledBindings) {
            if (binding == null || binding.length() <= prefix.size || !matchesPrefix(binding, prefix)) continue;
            if (binding.keyAt(prefix.size) == next) return true;
        }
        return false;
    }

    private static boolean isFirstKey(KeyCode key) {
        for (CompiledBinding binding : compiledBindings) {
            if (binding != null && binding.first == key) return true;
        }
        return false;
    }

    private static boolean matchesPrefix(CompiledBinding binding, Seq<KeyCode> prefix) {
        if (binding == null || prefix == null || prefix.size > binding.length()) return false;
        for (int i = 0; i < prefix.size; i++) {
            if (binding.keyAt(i) != prefix.get(i)) return false;
        }
        return true;
    }

    private static CompiledBinding findExactBinding(Seq<KeyCode> sequence) {
        for (CompiledBinding binding : compiledBindings) {
            if (binding == null || binding.length() != sequence.size) continue;
            if (matchesPrefix(binding, sequence)) return binding;
        }
        return null;
    }

    private static void queueSelectBlock(Block block) {
        if (block == null) return;
        // Apply immediately so placement logic uses the correct block,
        // then re-apply after vanilla UI hotkeys run (numbers are handled there).
        selectBlock(block);
        queuedBlock = block;
    }

    private static void remapTerrainNumberHotkeysAfterVanilla() {
        if (state == null || !state.isGame() || player == null || control == null || control.input == null) return;
        if (ui == null || ui.hudfrag == null || !ui.hudfrag.shown) return;
        if (ui.chatfrag != null && ui.chatfrag.shown()) return;
        if (ui.consolefrag != null && ui.consolefrag.shown()) return;
        if (Core.scene != null && (Core.scene.hasDialog() || Core.scene.hasField())) return;

        tryInitReflection();
        if (!reflectReady) return;

        try {
            Object pf = ui.hudfrag.blockfrag;
            if (pf == null) return;

            boolean end = fieldBlockSelectEnd.getBoolean(pf);
            int seq = fieldBlockSelectSeq.getInt(pf);
            long seqMillis = fieldBlockSelectSeqMillis.getLong(pf);

            // After timeout, a number tap starts category selection again.
            if (Time.timeSinceMillis(seqMillis) > 400L) return;

            // If a custom numeric hotkey was processed this frame, ignore/remap nothing.
            // Still mark it handled so it doesn't fire next frame.
            if (suppressSkipTerrainThisFrame) {
                lastHandledBlockSelectSeqMillis = seqMillis;
                lastHandledBlockSelectSeq = seq;
                lastHandledBlockSelectEnd = end;
                return;
            }

            // Only react once per vanilla combo update.
            if (seqMillis == lastHandledBlockSelectSeqMillis &&
                seq == lastHandledBlockSelectSeq &&
                end == lastHandledBlockSelectEnd) return;
            lastHandledBlockSelectSeqMillis = seqMillis;
            lastHandledBlockSelectSeq = seq;
            lastHandledBlockSelectEnd = end;

            // Category digit -> do nothing.
            if (seq == 0 && !end) return;

            Category cat = (Category) fieldCurrentCategory.get(pf);
            if (cat == null) return;

            Seq<Block> blocks = getByCategorySkipTerrain(cat);
            if (blocks.isEmpty()) return;

            int index;
            if (!end) {
                // 2-digit selection: the last digit is stored in seq (1..10).
                index = seq - 1;
            } else {
                // Vanilla resolves the third digit against its unfiltered list. Map the
                // selected block itself back into our filtered list; its original index
                // is not meaningful once terrain entries have been removed.
                Block vanillaSelected = control.input.block;
                if (vanillaSelected == null) return;
                index = indexOf(blocks, vanillaSelected);
                if (index < 0) return;
            }

            if (index < 0 || index >= blocks.size) return;

            Block remapped = blocks.get(index);
            if (remapped == null || !canSelect(remapped)) return;

            deferredRemapBlock = remapped;
        } catch (Throwable ignored) {
        }
    }

    private static void patchVanillaPlacementKeyComboLabel(Object pf, Table outer, Block display) {
        if (pf == null || outer == null || display == null) return;
        if (!reflectReady) return;

        try {
            if (outer.getChildren().isEmpty()) return;
            Element first = outer.getChildren().first();
            if (!(first instanceof Table)) return;
            Table inner = (Table) first;

            Table headerTable = null;
            for (Element e : inner.getChildren()) {
                if (e instanceof Table) {
                    headerTable = (Table) e;
                    break;
                }
            }
            if (headerTable == null) return;

            Label header = findVanillaHeaderLabel(headerTable, display);
            if (header == null) return;

            if (!nameVanillaHeaderLabel.equals(header.name)) {
                Label replacement = new Label("", header.getStyle());
                replacement.name = nameVanillaHeaderLabel;
                replacement.setWrap(true);
                replacement.setAlignment(header.getLabelAlign(), header.getLineAlign());
                replacement.setText(() -> currentPlacementHeaderText(pf));

                if (!replaceLabelInTable(headerTable, header, replacement)) return;
                header = replacement;
            }

            header.setText(() -> currentPlacementHeaderText(pf));
        } catch (Throwable ignored) {
        }
    }

    private static boolean replaceLabelInTable(Table table, Label oldLabel, Label newLabel) {
        if (table == null || oldLabel == null || newLabel == null) return false;

        for (Cell<?> cell : table.getCells()) {
            if (cell == null || !cell.hasElement()) continue;

            Element element = cell.get();
            if (element == oldLabel) {
                cell.setElement(newLabel);
                return true;
            }

            if (element instanceof Table && replaceLabelInTable((Table) element, oldLabel, newLabel)) {
                return true;
            }
        }

        return false;
    }

    private static String currentPlacementHeaderText(Object pf) {
        if (pf == null) return "";

        try {
            Block hover = (Block) fieldMenuHoverBlock.get(pf);
            Block display = hover != null ? hover : control.input.block;
            return display == null ? "" : buildPlacementHeaderText(pf, display);
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String buildPlacementHeaderText(Object pf, Block display) {
        if (pf == null || display == null) return "";

        String title = display.localizedName == null ? "" : display.localizedName;
        StringBuilder text = new StringBuilder(title);

        boolean useSkipTerrainOrder = enabled && skipTerrainHotkeys;
        String vanillaCombo = formatPlacementVanillaCombo(pf, display, useSkipTerrainOrder);
        if (!vanillaCombo.isEmpty()) {
            text.append(vanillaCombo);
        }

        if (enabled && customEnabled) {
            String custom = customComboFor(display);
            if (custom != null && !custom.isEmpty()) {
                text.append("\n[lightgray]")
                    .append(Core.bundle.get("bhk.info.custom"))
                    .append(":[] ")
                    .append(custom);
            }
        }

        if (enabled && skipTerrainHotkeys) {
            String numberCombo = formatPlacementNumberCombo(pf, display, true);
            if (isNumberComboOccupiedByCustom(display, numberCombo)) {
                text.append("\n[red]")
                    .append(Core.bundle.get("bhk.info.occupied"))
                    .append("[]");
            }
        }

        return text.toString();
    }

    private static void sanitizeInvalidPlacementSelection() {
        if (control == null || control.input == null) return;

        // The terrain-skip number-key remap may have already resolved a valid target
        // for this press (deferredRemapBlock). When MindustryX's allUnlocked (解禁)
        // reveals hidden blocks, vanilla can hand air/spawn to the selection; the
        // air/spawn fallback must not override the remapped block.
        if (deferredRemapBlock != null) return;

        Block current = control.input.block;
        if (!shouldForceDistributionFallback(current)) return;

        Block fallback = pickDistributionFallback();
        if (fallback == null || fallback == current) return;

        deferredRemapBlock = null;
        queueSelectBlock(fallback);
    }

    private static boolean shouldForceDistributionFallback(Block block) {
        if (block == null) return false;

        try {
            if (block.isAir() || block == Blocks.air) return true;
        } catch (Throwable ignored) {
        }

        if (block == Blocks.spawn) return true;

        String name = block.name == null ? "" : block.name.toLowerCase(Locale.ROOT);
        return "air".equals(name) || "spawn".equals(name);
    }

    private static Block pickDistributionFallback() {
        Block anchor = pickDistributionAnchor();
        if (anchor != null && canSelect(anchor)) {
            return anchor;
        }

        Seq<Block> blocks = getByCategorySkipTerrain(Category.distribution);
        for (Block block : blocks) {
            if (block != null && canSelect(block)) {
                return block;
            }
        }

        return null;
    }

    private static String formatPlacementVanillaCombo(Object pf, Block display, boolean skipTerrainOrder) {
        if (pf == null || display == null) return "";

        try {
            Category cat = (Category) fieldCurrentCategory.get(pf);
            if (cat == null) return "";
            if (skipTerrainOrder && isTerrainBlock(display)) return "";

            Seq<Block> blocks = skipTerrainOrder ? getByCategorySkipTerrain(cat) : getByCategoryWithTerrain(cat);
            int index = indexOf(blocks, display);
            return index >= 0 ? formatVanillaKeyCombo(pf, cat, index) : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String formatPlacementNumberCombo(Object pf, Block display, boolean skipTerrainOrder) {
        if (pf == null || display == null) return "";

        try {
            Category cat = (Category) fieldCurrentCategory.get(pf);
            if (cat == null) return "";
            if (skipTerrainOrder && isTerrainBlock(display)) return "";

            Seq<Block> blocks = skipTerrainOrder ? getByCategorySkipTerrain(cat) : getByCategoryWithTerrain(cat);
            int index = indexOf(blocks, display);
            return index >= 0 ? formatNumberCombo(cat, index) : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static Label findVanillaHeaderLabel(Element root, Block display) {
        if (root == null || display == null) return null;

        String want = display.localizedName == null ? "" : Strings.stripColors(display.localizedName).trim();
        if (want.isEmpty()) return null;

        Seq<Element> stack = new Seq<>();
        stack.add(root);

        while (stack.size > 0) {
            Element e = stack.pop();
            if (e instanceof Label) {
                Label l = (Label) e;
                String t;
                try {
                    t = l.getText() == null ? "" : l.getText().toString();
                } catch (Throwable ignored) {
                    t = "";
                }
                String stripped = Strings.stripColors(t);
                if (stripped != null && stripped.contains(want)) {
                    return l;
                }
            }

            if (e instanceof Group) {
                Group g = (Group) e;
                for (Element child : g.getChildren()) {
                    if (child != null) stack.add(child);
                }
            }
        }

        return null;
    }

    private static String formatVanillaKeyCombo(Object pf, Category cat, int index) {
        if (pf == null || cat == null || index < 0) return "";
        if (fieldBlockSelect == null) return "";

        try {
            Object value = fieldBlockSelect.get(pf);
            if (!(value instanceof KeyBind[])) return "";
            KeyBind[] blockSelect = (KeyBind[]) value;
            if (cat.ordinal() < 0 || cat.ordinal() >= blockSelect.length) return "";

            String first = safeKeyBindToString(blockSelect[cat.ordinal()]);
            if (first.isEmpty()) return "";

            // Same format as vanilla: "\n[lightgray]按键：[{0},<...>]"
            String combo = Core.bundle.format("placement.blockselectkeys", first);

            if (index >= 10) {
                int tens = (index + 1) / 10 - 1;
                if (tens >= 0 && tens < blockSelect.length) {
                    String tensKey = safeKeyBindToString(blockSelect[tens]);
                    if (!tensKey.isEmpty()) {
                        combo += tensKey + ",";
                    } else {
                        return "";
                    }
                } else {
                    return "";
                }
            }

            String last = safeKeyBindToString(blockSelect[index % 10]);
            if (last.isEmpty()) return "";
            combo += last + "]";
            return combo;
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String safeKeyBindToString(KeyBind bind) {
        if (bind == null) return "";
        try {
            if (bind.value == null || bind.value.key == null) return "";
            return bind.value.key.toString();
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static Seq<Block> getByCategoryWithTerrain(Category cat) {
        Seq<Block> cached = categoryBlocksWithTerrainCache.get(cat);
        if (cached != null) return cached;

        Seq<Block> out = new Seq<>();
        for (Block block : content.blocks()) {
            if (block == null) continue;
            if (block.category != cat) continue;
            if (!block.isVisible()) continue;
            if (!block.environmentBuildable()) continue;
            out.add(block);
        }
        categoryBlocksWithTerrainCache.put(cat, out);
        return out;
    }

    private static Seq<Block> getByCategorySkipTerrain(Category cat) {
        Seq<Block> cached = categoryBlocksSkipTerrainCache.get(cat);
        if (cached != null) return cached;

        Seq<Block> out = new Seq<>();

        Block anchor = null;
        if (cat == Category.distribution) {
            // When maps reveal a lot of "terrain-like" blocks, they often end up before conveyors
            // and shift all numeric hotkeys. Force the first real belt/duct to be index 0.
            anchor = pickDistributionAnchor();
            if (anchor != null && !(anchor.category == cat && anchor.isVisible() && anchor.environmentBuildable())) {
                anchor = null;
            }
        }

        boolean beforeAnchor = anchor != null;
        for (Block block : content.blocks()) {
            if (block == null) continue;
            if (block.category != cat) continue;
            if (!block.isVisible()) continue;
            if (!block.environmentBuildable()) continue;

            if (beforeAnchor) {
                if (block == anchor) {
                    beforeAnchor = false;
                } else {
                    // Hard skip: everything before the anchor counts as "terrain" for numbering.
                    continue;
                }
            }

            if (isTerrainBlock(block)) continue;
            if (!canSelect(block)) continue;
            out.add(block);
        }
        categoryBlocksSkipTerrainCache.put(cat, out);
        return out;
    }

    private static Block pickDistributionAnchor() {
        // Serpulo belt.
        if (Blocks.conveyor != null && Blocks.conveyor.isVisible() && Blocks.conveyor.environmentBuildable()) {
            return Blocks.conveyor;
        }
        // Erekir duct.
        if (Blocks.duct != null && Blocks.duct.isVisible() && Blocks.duct.environmentBuildable()) {
            return Blocks.duct;
        }
        return null;
    }

    private static boolean isTerrainBlock(Block block) {
        if (block == null) return false;

        // Never assign numeric hotkeys to air.
        try {
            if (block.isAir() || "air".equals(block.name)) {
                return true;
            }
        } catch (Throwable ignored) {
        }

        // Some modded map blocks are named "air" but are not the real Blocks.air.
        try {
            String ln = block.localizedName == null ? "" : Strings.stripColors(block.localizedName).trim();
            if ("air".equalsIgnoreCase(ln)) {
                return true;
            }
        } catch (Throwable ignored) {
        }

        // User override: always ignore these blocks when "skip terrain" is enabled.
        if (skipTerrainIgnoreSet.contains(block.name)) {
            return true;
        }

        // Hardcoded baseline: treat everything loaded before the first real building (conveyor) as terrain.
        // This stabilizes numeric hotkeys on maps that reveal many environment blocks.
        try {
            if (block.category == Category.distribution && Blocks.conveyor != null && block.id < Blocks.conveyor.id) {
                return true;
            }
        } catch (Throwable ignored) {
        }

        // Core terrain classes.
        if (block instanceof Floor ||
            block instanceof Prop ||
            block instanceof Cliff ||
            block instanceof RemoveWall ||
            block instanceof RemoveOre) {
            return true;
        }

        // Blocks that are normally hidden but are temporarily revealed by map rules are effectively "terrain".
        // This catches vanilla+modded map-build blocks that don't extend environment base classes.
        try {
            if (state != null && state.rules != null && state.rules.revealedBlocks != null) {
                if (!block.buildVisibility.visible() && state.rules.revealedBlocks.contains(block)) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }

        // Practical filter for many modded "terrain" blocks that show up in the build menu:
        // user-visible names often contain words like "tree"/"build"/"cluster".
        // This is intentionally opinionated, and only affects the "skip terrain hotkeys" feature.
        try {
            String internal = block.name == null ? "" : block.name.toLowerCase(Locale.ROOT);
            String local = block.localizedName == null ? "" : Strings.stripColors(block.localizedName);

            if (internal.contains("build") || internal.contains("tree") || internal.contains("cluster")) {
                return true;
            }

            // CN-focused keywords.
            if (local.contains("树") || local.contains("簇")) {
                return true;
            }

            if (internal.contains("air")) {
                return true;
            }
        } catch (Throwable ignored) {
        }

        // Heuristic catch-all for map-revealed "terrain-like" blocks (including modded ones):
        // these are usually instant-build, costless, and exist outside the normal tech/build flow.
        if (block.instantBuild && (block.requirements == null || block.requirements.length == 0)) {
            return true;
        }

        // Many decorative/map blocks are costless even when not instantBuild.
        if (block.requirements == null || block.requirements.length == 0) {
            return true;
        }

        return false;
    }

    private static boolean selectBlock(Block block) {
        if (block == null || control == null || control.input == null) return false;

        if (state != null && state.rules != null && !state.rules.editor && block.isBanned()) {
            ui.showInfoToast(Core.bundle.format("bhk.toast.banned", block.localizedName), 3f);
            return false;
        }
        if (!canSelect(block)) return false;

        control.input.block = block;
        setPlacementCategory(block.category);
        rememberSelectedBlock(block.category, block);

        if (ui != null && ui.hudfrag != null && ui.hudfrag.blockfrag != null) {
            ui.hudfrag.blockfrag.rebuild();
        }
        return true;
    }

    private static boolean canSelect(Block block) {
        return block.unlockedNowHost() && block.placeablePlayer && block.environmentBuildable() && block.supportsEnv(state.rules.env);
    }

    private static void setPlacementCategory(Category cat) {
        if (cat == null || ui == null || ui.hudfrag == null || ui.hudfrag.blockfrag == null) return;
        tryInitReflection();
        if (!reflectReady) return;

        try {
            fieldCurrentCategory.set(ui.hudfrag.blockfrag, cat);
        } catch (Throwable ignored) {
        }
    }

    @SuppressWarnings("unchecked")
    private static void rememberSelectedBlock(Category cat, Block block) {
        if (cat == null || block == null || ui == null || ui.hudfrag == null || ui.hudfrag.blockfrag == null) return;
        tryInitReflection();
        if (!reflectReady) return;

        try {
            Object value = fieldSelectedBlocks.get(ui.hudfrag.blockfrag);
            if (value instanceof ObjectMap) {
                ObjectMap<Category, Block> map = (ObjectMap<Category, Block>) value;
                map.put(cat, block);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void keepBannedBlocksInOriginalOrder() {
        if (ui == null || ui.hudfrag == null || ui.hudfrag.blockfrag == null) return;
        if (state == null || !state.isGame()) return;

        tryInitReflection();
        if (!reflectReady) return;

        try {
            Object tableObj = fieldBlockTable.get(ui.hudfrag.blockfrag);
            Object catObj = fieldCurrentCategory.get(ui.hudfrag.blockfrag);
            if (!(tableObj instanceof Table) || !(catObj instanceof Category)) return;

            Table table = (Table) tableObj;
            Category cat = (Category) catObj;

            int keepOrderFingerprint = tableContentFingerprint(table);
            int keepOrderSettingsFingerprint = (keepOrder ? 1 : 0) | (menuColumns << 1);
            if (!categoryCacheDirty && keepOrderFingerprint == lastKeepOrderFingerprint
                && cat == lastKeepOrderCategory && keepOrderSettingsFingerprint == lastKeepOrderSettingsFingerprint) {
                return;
            }
            categoryCacheDirty = false;
            lastKeepOrderFingerprint = keepOrderFingerprint;
            lastKeepOrderCategory = cat;
            lastKeepOrderSettingsFingerprint = keepOrderSettingsFingerprint;

            ObjectMap<String, Element> actorByBlock = new ObjectMap<>();
            Seq<String> currentOrder = new Seq<>();

            for (Cell<?> cell : table.getCells()) {
                Element actor = cell.get();
                if (actor == null || actor.name == null) continue;
                if (!actor.name.startsWith("block-")) continue;

                String blockName = actor.name.substring("block-".length());
                currentOrder.add(blockName);
                actorByBlock.put(blockName, actor);
            }

            if (currentOrder.isEmpty()) return;

            Seq<String> desiredOrder = new Seq<>();
            if (keepOrder) {
                for (Block block : content.blocks()) {
                    if (block.category != cat) continue;
                    if (!block.isVisible()) continue;
                    if (!canSelect(block)) continue;
                    desiredOrder.add(block.name);
                }
                if (desiredOrder.size != currentOrder.size) return;
            } else {
                desiredOrder.addAll(currentOrder);
            }

            int currentColumns = detectBuildMenuColumns(table);
            int targetColumns = resolveBuildMenuColumns(currentColumns);
            if (targetColumns <= 0) targetColumns = 4;

            if (isSameOrder(currentOrder, desiredOrder) && currentColumns == targetColumns) return;

            table.clear();
            int index = 0;
            for (String name : desiredOrder) {
                Element actor = actorByBlock.get(name);
                if (actor == null) continue;

                table.add(actor).size(46f);
                if (++index % targetColumns == 0) table.row();
            }

            int remainder = index % targetColumns;
            if (index > 0 && remainder != 0) {
                for (int i = 0; i < targetColumns - remainder; i++) {
                    table.add().size(46f);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static int tableContentFingerprint(Table table) {
        if (table == null) return 0;
        int fp = 0;
        for (Cell<?> cell : table.getCells()) {
            Element actor = cell.get();
            if (actor == null || actor.name == null) continue;
            fp = fp * 31 + actor.name.hashCode();
        }
        return fp;
    }

    private static int detectBuildMenuColumns(Table table) {
        if (table == null) return 4;

        int detected = 0;
        int current = 0;
        for (Cell<?> cell : table.getCells()) {
            Element actor = cell.get();
            if (actor != null && actor.name != null && actor.name.startsWith("block-")) {
                current++;
            }
            if (cell.isEndRow()) {
                if (current > 0) detected = Math.max(detected, current);
                current = 0;
            }
        }

        if (current > 0) detected = Math.max(detected, current);
        return detected > 0 ? detected : 4;
    }

    private static int resolveBuildMenuColumns(int detectedColumns) {
        if (menuColumns > 0) {
            return Math.min(menuColumns, 12);
        }
        return detectedColumns > 0 ? detectedColumns : 4;
    }

    private static boolean isSameOrder(Seq<String> a, Seq<String> b) {
        if (a.size != b.size) return false;
        for (int i = 0; i < a.size; i++) {
            if (!a.get(i).equals(b.get(i))) return false;
        }
        return true;
    }

    private static Block findBlockByName(String name) {
        if (name == null || name.isEmpty()) return null;
        for (Block block : content.blocks()) {
            if (name.equals(block.name)) return block;
        }
        return null;
    }

    private static KeyCode parseKeyCode(String raw) {
        if (raw == null) return null;
        String normalized = raw.trim();
        if (normalized.isEmpty()) return null;

        normalized = normalized.replace('-', '_').replace(' ', '_');

        // Back-compat: older configs stored number keys as "1".."0".
        if (normalized.length() == 1 && Character.isDigit(normalized.charAt(0))) {
            try {
                return KeyCode.valueOf("num" + normalized);
            } catch (Throwable ignored) {
            }
        }

        try {
            return KeyCode.valueOf(normalized);
        } catch (Throwable ignored) {
        }

        try {
            return KeyCode.valueOf(normalized.toLowerCase(Locale.ROOT));
        } catch (Throwable ignored) {
        }

        try {
            return KeyCode.valueOf(normalized.toUpperCase(Locale.ROOT));
        } catch (Throwable ignored) {
        }

        for (KeyCode code : KeyCode.all) {
            if (code == null) continue;
            if (code.name().equalsIgnoreCase(normalized)) return code;
        }

        return null;
    }

    private static void tryInitReflection() {
        if (reflectReady) return;
        try {
            Class<?> cls = Class.forName("mindustry.ui.fragments.PlacementFragment");
            fieldBlockTable = cls.getDeclaredField("blockTable");
            fieldCurrentCategory = cls.getDeclaredField("currentCategory");
            fieldSelectedBlocks = cls.getDeclaredField("selectedBlocks");
            fieldBlockSelectEnd = cls.getDeclaredField("blockSelectEnd");
            fieldBlockSelectSeq = cls.getDeclaredField("blockSelectSeq");
            fieldBlockSelectSeqMillis = cls.getDeclaredField("blockSelectSeqMillis");
            fieldBlockSelect = cls.getDeclaredField("blockSelect");
            fieldTopTable = cls.getDeclaredField("topTable");
            fieldMenuHoverBlock = cls.getDeclaredField("menuHoverBlock");

            fieldBlockTable.setAccessible(true);
            fieldCurrentCategory.setAccessible(true);
            fieldSelectedBlocks.setAccessible(true);
            fieldBlockSelectEnd.setAccessible(true);
            fieldBlockSelectSeq.setAccessible(true);
            fieldBlockSelectSeqMillis.setAccessible(true);
            fieldBlockSelect.setAccessible(true);
            fieldTopTable.setAccessible(true);
            fieldMenuHoverBlock.setAccessible(true);
            reflectReady = true;
        } catch (Throwable ignored) {
            reflectReady = false;
        }
    }

    private static boolean isNumberKeyCode(KeyCode code) {
        if (code == null) return false;
        String n = code.name();
        if (n == null) return false;
        String s = n.toLowerCase(Locale.ROOT);
        return s.startsWith("num") || s.startsWith("numpad");
    }

    private static void decorateBuildMenuInfo() {
        if (ui == null || ui.hudfrag == null || ui.hudfrag.blockfrag == null) return;
        if (state == null || !state.isGame()) return;

        rebuildCompiledBindings();
        tryInitReflection();
        if (!reflectReady) return;

        try {
            Object pf = ui.hudfrag.blockfrag;
            Table outer = (Table) fieldTopTable.get(pf);
            if (outer == null) return;
            if (outer.getChildren().isEmpty()) return;
            if (!(outer.getChildren().first() instanceof Table)) return;

            Table inner = (Table) outer.getChildren().first();

            if (bhkInfoRow == null) {
                bhkInfoRow = new Table() {
                    @Override
                    public float getPrefWidth() {
                        return visible ? super.getPrefWidth() : 0f;
                    }

                    @Override
                    public float getMinWidth() {
                        return visible ? super.getMinWidth() : 0f;
                    }

                    @Override
                    public float getPrefHeight() {
                        return visible ? super.getPrefHeight() : 0f;
                    }

                    @Override
                    public float getMinHeight() {
                        return visible ? super.getMinHeight() : 0f;
                    }
                };
                bhkInfoRow.name = "bhk-info";
                bhkInfoRow.left();
                bhkInfoRow.defaults().left();

                bhkInfoCustom = new Label("");
                bhkInfoCustom.setWrap(true);
                bhkInfoCustom.setAlignment(Align.left);

                bhkInfoNumber = new Label("");
                bhkInfoNumber.setWrap(true);
                bhkInfoNumber.setAlignment(Align.left);

                bhkInfoOccupied = new Label("");
                bhkInfoOccupied.setWrap(true);
                bhkInfoOccupied.setAlignment(Align.left);

                bhkInfoRow.add(bhkInfoCustom).width(220f).left().row();
                bhkInfoRow.add(bhkInfoNumber).width(220f).left();
                bhkInfoRow.row();
                bhkInfoRow.add(bhkInfoOccupied).width(220f).left();
            }

            Block hover = (Block) fieldMenuHoverBlock.get(pf);
            Block display = hover != null ? hover : control.input.block;
            if (display == null) {
                // Collapse in place instead of removing/re-adding rows, which leaks dead Cells in Table.
                hideBhkInfoRow(inner);
                return;
            }

            patchVanillaPlacementKeyComboLabel(pf, outer, display);

            String custom = customComboFor(display);

            String vanilla = "";
            if (skipTerrainHotkeys) {
                Category cat = (Category) fieldCurrentCategory.get(pf);
                if (cat != null) {
                    int idx = indexOf(getByCategorySkipTerrain(cat), display);
                    if (idx >= 0) {
                        vanilla = formatNumberCombo(cat, idx);
                    }
                }
            }

            boolean occupied = isNumberComboOccupiedByCustom(display, vanilla);

            boolean hasCustom = custom != null && !custom.isEmpty();
            boolean hasVanilla = vanilla != null && !vanilla.isEmpty();
            if (!hasCustom && !hasVanilla && !occupied) {
                hideBhkInfoRow(inner);
                return;
            }

            // Attach once per rebuild; do not call row() every frame.
            if (bhkInfoRow.parent != inner) {
                // Clean up any previously injected instances from older versions.
                for (int i = inner.getChildren().size - 1; i >= 0; i--) {
                    Element e = inner.getChildren().get(i);
                    if (e != null && e != bhkInfoRow && "bhk-info".equals(e.name)) {
                        e.remove();
                    }
                }

                if (bhkInfoRow.hasParent()) bhkInfoRow.remove();
                inner.row();
                inner.add(bhkInfoRow).growX().left().padTop(2f);
                bhkInfoRow.visible = true;
            } else if (!bhkInfoRow.visible) {
                bhkInfoRow.visible = true;
                arc.scene.ui.layout.Cell<Table> cell = inner.getCell(bhkInfoRow);
                if (cell != null) {
                    cell.padTop(2f);
                    inner.invalidateHierarchy();
                }
            }

            if (hasCustom) {
                bhkInfoCustom.setText("[lightgray]" + Core.bundle.get("bhk.info.custom") + ":[] " + custom);
                bhkInfoCustom.visible = true;
            } else {
                bhkInfoCustom.setText("");
                bhkInfoCustom.visible = false;
            }

            if (hasVanilla) {
                bhkInfoNumber.setText("[lightgray]" + Core.bundle.get("bhk.info.number") + ":[] " + vanilla);
                bhkInfoNumber.visible = true;
            } else {
                bhkInfoNumber.setText("");
                bhkInfoNumber.visible = false;
            }

            if (occupied) {
                bhkInfoOccupied.setText("[red]" + Core.bundle.get("bhk.info.occupied") + "[]");
                bhkInfoOccupied.visible = true;
            } else {
                bhkInfoOccupied.setText("");
                bhkInfoOccupied.visible = false;
            }
        } catch (Throwable ignored) {
        }
    }

    private static void hideBhkInfoRow(Table inner) {
        if (bhkInfoRow == null) return;
        if (bhkInfoRow.parent == inner) {
            if (bhkInfoRow.visible) {
                bhkInfoRow.visible = false;
                if (bhkInfoCustom != null) {
                    bhkInfoCustom.setText("");
                    bhkInfoCustom.visible = false;
                }
                if (bhkInfoNumber != null) {
                    bhkInfoNumber.setText("");
                    bhkInfoNumber.visible = false;
                }
                if (bhkInfoOccupied != null) {
                    bhkInfoOccupied.setText("");
                    bhkInfoOccupied.visible = false;
                }
                arc.scene.ui.layout.Cell<Table> cell = inner.getCell(bhkInfoRow);
                if (cell != null) {
                    cell.padTop(0f);
                    inner.invalidateHierarchy();
                }
            }
        } else if (bhkInfoRow.hasParent()) {
            bhkInfoRow.remove();
        }
    }

    private static void updateBuildMenuHotkeyBadges() {
        if (ui == null || ui.hudfrag == null || ui.hudfrag.blockfrag == null) return;
        if (state == null || !state.isGame()) return;

        boolean compiledWasDirty = compiledDirty;
        rebuildCompiledBindings();
        tryInitReflection();
        if (!reflectReady) return;

        try {
            Object pf = ui.hudfrag.blockfrag;
            Object tableObj = fieldBlockTable.get(pf);
            Object catObj = fieldCurrentCategory.get(pf);
            if (!(tableObj instanceof Table) || !(catObj instanceof Category)) return;

            Table table = (Table) tableObj;
            Category cat = (Category) catObj;

            int cellFingerprint = tableContentFingerprint(table);
            int settingsFingerprint = (enabled ? 1 : 0) | (showIconHotkeys ? 2 : 0) | (customEnabled ? 4 : 0) | (skipTerrainHotkeys ? 8 : 0);
            settingsFingerprint = settingsFingerprint * 31 + Float.floatToIntBits(badgeFontScale);
            settingsFingerprint = settingsFingerprint * 31 + menuColumns;
            settingsFingerprint = settingsFingerprint * 31
                + ((int)(iconHotkeyColor.r * 255f) << 16) + ((int)(iconHotkeyColor.g * 255f) << 8) + (int)(iconHotkeyColor.b * 255f);

            if (!compiledWasDirty && !categoryCacheDirty && cellFingerprint == lastBadgeCellFingerprint
                && cat == lastBadgeCategory && settingsFingerprint == lastBadgeSettingsFingerprint) {
                return;
            }
            categoryCacheDirty = false;
            lastBadgeCellFingerprint = cellFingerprint;
            lastBadgeCategory = cat;
            lastBadgeSettingsFingerprint = settingsFingerprint;

            for (Cell<?> cell : table.getCells()) {
                Element actor = cell.get();
                if (!(actor instanceof ImageButton) || actor.name == null || !actor.name.startsWith("block-")) continue;

                ImageButton button = (ImageButton) actor;
                Label badge = findOrCreateBuildHotkeyBadge(button);
                String badgeText = enabled && showIconHotkeys ? buildBlockHotkeyBadgeText(pf, actor.name.substring("block-".length())) : "";

                if (badgeText == null || badgeText.isEmpty()) {
                    badge.visible = false;
                    continue;
                }

                badge.setText(badgeText);
                badge.setColor(iconHotkeyColor);
                badge.setFontScale(toRenderableFontScale(badgeFontScale));
                badge.invalidateHierarchy();
                badge.pack();
                badge.setPosition(Math.max(1f, button.getWidth() - badge.getPrefWidth() - 1f), 1f);
                badge.toFront();
                badge.visible = true;
            }
        } catch (Throwable ignored) {
        }
    }

    private static Label findOrCreateBuildHotkeyBadge(ImageButton button) {
        for (Element child : button.getChildren()) {
            if (child instanceof Label && nameBuildHotkeyBadge.equals(child.name)) {
                return (Label) child;
            }
        }

        Label badge = new Label("", Styles.outlineLabel);
        badge.name = nameBuildHotkeyBadge;
        badge.touchable = arc.scene.event.Touchable.disabled;
        badge.setAlignment(Align.right);
        badge.visible = false;
        button.addChild(badge);
        return badge;
    }

    private static String buildBlockHotkeyBadgeText(Object pf, String blockName) {
        Block block = findBlockByName(blockName);
        if (block == null) return "";

        if (customEnabled) {
            String custom = primaryCustomComboFor(block);
            if (!custom.isEmpty()) return custom;
        }

        return formatPlacementNumberCombo(pf, block, skipTerrainHotkeys);
    }

    private static boolean isNumberComboOccupiedByCustom(Block display, String vanillaCombo) {
        if (display == null || vanillaCombo == null || vanillaCombo.isEmpty()) return false;

        String cleaned = vanillaCombo.replace("[", "").replace("]", "").trim();
        String[] parts = cleaned.split(",");
        if (parts.length != 2 && parts.length != 3) return false;

        KeyCode[] keys = new KeyCode[parts.length];
        for (int i = 0; i < parts.length; i++) {
            keys[i] = parseDigitKey(parts[i]);
            if (keys[i] == null) return false;
        }

        for (CompiledBinding binding : compiledBindings) {
            if (binding == null || binding.block == null || binding.block == display) continue;
            if (binding.length() != keys.length) continue;

            boolean same = true;
            for (int i = 0; i < keys.length; i++) {
                if (binding.keyAt(i) != keys[i]) {
                    same = false;
                    break;
                }
            }
            if (same) return true;
        }
        return false;
    }

    private static KeyCode parseDigitKey(String s) {
        if (s == null) return null;
        String t = s.trim();
        if (t.isEmpty()) return null;
        if (t.length() != 1 || !Character.isDigit(t.charAt(0))) return null;
        try {
            return KeyCode.valueOf("num" + t);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int indexOf(Seq<Block> blocks, Block target) {
        if (blocks == null || target == null) return -1;
        for (int i = 0; i < blocks.size; i++) {
            if (blocks.get(i) == target) return i;
        }
        return -1;
    }

    private static String customComboFor(Block block) {
        if (block == null) return "";
        if (compiledBindings.isEmpty()) return "";

        StringBuilder sb = new StringBuilder();
        int count = 0;
        for (CompiledBinding b : compiledBindings) {
            if (b == null || b.block != block) continue;
            if (count++ > 0) sb.append("  ");
            sb.append(formatCustomCombo(b));
            if (count >= 3) break;
        }
        return sb.toString();
    }

    private static String primaryCustomComboFor(Block block) {
        if (block == null || compiledBindings.isEmpty()) return "";

        for (CompiledBinding b : compiledBindings) {
            if (b == null || b.block != block) continue;
            return formatCustomCombo(b);
        }
        return "";
    }

    private static String formatCustomCombo(CompiledBinding binding) {
        if (binding == null) return "";

        StringBuilder sb = new StringBuilder("[");
        sb.append(shortKeyName(binding.first)).append(",").append(shortKeyName(binding.second));
        if (binding.third != null) {
            sb.append(",").append(shortKeyName(binding.third));
        }
        return sb.append("]").toString();
    }

    private static String shortKeyName(KeyCode code) {
        if (code == null) return "?";
        String n = code.name();
        if (n == null) return "?";
        String s = n.toLowerCase(Locale.ROOT);
        if (s.startsWith("num") && s.length() == 4 && Character.isDigit(s.charAt(3))) return String.valueOf(s.charAt(3));
        if (s.equals("num0")) return "0";
        if (s.equals("backtick") || s.equals("grave")) return "`";
        if (s.equals("backspace")) return "BKSP";
        if (s.equals("escape")) return "ESC";
        if (s.equals("space")) return "SPC";
        return s.toUpperCase(Locale.ROOT);
    }

    private static int digitForIndex(int i) {
        int v = i % 10;
        return v == 9 ? 0 : v + 1;
    }

    private static String formatNumberCombo(Category cat, int blockIndex) {
        if (cat == null || cat.ordinal() < 0) return "";

        int catDigit = digitForIndex(cat.ordinal());
        if (blockIndex < 10) {
            return "[" + catDigit + "," + digitForIndex(blockIndex) + "]";
        }
        int tensIndex = (blockIndex + 1) / 10 - 1;
        int onesIndex = blockIndex % 10;
        return "[" + catDigit + "," + digitForIndex(tensIndex) + "," + digitForIndex(onesIndex) + "]";
    }

    private static float responsiveDialogWidth() {
        float sceneWidth = Core.scene == null ? 640f : Core.scene.getWidth();
        if (sceneWidth <= 0f) return 640f;
        return Math.min(sceneWidth * 0.92f, 640f);
    }

    private static void showDisplayConfigDialog() {
        BaseDialog dialog = new BaseDialog(Core.bundle.get("bhk.display.title"));
        dialog.addCloseButton();
        float dialogW = responsiveDialogWidth();
        dialog.cont.defaults().width(dialogW).pad(6f);

        TextField[] columnsField = new TextField[1];
        TextField[] colorField = new TextField[1];
        TextField[] badgeFontScaleField = new TextField[1];

        dialog.cont.table(cols -> {
            cols.left();
            cols.add(Core.bundle.get("bhk.display.columns")).padRight(6f);
            columnsField[0] = cols.field(String.valueOf(menuColumns), text -> {
            }).width(180f).get();
            columnsField[0].setMessageText("0");
            cols.row();
            cols.add(Core.bundle.get("bhk.display.columns.hint")).color(Color.lightGray).colspan(2).left().padTop(4f);
        }).row();

        dialog.cont.table(color -> {
            color.left();
            color.add(Core.bundle.get("bhk.display.color")).padRight(6f);
            colorField[0] = color.field(Core.settings.getString(keyIconHotkeyColor, "ff4d4d"), text -> {
            }).width(180f).get();
            colorField[0].setMessageText("ff4d4d");

            Label preview = color.add("[1,1]", Styles.outlineLabel).padLeft(12f).get();
            preview.setColor(iconHotkeyColor);
            colorField[0].changed(() -> preview.setColor(parseStoredColor(colorField[0].getText(), defaultIconHotkeyColor)));

            color.row();
            color.add(Core.bundle.get("bhk.display.color.hint")).color(Color.lightGray).colspan(3).left().padTop(4f);
        }).row();

        dialog.cont.table(font -> {
            font.left();
            font.add(Core.bundle.get("bhk.display.badge-font-scale")).padRight(6f);
            badgeFontScaleField[0] = font.field(formatBadgeFontScale(badgeFontScale), text -> {
            }).width(180f).get();
            badgeFontScaleField[0].setMessageText(Strings.fixed(defaultBadgeFontScale, 2));

            Label preview = font.add(Core.bundle.get("bhk.display.badge-font-preview"), Styles.outlineLabel).padLeft(12f).left().get();
            preview.setColor(iconHotkeyColor);
            applyLabelFontScale(preview, badgeFontScale);
            badgeFontScaleField[0].changed(() -> applyLabelFontScale(preview, parseStoredBadgeFontScale(badgeFontScaleField[0].getText())));

            font.row();
            font.add(Core.bundle.get("bhk.display.badge-font-scale.hint")).color(Color.lightGray).colspan(3).left().padTop(4f);
        }).row();

        dialog.buttons.defaults().size(220f, 54f).pad(6f);
        dialog.buttons.button("@ok", Icon.ok, () -> {
            int parsedColumns = Strings.parseInt(columnsField[0].getText(), 0);
            Core.settings.put(keyMenuColumns, Math.max(0, Math.min(parsedColumns, 12)));
            Core.settings.put(keyIconHotkeyColor, normalizeStoredColor(colorField[0].getText()));
            Core.settings.put(keyBadgeFontScale, formatBadgeFontScale(parseStoredBadgeFontScale(badgeFontScaleField[0].getText())));
            refreshSettings();
            updateBuildMenuHotkeyBadges();
            dialog.hide();
        });

        dialog.show();
    }

    private static String normalizeStoredColor(String raw) {
        String text = raw == null ? "" : raw.trim();
        if (text.startsWith("#")) text = text.substring(1);
        if (text.isEmpty()) return "ff4d4d";

        if (text.length() == 6 || text.length() == 8) {
            boolean ok = true;
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if ((c < '0' || c > '9') && (c < 'a' || c > 'f') && (c < 'A' || c > 'F')) {
                    ok = false;
                    break;
                }
            }
            if (ok) return text;
        }

        return "ff4d4d";
    }

    private static Color parseStoredColor(String raw, Color fallback) {
        try {
            return Color.valueOf(normalizeStoredColor(raw));
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static String formatBadgeFontScale(float scale) {
        return Strings.fixed(sanitizeBadgeFontScale(scale), 2);
    }

    private static float parseStoredBadgeFontScale(String raw) {
        if (raw == null) return defaultBadgeFontScale;

        String text = raw.trim();
        if (text.isEmpty()) return defaultBadgeFontScale;

        try {
            return sanitizeBadgeFontScale(Float.parseFloat(text));
        } catch (Throwable ignored) {
            return defaultBadgeFontScale;
        }
    }

    private static float sanitizeBadgeFontScale(float scale) {
        if (Float.isNaN(scale) || Float.isInfinite(scale)) return defaultBadgeFontScale;
        return Math.max(0f, scale);
    }

    private static float toRenderableFontScale(float scale) {
        float sanitized = sanitizeBadgeFontScale(scale);
        return sanitized <= 0f ? 0.0001f : sanitized;
    }

    private static void showSkipTerrainIgnoreDialog() {
        loadSkipTerrainIgnoreList();

        BaseDialog dialog = new BaseDialog(Core.bundle.get("bhk.ignore.title"));
        dialog.addCloseButton();

        Table list = new Table();
        Runnable[] rebuild = new Runnable[1];

        rebuild[0] = () -> {
            list.clear();
            list.top().left();

            if (skipTerrainIgnoreNames.isEmpty()) {
                list.add(Core.bundle.get("bhk.ignore.empty")).color(Color.lightGray).left().pad(8f).row();
                return;
            }

            for (String name : skipTerrainIgnoreNames) {
                Block block = findBlockByName(name);
                String title = block == null ? name : (block.localizedName + " [lightgray](" + block.name + ")[]");
                TextureRegionDrawable icon = block == null ? null : new TextureRegionDrawable(block.uiIcon);

                list.table(Styles.grayPanel, row -> {
                    row.left().defaults().pad(6f);
                    if (icon != null) {
                        row.image(icon).size(32f).padRight(6f);
                    }
                    row.add(title).growX().wrap().left();
                    row.button(Icon.trash, Styles.cleari, () -> {
                        skipTerrainIgnoreSet.remove(name);
                        skipTerrainIgnoreNames.remove(name);
                        saveSkipTerrainIgnoreList();
                        rebuild[0].run();
                    }).size(42f).tooltip(Core.bundle.get("bhk.remove"));
                }).growX().padBottom(6f).row();
            }
        };

        float dialogW = responsiveDialogWidth();
        dialog.cont.table(top -> {
            top.left().defaults().pad(4f);
            top.add(Core.bundle.get("bhk.ignore.addbyname")).padRight(6f);

            TextField nameField = top.field("", t -> {
            }).growX().get();
            nameField.setMessageText(Core.bundle.get("bhk.ignore.namehint"));

            top.button(Icon.add, Styles.cleari, () -> {
                String raw = nameField.getText();
                if (raw == null) raw = "";
                raw = raw.trim();
                if (raw.isEmpty()) return;

                String[] tokens = raw.split("[\\s,;]+", -1);
                StringBuilder missing = new StringBuilder();
                for (String token : tokens) {
                    if (token == null) continue;
                    String t = token.trim();
                    if (t.isEmpty()) continue;

                    Block block = findBlockByName(t);
                    if (block == null) {
                        if (missing.length() > 0) missing.append(", ");
                        missing.append(t);
                        continue;
                    }
                    addSkipTerrainIgnore(block);
                }

                if (missing.length() > 0) {
                    ui.showInfoToast(Core.bundle.format("bhk.ignore.notfound", missing.toString()), 3f);
                }
                nameField.setText("");
                rebuild[0].run();
            }).size(42f);
        }).width(dialogW).row();

        dialog.cont.pane(Styles.noBarPane, list).width(dialogW).growY().with(p -> p.setForceScroll(true, true)).row();

        dialog.buttons.defaults().size(Math.min(220f, Math.max(120f, dialogW / 3f - 12f)), 54f).pad(6f);
        dialog.buttons.button(Core.bundle.get("bhk.ignore.pick"), Icon.add, () -> {
            showSkipTerrainIgnorePickDialog(block -> {
                addSkipTerrainIgnore(block);
                rebuild[0].run();
            });
        });

        dialog.buttons.button(Core.bundle.get("bhk.ignore.clear"), Icon.trash, () -> {
            skipTerrainIgnoreNames.clear();
            skipTerrainIgnoreSet.clear();
            saveSkipTerrainIgnoreList();
            rebuild[0].run();
        });

        rebuild[0].run();
        dialog.show();
    }

    private static void addSkipTerrainIgnore(Block block) {
        if (block == null || block.name == null || block.name.isEmpty()) return;
        if (skipTerrainIgnoreSet.add(block.name)) {
            skipTerrainIgnoreNames.add(block.name);
            saveSkipTerrainIgnoreList();
        }
    }

    private static void showSkipTerrainIgnorePickDialog(Cons<Block> onPick) {
        BaseDialog dialog = new BaseDialog(Core.bundle.get("bhk.ignore.pick"));
        dialog.addCloseButton();

        Seq<Block> all = new Seq<>();
        for (Block block : content.blocks()) {
            if (block == null || block.name == null) continue;
            if (!block.environmentBuildable()) continue;
            if (!block.isVisible()) continue;
            all.add(block);
        }

        all.sort((a, b) -> {
            String an = a.localizedName == null ? a.name : Strings.stripColors(a.localizedName);
            String bn = b.localizedName == null ? b.name : Strings.stripColors(b.localizedName);
            if (an == null) an = "";
            if (bn == null) bn = "";
            return an.compareToIgnoreCase(bn);
        });

        Seq<Block> filtered = new Seq<>();
        filtered.addAll(all);

        Table list = new Table();
        Runnable rebuild = () -> {
            list.clear();
            list.top().left();
            for (Block block : filtered) {
                list.button(block.localizedName + " [lightgray](" + block.name + ")[]", new TextureRegionDrawable(block.uiIcon), Styles.flatBordert, () -> {
                    if (onPick != null) onPick.get(block);
                    dialog.hide();
                }).growX().height(52f).left().padBottom(4f).row();
            }
        };

        float dialogW = responsiveDialogWidth();
        dialog.cont.table(top -> {
            top.left();
            top.add(Core.bundle.get("bhk.search")).padRight(6f);
            TextField search = top.field("", t -> {
            }).growX().get();
            search.setMessageText(Core.bundle.get("bhk.search.hint"));

            search.changed(() -> {
                String q = search.getText();
                if (q == null) q = "";
                q = q.trim().toLowerCase(Locale.ROOT);

                filtered.clear();
                for (Block block : all) {
                    if (q.isEmpty()) {
                        filtered.add(block);
                        continue;
                    }
                    String n1 = block.localizedName == null ? "" : Strings.stripColors(block.localizedName).toLowerCase(Locale.ROOT);
                    String n2 = block.name == null ? "" : block.name.toLowerCase(Locale.ROOT);
                    if (n1.contains(q) || n2.contains(q)) filtered.add(block);
                }
                rebuild.run();
            });
        }).width(dialogW).row();

        dialog.cont.pane(Styles.noBarPane, list).width(dialogW).growY().with(p -> p.setForceScroll(true, true)).row();

        rebuild.run();
        dialog.show();
    }

    private static void showConfigDialog() {
        BaseDialog dialog = new BaseDialog(Core.bundle.get("bhk.config.title"));
        dialog.addCloseButton();

        Table list = new Table();
        Runnable[] rebuild = new Runnable[1];

        rebuild[0] = () -> {
            list.clear();
            list.top().left();

            for (int i = 0; i < groups.size; i++) {
                GroupConfig g = groups.get(i);

                list.table(Styles.grayPanel, row -> {
                    row.center().defaults().pad(6f);
                    
                    CheckBox enabledBox = row.check("", g.enabled, v -> {
                        g.enabled = v;
                        saveGroups();
                    }).get();
                    enabledBox.setChecked(g.enabled);
                    
                    row.add(g.name).growX().wrap().center();

                    row.button(Icon.copy, Styles.cleari, () -> {
                        GroupConfig copy = new GroupConfig();
                        copy.name = g.name + " (Copy)";
                        copy.enabled = g.enabled;
                        for (BindingConfig b : g.bindings) {
                            BindingConfig nb = new BindingConfig();
                            nb.blockName = b.blockName;
                            nb.firstKey = b.firstKey;
                            nb.secondKey = b.secondKey;
                            nb.thirdKey = b.thirdKey;
                            nb.note = b.note;
                            copy.bindings.add(nb);
                        }
                        groups.add(copy);
                        saveGroups();
                        rebuild[0].run();
                    }).size(42f).tooltip(Core.bundle.get("bhk.duplicate"));

                    row.button(Icon.edit, Styles.cleari, () -> showGroupDialog(g, rebuild[0])).size(42f).tooltip(Core.bundle.get("bhk.edit"));
                    
                    row.button(Icon.trash, Styles.cleari, () -> {
                        groups.remove(g, true);
                        if (groups.isEmpty()) groups.add(defaultGroup());
                        saveGroups();
                        rebuild[0].run();
                    }).size(42f).tooltip(Core.bundle.get("bhk.remove"));
                }).growX().padBottom(6f).row();
            }

            list.row();
            list.table(buttons -> {
                buttons.defaults().size(160f, 54f).pad(4f);
                buttons.button(Core.bundle.get("bhk.group.add"), Icon.add, () -> {
                    GroupConfig g = new GroupConfig();
                    g.name = Core.bundle.format("bhk.group.name", groups.size + 1);
                    g.enabled = true;
                    groups.add(g);
                    saveGroups();
                    rebuild[0].run();
                });
                
                buttons.button(Core.bundle.get("bhk.export"), Icon.download, () -> exportConfig());
                buttons.button(Core.bundle.get("bhk.import"), Icon.upload, () -> importConfig(rebuild[0]));
            }).growX().padTop(8f);
        };

        rebuild[0].run();

        float dialogW = responsiveDialogWidth();
        dialog.cont.pane(Styles.noBarPane, list).width(dialogW).growY().with(p -> p.setForceScroll(true, true));
        dialog.show();
    }

    private static void showGroupDialog(GroupConfig group, Runnable onBackRefresh) {
        BaseDialog dialog = new BaseDialog(Core.bundle.get("bhk.group.title"));
        dialog.addCloseButton();
        float dialogW = responsiveDialogWidth();

        dialog.cont.table(top -> {
            top.left();
            top.add(Core.bundle.get("bhk.group.label")).padRight(6f);
            TextField nameField = top.field(group.name, v -> {
                group.name = Strings.stripColors(v.trim());
                if (group.name.isEmpty()) group.name = Core.bundle.get("bhk.unnamed");
                saveGroups();
                onBackRefresh.run();
            }).growX().get();
            nameField.setMessageText(Core.bundle.get("bhk.group.hint"));
        }).width(dialogW).row();

        Table bindingsTable = new Table();
        Runnable[] rebuildBindings = new Runnable[1];

        rebuildBindings[0] = () -> {
            bindingsTable.clear();
            bindingsTable.top().left();

            for (BindingConfig binding : group.bindings) {
                bindingsTable.table(Styles.grayPanel, row -> {
                    row.left().defaults().pad(4f);
                    boolean narrow = dialogW < 600f;
                    float keyBtnW = narrow ? Math.max(64f, (dialogW - 140f) / 3f) : 100f;

                    Cell<TextButton> blockCell = row.button(bindingDisplay(binding), Icon.edit, Styles.flatBordert, () -> {
                        showBlockSelectDialog(binding, rebuildBindings[0]);
                    }).left().height(52f);
                    if (narrow) {
                        blockCell.growX().minWidth(0f).row();
                    } else {
                        blockCell.width(190f);
                    }

                    Table keyTable = new Table();
                    keyTable.defaults().height(44f);

                    TextButton firstBtn = keyTable.button("[accent]" + displayKeyName(binding.firstKey), Styles.defaultt, () -> {
                        captureKey(binding, 0, rebuildBindings[0]);
                    }).width(keyBtnW).get();
                    firstBtn.getLabel().setWrap(false);
                    firstBtn.getLabel().setAlignment(Align.center);
                    firstBtn.getLabelCell().growX().align(Align.center);
                    
                    keyTable.add("+").width(12f).pad(2f);
                    
                    TextButton secondBtn = keyTable.button("[accent]" + displayKeyName(binding.secondKey), Styles.defaultt, () -> {
                        captureKey(binding, 1, rebuildBindings[0]);
                    }).width(keyBtnW).get();
                    secondBtn.getLabel().setWrap(false);
                    secondBtn.getLabel().setAlignment(Align.center);
                    secondBtn.getLabelCell().growX().align(Align.center);

                    keyTable.add("+").width(12f).pad(2f);

                    Cell<TextButton> thirdCell = keyTable.button("[accent]" + displayKeyName(binding.thirdKey), Styles.defaultt, () -> {
                        captureKey(binding, 2, rebuildBindings[0]);
                    }).width(keyBtnW);
                    TextButton thirdBtn = thirdCell.get();
                    thirdBtn.getLabel().setWrap(false);
                    thirdBtn.getLabel().setAlignment(Align.center);
                    thirdBtn.getLabelCell().growX().align(Align.center);
                    thirdCell.tooltip(Core.bundle.get("bhk.key.third"));

                    keyTable.button(Icon.cancel, Styles.cleari, () -> {
                        if (isEmptyKey(binding.thirdKey)) return;
                        binding.thirdKey = "";
                        saveGroups();
                        rebuildBindings[0].run();
                    }).size(34f).tooltip(Core.bundle.get("bhk.key.clear"));
                    
                    row.add(keyTable).padLeft(8f).center();

                    row.button(Icon.trash, Styles.cleari, () -> {
                        group.bindings.remove(binding, true);
                        saveGroups();
                        rebuildBindings[0].run();
                    }).size(42f).tooltip(Core.bundle.get("bhk.remove")).padLeft(8f);
                }).growX().padBottom(6f).row();
            }

            if (group.bindings.isEmpty()) {
                bindingsTable.add(Core.bundle.get("bhk.empty")).color(Color.lightGray).left().pad(8f).row();
            }
        };

        dialog.cont.row();
        dialog.cont.pane(Styles.noBarPane, bindingsTable).width(dialogW).growY().with(p -> p.setForceScroll(true, true)).row();

        dialog.buttons.defaults().size(Math.min(220f, Math.max(120f, dialogW / 2f - 12f)), 54f).pad(6f);
        dialog.buttons.button(Core.bundle.get("bhk.binding.add"), Icon.add, () -> {
            BindingConfig b = new BindingConfig();
            b.blockName = "";
            b.firstKey = "a";
            b.secondKey = "a";
            b.thirdKey = "";
            b.note = "";
            group.bindings.add(b);
            saveGroups();
            rebuildBindings[0].run();
        });

        rebuildBindings[0].run();

        dialog.hidden(onBackRefresh);
        dialog.show();
    }

    private static void captureKey(BindingConfig binding, int keyIndex, Runnable onCapture) {
        BaseDialog dialog = new BaseDialog(Core.bundle.get("bhk.key.capture"));
        dialog.setFillParent(true);
        float dialogW = responsiveDialogWidth();
        dialog.cont.add(Core.bundle.get("bhk.key.press")).width(dialogW).wrap().pad(20f).center().row();
        
        Table keyDisplay = new Table();
        keyDisplay.background(Styles.black6);
        Label shown = keyDisplay.add("?").fontScale(2f).center().get();
        dialog.cont.add(keyDisplay).size(140f, 100f).row();
        
        dialog.addCloseButton();

        if (keyIndex == 2) {
            dialog.buttons.button(Core.bundle.get("bhk.key.clear"), Icon.cancel, () -> {
                binding.thirdKey = "";
                saveGroups();
                onCapture.run();
                dialog.hide();
            });
        }
        
        dialog.update(() -> {
            for (KeyCode code : KeyCode.all) {
                if (!isCaptureKeyCandidate(code)) continue;
                if (Core.input.keyTap(code)) {
                    shown.setText(code.toString());

                    String keyName = normalizeStoredKeyName(code);
                    if (keyIndex == 0) {
                        binding.firstKey = keyName;
                    } else if (keyIndex == 1) {
                        binding.secondKey = keyName;
                    } else {
                        binding.thirdKey = keyName;
                    }
                    saveGroups();
                    onCapture.run();
                    dialog.hide();
                    return;
                }
            }
        });

        dialog.show();
    }

    private static boolean isCaptureKeyCandidate(KeyCode code) {
        if (code == null || code == KeyCode.unset || code == KeyCode.mouseLeft || code == KeyCode.escape) return false;
        String n = code.name();
        if (n == null) return false;
        if (n.equalsIgnoreCase("anyKey") || n.equalsIgnoreCase("anykey")) return false;
        if (n.equalsIgnoreCase("unknown")) return false;
        return true;
    }

    private static String normalizeStoredKeyName(KeyCode code) {
        return code.name().toLowerCase(Locale.ROOT);
    }

    private static String displayKeyName(String stored) {
        if (stored == null || stored.isEmpty()) return Core.bundle.get("bhk.key.none");
        String s = stored.trim().toLowerCase(Locale.ROOT);

        if (s.startsWith("num") && s.length() == 4 && Character.isDigit(s.charAt(3))) {
            return String.valueOf(s.charAt(3));
        }
        if (s.equals("num0")) return "0";
        if (s.equals("backtick") || s.equals("grave")) return "`";
        if (s.equals("minus")) return "-";
        if (s.equals("equals")) return "=";
        if (s.equals("comma")) return ",";
        if (s.equals("period")) return ".";
        if (s.equals("space")) return "SPACE";

        return s.toUpperCase(Locale.ROOT);
    }

    private static String bindingDisplay(BindingConfig binding) {
        Block block = findBlockByName(binding.blockName);
        if (block == null) {
            return Core.bundle.get("bhk.block.unset");
        }
        return block.localizedName + " [lightgray](" + block.name + ")[]";
    }

    private static void showBlockSelectDialog(BindingConfig binding, Runnable onSaved) {
        BaseDialog dialog = new BaseDialog(Core.bundle.get("bhk.block.pick"));
        dialog.addCloseButton();

        Seq<Block> all = new Seq<>();
        for (Block block : content.blocks()) {
            if (block == null) continue;
            if (block.isHidden()) continue;
            if (!block.environmentBuildable()) continue;
            all.add(block);
        }

        Seq<Block> filtered = new Seq<>();
        filtered.addAll(all);

        Table list = new Table();

        Runnable rebuild = () -> {
            list.clear();
            list.top().left();

            for (Block block : filtered) {
                list.button(block.localizedName + " [lightgray](" + block.name + ")[]", new TextureRegionDrawable(block.uiIcon), Styles.flatBordert, () -> {
                    binding.blockName = block.name;
                    saveGroups();
                    onSaved.run();
                    dialog.hide();
                }).growX().height(52f).left().padBottom(4f).row();
            }
        };

        float dialogW = responsiveDialogWidth();
        dialog.cont.table(top -> {
            top.left();
            top.add(Core.bundle.get("bhk.search")).padRight(6f);
            TextField search = top.field("", t -> {
            }).growX().get();
            search.setMessageText(Core.bundle.get("bhk.search.hint"));

            search.changed(() -> {
                String q = search.getText();
                if (q == null) q = "";
                q = q.trim().toLowerCase(Locale.ROOT);

                filtered.clear();
                for (Block block : all) {
                    if (q.isEmpty()) {
                        filtered.add(block);
                        continue;
                    }
                    String n1 = block.localizedName == null ? "" : block.localizedName.toLowerCase(Locale.ROOT);
                    String n2 = block.name == null ? "" : block.name.toLowerCase(Locale.ROOT);
                    if (n1.contains(q) || n2.contains(q)) filtered.add(block);
                }

                rebuild.run();
            });
        }).width(dialogW).row();

        dialog.cont.pane(Styles.noBarPane, list).width(dialogW).growY().with(p -> p.setForceScroll(true, true)).row();

        rebuild.run();
        dialog.show();
    }

    private static void exportConfig() {
        StringBuilder sb = new StringBuilder();
        for (GroupConfig g : groups) {
            sb.append("G|").append(escape(g.name)).append("|").append(g.enabled ? "1" : "0").append("\n");
            for (BindingConfig b : g.bindings) {
                sb.append("B|").append(escape(b.blockName)).append("|")
                  .append(escape(b.firstKey)).append("|")
                  .append(escape(b.secondKey)).append("|")
                  .append(escape(b.thirdKey)).append("|")
                  .append(escape(b.note)).append("\n");
            }
        }
        Core.app.setClipboardText(sb.toString());
        ui.showInfo(Core.bundle.get("bhk.exported"));
    }

    private static void importConfig(Runnable onRefresh) {
        String text = Core.app.getClipboardText();
        if (text == null || text.isEmpty()) {
            ui.showInfo(Core.bundle.get("bhk.noclipboard"));
            return;
        }
        
        try {
            String[] lines = text.split("\n");
            GroupConfig current = null;
            
            for (String line : lines) {
                if (line == null || line.isEmpty()) continue;
                String[] parts = line.split("\\|", -1);
                if (parts.length < 2) continue;
                
                if ("G".equals(parts[0])) {
                    if (parts.length >= 3) {
                        current = new GroupConfig();
                        current.name = unescape(parts[1]);
                        current.enabled = "1".equals(parts[2]);
                        groups.add(current);
                    }
                } else if ("B".equals(parts[0]) && current != null) {
                    BindingConfig b = parseBinding(parts);
                    if (b != null) current.bindings.add(b);
                }
            }
            
            if (!groups.isEmpty()) {
                saveGroups();
                onRefresh.run();
                ui.showInfo(Core.bundle.get("bhk.imported"));
            }
        } catch (Exception e) {
            ui.showInfo(Core.bundle.get("bhk.importfail"));
        }
    }

    private static class CenteredCheckSetting extends SettingsMenuDialog.SettingsTable.Setting {
        private final boolean def;
        private final arc.func.Boolc changed;

        CenteredCheckSetting(String name, boolean def, arc.func.Boolc changed) {
            super(name);
            this.def = def;
            this.changed = changed;
            Core.settings.defaults(name, def);
        }

        @Override
        public void add(SettingsMenuDialog.SettingsTable table) {
            CheckBox box = new CheckBox(title);
            box.getLabel().setAlignment(Align.center);
            box.getLabelCell().growX().align(Align.center);
            box.update(() -> box.setChecked(Core.settings.getBool(name, def)));
            box.changed(() -> {
                Core.settings.put(name, box.isChecked());
                if (changed != null) changed.get(box.isChecked());
            });
            box.center();
            table.add(box).growX().center().padTop(6f).padBottom(6f).row();
        }
    }

    private static String escape(String value) {
        if (value == null) return "";
        return value.replace("\\", "\\\\").replace("|", "\\p").replace("\n", "\\n").replace("\r", "");
    }

    private static BindingConfig parseBinding(String[] parts) {
        if (parts == null || parts.length < 5) return null;

        BindingConfig binding = new BindingConfig();
        binding.blockName = unescape(parts[1]);
        binding.firstKey = unescape(parts[2]);
        binding.secondKey = unescape(parts[3]);

        // Five fields are the original format. Six fields add the optional third key.
        if (parts.length >= 6) {
            binding.thirdKey = unescape(parts[4]);
            binding.note = unescape(parts[5]);
        } else {
            binding.thirdKey = "";
            binding.note = unescape(parts[4]);
        }
        return binding;
    }

    private static boolean isEmptyKey(String key) {
        return key == null || key.trim().isEmpty();
    }

    private static String unescape(String value) {
        if (value == null || value.isEmpty()) return "";
        String out = value.replace("\\n", "\n").replace("\\p", "|").replace("\\\\", "\\");
        return out;
    }

    private static class GroupConfig {
        String name = "";
        boolean enabled = true;
        Seq<BindingConfig> bindings = new Seq<>();
    }

    private static class BindingConfig {
        String blockName = "";
        String firstKey = "";
        String secondKey = "";
        String thirdKey = "";
        String note = "";
    }

    private static class CompiledBinding {
        String groupName;
        Block block;
        KeyCode first;
        KeyCode second;
        KeyCode third;

        int length() {
            return third == null ? 2 : 3;
        }

        KeyCode keyAt(int index) {
            if (index == 0) return first;
            if (index == 1) return second;
            if (index == 2) return third;
            return null;
        }
    }
}
