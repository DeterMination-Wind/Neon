package bektools.ui;

import arc.Core;
import arc.func.Cons;
import arc.graphics.Color;
import arc.scene.ui.CheckBox;
import arc.scene.ui.Image;
import arc.scene.ui.Label;
import arc.scene.ui.ScrollPane;
import arc.scene.ui.TextButton;
import arc.scene.ui.layout.Table;
import arc.struct.Seq;
import arc.util.Align;
import arc.util.Scaling;
import mdtxcompat.LegacyMindustryXGuard;
import mindustry.gen.Icon;
import mindustry.gen.Tex;
import mindustry.ui.Styles;

/**
 * Overview tab pane in translucent obsidian-and-gold flat futuristic style:
 * HUD stat counters, runtime badge, pending-restart notice, failure diagnostics, and quick module switchboard.
 */
public class NeonOverviewPane extends Table{
    private static final String[] fogPenetrationKeys = {
        "pgmm-penetrate-fog",
        "tripwire-penetrate-fog",
        "mmplus-penetrate-fog",
        "sp-penetrate-fog",
        "ctd-penetrate-fog"
    };
    private static final String keyTripwireChatAlert = "tripwire-chat-alert";
    private static final String keyTelemetryEnabled = "neon-telemetry-enabled";
    private static final Color pvpSafeColor = Color.valueOf("66d17a");

    private static final String[] vanillaLightweightKeepModules = {
        "smp",
        "bls",
        "pss",
        "bhk",
        "ocb",
        "mu",
        "bss"
    };

    private final Seq<NeonSettingsModule> modules;
    private final NeonSettingsContext context;
    private final Cons<NeonSettingsModule> onOpenModule;
    private final Runnable onStateMutated;

    private final Table contentTable;
    private final ScrollPane scrollPane;
    private NeonSubmodSidebar.FilterMode filterMode = NeonSubmodSidebar.FilterMode.ALL;
    private boolean narrowMode;
    private float savedScrollY;

    public NeonOverviewPane(
        Seq<NeonSettingsModule> modules,
        NeonSettingsContext context,
        Cons<NeonSettingsModule> onOpenModule,
        Runnable onStateMutated
    ){
        super(VscodeSettingsStyle.sidebarBackground());
        this.modules = modules;
        this.context = context;
        this.onOpenModule = onOpenModule;
        this.onStateMutated = onStateMutated;

        top().left().margin(10f);

        contentTable = new Table();
        contentTable.top().left();
        scrollPane = new ScrollPane(contentTable, Styles.noBarPane);
        scrollPane.setFadeScrollBars(false);
        scrollPane.setScrollingDisabled(true, false);
        scrollPane.setOverscroll(false, false);
        scrollPane.update(() -> savedScrollY = scrollPane.getScrollY());
        add(scrollPane).grow().minHeight(0f).row();
    }

    public void rebuild(boolean narrow){
        this.narrowMode = narrow;
        float prevScroll = savedScrollY;
        contentTable.clearChildren();

        int activeCount = 0;
        int disabledCount = 0;
        int pendingCount = 0;
        int failedCount = 0;
        Seq<NeonSettingsModule> failedModules = new Seq<>();

        for(int i = 0; i < modules.size; i++){
            NeonSettingsModule module = modules.get(i);
            ModuleRuntimeState state = module.runtimeState(context);
            switch(state){
                case ACTIVE:
                    activeCount++;
                    break;
                case DISABLED:
                    disabledCount++;
                    break;
                case PENDING_ENABLE:
                case PENDING_DISABLE:
                    pendingCount++;
                    break;
                case FAILED:
                    failedCount++;
                    failedModules.add(module);
                    break;
            }
        }

        buildSafetyAndPresetStrip();
        buildSummarySection(activeCount, disabledCount, pendingCount, failedCount);

        if(pendingCount > 0){
            buildPendingRestartBanner(pendingCount);
        }

        if(!failedModules.isEmpty()){
            buildFailureSection(failedModules);
        }

        buildQuickSwitchboard(failedCount > 0);
        buildFooterSection();

        Core.app.post(() -> {
            if(scrollPane != null){
                scrollPane.layout();
                scrollPane.setScrollYForce(prevScroll);
            }
        });
    }

    private void buildSafetyAndPresetStrip(){
        contentTable.table(VscodeSettingsStyle.hudCardBackground(), strip -> {
            strip.left().margin(8f, 10f, 8f, 10f);

            // Real-time PVP fog-safety indicator light (green = all 5 fog keys false, orange = any true)
            Table statusGroup = new Table();
            statusGroup.left();
            Image statusDot = new Image(Tex.whiteui);
            statusDot.update(() -> statusDot.setColor(isPvpFogSafe() ? pvpSafeColor : VscodeSettingsStyle.statusPendingColor()));
            statusDot.setColor(isPvpFogSafe() ? pvpSafeColor : VscodeSettingsStyle.statusPendingColor());
            statusGroup.add(statusDot).size(8f).padRight(6f);

            Label statusLabel = new Label("");
            statusLabel.setFontScale(0.86f);
            if(narrowMode){
                statusLabel.setEllipsis(true);
            }
            Runnable syncStatusText = () -> {
                boolean safe = isPvpFogSafe();
                statusLabel.setColor(safe ? pvpSafeColor : VscodeSettingsStyle.statusPendingColor());
                String nextText = safe
                    ? Core.bundle.get("bektools.ui.pvp.safe", "PVP Safe")
                    : Core.bundle.get("bektools.ui.pvp.unsafe", "Fog Penetration On");
                if(!nextText.contentEquals(statusLabel.getText())){
                    statusLabel.setText(nextText);
                }
            };
            syncStatusText.run();
            statusLabel.update(syncStatusText);
            if(narrowMode){
                statusGroup.add(statusLabel).left().growX().minWidth(0f);
            }else{
                statusGroup.add(statusLabel).left();
            }

            // Telemetry opt-in/out toggle (neon-telemetry-enabled)
            CheckBox telemetryCheck = new CheckBox(
                Core.bundle.get("bektools.ui.telemetry.toggle", "Telemetry"),
                VscodeSettingsStyle.flatCheckBoxStyle()
            );
            telemetryCheck.getLabel().setFontScale(0.86f);
            if(narrowMode){
                telemetryCheck.getLabel().setEllipsis(true);
                telemetryCheck.getLabelCell().padLeft(6f).minWidth(0f);
            }else{
                telemetryCheck.getLabelCell().padLeft(6f);
            }
            boolean initTelemetry = Core.settings == null || Core.settings.getBool(keyTelemetryEnabled, true);
            telemetryCheck.setChecked(initTelemetry);
            telemetryCheck.update(() -> {
                if(Core.settings != null){
                    boolean stored = Core.settings.getBool(keyTelemetryEnabled, true);
                    if(telemetryCheck.isChecked() != stored){
                        telemetryCheck.setChecked(stored);
                    }
                }
            });
            telemetryCheck.changed(() -> {
                if(Core.settings != null){
                    Core.settings.put(keyTelemetryEnabled, telemetryCheck.isChecked());
                }
            });

            // One-click PVP competitive safety preset button
            TextButton pvpPresetBtn = new TextButton(
                Core.bundle.get("bektools.ui.pvp.preset", "PVP 竞技安全预设"),
                VscodeSettingsStyle.flatButtonStyle()
            );
            pvpPresetBtn.margin(4f, 10f, 4f, 10f);
            pvpPresetBtn.getLabel().setFontScale(0.86f);
            if(narrowMode){
                pvpPresetBtn.getLabel().setEllipsis(true);
            }
            pvpPresetBtn.clicked(this::applyPvpSafePreset);

            // One-click Vanilla lightweight preset button
            TextButton lightPresetBtn = new TextButton(
                Core.bundle.get("bektools.ui.preset.vanilla", "原版轻量预设"),
                VscodeSettingsStyle.flatButtonStyle()
            );
            lightPresetBtn.margin(4f, 10f, 4f, 10f);
            lightPresetBtn.getLabel().setFontScale(0.86f);
            if(narrowMode){
                lightPresetBtn.getLabel().setEllipsis(true);
            }
            lightPresetBtn.clicked(this::applyVanillaLightweightPreset);

            if(narrowMode){
                strip.table(topRow -> {
                    topRow.left();
                    topRow.add(statusGroup).left().growX().minWidth(0f).padRight(8f);
                    topRow.add(telemetryCheck).right().minWidth(0f);
                }).growX().minWidth(0f).padBottom(6f).row();

                strip.table(btnRow -> {
                    btnRow.left();
                    btnRow.add(pvpPresetBtn).height(30f).growX().uniformX().minWidth(0f).padRight(6f);
                    btnRow.add(lightPresetBtn).height(30f).growX().uniformX().minWidth(0f);
                }).growX().minWidth(0f).row();
            }else{
                strip.add(statusGroup).left().padRight(12f);
                strip.add(pvpPresetBtn).height(30f).minWidth(112f).padRight(6f);
                strip.add(lightPresetBtn).height(30f).minWidth(96f).padRight(10f);
                strip.add().growX().minWidth(0f);
                strip.add(telemetryCheck).right();
            }
        }).growX().minWidth(0f).padBottom(8f).row();
    }

    private static boolean isPvpFogSafe(){
        if(Core.settings == null) return true;
        for(int i = 0; i < fogPenetrationKeys.length; i++){
            if(Core.settings.getBool(fogPenetrationKeys[i], false)){
                return false;
            }
        }
        return true;
    }

    private void applyPvpSafePreset(){
        if(Core.settings != null){
            for(int i = 0; i < fogPenetrationKeys.length; i++){
                Core.settings.put(fogPenetrationKeys[i], false);
            }
            Core.settings.put(keyTripwireChatAlert, false);
        }
        if(onStateMutated != null){
            onStateMutated.run();
        }else{
            rebuild(narrowMode);
        }
    }

    private void applyVanillaLightweightPreset(){
        if(Core.settings != null){
            for(int i = 0; i < fogPenetrationKeys.length; i++){
                Core.settings.put(fogPenetrationKeys[i], false);
            }
            Core.settings.put(keyTripwireChatAlert, false);
        }
        for(int i = 0; i < modules.size; i++){
            NeonSettingsModule module = modules.get(i);
            if(module.enableKey == null) continue;
            module.setSwitchOn(isLightweightKeepModule(module.moduleId));
        }
        if(onStateMutated != null){
            onStateMutated.run();
        }else{
            rebuild(narrowMode);
        }
    }

    private static boolean isLightweightKeepModule(String moduleId){
        if(moduleId == null) return false;
        for(int i = 0; i < vanillaLightweightKeepModules.length; i++){
            if(vanillaLightweightKeepModules[i].equals(moduleId)){
                return true;
            }
        }
        return false;
    }

    private void buildSummarySection(int activeCount, int disabledCount, int pendingCount, int failedCount){
        boolean mdtx = LegacyMindustryXGuard.isMindustryXRuntime();
        String runtimeText = mdtx
            ? Core.bundle.get("bektools.ui.runtime.mdtx", "MindustryX")
            : Core.bundle.get("bektools.ui.runtime.vanilla", "Vanilla Mindustry");

        contentTable.table(VscodeSettingsStyle.hudCardBackground(), header -> {
            header.top().left().margin(12f);

            header.table(VscodeSettingsStyle.titleRuleBackground(), topRow -> {
                topRow.left().margin(0f, 0f, 8f, 0f);
                topRow.image(Icon.settings).size(20f).color(VscodeSettingsStyle.accentColor()).padRight(8f);
                Label title = new Label(Core.bundle.get("bektools.ui.overview.title", "Neon Module Overview"));
                title.setColor(VscodeSettingsStyle.accentColor());
                title.setWrap(true);
                topRow.add(title).left().growX().minWidth(0f);

                topRow.table(VscodeSettingsStyle.selectedBackground(), badge -> {
                    badge.margin(4f, 9f, 4f, 9f);
                    Label rt = new Label(runtimeText);
                    rt.setFontScale(0.84f);
                    rt.setColor(VscodeSettingsStyle.accentColor());
                    badge.add(rt);
                }).right().padLeft(8f);
            }).growX().minWidth(0f).padBottom(10f).row();

            // Stat counters grid (2x2 in narrow mode, 4-column row in wide mode)
            header.table(stats -> {
                stats.left();
                addStatTile(stats, Core.bundle.get("bektools.ui.stat.active", "Enabled"), String.valueOf(activeCount), VscodeSettingsStyle.statusActiveColor());
                addStatTile(stats, Core.bundle.get("bektools.ui.stat.disabled", "Disabled"), String.valueOf(disabledCount), VscodeSettingsStyle.statusDisabledColor());
                if(narrowMode) stats.row();
                addStatTile(stats, Core.bundle.get("bektools.ui.stat.pending", "Pending Restart"), String.valueOf(pendingCount), VscodeSettingsStyle.statusPendingColor());
                addStatTile(stats, Core.bundle.get("bektools.ui.stat.failed", "Failed"), String.valueOf(failedCount),
                    failedCount > 0 ? VscodeSettingsStyle.statusFailedColor() : VscodeSettingsStyle.mutedColor());
            }).growX().minWidth(0f).row();
        }).growX().minWidth(0f).padBottom(8f).row();
    }

    private void addStatTile(Table parent, String label, String value, arc.graphics.Color color){
        parent.table(VscodeSettingsStyle.hudCardBackground(), tile -> {
            tile.left().margin(8f, 10f, 8f, 10f);
            Label val = new Label(value);
            val.setFontScale(1.22f);
            val.setColor(color);
            val.setEllipsis(true);
            tile.add(val).left().growX().minWidth(0f).row();

            Label cap = new Label(label);
            cap.setFontScale(0.84f);
            cap.setColor(VscodeSettingsStyle.mutedColor());
            cap.setWrap(true);
            // keep wrap without conflicting ellipsis
            tile.add(cap).left().growX().minWidth(0f).padTop(2f).row();
        }).growX().uniformX().minWidth(0f).pad(3f);
    }

    private void buildPendingRestartBanner(int pendingCount){
        contentTable.table(VscodeSettingsStyle.bannerBackground(ModuleRuntimeState.PENDING_ENABLE), banner -> {
            banner.left().margin(10f);
            banner.image(Icon.refreshSmall).size(18f).color(VscodeSettingsStyle.statusPendingColor()).padRight(8f).top();
            Label msg = new Label(Core.bundle.format("bektools.ui.overview.pending_banner", pendingCount));
            msg.setColor(VscodeSettingsStyle.statusPendingColor());
            msg.setWrap(true);
            msg.setAlignment(Align.left);
            banner.add(msg).left().growX().minWidth(0f);
        }).growX().minWidth(0f).padBottom(8f).row();
    }

    private void buildFailureSection(Seq<NeonSettingsModule> failedModules){
        contentTable.table(VscodeSettingsStyle.bannerBackground(ModuleRuntimeState.FAILED), box -> {
            box.top().left().margin(10f);
            box.table(head -> {
                head.left();
                head.image(Icon.warningSmall).size(18f).color(VscodeSettingsStyle.statusFailedColor()).padRight(8f);
                Label title = new Label(Core.bundle.format("bektools.ui.overview.failed_header", failedModules.size));
                title.setColor(VscodeSettingsStyle.statusFailedColor());
                title.setWrap(true);
                head.add(title).left().growX().minWidth(0f);
            }).growX().minWidth(0f).padBottom(6f).row();

            for(int i = 0; i < failedModules.size; i++){
                NeonSettingsModule module = failedModules.get(i);
                Throwable err = context.getModuleFailure(module.moduleId);
                String reason = err == null ? "" : (err.getClass().getSimpleName() + (err.getMessage() == null ? "" : ": " + err.getMessage()));
                box.table(VscodeSettingsStyle.cardBackground(), row -> {
                    row.left().margin(8f);
                    Table leftCol = new Table();
                    leftCol.left();
                    leftCol.add(module.title).color(VscodeSettingsStyle.primaryTextColor()).left().growX().minWidth(0f).wrap().row();
                    if(!reason.isEmpty()){
                        Label r = new Label(reason);
                        r.setFontScale(0.82f);
                        r.setColor(VscodeSettingsStyle.statusFailedColor());
                        r.setWrap(true);
                        leftCol.add(r).left().growX().minWidth(0f).padTop(2f).row();
                    }
                    row.add(leftCol).left().growX().minWidth(0f);
                    row.button(Core.bundle.get("bektools.ui.overview.inspect", "Details"), VscodeSettingsStyle.flatButtonStyle(), () -> {
                        if(onOpenModule != null) onOpenModule.get(module);
                    }).height(34f).padLeft(8f);
                }).growX().minWidth(0f).padTop(4f).row();
            }
        }).growX().minWidth(0f).padBottom(8f).row();
    }

    private void buildQuickSwitchboard(boolean hasFailures){
        contentTable.table(VscodeSettingsStyle.sectionHeaderBackground(), bar -> {
            bar.left().margin(8f, 10f, 9f, 10f);
            Label title = new Label(Core.bundle.get("bektools.ui.overview.switchboard", "Quick Module Switches"));
            title.setColor(VscodeSettingsStyle.accentColor());
            bar.add(title).left().growX().minWidth(0f).wrap();

            Table chips = new Table();
            if(narrowMode){
                chips.left();
            }else{
                chips.right();
            }
            for(NeonSubmodSidebar.FilterMode mode : NeonSubmodSidebar.FilterMode.values()){
                if(mode == NeonSubmodSidebar.FilterMode.FAILED && !hasFailures && filterMode != mode){
                    continue;
                }
                TextButton chip = new TextButton(mode.label(), VscodeSettingsStyle.chipButtonStyle(filterMode == mode));
                chip.margin(4f, 8f, 4f, 8f);
                if(narrowMode){
                    chip.getLabel().setEllipsis(true);
                }
                chip.clicked(() -> {
                    filterMode = mode;
                    rebuild(narrowMode);
                });
                if(narrowMode){
                    chips.add(chip).height(28f).growX().uniformX().minWidth(0f).padRight(4f);
                }else{
                    chips.add(chip).height(28f).padLeft(4f).minWidth(48f);
                }
            }
            if(narrowMode){
                bar.row();
                bar.add(chips).left().growX().minWidth(0f).padTop(6f);
            }else{
                bar.add(chips).right().padLeft(8f);
            }
        }).growX().minWidth(0f).padBottom(6f).row();

        NeonSettingsTab[] domainTabs = {
            NeonSettingsTab.BUILD_LOGISTICS,
            NeonSettingsTab.COMBAT_HUD,
            NeonSettingsTab.LOGIC_EDITOR,
            NeonSettingsTab.TOOLS_CORE
        };

        int totalRendered = 0;
        for(NeonSettingsTab tab : domainTabs){
            Seq<NeonSettingsModule> group = new Seq<>();
            for(int i = 0; i < modules.size; i++){
                NeonSettingsModule m = modules.get(i);
                if(m.tab != tab) continue;
                if(!matchesOverviewFilter(m.runtimeState(context))) continue;
                group.add(m);
            }
            if(group.isEmpty()) continue;

            totalRendered += group.size;
            contentTable.table(VscodeSettingsStyle.titleRuleBackground(), secHead -> {
                secHead.left().margin(6f, 4f, 6f, 4f);
                if(tab.icon() != null){
                    secHead.image(tab.icon()).size(16f).color(VscodeSettingsStyle.accentColor()).padRight(6f);
                }
                secHead.add(tab.title()).color(VscodeSettingsStyle.accentColor()).left();
            }).growX().minWidth(0f).padTop(8f).padBottom(5f).row();

            for(int i = 0; i < group.size; i++){
                addQuickModuleRow(group.get(i));
            }
        }

        if(totalRendered == 0){
            contentTable.add(Core.bundle.get("bektools.ui.search.empty", "No matching sub-mods."))
                .color(VscodeSettingsStyle.mutedColor())
                .pad(14f)
                .center()
                .growX()
                .row();
        }
    }

    private void addQuickModuleRow(NeonSettingsModule module){
        ModuleRuntimeState state = module.runtimeState(context);
        contentTable.table(VscodeSettingsStyle.hudCardBackground(), row -> {
            row.left().margin(8f);

            Image dot = new Image(Tex.whiteui);
            dot.setColor(state.color());
            row.add(dot).size(6f).padRight(8f);

            if(module.icon != null){
                Image ic = new Image(module.icon);
                ic.setScaling(Scaling.fit);
                ic.setColor(state == ModuleRuntimeState.DISABLED ? VscodeSettingsStyle.mutedColor() : VscodeSettingsStyle.accentColor());
                row.add(ic).size(18f).padRight(8f);
            }

            Table info = new Table();
            info.left();
            Label title = new Label(module.title);
            title.setWrap(true);
            title.setColor(state == ModuleRuntimeState.DISABLED ? VscodeSettingsStyle.mutedColor() : VscodeSettingsStyle.primaryTextColor());
            info.add(title).left().growX().minWidth(0f).row();

            if(state != ModuleRuntimeState.ACTIVE){
                Label badge = new Label(state.badgeText());
                badge.setFontScale(0.82f);
                badge.setColor(state.color());
                info.add(badge).left().growX().minWidth(0f).padTop(1f).row();
            }
            row.add(info).left().growX().minWidth(0f).padRight(8f);

            if(module.enableKey != null && state != ModuleRuntimeState.FAILED){
                CheckBox toggle = new CheckBox("", VscodeSettingsStyle.flatCheckBoxStyle());
                toggle.setChecked(module.isSwitchOn());
                toggle.changed(() -> {
                    module.setSwitchOn(toggle.isChecked());
                    if(onStateMutated != null) onStateMutated.run();
                });
                row.add(toggle).padRight(8f);
            }

            row.button(Icon.rightOpen, VscodeSettingsStyle.flatTileIconButtonStyle(), () -> {
                if(onOpenModule != null) onOpenModule.get(module);
            }).size(32f);
        }).growX().minWidth(0f).padBottom(4f).row();
    }

    private void buildFooterSection(){
        contentTable.image(VscodeSettingsStyle.goldRuleDrawable()).height(1.5f).growX().padTop(12f).padBottom(10f).row();
        contentTable.table(footer -> {
            footer.left();
            footer.button("@bektools.feedback", Icon.chat, VscodeSettingsStyle.flatButtonStyle(), context::openFeedback)
                .margin(10f)
                .height(40f)
                .minWidth(180f)
                .left();
        }).growX().minWidth(0f).padBottom(8f).row();
    }

    void requestPrimaryScroll(){
        if(Core.scene != null && scrollPane != null){
            scrollPane.requestScroll();
        }
    }

    private boolean matchesOverviewFilter(ModuleRuntimeState state){
        switch(filterMode){
            case ACTIVE:
                return state == ModuleRuntimeState.ACTIVE || state == ModuleRuntimeState.PENDING_ENABLE;
            case DISABLED:
                return state == ModuleRuntimeState.DISABLED || state == ModuleRuntimeState.PENDING_DISABLE;
            case FAILED:
                return state == ModuleRuntimeState.FAILED;
            case ALL:
            default:
                return true;
        }
    }
}
