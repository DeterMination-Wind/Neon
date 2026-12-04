package bektools;

import arc.Core;
import arc.Events;
import arc.files.Fi;
import arc.func.Cons;
import arc.graphics.g2d.TextureRegion;
import arc.scene.style.Drawable;
import arc.scene.style.TextureRegionDrawable;
import arc.struct.Seq;
import arc.util.CommandHandler;
import arc.util.Log;
import arc.util.Strings;
import arc.util.Time;
import arc.util.io.PropertiesUtils;
import bektools.profiler.NeonProfilerFeature;
import bektools.ui.NeonSettingsContext;
import bektools.ui.NeonSettingsHostSetting;
import bektools.ui.NeonSettingsModule;
import bektools.ui.NeonSettingsTab;
import betterrtsformation.BetterRTSFormationMod;
import hidewhatprocessorsshow.HideWhatProcessorsShowMod;
import mdtxcompat.LegacyMindustryXGuard;
import mdtxcompat.MarkerBridge;
import mdtxcompat.OverlayUiBridge;
import overlaycompat.OverlayCompatBridgeMod;
import advancedreplace.AdvancedReplaceMod;
import autopruner.AutoPrunerMod;
import bettermapeditor.BetterMapEditorMod;
import betterhotkey.BetterHotKeyMod;
import betterminimap.BetterMiniMapMod;
import betterlogisticsspeed.BetterLogisticsSpeedMod;
import betterlogisticsspeed.features.LongWindowFlowFeature;
import betterpolyai.BetterPolyAiMod;
import betterprojectoroverlay.BetterProjectorOverlayMod;
import betterterraingen.v2.BetterTerrainGenV2Mod;
import betterscreenshot.features.BetterScreenShotFeature;
import buildxray.BuildXrayMod;
import colortheducts.ColorTheDuctsMod;
import custommarker.features.CustomMarkerFeature;
import foreignservertranslator.ForeignServerTranslatorMod;
import foreignservertranslator.TranslatorFeature;
import logicsugar.LogicSugarMod;
import lockattack.LockAttackMod;
import mindustry.Vars;
import mindustry.game.EventType.ClientLoadEvent;
import mindustry.game.EventType.WorldLoadEvent;
import mindustry.gen.Icon;
import mindustry.mod.Mod;
import mindustry.mod.Mods;
import mindustry.ui.dialogs.BaseDialog;
import mindustry.ui.dialogs.SettingsMenuDialog;
import modupdater.ModUpdaterMod;
import patchviewer.PatchViewerMod;
import pinyinsearchsupport.PinyinSearchSupportMod;
import powergridminimap.PowerGridMinimapMod;
import radialbuildmenu.RadialBuildMenuMod;
import random.RandomMod;
import serverplayerdatabase.ServerPlayerDataBaseMod;
import smartplacement.SmartPlacementMod;
import stealthpath.StealthPathMod;
import patrolcancel.PatrolCancelMod;
import tripwire.TripwireMod;
import tripwire.TripwireInput;
import whousesthisbuilding.WhoUsesThisBuildingMod;

import java.io.Reader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static mindustry.Vars.ui;

/**
 * Neon aggregate entry for vanilla Mindustry: initializes every bundled sub-mod in
 * isolation (one failing module never takes down the rest), registers the unified
 * Neon settings category on client load, and dispatches module-scoped client
 * commands. MindustryX-injected runtimes load {@link BekToolsModX} instead, which
 * supplies X-specific bridges and ModX subclasses through the protected constructor.
 */
public class BekToolsMod extends Mod{
    private static final String feedbackDiscordUrl = "https://discord.com/channels/391020510269669376/1467903894716940522";
    private static final String feedbackChineseUrl = "https://qm.qq.com/q/wkddSGW1J8";

    private static final String modulePgmm = "pgmm";
    private static final String moduleStealthPath = "sp";
    private static final String moduleCustomMarker = "cm";
    private static final String moduleScreenshot = "bss";
    private static final String moduleRadialBuildMenu = "rbm";
    private static final String moduleBetterRtsFormation = "brf";
    private static final String moduleSmartPlacement = "smp";
    private static final String moduleHideWhatProcessorsShow = "hwps";
    private static final String modulePatrolCancel = "pc";
    private static final String moduleBetterTerrainGen = "btg";
    private static final String moduleAutoPruner = "ap";
    private static final String moduleColorTheDucts = "ctd";
    private static final String moduleLogicSugar = "ls";
    private static final String moduleBetterMiniMap = "bmm";
    private static final String moduleServerPlayerDatabase = "spdb";
    private static final String moduleBetterMapEditor = "bme";
    private static final String moduleBetterProjectorOverlay = "bpo";
    private static final String moduleBetterLogisticsSpeed = "bls";
    private static final String moduleBetterHotKey = "bhk";
    private static final String moduleModUpdater = "mu";
    private static final String moduleWhoUsesThisBuilding = "wutb";
    private static final String modulePatchViewer = "pv";
    private static final String modulePinyinSearchSupport = "pss";
    private static final String moduleForeignServerTranslator = "fst";
    private static final String moduleTripwire = "tw";
    private static final String moduleBetterPolyAi = "bpa";
    private static final String moduleAdvancedReplace = "ar";
    private static final String moduleRandom = "random";
    private static final String moduleLockAttack = "la";
    private static final String moduleBuildXray = "bx";
    private static final String moduleOverlayCompatBridge = "ocb";
    private static final String moduleProfiler = "profiler";
    private static final String moduleUsageReporter = "usage-reporter";

    /**
     * Load-time master switches. A module whose key reads false at startup is never
     * constructed, so a switched-off sub-mod is completely absent until the game is
     * restarted with the switch on. {@code neonSwitch} marks modules that have no
     * switch of their own (or none at all): Neon renders that master-switch row in the
     * module group. Only the usage reporter is gate-free infrastructure and always loads;
     * {@code ocb} has a switch like every other sub-mod; while it is off, vanilla clients
     * get no overlay at all (see {@link #vanillaOverlayUi()}).
     */
    private static final class ModuleGate{
        final String key;
        final boolean def;
        final boolean neonSwitch;

        ModuleGate(String key, boolean def, boolean neonSwitch){
            this.key = key;
            this.def = def;
            this.neonSwitch = neonSwitch;
        }
    }

    private static final Map<String, ModuleGate> moduleGates = new LinkedHashMap<>();

    static{
        moduleGates.put(modulePgmm, new ModuleGate("pgmm-enabled", true, false));
        // Known defects: StealthPath is default-off in the aggregate build (docs/user/battlefield-awareness.md).
        moduleGates.put(moduleStealthPath, new ModuleGate("sp-enabled", false, false));
        moduleGates.put(moduleCustomMarker, new ModuleGate("cm-enabled", true, false));
        moduleGates.put(moduleScreenshot, new ModuleGate("bss-enabled", true, false));
        moduleGates.put(moduleRadialBuildMenu, new ModuleGate("rbm-enabled", true, false));
        moduleGates.put(moduleBetterRtsFormation, new ModuleGate("brf-enabled", true, false));
        moduleGates.put(moduleSmartPlacement, new ModuleGate("smp-enabled", true, true));
        moduleGates.put(moduleHideWhatProcessorsShow, new ModuleGate("hwps-enabled", true, true));
        moduleGates.put(modulePatrolCancel, new ModuleGate("pc-enabled", true, true));
        moduleGates.put(moduleBetterTerrainGen, new ModuleGate("btg-enabled", true, true));
        moduleGates.put(moduleAutoPruner, new ModuleGate("ap-enabled", false, false));
        moduleGates.put(moduleColorTheDucts, new ModuleGate("ctd-enabled", false, false));
        moduleGates.put(moduleLogicSugar, new ModuleGate("ls-enabled", true, true));
        moduleGates.put(moduleBetterMiniMap, new ModuleGate("mmplus-enabled", false, false));
        // High-overhead player tracking & chat interception: opt-in by default.
        moduleGates.put(moduleServerPlayerDatabase, new ModuleGate("spdb-enabled", false, true));
        moduleGates.put(moduleBetterMapEditor, new ModuleGate("bme-enabled", true, true));
        moduleGates.put(moduleBetterProjectorOverlay, new ModuleGate("bpo-enabled", true, false));
        moduleGates.put(moduleBetterLogisticsSpeed, new ModuleGate("bls-enabled", true, false));
        moduleGates.put(moduleBetterHotKey, new ModuleGate("bhk-enabled", true, false));
        moduleGates.put(moduleModUpdater, new ModuleGate("mu-enabled", true, false));
        moduleGates.put(moduleWhoUsesThisBuilding, new ModuleGate("wutb-enabled", true, false));
        moduleGates.put(modulePatchViewer, new ModuleGate("patchviewer-enabled", true, false));
        moduleGates.put(modulePinyinSearchSupport, new ModuleGate("pss-enabled", true, false));
        moduleGates.put(moduleForeignServerTranslator, new ModuleGate("fst-enabled", true, true));
        moduleGates.put(moduleTripwire, new ModuleGate("tw-enabled", true, true));
        moduleGates.put(moduleBetterPolyAi, new ModuleGate("bpa-enabled", false, false));
        moduleGates.put(moduleAdvancedReplace, new ModuleGate("ar-enabled", true, true));
        // Prank main-menu button with no settings: opt-in by default.
        moduleGates.put(moduleRandom, new ModuleGate("random-enabled", false, true));
        moduleGates.put(moduleLockAttack, new ModuleGate("lockattack-enabled", true, true));
        moduleGates.put(moduleBuildXray, new ModuleGate("bx-enabled", true, false));
        moduleGates.put(moduleOverlayCompatBridge, new ModuleGate("ocb-enabled", true, true));
        moduleGates.put(moduleProfiler, new ModuleGate("neon-profiler-enabled", false, false));
    }

    private static final class StandaloneModMatcher{
        final String packagePrefix;
        final String[] normalizedNames;

        StandaloneModMatcher(String packagePrefix, String... normalizedNames){
            this.packagePrefix = packagePrefix;
            this.normalizedNames = normalizedNames;
        }
    }

    private static final class FogPenetrationEntry{
        final String moduleId;
        final String settingKey;
        final String titleKey;
        final String titleFallback;

        FogPenetrationEntry(String moduleId, String settingKey, String titleKey, String titleFallback){
            this.moduleId = moduleId;
            this.settingKey = settingKey;
            this.titleKey = titleKey;
            this.titleFallback = titleFallback;
        }
    }

    private static final Map<String, StandaloneModMatcher> standaloneMatchers = new LinkedHashMap<>();
    private static final FogPenetrationEntry[] fogPenetrationEntries = {
        new FogPenetrationEntry(modulePgmm, "pgmm-penetrate-fog", "bektools.section.pgmm", "Power Grid Minimap"),
        new FogPenetrationEntry(moduleTripwire, "tripwire-penetrate-fog", "bektools.section.tw", "Tripwire"),
        new FogPenetrationEntry(moduleBetterMiniMap, "mmplus-penetrate-fog", "bektools.section.bmm", "betterMiniMap"),
        new FogPenetrationEntry(moduleStealthPath, "sp-penetrate-fog", "bektools.section.sp", "Stealth Path"),
        new FogPenetrationEntry(moduleColorTheDucts, "ctd-penetrate-fog", "bektools.section.ctd", "Color-the-ducts")
    };

    static{
        standaloneMatchers.put(modulePgmm, new StandaloneModMatcher("powergridminimap.", "powergridminimap", "pgmm"));
        standaloneMatchers.put(moduleStealthPath, new StandaloneModMatcher("stealthpath.", "stealthpath"));
        standaloneMatchers.put(moduleRadialBuildMenu, new StandaloneModMatcher("radialbuildmenu.", "radialbuildmenu"));
        standaloneMatchers.put(moduleBetterRtsFormation, new StandaloneModMatcher("betterrtsformation.", "betterrtsformation"));
        standaloneMatchers.put(moduleSmartPlacement, new StandaloneModMatcher("smartplacement.", "smartplacement", "lineoverwrite"));
        standaloneMatchers.put(moduleHideWhatProcessorsShow, new StandaloneModMatcher("hidewhatprocessorsshow.", "hidewhatprocessorsshow"));
        standaloneMatchers.put(modulePatrolCancel, new StandaloneModMatcher("patrolcancel.", "patrolcancel"));
        standaloneMatchers.put(moduleBetterTerrainGen, new StandaloneModMatcher("betterterraingen.", "betterterraingenv2", "betterterraingen"));
        standaloneMatchers.put(moduleAutoPruner, new StandaloneModMatcher("autopruner.", "autopruner"));
        standaloneMatchers.put(moduleColorTheDucts, new StandaloneModMatcher("colortheducts.", "colortheducts"));
        standaloneMatchers.put(moduleLogicSugar, new StandaloneModMatcher("logicsugar.", "logicsugar"));
        standaloneMatchers.put(moduleBetterMiniMap, new StandaloneModMatcher("betterminimap.", "betterminimap", "minimapplus"));
        standaloneMatchers.put(moduleBetterLogisticsSpeed, new StandaloneModMatcher("betterlogisticsspeed.", "betterlogisticsspeed"));
        standaloneMatchers.put(moduleBetterHotKey, new StandaloneModMatcher("betterhotkey.", "betterhotkey", "betterhotkeys"));
        standaloneMatchers.put(moduleModUpdater, new StandaloneModMatcher("modupdater.", "modupdater"));
        standaloneMatchers.put(moduleServerPlayerDatabase, new StandaloneModMatcher("serverplayerdatabase.", "serverplayerdatabase", "spdb"));
        standaloneMatchers.put(moduleBetterMapEditor, new StandaloneModMatcher("bettermapeditor.", "bettermapeditor"));
        standaloneMatchers.put(moduleBetterProjectorOverlay, new StandaloneModMatcher("betterprojectoroverlay.", "betterprojectoroverlay"));
        standaloneMatchers.put(moduleWhoUsesThisBuilding, new StandaloneModMatcher("whousesthisbuilding.", "whousesthisbuilding"));
        standaloneMatchers.put(modulePatchViewer, new StandaloneModMatcher("patchviewer.", "patchviewer"));
        standaloneMatchers.put(modulePinyinSearchSupport, new StandaloneModMatcher("pinyinsearchsupport.", "pinyinsearchsupport"));
        standaloneMatchers.put(moduleForeignServerTranslator, new StandaloneModMatcher("foreignservertranslator.", "foreignservertranslator"));
        standaloneMatchers.put(moduleTripwire, new StandaloneModMatcher("tripwire.", "tripwire"));
        standaloneMatchers.put(moduleBetterPolyAi, new StandaloneModMatcher("betterpolyai.", "betterpolyai"));
        standaloneMatchers.put(moduleAdvancedReplace, new StandaloneModMatcher("advancedreplace.", "advancedreplace"));
        standaloneMatchers.put(moduleRandom, new StandaloneModMatcher("random.", "random"));
        standaloneMatchers.put(moduleLockAttack, new StandaloneModMatcher("lockattack.", "lockattack"));
        standaloneMatchers.put(moduleOverlayCompatBridge, new StandaloneModMatcher("overlaycompat.", "overlaycompatbridge"));
        standaloneMatchers.put(moduleBuildXray, new StandaloneModMatcher("buildxray.", "buildxray"));
    }

    private static volatile Map<String, String> lastStandaloneConflicts = Collections.emptyMap();

    private static boolean moduleEnabled(String moduleId){
        ModuleGate gate = moduleGates.get(moduleId);
        // No gate = infrastructure that must always load. A missing settings backend
        // (unusual hosts/tests) falls back to the historical always-load behavior.
        if(gate == null || Core.settings == null) return true;
        return Core.settings.getBool(gate.key, gate.def);
    }

    private final Map<String, Throwable> moduleFailures = new LinkedHashMap<>();
    private final Set<String> gatedModules = new LinkedHashSet<>();
    private final Map<String, String> standaloneConflicts = new LinkedHashMap<>();
    private BaseDialog fogGuardDialog;

    private final PowerGridMinimapMod pgmm;
    private final StealthPathMod stealthPath;
    private final RadialBuildMenuMod radialBuildMenu;
    private final BetterRTSFormationMod betterRtsFormation;
    private final SmartPlacementMod smartPlacement;
    private final HideWhatProcessorsShowMod hideWhatProcessorsShow;
    private final PatrolCancelMod patrolCancel;
    private final BetterTerrainGenV2Mod betterTerrainGen;
    private final AutoPrunerMod autoPruner;
    private final ColorTheDuctsMod colorTheDucts;
    private final LogicSugarMod logicSugar;
    private final BetterMiniMapMod betterMiniMap;
    private final ServerPlayerDataBaseMod serverPlayerDataBase;
    private final BetterMapEditorMod betterMapEditor;
    private final BetterProjectorOverlayMod betterProjectorOverlay;
    private final BetterLogisticsSpeedMod betterLogisticsSpeed;
    private final BetterHotKeyMod betterHotKey;
    private final ModUpdaterMod modUpdater;
    private final WhoUsesThisBuildingMod whoUsesThisBuilding;
    private final PatchViewerMod patchViewer;
    private final PinyinSearchSupportMod pinyinSearchSupport;
    private final ForeignServerTranslatorMod foreignServerTranslator;
    private final TripwireMod tripwire;
    private final BetterPolyAiMod betterPolyAi;
    private final AdvancedReplaceMod advancedReplace;
    private final RandomMod random;
    private final LockAttackMod lockAttack;
    private final BuildXrayMod buildXray;
    private final OverlayCompatBridgeMod overlayCompatBridge;
    private final PostHogUsageReporter postHogUsageReporter;
    private boolean settingsRegistered;

    public BekToolsMod(){
        this(
            vanillaOverlayUi(),
            MarkerBridge.UNSUPPORTED,
            null,
            null,
            null,
            null,
            BetterProjectorOverlayMod::new,
            BetterHotKeyMod::new,
            null
        );
    }

    protected BekToolsMod(
        OverlayUiBridge overlayUi,
        MarkerBridge markerBridge,
        ModSupplier<PowerGridMinimapMod> pgmmSupplier,
        ModSupplier<StealthPathMod> stealthPathSupplier,
        ModSupplier<RadialBuildMenuMod> radialBuildMenuSupplier,
        ModSupplier<ServerPlayerDataBaseMod> serverPlayerDataBaseSupplier,
        ModSupplier<BetterProjectorOverlayMod> betterProjectorOverlaySupplier,
        ModSupplier<BetterHotKeyMod> betterHotKeySupplier,
        ModSupplier<TripwireMod> tripwireSupplier
    ){
        Log.info("Neon: runtime = " + (LegacyMindustryXGuard.isMindustryXRuntime() ? "MindustryX" : "vanilla") + " (core marker mindustryX.VarsX).");
        DataImagePackerCompat.installHooks();
        detectStandaloneConflicts();

        OverlayUiBridge effectiveOverlayUi = overlayUi != null ? overlayUi : OverlayUiBridge.UNSUPPORTED;
        MarkerBridge effectiveMarkerBridge = markerBridge != null ? markerBridge : MarkerBridge.UNSUPPORTED;

        markBundled(modulePgmm, () -> PowerGridMinimapMod.bekBundled = true);
        markBundled(moduleStealthPath, () -> StealthPathMod.bekBundled = true);
        markBundled(moduleRadialBuildMenu, () -> RadialBuildMenuMod.bekBundled = true);
        markBundled(moduleBetterRtsFormation, () -> {
            BetterRTSFormationMod.bekBundled = true;
            BetterRTSFormationSettings.configure();
        });
        markBundled(moduleSmartPlacement, () -> SmartPlacementMod.bekBundled = true);
        markBundled(moduleHideWhatProcessorsShow, () -> HideWhatProcessorsShowMod.bekBundled = true);
        markBundled(modulePatrolCancel, () -> PatrolCancelMod.bekBundled = true);
        markBundled(moduleBetterTerrainGen, () -> BetterTerrainGenV2Mod.bekBundled = true);
        markBundled(moduleAutoPruner, () -> AutoPrunerMod.bekBundled = true);
        markBundled(moduleColorTheDucts, () -> ColorTheDuctsMod.bekBundled = true);
        markBundled(moduleLogicSugar, () -> LogicSugarMod.bekBundled = true);
        markBundled(moduleBetterMiniMap, () -> BetterMiniMapMod.bekBundled = true);
        markBundled(moduleBetterMapEditor, () -> BetterMapEditorMod.bekBundled = true);
        markBundled(moduleServerPlayerDatabase, () -> ServerPlayerDataBaseMod.bekBundled = true);
        markBundled(moduleBetterProjectorOverlay, () -> BetterProjectorOverlayMod.bekBundled = true);
        markBundled(moduleBetterLogisticsSpeed, () -> BetterLogisticsSpeedMod.bekBundled = true);
        markBundled(moduleBetterHotKey, () -> BetterHotKeyMod.bekBundled = true);
        markBundled(moduleModUpdater, () -> ModUpdaterMod.bekBundled = true);
        markBundled(moduleWhoUsesThisBuilding, () -> WhoUsesThisBuildingMod.bekBundled = true);
        markBundled(modulePatchViewer, () -> PatchViewerMod.bekBundled = true);
        markBundled(modulePinyinSearchSupport, () -> PinyinSearchSupportMod.bekBundled = true);
        markBundled(moduleForeignServerTranslator, () -> ForeignServerTranslatorMod.bekBundled = true);
        markBundled(moduleTripwire, () -> TripwireMod.bekBundled = true);
        markBundled(moduleBetterPolyAi, () -> BetterPolyAiMod.bekBundled = true);
        markBundled(moduleAdvancedReplace, () -> AdvancedReplaceMod.bekBundled = true);
        markBundled(moduleRandom, () -> RandomMod.bekBundled = true);
        markBundled(moduleLockAttack, () -> LockAttackMod.bekBundled = true);
        markBundled(moduleBuildXray, () -> BuildXrayMod.bekBundled = true);

        // Bundled OverlayUI copy for vanilla clients; it carries MindustryX's FQCN and stays
        // dormant when a real MindustryX runtime is present. Switchable like the other sub-mods:
        // while the switch is off vanilla clients get no overlay at all (see vanillaOverlayUi()),
        // and a failed module falls back to the frozen embedded copy. Tell the bridge probe which
        // of those happened before its first use locks the delegate.
        overlayCompatBridge = initializeModule(moduleOverlayCompatBridge, OverlayCompatBridgeMod::new);
        OverlayUiBridge.setBundledOverlayActive(overlayCompatBridge != null || isModuleConflicted(moduleOverlayCompatBridge));
        pgmm = initializeModule(modulePgmm, pgmmSupplier != null ? pgmmSupplier : () -> new PowerGridMinimapMod(effectiveMarkerBridge, effectiveOverlayUi){});
        stealthPath = initializeModule(moduleStealthPath, stealthPathSupplier != null ? stealthPathSupplier : () -> new StealthPathMod(effectiveOverlayUi){});
        radialBuildMenu = initializeModule(moduleRadialBuildMenu, radialBuildMenuSupplier != null ? radialBuildMenuSupplier : () -> new RadialBuildMenuMod(effectiveOverlayUi){});
        betterRtsFormation = initializeModule(moduleBetterRtsFormation, () -> {
            BetterRTSFormationMod mod = new BetterRTSFormationMod();
            mod.init();
            return mod;
        });
        smartPlacement = initializeModule(moduleSmartPlacement, () -> {
            SmartPlacementMod mod = new SmartPlacementMod();
            mod.init();
            return mod;
        });
        hideWhatProcessorsShow = initializeModule(moduleHideWhatProcessorsShow, () -> {
            HideWhatProcessorsShowMod mod = new HideWhatProcessorsShowMod();
            mod.init();
            return mod;
        });
        patrolCancel = initializeModule(modulePatrolCancel, () -> {
            PatrolCancelMod mod = new PatrolCancelMod();
            mod.init();
            return mod;
        });
        betterTerrainGen = initializeModule(moduleBetterTerrainGen, () -> {
            BetterTerrainGenV2Mod mod = new BetterTerrainGenV2Mod();
            mod.init();
            return mod;
        });
        autoPruner = initializeModule(moduleAutoPruner, () -> {
            AutoPrunerMod mod = new AutoPrunerMod();
            mod.init();
            return mod;
        });
        colorTheDucts = initializeModule(moduleColorTheDucts, ColorTheDuctsMod::new);
        logicSugar = initializeModule(moduleLogicSugar, () -> {
            LogicSugarMod mod = new LogicSugarMod();
            mod.init();
            return mod;
        });
        betterMiniMap = initializeModule(moduleBetterMiniMap, () -> {
            BetterMiniMapMod mod = new BetterMiniMapMod();
            mod.init();
            return mod;
        });
        serverPlayerDataBase = initializeModule(moduleServerPlayerDatabase, serverPlayerDataBaseSupplier != null ? serverPlayerDataBaseSupplier : () -> new ServerPlayerDataBaseMod(effectiveOverlayUi){});
        betterMapEditor = initializeModule(moduleBetterMapEditor, () -> {
            BetterMapEditorMod mod = new BetterMapEditorMod();
            mod.init();
            return mod;
        });
        betterProjectorOverlay = initializeModule(moduleBetterProjectorOverlay, () -> {
            BetterProjectorOverlayMod mod = betterProjectorOverlaySupplier.get();
            mod.init();
            return mod;
        });
        betterLogisticsSpeed = initializeModule(moduleBetterLogisticsSpeed, () -> {
            LongWindowFlowFeature.configureOverlayUi(effectiveOverlayUi);
            BetterLogisticsSpeedMod mod = new BetterLogisticsSpeedMod();
            mod.init();
            return mod;
        });
        betterHotKey = initializeModule(moduleBetterHotKey, () -> {
            BetterHotKeyMod mod = betterHotKeySupplier.get();
            mod.init();
            return mod;
        });
        modUpdater = initializeModule(moduleModUpdater, () -> {
            ModUpdaterMod mod = new ModUpdaterMod();
            mod.init();
            return mod;
        });
        whoUsesThisBuilding = initializeModule(moduleWhoUsesThisBuilding, () -> {
            WhoUsesThisBuildingMod mod = new WhoUsesThisBuildingMod();
            mod.init();
            return mod;
        });
        patchViewer = initializeModule(modulePatchViewer, () -> {
            PatchViewerMod mod = new PatchViewerMod();
            mod.init();
            return mod;
        });
        pinyinSearchSupport = initializeModule(modulePinyinSearchSupport, PinyinSearchSupportMod::new);
        foreignServerTranslator = initializeModule(moduleForeignServerTranslator, () -> {
            ForeignServerTranslatorMod mod = new ForeignServerTranslatorMod();
            mod.init();
            return mod;
        });
        tripwire = initializeModule(moduleTripwire, tripwireSupplier != null ? tripwireSupplier : () -> new TripwireMod(effectiveOverlayUi));
        betterPolyAi = initializeModule(moduleBetterPolyAi, () -> {
            BetterPolyAiMod mod = new BetterPolyAiMod();
            mod.init();
            return mod;
        });
        advancedReplace = initializeModule(moduleAdvancedReplace, () -> {
            AdvancedReplaceMod mod = new AdvancedReplaceMod();
            mod.init();
            return mod;
        });
        random = initializeModule(moduleRandom, () -> {
            RandomMod mod = new RandomMod();
            mod.init();
            return mod;
        });
        lockAttack = initializeModule(moduleLockAttack, () -> {
            LockAttackMod mod = new LockAttackMod();
            mod.init();
            return mod;
        });
        buildXray = initializeModule(moduleBuildXray, () -> {
            BuildXrayMod mod = new BuildXrayMod();
            mod.init();
            return mod;
        });
        postHogUsageReporter = initializeModule(moduleUsageReporter, () -> new PostHogUsageReporter(getClass(), this::snapshotSubmodStates));

        // Global UI/event features are initialized only after every bundled module has
        // been isolated, so a later module failure cannot leave a profiler ghost window.
        initializeFeature(moduleCustomMarker, () -> {
            CustomMarkerFeature.configureCompat(effectiveOverlayUi, effectiveMarkerBridge);
            CustomMarkerFeature.init();
        });
        initializeFeature(moduleScreenshot, () -> {
            BetterScreenShotFeature.configureOverlayUi(effectiveOverlayUi);
            BetterScreenShotFeature.init();
        });
        initializeFeature(moduleProfiler, () -> {
            NeonProfilerFeature.configureOverlayUi(effectiveOverlayUi);
            NeonProfilerFeature.init();
        });

        try{
            Events.on(ClientLoadEvent.class, e -> {
                if(postHogUsageReporter != null){
                    try{
                        postHogUsageReporter.onClientLoad();
                    }catch(Throwable t){
                        recordModuleFailure(moduleUsageReporter, t);
                    }
                }
                try{
                    registerSettings();
                }catch(Throwable t){
                    Log.err("Neon: failed to register unified settings.", t);
                }
                if(!standaloneConflicts.isEmpty()){
                    Time.runTask(30f, this::showStandaloneConflictToast);
                }
            });
            Events.on(WorldLoadEvent.class, e -> {
                try{
                    checkMultiplayerFogPenetration();
                }catch(Throwable t){
                    Log.err("Neon: multiplayer fog self-check failed.", t);
                }
            });
        }catch(Throwable t){
            Log.err("Neon: failed to register the client-load entry point; bundled modules remain isolated.", t);
        }
    }

    @Override
    public void init(){
        mergeLocalizedBundle();
    }

    /**
     * Re-applies Neon's Chinese bundle on Android 7+ where Locale.toString() includes ICU script
     * tags such as zh_CN_#Hans / zh_TW_#Hant, causing Mindustry's Mods.buildFiles() lookup to miss
     * bundles/bundle_zh_CN.properties and bundles/bundle_zh_TW.properties.
     */
    private void mergeLocalizedBundle(){
        try{
            if(Vars.mods == null || Core.bundle == null) return;
            Locale locale = Core.bundle.getLocale() != null ? Core.bundle.getLocale() : Locale.getDefault();
            if(locale == null || !"zh".equalsIgnoreCase(locale.getLanguage())) return;
            if(locale.getScript().isEmpty() && !locale.toString().contains("#")) return;

            Mods.LoadedMod self = resolveSelfMod();
            if(self == null || self.root == null) return;
            Fi folder = self.root.child("bundles");
            if(!folder.exists()) return;

            String country = locale.getCountry();
            boolean traditional = "Hant".equalsIgnoreCase(locale.getScript())
                || "TW".equalsIgnoreCase(country)
                || "HK".equalsIgnoreCase(country)
                || "MO".equalsIgnoreCase(country);
            String[] candidates = traditional
                ? new String[]{"bundle_zh_TW.properties", "bundle_zh_CN.properties"}
                : new String[]{"bundle_zh_CN.properties"};

            for(String name : candidates){
                Fi file = folder.child(name);
                if(file.exists()){
                    try(Reader reader = file.reader()){
                        PropertiesUtils.load(Core.bundle.getProperties(), reader);
                    }
                    Log.info("Neon: merged 'bundles/@' into Core.bundle for locale '@'.", name, locale);
                    return;
                }
            }
        }catch(Throwable t){
            Log.err("Neon: failed to merge localized Chinese bundle.", t);
        }
    }

    private Mods.LoadedMod resolveSelfMod(){
        if(Vars.mods == null) return null;
        Mods.LoadedMod direct = Vars.mods.getMod(getClass());
        if(direct != null) return direct;
        for(Mods.LoadedMod loaded : Vars.mods.list()){
            if(loaded != null && (loaded.main == this || loaded.main instanceof BekToolsMod)){
                return loaded;
            }
        }
        return null;
    }

    public Map<String, String> getStandaloneConflicts(){
        return Collections.unmodifiableMap(standaloneConflicts);
    }

    public static Map<String, String> getLastStandaloneConflicts(){
        return lastStandaloneConflicts;
    }

    private void detectStandaloneConflicts(){
        standaloneConflicts.clear();
        if(Vars.mods == null || Vars.mods.list() == null){
            lastStandaloneConflicts = Collections.emptyMap();
            return;
        }
        for(Mods.LoadedMod loaded : Vars.mods.list()){
            if(loaded == null || !loaded.enabled()) continue;
            if(isSelfMod(loaded)) continue;

            String moduleId = matchStandaloneModule(loaded);
            if(moduleId == null || standaloneConflicts.containsKey(moduleId)) continue;

            String displayName = loaded.meta != null && loaded.meta.displayName != null && !loaded.meta.displayName.isEmpty()
                ? Strings.stripColors(loaded.meta.displayName)
                : loaded.name;
            standaloneConflicts.put(moduleId, displayName);
            Log.warn("Neon: detected enabled standalone mod '@' conflicting with bundled module '@'; skipping bundled initialization.", displayName, moduleId);
        }
        lastStandaloneConflicts = standaloneConflicts.isEmpty()
            ? Collections.emptyMap()
            : Collections.unmodifiableMap(new LinkedHashMap<>(standaloneConflicts));
    }

    private boolean isSelfMod(Mods.LoadedMod loaded){
        if(loaded.main == this || loaded.main instanceof BekToolsMod) return true;
        if(loaded.meta != null && loaded.meta.main != null && loaded.meta.main.startsWith("bektools.")) return true;
        return false;
    }

    private static String matchStandaloneModule(Mods.LoadedMod loaded){
        String mainClass = loaded.meta != null && loaded.meta.main != null ? loaded.meta.main.trim() : "";
        String normName = normalizeModToken(loaded.name);
        String normMetaName = loaded.meta != null ? normalizeModToken(loaded.meta.name) : "";
        String normDisplay = loaded.meta != null ? normalizeModToken(Strings.stripColors(loaded.meta.displayName)) : "";

        for(Map.Entry<String, StandaloneModMatcher> entry : standaloneMatchers.entrySet()){
            StandaloneModMatcher matcher = entry.getValue();
            if(!mainClass.isEmpty() && mainClass.startsWith(matcher.packagePrefix)){
                return entry.getKey();
            }
            for(String candidate : matcher.normalizedNames){
                if(candidate.equals(normName) || candidate.equals(normMetaName) || candidate.equals(normDisplay)){
                    return entry.getKey();
                }
            }
        }
        return null;
    }

    private static String normalizeModToken(String raw){
        if(raw == null || raw.isEmpty()) return "";
        StringBuilder out = new StringBuilder(raw.length());
        for(int i = 0; i < raw.length(); i++){
            char c = raw.charAt(i);
            if(Character.isLetterOrDigit(c)){
                out.append(Character.toLowerCase(c));
            }
        }
        return out.toString();
    }

    private void showStandaloneConflictToast(){
        if(Vars.headless || ui == null || standaloneConflicts.isEmpty()) return;
        String joined = String.join(", ", standaloneConflicts.values());
        String msg = Core.bundle != null && Core.bundle.has("bektools.conflict.toast")
            ? Core.bundle.format("bektools.conflict.toast", joined)
            : (isChineseLocale()
                ? "[accent]Neon：检测到已启用的独立同源模组（" + joined + "），已自动跳过内置重复模块。[]"
                : "[accent]Neon: detected enabled standalone mod(s) (" + joined + "); skipped duplicate built-in module(s).[]");
        ui.showInfoToast(msg, 8f);
    }

    private void checkMultiplayerFogPenetration(){
        if(Vars.headless || Vars.net == null || !Vars.net.active()) return;
        if(Vars.state == null || Vars.state.rules == null || !Vars.state.rules.fog) return;
        if(Core.settings == null || ui == null) return;

        List<FogPenetrationEntry> active = new ArrayList<>();
        for(FogPenetrationEntry entry : fogPenetrationEntries){
            if(!isFogModuleActive(entry.moduleId)) continue;
            if(Core.settings.getBool(entry.settingKey, false)){
                active.add(entry);
            }
        }
        if(active.isEmpty()) return;

        Core.app.post(() -> showFogPenetrationWarningDialog(active));
    }

    private boolean isFogModuleActive(String moduleId){
        if(modulePgmm.equals(moduleId)) return pgmm != null;
        if(moduleTripwire.equals(moduleId)) return tripwire != null;
        if(moduleBetterMiniMap.equals(moduleId)) return betterMiniMap != null;
        if(moduleStealthPath.equals(moduleId)) return stealthPath != null;
        if(moduleColorTheDucts.equals(moduleId)) return colorTheDucts != null;
        return false;
    }

    private void showFogPenetrationWarningDialog(List<FogPenetrationEntry> activeEntries){
        if(ui == null || activeEntries.isEmpty()) return;
        if(fogGuardDialog != null && fogGuardDialog.isShown()){
            fogGuardDialog.hide();
        }

        boolean zh = isChineseLocale();
        String title = Core.bundle != null && Core.bundle.has("bektools.fogguard.title")
            ? Core.bundle.get("bektools.fogguard.title")
            : (zh ? "多人迷雾公平性提醒" : "Multiplayer Fog Fairness Warning");
        BaseDialog dialog = new BaseDialog(title);
        fogGuardDialog = dialog;

        StringBuilder listText = new StringBuilder();
        for(FogPenetrationEntry entry : activeEntries){
            String modTitle = Core.bundle != null ? Core.bundle.get(entry.titleKey, entry.titleFallback) : entry.titleFallback;
            if(listText.length() > 0) listText.append('\n');
            listText.append("• ").append(modTitle).append(" (").append(entry.settingKey).append(')');
        }

        String header = Core.bundle != null && Core.bundle.has("bektools.fogguard.message")
            ? Core.bundle.get("bektools.fogguard.message")
            : (zh
                ? "当前处于开启战争迷雾的多人房间，但以下已启用模块仍开启了迷雾穿透开关："
                : "You joined a multiplayer fog-of-war match with fog penetration enabled on:");

        dialog.cont.margin(16f);
        dialog.cont.add("[scarlet]" + header + "[]").width(520f).wrap().left().row();
        dialog.cont.add(listText.toString()).width(520f).wrap().left().padTop(10f).row();

        String disableLabel = Core.bundle != null && Core.bundle.has("bektools.fogguard.disableall")
            ? Core.bundle.get("bektools.fogguard.disableall")
            : (zh ? "一键关闭全部迷雾穿透" : "Disable All Fog Penetration");
        dialog.buttons.defaults().size(240f, 54f).pad(6f);
        dialog.buttons.button(disableLabel, Icon.cancel, () -> {
            for(FogPenetrationEntry entry : fogPenetrationEntries){
                Core.settings.put(entry.settingKey, false);
            }
            try{
                Core.settings.forceSave();
            }catch(Throwable t){
                Log.warn("Neon: failed to forceSave after disabling fog penetration.", t);
            }
            dialog.hide();
            String doneMsg = Core.bundle != null && Core.bundle.has("bektools.fogguard.disabled")
                ? Core.bundle.get("bektools.fogguard.disabled")
                : (zh ? "Neon：已关闭全部迷雾穿透开关。" : "Neon: disabled all fog penetration switches.");
            ui.showInfoToast(doneMsg, 4f);
        });
        dialog.buttons.button("@close", Icon.ok, dialog::hide);
        dialog.closeOnBack();
        dialog.show();
        dialog.toFront();
    }

    private static OverlayUiBridge vanillaOverlayUi(){
        // An injected MindustryX runtime must select mainX. If an older loader enters
        // the vanilla main class, keep the original upgrade/backtrack error instead of
        // swallowing it as an individual bundled-module failure.
        LegacyMindustryXGuard.rejectLegacyMindustryX("Neon");
        // With the ocb switch off, vanilla clients get no overlay at all: no gear button, no Z
        // key, and every registerWindow is a no-op. The frozen embedded copy is reserved for
        // "ocb failed to initialize", not for "ocb switched off".
        if(!moduleEnabled(moduleOverlayCompatBridge)){
            Log.info("Neon: overlay disabled by ocb-enabled=false; vanilla clients get no overlay this session.");
            return OverlayUiBridge.UNSUPPORTED;
        }
        return OverlayUiBridge.autoDetect();
    }

    @FunctionalInterface
    protected interface ModSupplier<T>{
        T get();
    }

    private void markBundled(String moduleId, Runnable action){
        if(isModuleConflicted(moduleId) || isModuleGatedOut(moduleId) || isModuleFailed(moduleId)) return;
        try{
            action.run();
        }catch(Throwable t){
            recordModuleFailure(moduleId, t);
        }
    }

    private <T> T initializeModule(String moduleId, ModSupplier<T> initializer){
        if(isModuleConflicted(moduleId) || isModuleGatedOut(moduleId) || isModuleFailed(moduleId)) return null;
        try{
            T module = initializer.get();
            if(module == null){
                throw new IllegalStateException("module initializer returned null");
            }
            return module;
        }catch(Throwable t){
            recordModuleFailure(moduleId, t);
            return null;
        }
    }

    private void initializeFeature(String moduleId, Runnable initializer){
        if(isModuleConflicted(moduleId) || isModuleGatedOut(moduleId) || isModuleFailed(moduleId)) return;
        try{
            initializer.run();
        }catch(Throwable t){
            recordModuleFailure(moduleId, t);
        }
    }

    private boolean isModuleConflicted(String moduleId){
        return standaloneConflicts.containsKey(moduleId);
    }

    /**
     * Load-time gate. {@code true} when the module's master switch is off; the id is
     * remembered so the settings page and the telemetry snapshot can tell "switched
     * off" apart from "failed" and from "loaded".
     */
    private boolean isModuleGatedOut(String moduleId){
        if(moduleEnabled(moduleId)) return false;
        gatedModules.add(moduleId);
        return true;
    }

    private boolean isModuleGated(String moduleId){
        return gatedModules.contains(moduleId);
    }

    private void recordModuleFailure(String moduleId, Throwable failure){
        if(moduleFailures.containsKey(moduleId)) return;
        moduleFailures.put(moduleId, failure);
        Log.err("Neon: bundled module '" + moduleId + "' failed; continuing without it.", failure);
    }

    private boolean isModuleFailed(String moduleId){
        return moduleFailures.containsKey(moduleId);
    }

    private Map<String, Boolean> snapshotSubmodStates(){
        Map<String, Boolean> states = new LinkedHashMap<>();
        addSubmodState(states, "电网小地图", modulePgmm, pgmm != null, true);
        addSubmodState(states, "偷袭小道", moduleStealthPath, stealthPath != null, false);
        addSubmodState(states, "圆盘快捷建造", moduleRadialBuildMenu, radialBuildMenu != null, false);
        addSubmodState(states, "RTS 编队增强", moduleBetterRtsFormation, betterRtsFormation != null, true);
        addSubmodState(states, "更自然的地形生成 V2", moduleBetterTerrainGen, betterTerrainGen != null, betterTerrainGen != null && BetterTerrainGenV2Mod.hasBeenUsed());
        addSubmodState(states, "智能拆除", moduleAutoPruner, autoPruner != null, false);
        addSubmodState(states, "导管染色", moduleColorTheDucts, colorTheDucts != null, false);
        addSubmodState(states, "LogicSugar", moduleLogicSugar, logicSugar != null, false);
        addSubmodState(states, "增强小地图", moduleBetterMiniMap, betterMiniMap != null, true);
        addSubmodState(states, "物流速率增强", moduleBetterLogisticsSpeed, betterLogisticsSpeed != null, true);
        addSubmodState(states, "快捷键增强", moduleBetterHotKey, betterHotKey != null, false);
        addSubmodState(states, "模组更新器", moduleModUpdater, modUpdater != null, false);
        addSubmodState(states, "玩家数据库", moduleServerPlayerDatabase, serverPlayerDataBase != null, false);
        addSubmodState(states, "地图编辑增强", moduleBetterMapEditor, betterMapEditor != null, true);
        addSubmodState(states, "投影覆盖增强", moduleBetterProjectorOverlay, betterProjectorOverlay != null, true);
        addSubmodState(states, "谁在用这个建筑", moduleWhoUsesThisBuilding, whoUsesThisBuilding != null, false);
        addSubmodState(states, "补丁查看器", modulePatchViewer, patchViewer != null, true);
        addSubmodState(states, "拼音搜索支持", modulePinyinSearchSupport, pinyinSearchSupport != null, false);
        addSubmodState(states, "外语服务器翻译", moduleForeignServerTranslator, foreignServerTranslator != null, foreignServerTranslator != null && TranslatorFeature.hasMarkedForeignServer());
        addSubmodState(states, "地理围栏报警", moduleTripwire, tripwire != null, tripwire != null && TripwireInput.hasConfiguredControlKey());
        addSubmodState(states, "更好的 PolyAI", moduleBetterPolyAi, betterPolyAi != null, false);
        addSubmodState(states, "高级替换", moduleAdvancedReplace, advancedReplace != null, true);
        addSubmodState(states, "随机化", moduleRandom, random != null, false);
        addSubmodState(states, "锁定攻击", moduleLockAttack, lockAttack != null, false);
        addSubmodState(states, "建造透视", moduleBuildXray, buildXray != null, buildXray != null && Core.settings.getBool("bx-enabled", true));
        addSubmodState(states, "OverlayUI 兼容层", moduleOverlayCompatBridge, overlayCompatBridge != null, false);
        return states;
    }

    private void addSubmodState(Map<String, Boolean> states, String name, String moduleId, boolean available, boolean enabled){
        if(isModuleFailed(moduleId)) return;
        if(available){
            states.put(name, enabled);
        }else if(isModuleGated(moduleId)){
            // Loaded out by its master switch: report it as disabled instead of dropping it.
            states.put(name, false);
        }
    }

    private void registerModuleCommands(String moduleId, boolean available, Runnable registration){
        if(!available || isModuleFailed(moduleId)) return;
        try{
            registration.run();
        }catch(Throwable t){
            recordModuleFailure(moduleId, t);
        }
    }

    @Override
    public void registerClientCommands(CommandHandler handler){
        registerModuleCommands(moduleProfiler, !isModuleFailed(moduleProfiler), () -> NeonProfilerFeature.registerClientCommands(handler));
        registerModuleCommands(modulePgmm, pgmm != null, () -> pgmm.registerClientCommands(handler));
        registerModuleCommands(moduleStealthPath, stealthPath != null, () -> stealthPath.registerClientCommands(handler));
        registerModuleCommands(moduleRadialBuildMenu, radialBuildMenu != null, () -> radialBuildMenu.registerClientCommands(handler));
        registerModuleCommands(moduleServerPlayerDatabase, serverPlayerDataBase != null, () -> serverPlayerDataBase.registerClientCommands(handler));
    }

    private void registerSettings(){
        if(ui == null || ui.settings == null) return;
        if(settingsRegistered) return;

        NeonSettingsContext settingsContext = new NeonSettingsContext(){
            @Override
            public boolean isModuleFailed(String moduleId){
                return BekToolsMod.this.isModuleFailed(moduleId);
            }

            @Override
            public Throwable getModuleFailure(String moduleId){
                return moduleFailures.get(moduleId);
            }

            @Override
            public void recordModuleFailure(String moduleId, Throwable failure){
                BekToolsMod.this.recordModuleFailure(moduleId, failure);
            }

            @Override
            public void openFeedback(){
                BekToolsMod.openFeedback();
            }
        };

        // Keep outer SettingsTable list.size constant at 1 so MindustryX's SettingsTable.act()
        // never triggers spurious rebuilds or stray vanilla reset buttons.
        ui.settings.addCategory("@bektools.category", categoryIcon(), table -> {
            table.pref(new NeonSettingsHostSetting(buildModuleEntries(), settingsContext));
        });
        settingsRegistered = true;
    }

    /**
     * The icon shown next to Neon's entry in the settings category list: the mod's own icon.png
     * when the loader has already read it, otherwise the generic gear.
     *
     * <p>The loaded mod is matched by main-class type, not by name, because a MindustryX runtime
     * instantiates {@link BekToolsModX} and dev builds carry a different mod name.</p>
     */
    private static Drawable categoryIcon(){
        try{
            for(Mods.LoadedMod loaded : Vars.mods.getMods()){
                if(loaded.main instanceof BekToolsMod && loaded.iconTexture != null){
                    return new TextureRegionDrawable(new TextureRegion(loaded.iconTexture));
                }
            }
        }catch(Throwable ignored){
            // Missing mods manager (headless/tests) or an unloaded icon: fall back below.
        }
        return Icon.settings;
    }

    private NeonSettingsModule moduleEntry(
        String moduleId,
        NeonSettingsTab tab,
        boolean available,
        String titleKey,
        String titleFallback,
        Drawable icon,
        boolean hasOwnSettings,
        String emptyPlaceholderKey,
        Cons<SettingsMenuDialog.SettingsTable> builder,
        Cons<Boolean> onSwitchChanged
    ){
        ModuleGate gate = moduleGates.get(moduleId);
        return new NeonSettingsModule(
            moduleId,
            tab,
            available,
            Core.bundle.get(titleKey, titleFallback),
            icon,
            gate == null ? null : gate.key,
            gate != null && gate.def,
            gate != null && gate.neonSwitch,
            hasOwnSettings,
            emptyPlaceholderKey,
            builder,
            onSwitchChanged
        );
    }

    private Seq<NeonSettingsModule> buildModuleEntries(){
        Seq<NeonSettingsModule> entries = new Seq<>();

        // Build & Logistics (10)
        entries.add(moduleEntry(moduleRadialBuildMenu, NeonSettingsTab.BUILD_LOGISTICS, radialBuildMenu != null, "bektools.section.rbm", "Radial Build Menu", Icon.list, true, null, st -> radialBuildMenu.bekBuildSettings(st), null));
        entries.add(moduleEntry(moduleSmartPlacement, NeonSettingsTab.BUILD_LOGISTICS, smartPlacement != null, "bektools.section.smp", "Smart Placement", Icon.rightOpen, true, null, st -> {
            if(smartPlacement != null) smartPlacement.bekBuildSettings(st);
        }, null));
        entries.add(moduleEntry(moduleAutoPruner, NeonSettingsTab.BUILD_LOGISTICS, autoPruner != null, "bektools.section.ap", "Auto Pruner", Icon.trash, true, null, st -> autoPruner.bekBuildSettings(st), null));
        entries.add(moduleEntry(moduleColorTheDucts, NeonSettingsTab.BUILD_LOGISTICS, colorTheDucts != null, "bektools.section.ctd", "Color-the-ducts", Icon.imageSmall, true, null, st -> colorTheDucts.bekBuildSettings(st), null));
        entries.add(moduleEntry(moduleBetterProjectorOverlay, NeonSettingsTab.BUILD_LOGISTICS, betterProjectorOverlay != null, "bektools.section.bpo", "Better Projector Overlay", Icon.power, true, null, BetterProjectorOverlayMod::bekBuildSettings, null));
        entries.add(moduleEntry(moduleBetterLogisticsSpeed, NeonSettingsTab.BUILD_LOGISTICS, betterLogisticsSpeed != null, "bektools.section.bls", "Better Logistics Speed", Icon.rightOpen, true, null, BetterLogisticsSpeedMod::bekBuildSettings, null));
        entries.add(moduleEntry(moduleBetterPolyAi, NeonSettingsTab.BUILD_LOGISTICS, betterPolyAi != null, "bektools.section.bpa", "Better PolyAI", Icon.units, true, null, st -> betterPolyAi.bekBuildSettings(st), null));
        entries.add(moduleEntry(moduleAdvancedReplace, NeonSettingsTab.BUILD_LOGISTICS, advancedReplace != null, "bektools.section.ar", "Advanced Replace", Icon.map, true, null, st -> advancedReplace.bekBuildSettings(st), null));
        entries.add(moduleEntry(moduleBuildXray, NeonSettingsTab.BUILD_LOGISTICS, buildXray != null, "bektools.section.bx", "Build X-ray (by Miner)", Icon.eyeSmall, true, null, st -> buildXray.bekBuildSettings(st), null));
        entries.add(moduleEntry(moduleWhoUsesThisBuilding, NeonSettingsTab.BUILD_LOGISTICS, whoUsesThisBuilding != null, "bektools.section.wutb", "Who Uses This Building", Icon.logicSmall, true, null, st -> whoUsesThisBuilding.bekBuildSettings(st), null));

        // Combat & Vision (8)
        entries.add(moduleEntry(modulePgmm, NeonSettingsTab.COMBAT_HUD, pgmm != null, "bektools.section.pgmm", "Power Grid Minimap", Icon.power, true, null, st -> pgmm.bekBuildSettings(st), null));
        entries.add(moduleEntry(moduleStealthPath, NeonSettingsTab.COMBAT_HUD, stealthPath != null, "bektools.section.sp", "Stealth Path", Icon.map, true, null, st -> stealthPath.bekBuildSettings(st), null));
        entries.add(moduleEntry(moduleBetterMiniMap, NeonSettingsTab.COMBAT_HUD, betterMiniMap != null, "bektools.section.bmm", "betterMiniMap", Icon.map, true, null, BetterMiniMapMod::bekBuildSettings, null));
        entries.add(moduleEntry(moduleBetterRtsFormation, NeonSettingsTab.COMBAT_HUD, betterRtsFormation != null, "bektools.section.brf", "Better RTS Formation", Icon.commandRally, true, null, st -> betterRtsFormation.bekBuildSettings(st), null));
        entries.add(moduleEntry(modulePatrolCancel, NeonSettingsTab.COMBAT_HUD, patrolCancel != null, "bektools.section.pc", "Patrol Cancel", Icon.commandRally, false, "@bektools.section.pc.none", null, null));
        entries.add(moduleEntry(moduleLockAttack, NeonSettingsTab.COMBAT_HUD, lockAttack != null, "bektools.section.la", "Lock Attack", Icon.lock, true, null, st -> lockAttack.bekBuildSettings(st), null));
        entries.add(moduleEntry(moduleTripwire, NeonSettingsTab.COMBAT_HUD, tripwire != null, "bektools.section.tw", "Tripwire", Icon.map, true, null, st -> tripwire.bekBuildSettings(st), null));
        entries.add(moduleEntry(moduleCustomMarker, NeonSettingsTab.COMBAT_HUD, !isModuleFailed(moduleCustomMarker) && !isModuleGated(moduleCustomMarker), "bektools.section.cm", "Custom Marker", Icon.mapSmall, true, null, CustomMarkerFeature::buildSettings, null));

        // Logic & Editor (6)
        entries.add(moduleEntry(moduleLogicSugar, NeonSettingsTab.LOGIC_EDITOR, logicSugar != null, "bektools.section.ls", "LogicSugar", Icon.edit, true, null, st -> logicSugar.bekBuildSettings(st), null));
        entries.add(moduleEntry(moduleHideWhatProcessorsShow, NeonSettingsTab.LOGIC_EDITOR, hideWhatProcessorsShow != null, "bektools.section.hwps", "Hide What Processors Show", Icon.logic, false, "@bektools.section.hwps.none", null, null));
        entries.add(moduleEntry(moduleBetterTerrainGen, NeonSettingsTab.LOGIC_EDITOR, betterTerrainGen != null, "bektools.section.btg", "Better Terrain Gen V2", Icon.map, true, "@bektools.section.btg.none", st -> betterTerrainGen.bekBuildSettings(st), null));
        entries.add(moduleEntry(moduleBetterMapEditor, NeonSettingsTab.LOGIC_EDITOR, betterMapEditor != null, "bektools.section.bme", "Better Map Editor", Icon.map, false, "@bektools.section.bme.none", null, null));
        entries.add(moduleEntry(modulePatchViewer, NeonSettingsTab.LOGIC_EDITOR, patchViewer != null, "bektools.section.pv", "PatchViewer", Icon.list, true, null, st -> patchViewer.bekBuildSettings(st), null));
        entries.add(moduleEntry(moduleRandom, NeonSettingsTab.LOGIC_EDITOR, random != null, "bektools.section.random", "Random", Icon.effect, false, "@bektools.section.random.none", null, null));

        // Tools & Core (8)
        entries.add(moduleEntry(moduleBetterHotKey, NeonSettingsTab.TOOLS_CORE, betterHotKey != null, "bektools.section.bhk", "Better HotKey", Icon.settingsSmall, true, null, st -> betterHotKey.bekBuildSettings(st), null));
        entries.add(moduleEntry(modulePinyinSearchSupport, NeonSettingsTab.TOOLS_CORE, pinyinSearchSupport != null, "bektools.section.pss", "Pinyin Search Support", Icon.zoom, true, null, st -> pinyinSearchSupport.bekBuildSettings(st), null));
        entries.add(moduleEntry(moduleForeignServerTranslator, NeonSettingsTab.TOOLS_CORE, foreignServerTranslator != null, "bektools.section.fst", "Foreign Server Translator", Icon.chat, true, null, st -> foreignServerTranslator.bekBuildSettings(st), null));
        entries.add(moduleEntry(moduleServerPlayerDatabase, NeonSettingsTab.TOOLS_CORE, serverPlayerDataBase != null, "bektools.section.spdb", "Server Player DataBase", Icon.players, true, null, st -> serverPlayerDataBase.bekBuildSettings(st), null));
        entries.add(moduleEntry(moduleScreenshot, NeonSettingsTab.TOOLS_CORE, !isModuleFailed(moduleScreenshot) && !isModuleGated(moduleScreenshot), "bektools.section.bss", "Better ScreenShot (BSS core by Miner)", Icon.map, true, null, BetterScreenShotFeature::buildSettings, null));
        entries.add(moduleEntry(moduleModUpdater, NeonSettingsTab.TOOLS_CORE, modUpdater != null, "bektools.section.mu", "Mod Updater", Icon.refresh, true, null, ModUpdaterMod::bekBuildSettings, null));
        entries.add(moduleEntry(moduleOverlayCompatBridge, NeonSettingsTab.TOOLS_CORE, overlayCompatBridge != null, "bektools.section.ocb", "OverlayCompatBridge", Icon.layers, false, "@bektools.section.ocb.none", null, null));
        entries.add(moduleEntry(moduleProfiler, NeonSettingsTab.TOOLS_CORE, !isModuleFailed(moduleProfiler) && !isModuleGated(moduleProfiler), "bektools.section.profiler", "Performance Profiler", Icon.chartBar, true, null, NeonProfilerFeature::buildSettings, NeonProfilerFeature::setEnabled));

        return entries;
    }

    private static boolean isChineseLocale(){
        if(Core.bundle != null && Core.bundle.getLocale() != null){
            String lang = Core.bundle.getLocale().getLanguage();
            if(lang != null && !lang.isEmpty()){
                return "zh".equalsIgnoreCase(lang);
            }
        }
        String locale = Core.settings != null ? Core.settings.getString("locale", "default") : "default";
        if(locale == null || locale.isEmpty() || "default".equalsIgnoreCase(locale)){
            locale = Locale.getDefault().toString();
        }
        return locale.toLowerCase(Locale.ROOT).startsWith("zh");
    }

    private static void openFeedback(){
        Core.app.openURI(isChineseLocale() ? feedbackChineseUrl : feedbackDiscordUrl);
    }
}
