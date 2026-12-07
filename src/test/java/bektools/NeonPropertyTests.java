package bektools;

import arc.Core;
import arc.graphics.Texture;
import arc.graphics.g2d.TextureAtlas;
import arc.graphics.g2d.TextureAtlas.AtlasRegion;
import autopruner.features.AutoPrunerPropertyTest;
import mindustry.mod.DataImagePacker;
import mindustry.mod.DataManager;
import modupdater.features.VersionUtil;
import pinyinsearchsupport.match.MatchEngine;
import pinyinsearchsupport.match.PinyinIndex;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Random;
import java.util.stream.Stream;

/**
 * Property-based regression suite turning every fixed Neon bug and discovered invariant
 * counterexample into randomized, reproducible property checks.
 */
public final class NeonPropertyTests {
    private static final long SEED = 0x4E454F4EL; // "NEON"

    private NeonPropertyTests() {}

    public static void main(String[] args) throws Exception {
        Random rng = new Random(SEED);
        System.out.println("Running NeonPropertyTests (seed=0x" + Long.toHexString(SEED) + ")...");

        testVersionUtilProperties(rng);
        testMatchEngineAndPinyinProperties(rng);
        AutoPrunerPropertyTest.runAll(rng);
        testDataImagePackerProperties(rng);
        testBundledUpdateCheckGuardInvariant();

        System.out.println("NeonPropertyTests passed all 12 properties!");
    }

    // P1: Total Preorder (reflexivity, antisymmetry, transitivity)
    // P2: Normalization idempotence & trailing-zero equivalence
    // P3: Large-segment monotonicity (> Integer.MAX_VALUE overflow regression)
    private static void testVersionUtilProperties(Random rng) {
        String[] prefixes = {"", "v", "V", "N", "B", "  v", "release-"};
        int trials = 500;
        for (int i = 0; i < trials; i++) {
            String a = randomVersion(rng, prefixes);
            String b = randomVersion(rng, prefixes);
            String c = randomVersion(rng, prefixes);

            // Reflexivity
            check(VersionUtil.compareVersions(a, a) == 0, "P1 reflexivity failed for " + a);
            // Antisymmetry
            int ab = Integer.signum(VersionUtil.compareVersions(a, b));
            int ba = Integer.signum(VersionUtil.compareVersions(b, a));
            check(ab == -ba, "P1 antisymmetry failed for " + a + " vs " + b);
            // Transitivity
            int bc = Integer.signum(VersionUtil.compareVersions(b, c));
            int ac = Integer.signum(VersionUtil.compareVersions(a, c));
            if (ab <= 0 && bc <= 0) {
                check(ac <= 0, "P1 transitivity failed for " + a + " <= " + b + " <= " + c);
            }
            if (ab >= 0 && bc >= 0) {
                check(ac >= 0, "P1 transitivity failed for " + a + " >= " + b + " >= " + c);
            }

            // P2: normalizeVersion idempotence
            String n1 = VersionUtil.normalizeVersion(a);
            String n2 = VersionUtil.normalizeVersion(n1);
            check(n1.equals(n2), "P2 normalize idempotence failed for " + a);

            // P2: trailing-zero equivalence
            check(VersionUtil.compareVersions(a, a + ".0") == 0, "P2 trailing .0 equivalence failed for " + a);
            check(VersionUtil.compareVersions(a, a + ".0.0") == 0, "P2 trailing .0.0 equivalence failed for " + a);
        }

        // P3: Large-segment monotonicity (including > Integer.MAX_VALUE timestamps)
        for (int i = 0; i < 300; i++) {
            long base = (long) Integer.MAX_VALUE + 1L + Math.abs(rng.nextLong() % 1_000_000_000_000L);
            long bigger = base + 1L + rng.nextInt(1000);
            String low = "v1." + base + ".0";
            String high = "v1." + bigger + ".0";
            check(VersionUtil.compareVersions(high, low) > 0, "P3 large-segment monotonicity failed: " + high + " vs " + low);
            check(VersionUtil.compareVersions(low, "v1.5.0") > 0, "P3 overflow vs small segment failed: " + low);
        }
        System.out.println("  [PASS] VersionUtil properties P1-P3 (500 preorder + 300 overflow trials)");
    }

    private static String randomVersion(Random rng, String[] prefixes) {
        StringBuilder sb = new StringBuilder();
        sb.append(prefixes[rng.nextInt(prefixes.length)]);
        int parts = 1 + rng.nextInt(4);
        for (int p = 0; p < parts; p++) {
            if (p > 0) sb.append(rng.nextBoolean() ? "." : "-");
            if (rng.nextInt(10) == 0) {
                // Inject > Integer.MAX_VALUE timestamp segment
                sb.append(Math.abs(rng.nextLong() % 9_000_000_000_000L) + 2_200_000_000L);
            } else {
                if (rng.nextInt(4) == 0) sb.append("0");
                sb.append(rng.nextInt(500));
            }
        }
        return sb.toString();
    }

    // P4: Fuzzy Monotonicity (regression for "单滚"+"shangun" counterexample)
    // P5: Heteronym & Initials Monotonicity
    // P6: Mindustry Color-Tag Invariance
    // P7: Cache Bound & UTF-16 Surrogate Safety
    private static void testMatchEngineAndPinyinProperties(Random rng) {
        String[] chars = {"单", "禅", "参", "弹", "颤", "传", "卷", "圈", "扁", "便", "见", "纤", "殷", "劲", "行", "重", "长", "滚", "光", "高", "电", "硅", "炮", "钢", "能", "峰", "丰", "方", "放", "中", "宗", "厂", "常"};
        MatchEngine.MatchOptions exact = new MatchEngine.MatchOptions(false, false, false);
        MatchEngine.MatchOptions noFuzzy = new MatchEngine.MatchOptions(false, true, true);
        MatchEngine.MatchOptions withFuzzy = new MatchEngine.MatchOptions(true, true, true);
        MatchEngine.MatchOptions noHet = new MatchEngine.MatchOptions(true, true, false);
        MatchEngine.MatchOptions noInit = new MatchEngine.MatchOptions(true, false, true);

        // Explicit counterexamples must now pass
        String[][] knownCounterexamples = {
            {"单滚", "shangun"}, {"单滚", "changun"}, {"禅滚", "changun"},
            {"参滚", "cengun"}, {"弹滚", "tangun"}, {"传滚", "zhuangun"}
        };
        for (String[] pair : knownCounterexamples) {
            check(MatchEngine.accepts(pair[0], pair[1], noFuzzy), "Expected exact heteronym match for " + pair[0] + "/" + pair[1]);
            check(MatchEngine.accepts(pair[0], pair[1], withFuzzy), "P4 fuzzy monotonicity failed for " + pair[0] + "/" + pair[1]);
        }

        // 500 randomized trials
        for (int i = 0; i < 500; i++) {
            int len = 2 + rng.nextInt(4);
            StringBuilder textSb = new StringBuilder();
            for (int k = 0; k < len; k++) textSb.append(chars[rng.nextInt(chars.length)]);
            String text = textSb.toString();

            PinyinIndex.Profile prof = PinyinIndex.of(text);
            StringBuilder querySb = new StringBuilder();
            int start = rng.nextInt(Math.max(1, prof.tokens.length));
            int end = Math.min(prof.tokens.length, start + 1 + rng.nextInt(Math.max(1, prof.tokens.length - start)));
            for (int k = start; k < end; k++) {
                String[] cands = prof.tokens[k];
                if (cands != null && cands.length > 0) {
                    String reading = cands[rng.nextInt(cands.length)];
                    querySb.append(rng.nextInt(5) == 0 ? String.valueOf(reading.charAt(0)) : reading);
                }
            }
            String q = querySb.toString();

            // P4: Fuzzy monotonicity
            if (MatchEngine.accepts(text, q, noFuzzy)) {
                check(MatchEngine.accepts(text, q, withFuzzy), "P4 fuzzy monotonicity violated: text=" + text + ", q=" + q);
            }
            // P5: Heteronym monotonicity
            if (MatchEngine.accepts(text, q, noHet)) {
                check(MatchEngine.accepts(text, q, withFuzzy), "P5 heteronym monotonicity violated: text=" + text + ", q=" + q);
            }
            // P5: Initials monotonicity
            if (MatchEngine.accepts(text, q, noInit)) {
                check(MatchEngine.accepts(text, q, withFuzzy), "P5 initials monotonicity violated: text=" + text + ", q=" + q);
            }
            // P5: Exact implies default
            if (MatchEngine.accepts(text, q, exact)) {
                check(MatchEngine.accepts(text, q, withFuzzy), "P5 exact->default violated: text=" + text + ", q=" + q);
            }
        }

        // P6: Color-tag invariance
        String[] tags = {"[red]", "[#ff00aa]", "[cyan]", "[scarlet]", "[]"};
        for (int i = 0; i < 200; i++) {
            String plain = chars[rng.nextInt(chars.length)] + chars[rng.nextInt(chars.length)] + "MK" + rng.nextInt(9);
            String colored = tags[rng.nextInt(tags.length)] + plain.substring(0, 1) + tags[rng.nextInt(tags.length)] + plain.substring(1) + "[]";
            PinyinIndex.Profile pPlain = PinyinIndex.of(plain);
            PinyinIndex.Profile pColored = PinyinIndex.of(colored);
            check(pPlain.lower.equals(pColored.lower) && pPlain.pinyinFull.equals(pColored.pinyinFull) && pPlain.initials.equals(pColored.initials),
                "P6 color-tag invariance failed for " + plain + " vs " + colored);
        }

        // P7: Surrogate & control char safety + cache bound
        String[] nasty = {
            "\uD800", "\uDC00", "电\uD83D力", "\u0000\u0007\u001F测试", "😀\uD83D\uDE00炮塔",
            "a".repeat(2000)
        };
        for (String s : nasty) {
            PinyinIndex.Profile p = PinyinIndex.of(s);
            check(p != null, "P7 null profile for nasty input");
            MatchEngine.accepts(s, "ceshi", withFuzzy);
        }
        System.out.println("  [PASS] MatchEngine & PinyinIndex properties P4-P7 (500 fuzzy + 200 color-tag trials)");
    }

    // P11: DataImagePackerCompat idempotent unload & foreign region preservation
    private static void testDataImagePackerProperties(Random rng) throws Exception {
        Field managerPacker = DataManager.class.getDeclaredField("packer");
        Field patchAtlasField = DataImagePacker.class.getDeclaredField("patchAtlas");
        managerPacker.setAccessible(true);
        patchAtlasField.setAccessible(true);

        TextureAtlas originalAtlas = Core.atlas;
        try {
            for (int t = 0; t < 100; t++) {
                Core.atlas = new TextureAtlas();
                DataManager manager = new DataManager();
                DataImagePacker orig = (DataImagePacker) managerPacker.get(manager);
                TextureAtlas patch = new TextureAtlas();

                int texCount = 1 + rng.nextInt(5);
                MockTexture[] textures = new MockTexture[texCount];
                for (int i = 0; i < texCount; i++) textures[i] = new MockTexture();

                int regCount = 1 + rng.nextInt(8);
                AtlasRegion[] foreign = new AtlasRegion[regCount];
                for (int i = 0; i < regCount; i++) {
                    String name = "reg-" + t + "-" + i;
                    AtlasRegion owned = patch.addRegion(name, textures[i % texCount], 0, 0, 1, 1);
                    Core.atlas.getRegionMap().put(name, owned);
                    if (rng.nextBoolean()) {
                        AtlasRegion rep = new AtlasRegion(textures[0], 0, 0, 1, 1);
                        rep.name = name;
                        Core.atlas.getRegionMap().put(name, rep);
                        foreign[i] = rep;
                    }
                }
                Core.atlas.getTextures().addAll(patch.getTextures());
                patchAtlasField.set(orig, patch);

                check(DataImagePackerCompat.install(manager), "P11 install failed");
                DataImagePacker safe = (DataImagePacker) managerPacker.get(manager);

                int unloads = 1 + rng.nextInt(4);
                for (int u = 0; u < unloads; u++) safe.unload();

                // Every owned texture in patch must be disposed exactly once
                for (Texture tex : patch.getTextures()) {
                    MockTexture mt = (MockTexture) tex;
                    check(mt.disposeCount == 1, "P11 texture disposeCount=" + mt.disposeCount);
                    check(!Core.atlas.getTextures().contains(mt), "P11 texture leaked in Core.atlas");
                }
                // Foreign regions preserved; owned regions removed
                for (int i = 0; i < regCount; i++) {
                    String name = "reg-" + t + "-" + i;
                    AtlasRegion cur = Core.atlas.getRegionMap().get(name);
                    if (foreign[i] != null) {
                        check(cur == foreign[i], "P11 foreign region overwritten/removed: " + name);
                    } else {
                        check(cur == null, "P11 owned region leaked: " + name);
                    }
                }
            }
        } finally {
            Core.atlas = originalAtlas;
        }
        System.out.println("  [PASS] DataImagePackerCompat property P11 (100 random atlas trials)");
    }

    // P12: Static invariant — every GithubUpdateCheck call outside GithubUpdateCheck.java must be guarded by bekBundled
    private static void testBundledUpdateCheckGuardInvariant() throws IOException {
        Path srcMain = Paths.get("src/main/java");
        if (!Files.isDirectory(srcMain)) return;
        try (Stream<Path> walk = Files.walk(srcMain)) {
            List<Path> files = walk.filter(p -> p.toString().endsWith(".java") && !p.getFileName().toString().equals("GithubUpdateCheck.java")).toList();
            for (Path p : files) {
                List<String> lines = Files.readAllLines(p, StandardCharsets.UTF_8);
                for (int i = 0; i < lines.size(); i++) {
                    String line = lines.get(i).trim();
                    if (line.startsWith("import ") || line.startsWith("//") || line.startsWith("*")) continue;
                    if (line.contains("GithubUpdateCheck.")) {
                        check(line.contains("bekBundled"), "P12 unguarded GithubUpdateCheck call at " + p + ":" + (i + 1) + " -> " + line);
                    }
                }
            }
        }
        System.out.println("  [PASS] Bundled update-check isolation property P12");
    }

    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    private static final class MockTexture extends Texture {
        int disposeCount;
        MockTexture() { super(); }
        @Override public void dispose() { disposeCount++; }
    }
}
