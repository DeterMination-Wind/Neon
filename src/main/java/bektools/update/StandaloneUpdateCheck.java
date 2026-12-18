package bektools.update;

import arc.Core;
import arc.util.Strings;
import mindustry.Vars;
import mindustry.mod.Mods;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The standalone entry points share the update protocol, never their guard or settings.
 * Neon suppresses these checks via each module's bekBundled flag.
 */
public abstract class StandaloneUpdateCheck{
    // Some upstream modules throttle attempts, others only throttle after receiving a response.
    public enum Timestamp{ ATTEMPT, RESPONSE }

    static final String owner = "DeterMination-Wind";
    private static final long checkIntervalMs = 6L * 60L * 60L * 1000L;

    final String repo;
    final String modName;
    private final Timestamp timestamp;
    private final String keyUpdateCheckEnabled;
    private final String keyUpdateCheckLastAt;
    final String keyUpdateCheckShowDialog;
    final String keyUpdateCheckIgnoreVersion;
    private final AtomicBoolean checked = new AtomicBoolean();

    StandaloneUpdateCheck(String repo, String modName, String key, Timestamp timestamp){
        this.repo = repo;
        this.modName = modName;
        this.timestamp = timestamp;
        keyUpdateCheckEnabled = key;
        keyUpdateCheckShowDialog = key + "-dialog";
        keyUpdateCheckLastAt = key + "-lastAt";
        keyUpdateCheckIgnoreVersion = key + "-ignore";
    }

    public void applyDefaults(){
        Core.settings.defaults(keyUpdateCheckEnabled, true);
        Core.settings.defaults(keyUpdateCheckShowDialog, true);
    }

    public final String enabledKey(){
        return keyUpdateCheckEnabled;
    }

    public final String showDialogKey(){
        return keyUpdateCheckShowDialog;
    }

    final boolean tryBegin(){
        return checked.compareAndSet(false, true);
    }

    public final void checkOnce(){
        if(!tryBegin()) return;

        if(Vars.headless || Vars.mods == null) return;
        applyDefaults();
        if(!Core.settings.getBool(keyUpdateCheckEnabled, true)) return;

        long now = System.currentTimeMillis();
        long last = Core.settings.getLong(keyUpdateCheckLastAt, 0L);
        if(last > 0L && now - last < checkIntervalMs) return;
        recordTimestamp(Timestamp.ATTEMPT, now);

        Mods.LoadedMod mod = Vars.mods.getMod(modName);
        if(mod == null || mod.meta == null) return;
        String current = localVersion(Strings.stripColors(mod.meta.version));
        if(current == null || current.isEmpty()) return;

        String ignored = localVersion(Strings.stripColors(Core.settings.getString(keyUpdateCheckIgnoreVersion, "")));
        request(mod, current, ignored, now);
    }

    final void recordTimestamp(Timestamp event, long now){
        if(timestamp == event) Core.settings.put(keyUpdateCheckLastAt, now);
    }

    abstract String localVersion(String version);

    abstract void request(Mods.LoadedMod mod, String current, String ignored, long now);
}
