package mdtxcompat;

import arc.Core;
import mindustry.Vars;

import java.util.LinkedHashSet;
import java.util.Locale;

/** MindustryX runtime detection, cross-classloader class loading, and the minimum-version guard that rejects legacy X builds. */
public final class LegacyMindustryXGuard {
    public static final String MINIMUM_VERSION = "2026.04.03.B439";
    private static final String BUNDLE_KEY_LEGACY_MDTX = "bektools.guard.legacy-mdtx";
    private static final String[] MINDUSTRYX_MARKER_CLASSES = {"mindustryX.VarsX", "mindustryX.loader.Main"};

    private static final class RuntimeCache {
        final ClassLoader coreLoader;
        final boolean isMindustryX;

        RuntimeCache(ClassLoader coreLoader, boolean isMindustryX) {
            this.coreLoader = coreLoader;
            this.isMindustryX = isMindustryX;
        }
    }

    private static volatile RuntimeCache runtimeCache;

    private LegacyMindustryXGuard() {
    }

    /**
     * Whether a real MindustryX runtime is present. The reliable signal is a marker class on the
     * game core loader: system properties and mod names also match skipped or disabled loader
     * mods, and Neon's own same-FQCN overlay copy lives in a mod loader, never on the core.
     */
    public static boolean isMindustryXRuntime() {
        ClassLoader core = Vars.class.getClassLoader();
        RuntimeCache cached = runtimeCache;
        if (cached != null && cached.coreLoader == core) {
            return cached.isMindustryX;
        }
        boolean detected = hasMindustryXMarker(core);
        runtimeCache = new RuntimeCache(core, detected);
        return detected;
    }

    /**
     * Resolves a MindustryX class. When the core loader really carries MindustryX, only that
     * chain is used, so Neon can never bind a same-named copy from a mod realm; otherwise fall
     * back to this mod's loader (Neon's bundled compatibility copy), the context loader, the
     * shared ModClassLoader (which walks every mod child), and finally the system loader.
     */
    public static Class<?> loadMindustryXClass(String name) throws ClassNotFoundException {
        ClassLoader core = Vars.class.getClassLoader();
        if (isMindustryXRuntime()) {
            return Class.forName(name, false, core);
        }

        ClassNotFoundException last = null;
        for (ClassLoader loader : fallbackClassLoaders()) {
            try {
                return Class.forName(name, false, loader);
            } catch (ClassNotFoundException e) {
                last = e;
            }
        }

        throw last == null ? new ClassNotFoundException(name) : last;
    }

    public static void rejectLegacyMindustryX(String modName) {
        if (!isMindustryXRuntime()) return;

        throw new IllegalStateException(formatLegacyMindustryXMessage(modName));
    }

    private static String formatLegacyMindustryXMessage(String modName) {
        String safeName = modName == null || modName.isEmpty() ? "Neon" : modName;
        if (Core.bundle != null && Core.bundle.has(BUNDLE_KEY_LEGACY_MDTX)) {
            return Core.bundle.format(BUNDLE_KEY_LEGACY_MDTX, safeName, MINIMUM_VERSION);
        }
        if (isChineseLocale()) {
            return safeName
                + " 仅支持 "
                + MINIMUM_VERSION
                + " 及之后的 MindustryX 版本。\n请升级 MindustryX 版本或回退模组版本。";
        }
        return safeName
            + " requires MindustryX "
            + MINIMUM_VERSION
            + " or newer.\nPlease upgrade MindustryX or downgrade this mod.";
    }

    private static boolean isChineseLocale() {
        if (Core.bundle != null && Core.bundle.getLocale() != null) {
            String lang = Core.bundle.getLocale().getLanguage();
            if (lang != null && !lang.isEmpty()) {
                return "zh".equalsIgnoreCase(lang);
            }
        }
        if (Core.settings != null) {
            String configured = Core.settings.getString("locale", "default");
            if (configured != null && !configured.isEmpty() && !"default".equalsIgnoreCase(configured)) {
                return configured.toLowerCase(Locale.ROOT).startsWith("zh");
            }
        }
        return "zh".equalsIgnoreCase(Locale.getDefault().getLanguage());
    }

    private static LinkedHashSet<ClassLoader> fallbackClassLoaders() {
        LinkedHashSet<ClassLoader> loaders = new LinkedHashSet<>();
        addLoader(loaders, LegacyMindustryXGuard.class.getClassLoader());
        addLoader(loaders, Thread.currentThread().getContextClassLoader());
        if (Vars.mods != null) addLoader(loaders, Vars.mods.mainLoader());
        addLoader(loaders, Vars.class.getClassLoader());
        addLoader(loaders, ClassLoader.getSystemClassLoader());
        return loaders;
    }

    private static boolean hasMindustryXMarker(ClassLoader loader) {
        if (loader == null) return false;
        for (String marker : MINDUSTRYX_MARKER_CLASSES) {
            if (classExists(marker, loader)) return true;
        }
        return false;
    }

    private static void addLoader(LinkedHashSet<ClassLoader> loaders, ClassLoader loader) {
        if (loader != null) loaders.add(loader);
    }

    private static boolean classExists(String name, ClassLoader loader) {
        try {
            Class.forName(name, false, loader);
            return true;
        } catch (ClassNotFoundException | LinkageError ignored) {
            return false;
        }
    }
}
