package bektools;

import bektools.ui.SubmodSettingsHostTable;
import mdtxcompat.LegacyMindustryXGuard;
import mdtxcompat.MarkerBridge;
import mdtxcompat.OverlayUiBridge;
import mdtxcompat.SchematicShareBridge;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Executable architecture & boundary guard converted from AGENTS.md rules.
 *
 * <p>Enforces:
 * <ul>
 *   <li>MindustryX compile-time import boundary for all Neon-native Java packages.</li>
 *   <li>Reflection probing boundary (no direct {@code Class.forName("mindustryX...")} outside {@code mdtxcompat}).</li>
 *   <li>{@link BekToolsModX} thin-subclass invariant (no business-logic methods or fields).</li>
 *   <li>{@link SubmodSettingsHostTable#build()} MindustryX auto-rebuild trap guard (present, without {@code @Override}).</li>
 *   <li>{@code mdtxcompat} bridge {@code UNSUPPORTED} default contract and {@link LegacyMindustryXGuard} marker rules.</li>
 *   <li>{@code BekToolsMod} module isolation and single {@code NeonSettingsHostSetting} host registration.</li>
 *   <li>{@code build.gradle} regression test wiring and D8 {@code --lib} invariants.</li>
 * </ul>
 */
public final class NeonArchitectureRulesTest{
    private static final List<String> NATIVE_JAVA_PACKAGES = Arrays.asList(
        "bektools",
        "betterscreenshot",
        "custommarker",
        "mdtxcompat",
        "neoncompat"
    );

    private static final Pattern MINDUSTRYX_IMPORT = Pattern.compile(
        "^\\s*import\\s+(?:static\\s+)?mindustryX\\.", Pattern.MULTILINE
    );
    private static final Pattern DIRECT_MDTX_CLASS_FOR_NAME = Pattern.compile(
        "Class\\.forName\\s*\\(\\s*\"mindustryX\\."
    );
    private static final Pattern OVERRIDE_ON_BUILD = Pattern.compile(
        "@Override\\s+(?:public\\s+)?Table\\s+build\\s*\\(\\s*\\)"
    );

    public static void main(String[] args) throws Exception{
        Path repoRoot = args.length > 0 ? Paths.get(args[0]) : Paths.get(".").toAbsolutePath().normalize();
        List<String> violations = new ArrayList<>();

        checkMindustryXBoundaries(repoRoot, violations);
        checkBekToolsModXThinSubclass(violations);
        checkSubmodSettingsHostTableBuildGuard(repoRoot, violations);
        checkMdtxCompatBridgeContracts(repoRoot, violations);
        checkBekToolsModIsolation(repoRoot, violations);
        checkBuildGradleInvariants(repoRoot, violations);

        if(!violations.isEmpty()){
            StringBuilder sb = new StringBuilder();
            sb.append("Found ").append(violations.size()).append(" Neon architecture rule violation(s):\n");
            for(String v : violations){
                sb.append("  - ").append(v).append('\n');
            }
            throw new AssertionError(sb.toString());
        }

        System.out.println("NeonArchitectureRulesTest passed (6 architectural invariants verified)");
    }

    private static void checkMindustryXBoundaries(Path repoRoot, List<String> violations) throws IOException{
        for(String pkg : NATIVE_JAVA_PACKAGES){
            Path pkgDir = repoRoot.resolve("src/main/java").resolve(pkg);
            if(!Files.isDirectory(pkgDir)) continue;

            try(Stream<Path> walk = Files.walk(pkgDir)){
                List<Path> files = new ArrayList<>();
                walk.filter(p -> p.toString().endsWith(".java")).forEach(files::add);
                for(Path file : files){
                    String src = Files.readString(file, StandardCharsets.UTF_8);
                    String rel = repoRoot.relativize(file).toString().replace('\\', '/');
                    if(MINDUSTRYX_IMPORT.matcher(src).find()){
                        violations.add("[A1] Compile-time mindustryX import forbidden in Neon-native code: " + rel);
                    }
                    if(!"mdtxcompat".equals(pkg) && DIRECT_MDTX_CLASS_FOR_NAME.matcher(src).find()){
                        violations.add("[A2] Direct Class.forName(\"mindustryX...\") forbidden outside mdtxcompat (use LegacyMindustryXGuard.loadMindustryXClass): " + rel);
                    }
                }
            }
        }
    }

    private static void checkBekToolsModXThinSubclass(List<String> violations){
        Class<?> modX = BekToolsModX.class;
        if(!BekToolsMod.class.isAssignableFrom(modX)){
            violations.add("[A3] BekToolsModX must extend BekToolsMod.");
        }
        Field[] fields = modX.getDeclaredFields();
        for(Field f : fields){
            if(!f.isSynthetic()){
                violations.add("[A3] BekToolsModX must not declare fields (keep state/logic in BekToolsMod): " + f.getName());
            }
        }
        Method[] methods = modX.getDeclaredMethods();
        for(Method m : methods){
            if(!m.isSynthetic()){
                violations.add("[A3] BekToolsModX must not declare business-logic methods (only constructor forwarding): " + m.getName());
            }
        }
    }

    private static void checkSubmodSettingsHostTableBuildGuard(Path repoRoot, List<String> violations) throws IOException{
        try{
            Method buildMethod = SubmodSettingsHostTable.class.getDeclaredMethod("build");
            if(!Modifier.isPublic(buildMethod.getModifiers())){
                violations.add("[A4] SubmodSettingsHostTable.build() must be public.");
            }
            if(!arc.scene.ui.layout.Table.class.equals(buildMethod.getReturnType())){
                violations.add("[A4] SubmodSettingsHostTable.build() must return arc.scene.ui.layout.Table.");
            }
        }catch(NoSuchMethodException e){
            violations.add("[A4] SubmodSettingsHostTable must declare public Table build() to neutralize MindustryX SettingsTable.act() auto-rebuild.");
        }

        Path hostFile = repoRoot.resolve("src/main/java/bektools/ui/SubmodSettingsHostTable.java");
        if(Files.isRegularFile(hostFile)){
            String src = Files.readString(hostFile, StandardCharsets.UTF_8);
            if(OVERRIDE_ON_BUILD.matcher(src).find()){
                violations.add("[A4] SubmodSettingsHostTable.build() must NOT carry @Override (vanilla Mindustry has no build() method).");
            }
        }
    }

    private static void checkMdtxCompatBridgeContracts(Path repoRoot, List<String> violations) throws IOException{
        Class<?>[] bridges = new Class<?>[]{
            OverlayUiBridge.class,
            MarkerBridge.class,
            SchematicShareBridge.class
        };
        for(Class<?> bridge : bridges){
            if(!bridge.isInterface()){
                violations.add("[A5] " + bridge.getName() + " must be an interface.");
                continue;
            }
            try{
                Field f = bridge.getField("UNSUPPORTED");
                int mods = f.getModifiers();
                if(!Modifier.isPublic(mods) || !Modifier.isStatic(mods) || !Modifier.isFinal(mods)){
                    violations.add("[A5] " + bridge.getSimpleName() + ".UNSUPPORTED must be public static final.");
                }
                Object val = f.get(null);
                if(val == null || !bridge.isInstance(val)){
                    violations.add("[A5] " + bridge.getSimpleName() + ".UNSUPPORTED must be a non-null instance of " + bridge.getSimpleName() + ".");
                }
            }catch(Exception e){
                violations.add("[A5] " + bridge.getSimpleName() + " must expose UNSUPPORTED default implementation: " + e.getMessage());
            }
        }

        if(LegacyMindustryXGuard.MINIMUM_VERSION == null || LegacyMindustryXGuard.MINIMUM_VERSION.trim().isEmpty()){
            violations.add("[A6] LegacyMindustryXGuard.MINIMUM_VERSION must be non-empty.");
        }
        Path guardFile = repoRoot.resolve("src/main/java/mdtxcompat/LegacyMindustryXGuard.java");
        if(Files.isRegularFile(guardFile)){
            String src = Files.readString(guardFile, StandardCharsets.UTF_8);
            if(!src.contains("mindustryX.VarsX") || !src.contains("mindustryX.loader.Main")){
                violations.add("[A6] LegacyMindustryXGuard must detect MindustryX via mindustryX.VarsX / mindustryX.loader.Main marker classes.");
            }
            if(src.contains("System.getProperty")){
                violations.add("[A6] LegacyMindustryXGuard must not rely on System.getProperty for runtime detection.");
            }
        }
    }

    private static void checkBekToolsModIsolation(Path repoRoot, List<String> violations) throws IOException{
        Path modFile = repoRoot.resolve("src/main/java/bektools/BekToolsMod.java");
        if(!Files.isRegularFile(modFile)){
            violations.add("[A7] Missing src/main/java/bektools/BekToolsMod.java.");
            return;
        }
        String src = Files.readString(modFile, StandardCharsets.UTF_8);
        if(!src.contains("initializeModule(") || !src.contains("initializeFeature(")){
            violations.add("[A7] BekToolsMod must retain initializeModule / initializeFeature isolation wrappers.");
        }
        if(!src.contains("new NeonSettingsHostSetting(")){
            violations.add("[A7] BekToolsMod must register a single NeonSettingsHostSetting host in the Neon settings category.");
        }
    }

    private static void checkBuildGradleInvariants(Path repoRoot, List<String> violations) throws IOException{
        Path gradleFile = repoRoot.resolve("build.gradle");
        if(!Files.isRegularFile(gradleFile)){
            violations.add("[A8] Missing build.gradle.");
            return;
        }
        String src = Files.readString(gradleFile, StandardCharsets.UTF_8);
        String[] requiredTasks = new String[]{
            "dataImagePackerCompatTest",
            "pinyinScopeContextTest",
            "reconnectSearchTest",
            "compilerPropertyTest",
            "versionUtilTest",
            "androidHostInterfaceDefaultMethodTest",
            "neonArchitectureRulesTest",
            "blockEditorPropertyTest",
            "standaloneUpdateCheckTest",
            "neonFeedbackTest",
            "repoRulesCheck"
        };
        for(String task : requiredTasks){
            if(!src.contains("dependsOn tasks.named(\"" + task + "\")")){
                violations.add("[A8] build.gradle test task must dependOn \"" + task + "\".");
            }
        }
        if(!src.contains("\"--lib\", arcCoreLib.absolutePath") || !src.contains("\"--lib\", mindustryCoreLib.absolutePath")){
            violations.add("[A8] build.gradle dexAndroid must pass --lib for both arc-core and Mindustry:core.");
        }
    }
}
