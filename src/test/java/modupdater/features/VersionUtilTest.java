package modupdater.features;

import arc.util.serialization.Jval;

import java.util.Random;

public final class VersionUtilTest{
    private VersionUtilTest(){
    }

    public static void main(String[] args){
        generatedVersions();
        generatedReleaseLists();
        check(VersionUtil.normalizeVersion(" v11.0.0 ").equals("11.0.0"), "legacy prefix removed");
        check(VersionUtil.normalizeVersion("B12.1").equals("B12.1"), "beta label retained");
        check(VersionUtil.compareVersions("B11.20", "N11") > 0, "beta after stable");
        check(VersionUtil.compareVersions("N12", "B11.9999") > 0, "next stable after beta");
        check(VersionUtil.compareVersions("v11", "N11") == 0, "legacy and label match");
        check(VersionUtil.compareVersions("N11", "v11.0.0") == 0, "new and legacy stable match");

        String githubUrl = "https://github.com/DeterMination-Wind/Neon/releases/download/v11.0.0/Neon-v11.0.0.zip";
        check(PlayMirrorResolver.resolveHost(githubUrl).equals(githubUrl), "non-mirror host untouched");
        check(PlayMirrorResolver.resolveHost("http://example.com/x").equals("http://example.com/x"), "other host untouched");
        check(PlayMirrorResolver.resolveHost(null) == null, "null URL falls back to null");
        check(PlayMirrorResolver.resolveHost("not a url").equals("not a url"), "malformed URL falls back as-is");

        Jval backup = Jval.read("[{\"tag_name\":\"v11.0.0\",\"name\":\"N11\",\"body\":\"notes\",\"assets\":[{\"name\":\"Neon-v11.0.0.zip\",\"browser_download_url\":\"" + githubUrl + "\"}]}]");
        java.util.ArrayList<GithubReleaseClient.ReleaseInfo> releases = GithubReleaseClient.parseReleasesList("DeterMination-Wind/Neon", backup);
        check(releases.size() == 1, "single release backup payload");
        check(releases.get(0).version.equals("11.0.0"), "backup release version");
        check(releases.get(0).body.equals("notes"), "backup release body");
        check(releases.get(0).assets.size() == 1, "backup release asset");
        check(GithubReleaseClient.pickDefaultAsset(releases.get(0).assets) != null, "default asset");

        Jval beta = Jval.read("[{\"tag_name\":\"B11.20\",\"name\":\"B11.20\",\"prerelease\":true}]");
        java.util.ArrayList<GithubReleaseClient.ReleaseInfo> betaReleases = GithubReleaseClient.parseReleasesList("DeterMination-Wind/Neon", beta);
        check(betaReleases.size() == 1 && betaReleases.get(0).preRelease, "beta release channel");
    }

    private static void generatedReleaseLists(){
        String repo = "determination-wind/neon";
        check(VersionUtil.compareForRepo(repo, "N21", "200009") > 0, "new stable after installed beta");
        check(VersionUtil.compareForRepo("owner/other", "N21", "200009") < 0, "unrelated mod");
        Random random = new Random(0xB37A);
        for(int i = 0; i < 512; i++){
            int major = 1 + random.nextInt(10000);
            int build = 1 + random.nextInt(9999);
            String stable = "N" + major;
            String beta = "B" + major + "." + build;
            String code = Integer.toString(major * 10000 + build);
            String old = Integer.toString((major - 1) * 10000);
            String legacy = "v" + major + "." + (build / 100) + "." + (build % 100);
            check(VersionUtil.compareForRepo(repo, beta, code) == 0, beta);
            check(VersionUtil.compareForRepo(repo, legacy, code) == 0, legacy);
            check(VersionUtil.compareForRepo(repo, stable, code) < 0, stable);
            check(VersionUtil.compareForRepo(repo, stable, old) > 0, old);
            check(VersionUtil.compareForRepo(repo, "B" + major + ".10000", code) < 0, "invalid beta");
            var entries = new java.util.ArrayList<>(java.util.List.of(
                "{\"tag_name\":\"" + beta + "\",\"prerelease\":true}",
                "{\"tag_name\":\"" + stable + "\"}",
                "{\"tag_name\":\"" + old + "\"}",
                "{\"tag_name\":\"N9999999\",\"draft\":true}",
                "{\"tag_name\":\"unknown\"}"
            ));
            java.util.Collections.shuffle(entries, random);
            var parsed = GithubReleaseClient.parseReleasesList(repo, Jval.read(entries.toString()));
            check(parsed.size() == 4 && parsed.get(0).version.equals(beta), entries.toString());
            check(GithubReleaseClient.pickLatestRelease(repo, parsed).version.equals(stable), entries.toString());
        }
    }

    private static void generatedVersions(){
        Random random = new Random(0xB17D5L);
        for(int trial = 0; trial < 4096; trial++){
            int major = random.nextInt(100_000);
            int build = 1 + random.nextInt(9999);
            String stable = "N" + major;
            String beta = "B" + major + "." + build;
            String next = "N" + (major + 1);
            String legacy = (random.nextBoolean() ? " v" : " V") + major + ".0.0 ";
            check(VersionUtil.normalizeVersion(legacy).equals(major + ".0.0"), legacy);
            check(VersionUtil.compareVersions(stable, legacy) == 0, legacy);
            check(VersionUtil.compareVersions(beta, stable) > 0, beta);
            check(VersionUtil.compareVersions(next, beta) > 0, next + " > " + beta);

            String a = label(random), b = label(random), c = label(random);
            int ab = VersionUtil.compareVersions(a, b);
            int bc = VersionUtil.compareVersions(b, c);
            check(ab == -VersionUtil.compareVersions(b, a), a + " vs " + b);
            check(VersionUtil.compareVersions(a, a + ".0.0") == 0, a);
            if(ab <= 0 && bc <= 0){
                check(VersionUtil.compareVersions(a, c) <= 0, a + " <= " + b + " <= " + c);
            }
        }
    }

    private static String label(Random random){
        String[] components = {"N", "v", "-rc", "B", ".", "0", "00", "9999", "2147483647", "2147483648", "中文"};
        StringBuilder label = new StringBuilder();
        for(int i = random.nextInt(9); i > 0; i--){
            label.append(components[random.nextInt(components.length)]);
        }
        return label.toString();
    }

    private static void check(boolean condition, String name){
        if(!condition) throw new AssertionError(name);
    }
}
