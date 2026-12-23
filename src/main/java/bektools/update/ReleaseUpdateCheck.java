package bektools.update;

import arc.Core;
import arc.files.Fi;
import arc.scene.ui.ButtonGroup;
import arc.scene.ui.ScrollPane;
import arc.scene.ui.TextButton;
import arc.scene.ui.layout.Table;
import arc.util.Http;
import arc.util.Log;
import arc.util.OS;
import arc.util.Strings;
import arc.util.serialization.Jval;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.graphics.Pal;
import mindustry.mod.Mods;
import mindustry.ui.Bar;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Locale;

import static bektools.update.VersionNumbers.compareVersions;
import static bektools.update.VersionNumbers.normalizeVersion;

/** Lists historical releases and their assets with an optional in-game installer. */
public final class ReleaseUpdateCheck extends StandaloneUpdateCheck{
    private static final String mirrorPrefix = "https://ghfile.geekertao.top/";
    private final String keyUpdateCheckUseMirror;

    public ReleaseUpdateCheck(String repo, String modName, String key, Timestamp timestamp){
        super(repo, modName, key, timestamp);
        keyUpdateCheckUseMirror = key + "-mirror";
    }

    @Override
    public void applyDefaults(){
        super.applyDefaults();
        Core.settings.defaults(keyUpdateCheckUseMirror, false);
    }

    @Override
    String localVersion(String version){
        // Keep the original version label in the release picker.
        return version;
    }

    private static final class AssetInfo{
        final String name;
        final String url;
        final long sizeBytes;
        final int downloadCount;
        final String sha256;

        AssetInfo(String name, String url, long sizeBytes, int downloadCount, String sha256){
            this.name = name == null ? "" : name;
            this.url = url == null ? "" : url;
            this.sizeBytes = sizeBytes;
            this.downloadCount = downloadCount;
            this.sha256 = sha256 == null ? "" : sha256;
        }
    }

    private static final class ReleaseInfo{
        final String version;
        final String tag;
        final String name;
        final String body;
        final String htmlUrl;
        final String publishedAt;
        final boolean preRelease;
        final ArrayList<AssetInfo> assets;

        ReleaseInfo(String version, String tag, String name, String body, String htmlUrl, String publishedAt, boolean preRelease, ArrayList<AssetInfo> assets){
            this.version = version == null ? "" : version;
            this.tag = tag == null ? "" : tag;
            this.name = name == null ? "" : name;
            this.body = body == null ? "" : body;
            this.htmlUrl = htmlUrl == null ? "" : htmlUrl;
            this.publishedAt = publishedAt == null ? "" : publishedAt;
            this.preRelease = preRelease;
            this.assets = assets == null ? new ArrayList<>() : assets;
        }
    }

    @Override
    void request(Mods.LoadedMod mod, String current, String ignored, long now){
        //Prefer GitHub releases list API (lets users select historical versions).
        String apiUrl = "https://api.github.com/repos/" + owner + "/" + repo + "/releases?per_page=30";
        Http.get(apiUrl)
        .timeout(30000)
        .header("User-Agent", "Mindustry")
        .error(e -> {
            //ignore; fallback below
            checkFromRawModJson(mod, current, ignored);
        })
        .submit(res -> {
            recordTimestamp(Timestamp.RESPONSE, now);
            try{
                Jval json = Jval.read(res.getResultAsString());
                ArrayList<ReleaseInfo> releases = parseReleasesList(json);
                if(releases.isEmpty()){
                    checkFromRawModJson(mod, current, ignored);
                    return;
                }

                ReleaseInfo latest = pickLatestRelease(releases);
                if(latest == null || latest.version.isEmpty()){
                    checkFromRawModJson(mod, current, ignored);
                    return;
                }

                if(ignored != null && !ignored.isEmpty() && compareVersions(latest.version, ignored) == 0){
                    return;
                }

                if(compareVersions(latest.version, current) > 0){
                    notifyUpdate(mod, current, latest, releases);
                }
            }catch(Throwable t){
                checkFromRawModJson(mod, current, ignored);
            }
        });
    }

    private void checkFromRawModJson(Mods.LoadedMod mod, String current, String ignored){
        String url = "https://raw.githubusercontent.com/" + owner + "/" + repo + "/main/mod.json";
        Http.get(url)
        .timeout(30000)
        .error(e -> {
            //No internet/offline/etc. -> silently skip.
        })
        .submit(res -> {
            try{
                Jval json = Jval.read(res.getResultAsString());
                String latest = Strings.stripColors(json.getString("version", ""));
                if(latest == null || latest.isEmpty()) return;
                if(ignored != null && !ignored.isEmpty() && compareVersions(latest, ignored) == 0) return;

                if(compareVersions(latest, current) > 0){
                    String releasesUrl = "https://github.com/" + owner + "/" + repo + "/releases/latest";
                    ReleaseInfo rel = new ReleaseInfo(latest, "", "", "", releasesUrl, "", false, new ArrayList<>());
                    ArrayList<ReleaseInfo> releases = new ArrayList<>();
                    releases.add(rel);
                    notifyUpdate(mod, current, rel, releases);
                }
            }catch(Throwable ignoredErr){
                //Bad JSON/format/etc. -> skip.
            }
        });
    }

    private void notifyUpdate(Mods.LoadedMod mod, String current, ReleaseInfo latest, ArrayList<ReleaseInfo> releases){
        Log.info("[{0}] Update available: {1} -> {2}", mod.meta.displayName, current, latest.version);

        Core.app.post(() -> {
            if(Vars.ui == null) return;

            if(!Core.settings.getBool(keyUpdateCheckShowDialog, true)){
                Vars.ui.showInfoToast(mod.meta.displayName + ": " + current + " -> " + latest.version + " (GitHub)", 8f);
                return;
            }

            showUpdateDialog(mod, current, latest, releases, latest);
        });
    }

    private void showUpdateDialog(Mods.LoadedMod mod, String current, ReleaseInfo latest, ArrayList<ReleaseInfo> releases, ReleaseInfo selectedRelease){
        if(Vars.ui == null) return;

        BaseDialog dialog = new BaseDialog(mod.meta.displayName + " 更新");
        dialog.cont.margin(12f);

        Table content = new Table();
        content.left().defaults().left();
        ScrollPane pane = new ScrollPane(content);
        pane.setFadeScrollBars(false);

        dialog.cont.add(pane).width(560f).maxHeight(Core.graphics.getHeight() * 0.8f).growY().row();

        content.add("当前版本： " + current).wrap().width(520f).row();
        content.add("发现新版本： " + current + " -> " + latest.version).wrap().width(520f).padTop(4f).row();

        content.image().color(Pal.gray).fillX().height(2f).padTop(8f).padBottom(6f).row();
        content.add("正式版").padBottom(4f).row();
        buildReleaseList(content, mod, current, latest, releases, selectedRelease, false, dialog);

        content.image().color(Pal.gray).fillX().height(2f).padTop(8f).padBottom(6f).row();
        content.add("预览版").padBottom(4f).row();
        buildReleaseList(content, mod, current, latest, releases, selectedRelease, true, dialog);

        content.image().color(Pal.gray).fillX().height(2f).padTop(8f).padBottom(6f).row();

        ReleaseInfo rel = selectedRelease == null ? latest : selectedRelease;
        content.add("已选择版本： " + rel.version + (rel == latest ? "（最新）" : "")).wrap().width(520f).padBottom(2f).row();

        if(!rel.publishedAt.isEmpty()){
            content.add("发布时间： " + rel.publishedAt).wrap().width(520f).row();
        }

        if(!rel.name.isEmpty() && !rel.name.equals(rel.tag)){
            content.add("标题： " + rel.name).wrap().width(520f).row();
        }

        if(!rel.body.isEmpty()){
            content.add("更新内容：").padTop(8f).row();
            content.pane(p -> p.add(rel.body).wrap().growX().left())
                .height(Math.min(Core.graphics.getHeight() * 0.35f, 260f))
                .width(520f)
                .row();
        }

        final AssetInfo[] selected = {pickDefaultAsset(rel.assets)};
        final boolean[] useMirror = {Core.settings.getBool(keyUpdateCheckUseMirror, false)};
        final String[] url = {selected[0] == null ? rel.htmlUrl : buildDownloadUrl(selected[0].url, useMirror[0])};
        final arc.scene.ui.TextField[] urlFieldRef = {null};

        if(!rel.assets.isEmpty()){
            content.add("下载文件：").padTop(8f).row();
            ButtonGroup<TextButton> group = new ButtonGroup<>();
            group.setMaxCheckCount(1);
            group.setMinCheckCount(1);
            group.setUncheckLast(true);

            for(AssetInfo a : rel.assets){
                String label = a.name;
                String size = formatBytes(a.sizeBytes);
                if(!size.isEmpty()) label += " (" + size + ")";
                if(a.downloadCount > 0) label += " · " + a.downloadCount + " downloads";

                TextButton b = content.button(label, Styles.togglet, () -> {
                    selected[0] = a;
                    url[0] = buildDownloadUrl(a.url, useMirror[0]);
                    if(urlFieldRef[0] != null) urlFieldRef[0].setText(url[0]);
                }).width(520f).left().get();
                content.row();
                group.add(b);
                if(selected[0] == a){
                    b.setChecked(true);
                }
            }
        }else{
            content.add("未找到可自动下载的 Release 文件（assets）。").wrap().width(520f).padTop(8f).row();
        }

        content.add("下载地址：").padTop(8f).row();
        arc.scene.ui.TextField urlField = content.field(url[0], v -> url[0] = v).width(520f).get();
        urlFieldRef[0] = urlField;
        content.row();

        content.check("使用镜像下载（ghfile.geekertao.top）", useMirror[0], v -> {
            useMirror[0] = v;
            Core.settings.put(keyUpdateCheckUseMirror, v);
            if(selected[0] != null){
                url[0] = buildDownloadUrl(selected[0].url, v);
                urlField.setText(url[0]);
            }
        }).left().padTop(6f).row();

        content.add("提示：下载完成后将自动安装并重启游戏以应用更新。建议先保存/回到主菜单。")
            .wrap().width(520f).padTop(8f).row();

        dialog.buttons.defaults().size(200f, 54f).pad(6f);
        dialog.buttons.button("打开发布页", Icon.link, () -> Core.app.openURI(rel.htmlUrl));
        dialog.buttons.button("下载并重启", Icon.download, () -> {
            if(selected[0] == null){
                Core.app.openURI(rel.htmlUrl);
                return;
            }
            dialog.hide();
            startDownloadAndInstall(mod, selected[0], url[0]);
        });
        dialog.buttons.button("忽略此版本", Icon.cancel, () -> {
            Core.settings.put(keyUpdateCheckIgnoreVersion, latest.version);
            dialog.hide();
        });
        dialog.addCloseButton();
        dialog.show();
    }

    private void buildReleaseList(Table content, Mods.LoadedMod mod, String current, ReleaseInfo latest, ArrayList<ReleaseInfo> releases, ReleaseInfo selectedRelease, boolean preRelease, BaseDialog parent){
        boolean any = false;
        for(final ReleaseInfo r : releases){
            if(r == null) continue;
            if(r.preRelease != preRelease) continue;
            any = true;

            String label = r.version;
            if(r == latest) label += "（最新）";

            // Java's enhanced-for variable is not reliably treated as effectively-final across
            // all toolchains used for Mindustry mod builds. Capture a final alias for lambdas.
            final ReleaseInfo rel = r;
            final String labelText = label;

            content.table(row -> {
                row.left().defaults().left();
                row.check(labelText, rel == selectedRelease, v -> {
                    parent.hide();
                    showUpdateDialog(mod, current, latest, releases, rel);
                }).growX().left();

                if(rel.body != null && !rel.body.isEmpty()){
                    row.button(Icon.infoSmall, () -> showReleaseNotesDialog(mod.meta.displayName, rel)).size(32f).padRight(4f);
                }
                row.button(Icon.link, () -> Core.app.openURI(rel.htmlUrl)).size(32f);
            }).width(520f).left().row();
        }

        if(!any){
            content.add("（无）").padBottom(4f).row();
        }
    }

    private static void showReleaseNotesDialog(String title, ReleaseInfo rel){
        BaseDialog d = new BaseDialog(title + " - " + rel.version);
        d.cont.margin(12f);
        if(rel.body == null || rel.body.isEmpty()){
            d.cont.add("（无发布说明）").wrap().width(520f).row();
        }else{
            d.cont.pane(p -> p.add(rel.body).wrap().growX().left())
                .height(Math.min(Core.graphics.getHeight() * 0.6f, 420f))
                .width(520f)
                .row();
        }
        d.addCloseButton();
        d.show();
    }

    private void startDownloadAndInstall(Mods.LoadedMod mod, AssetInfo asset, String url){
        if(Vars.ui == null) return;

        final String trimmedUrl = url == null ? "" : url.trim();
        final boolean viaMirror = trimmedUrl.startsWith(mirrorPrefix);
        final String directUrl = viaMirror ? trimmedUrl.substring(mirrorPrefix.length()) : trimmedUrl;

        if(!isTrustedReleaseUrl(directUrl, owner, repo)){
            Vars.ui.showErrorMessage("已拒绝从不受信任的下载地址更新：仅允许当前仓库的 GitHub Release HTTPS 地址。");
            return;
        }

        final String expectedSha256 = asset == null ? "" : asset.sha256;
        if(viaMirror && expectedSha256.isEmpty()){
            Vars.ui.showErrorMessage("当前 Release 缺少官方 SHA-256 摘要，已拒绝通过第三方镜像下载，请取消勾选镜像后直连 GitHub。");
            return;
        }

        final String safeName = sanitizeAssetFileName(asset == null ? "" : asset.name);
        if(safeName.isEmpty()){
            Vars.ui.showErrorMessage("已拒绝非法的更新文件名。");
            return;
        }

        Fi dir = Vars.tmpDirectory.child("mod-update");
        dir.mkdirs();
        //keep folder tidy; only keep current download target
        for(Fi f : dir.list()){
            if(!f.name().equals(safeName)){
                try{ f.delete(); }catch(Throwable ignored){}
            }
        }

        Fi file = dir.child(safeName);
        Path basePath = dir.file().toPath().toAbsolutePath().normalize();
        Path targetPath = file.file().toPath().toAbsolutePath().normalize();
        if(!targetPath.startsWith(basePath) || targetPath.equals(basePath)){
            Vars.ui.showErrorMessage("已拒绝越界的更新目标路径。");
            return;
        }

        final float[] progress = {0f};
        final float[] lengthMb = {0f};
        final boolean[] canceled = {false};

        BaseDialog dialog = new BaseDialog("@be.updating");
        dialog.cont.add(new Bar(() -> {
            if(lengthMb[0] <= 0f) return Core.bundle.get("be.updating");
            return Strings.autoFixed(progress[0] * lengthMb[0], 2) + "/" + Strings.autoFixed(lengthMb[0], 2) + " MB";
        }, () -> Pal.accent, () -> progress[0])).width(400f).height(70f);
        dialog.buttons.button("@cancel", Icon.cancel, () -> {
            canceled[0] = true;
            dialog.hide();
        }).size(210f, 64f);
        dialog.setFillParent(false);
        dialog.show();

        Http.get(trimmedUrl)
            .timeout(30000)
            .header("User-Agent", "Mindustry")
            .error(e -> Core.app.post(() -> {
                dialog.hide();
                if(Vars.ui != null) Vars.ui.showException(e);
            }))
            .submit(res -> {
                long total = res.getContentLength();
                lengthMb[0] = total > 0 ? (total / 1024f / 1024f) : 0f;

                //Skip download only if cached file matches both size and expected SHA-256 (when available).
                if(total > 0 && file.exists() && file.length() == total
                    && (expectedSha256.isEmpty() || expectedSha256.equals(sha256File(file)))){
                    Core.app.post(() -> {
                        dialog.hide();
                        installAndRestart(mod, file);
                    });
                    return;
                }

                int buffer = 1024 * 1024;
                long read = 0L;
                String actualSha256 = "";
                try(InputStream in = res.getResultAsStream(); OutputStream out = file.write(false, buffer)){
                    MessageDigest md = !expectedSha256.isEmpty() ? MessageDigest.getInstance("SHA-256") : null;
                    byte[] buf = new byte[buffer];
                    int r;
                    while((r = in.read(buf)) != -1){
                        if(canceled[0]) break;
                        out.write(buf, 0, r);
                        if(md != null) md.update(buf, 0, r);
                        read += r;
                        if(total > 0){
                            progress[0] = Math.min(1f, read / (float)total);
                        }
                    }
                    if(md != null) actualSha256 = toHex(md.digest());
                }catch(Throwable t){
                    try{ file.delete(); }catch(Throwable ignored){}
                    Core.app.post(() -> {
                        dialog.hide();
                        if(Vars.ui != null) Vars.ui.showException(t);
                    });
                    return;
                }

                if(canceled[0]){
                    try{ file.delete(); }catch(Throwable ignored){}
                    return;
                }

                if(total > 0 && read != total){
                    try{ file.delete(); }catch(Throwable ignored){}
                    Core.app.post(() -> {
                        dialog.hide();
                        if(Vars.ui != null) Vars.ui.showErrorMessage("下载文件不完整，已取消安装。");
                    });
                    return;
                }

                if(!expectedSha256.isEmpty() && !expectedSha256.equals(actualSha256)){
                    try{ file.delete(); }catch(Throwable ignored){}
                    Core.app.post(() -> {
                        dialog.hide();
                        if(Vars.ui != null) Vars.ui.showErrorMessage("下载文件 SHA-256 校验失败，已拒绝安装。");
                    });
                    return;
                }

                progress[0] = 1f;
                Core.app.post(() -> {
                    dialog.hide();
                    installAndRestart(mod, file);
                });
            });
    }

    private static void installAndRestart(Mods.LoadedMod mod, Fi file){
        try{
            Vars.mods.importMod(file);
            try{ file.delete(); }catch(Throwable ignored){}
            Vars.ui.showInfoToast(mod.meta.displayName + ": 已下载并安装，正在重启...", 4f);
            restartApp();
        }catch(Throwable t){
            if(Vars.ui != null) Vars.ui.showException(t);
        }
    }

    private static void restartApp(){
        //Mobile platforms generally can't be restarted programmatically.
        if(OS.isAndroid || Vars.mobile){
            Core.app.exit();
            return;
        }

        try{
            Fi jar = Fi.get(Vars.class.getProtectionDomain().getCodeSource().getLocation().toURI().getPath());
            String[] args = OS.isMac ?
                new String[]{Vars.javaPath, "-XstartOnFirstThread", "-jar", jar.absolutePath()} :
                new String[]{Vars.javaPath, "-jar", jar.absolutePath()};
            Runtime.getRuntime().exec(args);
        }catch(Throwable t){
            Log.err("Failed to restart Mindustry.", t);
        }

        Core.app.exit();
    }

    private ArrayList<ReleaseInfo> parseReleasesList(Jval json){
        ArrayList<ReleaseInfo> out = new ArrayList<>();
        if(json == null || !json.isArray()) return out;

        String fallbackHtmlUrl = "https://github.com/" + owner + "/" + repo + "/releases";
        for(Jval r : json.asArray()){
            if(r == null || !r.isObject()) continue;
            if(r.getBool("draft", false)) continue;
            try{
                ReleaseInfo rel = parseRelease(r, fallbackHtmlUrl);
                if(rel != null && rel.version != null && !rel.version.isEmpty()){
                    out.add(rel);
                }
            }catch(Throwable ignored){
            }
        }

        // Sort by version desc for stable ordering in the selection UI.
        Collections.sort(out, (a, b) -> {
            if(a == null && b == null) return 0;
            if(a == null) return 1;
            if(b == null) return -1;
            int c = compareVersions(b.version, a.version);
            if(c != 0) return c;
            // If same version, show stable before prerelease.
            if(a.preRelease != b.preRelease) return a.preRelease ? 1 : -1;
            return a.tag.compareToIgnoreCase(b.tag);
        });

        return out;
    }

    private static ReleaseInfo pickLatestRelease(ArrayList<ReleaseInfo> releases){
        if(releases == null || releases.isEmpty()) return null;

        ReleaseInfo bestStable = null;
        ReleaseInfo bestAny = null;
        for(ReleaseInfo r : releases){
            if(r == null) continue;
            if(r.version == null || r.version.isEmpty()) continue;

            if(bestAny == null || compareVersions(r.version, bestAny.version) > 0){
                bestAny = r;
            }

            if(!r.preRelease){
                if(bestStable == null || compareVersions(r.version, bestStable.version) > 0){
                    bestStable = r;
                }
            }
        }

        return bestStable != null ? bestStable : bestAny;
    }

    private static ReleaseInfo parseRelease(Jval json, String fallbackHtmlUrl){
        if(json == null) return new ReleaseInfo("", "", "", "", fallbackHtmlUrl, "", false, new ArrayList<>());

        String tag = Strings.stripColors(json.getString("tag_name", ""));
        String htmlUrl = Strings.stripColors(json.getString("html_url", fallbackHtmlUrl));
        if(htmlUrl == null || htmlUrl.isEmpty()) htmlUrl = fallbackHtmlUrl;

        String name = Strings.stripColors(json.getString("name", ""));
        String body = Strings.stripColors(json.getString("body", ""));
        String publishedAt = Strings.stripColors(json.getString("published_at", ""));
        boolean pre = json.getBool("prerelease", false);

        String version = normalizeVersion(tag);
        if(version.isEmpty()) version = normalizeVersion(name);

        ArrayList<AssetInfo> assets = new ArrayList<>();
        try{
            Jval arr = json.get("assets");
            if(arr != null && arr.isArray()){
                for(Jval a : arr.asArray()){
                    String aname = Strings.stripColors(a.getString("name", ""));
                    String durl = Strings.stripColors(a.getString("browser_download_url", ""));
                    long size = a.getLong("size", -1L);
                    int dl = a.getInt("download_count", 0);
                    String sha256 = normalizeSha256(a.getString("digest", ""));
                    if(aname == null) aname = "";
                    if(durl == null) durl = "";
                    if(!aname.isEmpty() && !durl.isEmpty()){
                        assets.add(new AssetInfo(aname, durl, size, dl, sha256));
                    }
                }
            }
        }catch(Throwable ignored){
        }

        //stable ordering for UI
        Collections.sort(assets, (a, b) -> a.name.compareToIgnoreCase(b.name));

        return new ReleaseInfo(version, tag, name, body, htmlUrl, publishedAt, pre, assets);
    }

    private static AssetInfo pickDefaultAsset(ArrayList<AssetInfo> assets){
        if(assets == null || assets.isEmpty()) return null;

        boolean android = OS.isAndroid;
        if(android){
            for(AssetInfo a : assets){
                if(a.name.toLowerCase().endsWith(".jar")) return a;
            }
        }else{
            for(AssetInfo a : assets){
                if(a.name.toLowerCase().endsWith(".zip")) return a;
            }
        }

        for(AssetInfo a : assets){
            if(a.name.toLowerCase().endsWith(".jar")) return a;
        }

        return assets.get(0);
    }

    private static String buildDownloadUrl(String original, boolean mirror){
        if(original == null) return "";
        String url = original.trim();
        if(url.isEmpty()) return url;
        if(mirror){
            if(url.startsWith(mirrorPrefix)) return url;
            return mirrorPrefix + url;
        }
        if(url.startsWith(mirrorPrefix)){
            return url.substring(mirrorPrefix.length());
        }
        return url;
    }

    static boolean isTrustedReleaseUrl(String directUrl, String expectedOwner, String expectedRepo){
        if(directUrl == null || directUrl.isEmpty() || expectedOwner == null || expectedRepo == null) return false;
        try{
            URI uri = new URI(directUrl);
            if(!"https".equalsIgnoreCase(uri.getScheme())) return false;
            if(uri.getUserInfo() != null || uri.getPort() != -1) return false;
            String host = uri.getHost();
            if(host == null || !host.equalsIgnoreCase("github.com")) return false;
            String path = uri.getRawPath();
            if(path == null || path.contains("..") || path.contains("\\")) return false;
            String expectedPrefix = ("/" + expectedOwner + "/" + expectedRepo + "/releases/download/").toLowerCase(Locale.ROOT);
            return path.toLowerCase(Locale.ROOT).startsWith(expectedPrefix);
        }catch(Throwable t){
            return false;
        }
    }

    static String sanitizeAssetFileName(String rawName){
        if(rawName == null) return "";
        String trimmed = rawName.trim();
        int slash = Math.max(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'));
        String base = slash >= 0 ? trimmed.substring(slash + 1) : trimmed;
        if(base.isEmpty() || ".".equals(base) || "..".equals(base)) return "";
        for(int i = 0; i < base.length(); i++){
            char c = base.charAt(i);
            boolean ok = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')
                || (c >= '0' && c <= '9') || c == '.' || c == '_' || c == '-';
            if(!ok) return "";
        }
        return base;
    }

    static String normalizeSha256(String digest){
        if(digest == null) return "";
        String s = digest.trim().toLowerCase(Locale.ROOT);
        if(s.startsWith("sha256:")) s = s.substring("sha256:".length());
        if(s.length() != 64) return "";
        for(int i = 0; i < s.length(); i++){
            char c = s.charAt(i);
            if(!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) return "";
        }
        return s;
    }

    private static String sha256File(Fi file){
        try(InputStream in = file.read()){
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[8192];
            int r;
            while((r = in.read(buf)) != -1){
                md.update(buf, 0, r);
            }
            return toHex(md.digest());
        }catch(Throwable t){
            return "";
        }
    }

    private static String toHex(byte[] bytes){
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for(byte b : bytes){
            sb.append(Character.forDigit((b >>> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    private static String formatBytes(long bytes){
        if(bytes <= 0) return "";
        float mb = bytes / 1024f / 1024f;
        if(mb < 10f) return Strings.autoFixed(mb, 2) + "MB";
        if(mb < 100f) return Strings.autoFixed(mb, 1) + "MB";
        return (int)mb + "MB";
    }
}
