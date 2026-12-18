package bektools.update;

import arc.Core;
import arc.util.Http;
import arc.util.Strings;
import arc.util.serialization.Jval;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.mod.Mods;
import mindustry.ui.dialogs.BaseDialog;

import static bektools.update.VersionNumbers.compareVersions;
import static bektools.update.VersionNumbers.normalizeVersion;

/** Shows the latest release and lets the player open its download page. */
public final class LatestUpdateCheck extends StandaloneUpdateCheck{
    final String descriptor;

    public LatestUpdateCheck(String repo, String modName, String key, Timestamp timestamp, String descriptor){
        super(repo, modName, key, timestamp);
        this.descriptor = descriptor;
    }

    @Override
    String localVersion(String version){
        return normalizeVersion(version);
    }

    @Override
    void request(Mods.LoadedMod mod, String current, String ignored, long now){
        String apiUrl = "https://api.github.com/repos/" + owner + "/" + repo + "/releases/latest";
        Http.get(apiUrl)
            .timeout(25000)
            .header("User-Agent", "Mindustry")
            .error(err -> checkFromRawModJson(mod, current, ignored))
            .submit(res -> {
                recordTimestamp(Timestamp.RESPONSE, now);
                try{
                    Jval json = Jval.read(res.getResultAsString());
                    String latest = normalizeVersion(Strings.stripColors(json.getString("tag_name", "")));
                    if(latest.isEmpty()) latest = normalizeVersion(Strings.stripColors(json.getString("name", "")));
                    if(latest.isEmpty()){
                        checkFromRawModJson(mod, current, ignored);
                        return;
                    }

                    if(!ignored.isEmpty() && compareVersions(latest, ignored) == 0) return;
                    if(compareVersions(latest, current) <= 0) return;

                    String htmlUrl = Strings.stripColors(json.getString("html_url", ""));
                    if(htmlUrl == null || htmlUrl.isEmpty()){
                        htmlUrl = "https://github.com/" + owner + "/" + repo + "/releases/latest";
                    }
                    notifyUpdate(mod, current, latest, htmlUrl);
                }catch(Throwable ignoredErr){
                    checkFromRawModJson(mod, current, ignored);
                }
            });
    }

    private void checkFromRawModJson(Mods.LoadedMod mod, String current, String ignored){
        String url = "https://raw.githubusercontent.com/" + owner + "/" + repo + "/main/" + descriptor;
        Http.get(url)
            .timeout(25000)
            .error(err -> {
            })
            .submit(res -> {
                try{
                    Jval json = Jval.read(res.getResultAsString());
                    String latest = normalizeVersion(Strings.stripColors(json.getString("version", "")));
                    if(latest.isEmpty()) return;
                    if(!ignored.isEmpty() && compareVersions(latest, ignored) == 0) return;
                    if(compareVersions(latest, current) <= 0) return;

                    String releasesUrl = "https://github.com/" + owner + "/" + repo + "/releases/latest";
                    notifyUpdate(mod, current, latest, releasesUrl);
                }catch(Throwable ignoredErr){
                }
            });
    }

    private void notifyUpdate(Mods.LoadedMod mod, String current, String latest, String releaseUrl){
        Core.app.post(() -> {
            if(Vars.ui == null) return;

            if(!Core.settings.getBool(keyUpdateCheckShowDialog, true)){
                Vars.ui.showInfoToast(mod.meta.displayName + ": " + current + " -> " + latest, 8f);
                return;
            }

            BaseDialog dialog = new BaseDialog(mod.meta.displayName + " Update");
            dialog.cont.margin(12f);
            dialog.cont.add("Current: " + current + "\nLatest: " + latest)
                .left()
                .wrap()
                .width(480f)
                .row();
            dialog.cont.add("Open GitHub releases to download/install the new version.")
                .left()
                .padTop(8f)
                .wrap()
                .width(480f)
                .row();

            dialog.buttons.defaults().size(200f, 54f).pad(6f);
            dialog.buttons.button("Open Releases", Icon.link, () -> {
                Core.app.openURI(releaseUrl);
                dialog.hide();
            });
            dialog.buttons.button("Ignore", Icon.cancel, () -> {
                Core.settings.put(keyUpdateCheckIgnoreVersion, latest);
                dialog.hide();
            });
            dialog.addCloseButton();
            dialog.show();
        });
    }
}
