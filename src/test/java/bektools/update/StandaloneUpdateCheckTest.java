package bektools.update;

import arc.Core;
import arc.Settings;
import bektools.update.StandaloneUpdateCheck.Timestamp;

import java.lang.reflect.Field;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicIntegerArray;

import static bektools.update.VersionNumbers.compareVersions;
import static bektools.update.VersionNumbers.normalizeVersion;

/** Exercises the standalone contracts offline. Never starts checkOnce or the HTTP client. */
public final class StandaloneUpdateCheckTest{
    public static void main(String[] args) throws Exception{
        verifyOneWinnerPerModule();
        Settings previous = Core.settings;
        try{
            Core.settings = new Settings();
            verify("bettermapeditor", "bme", Timestamp.RESPONSE, "mod.json");
            verify("betterminimap", "mmplus", Timestamp.RESPONSE, "mod.json");
            verify("betterpolyai", "bpa", Timestamp.RESPONSE, "src/main/resources/mod.json");
            verify("betterprojectoroverlay", "bpo", Timestamp.ATTEMPT, "mod.json");
            verify("serverplayerdatabase", "spdb", Timestamp.ATTEMPT, "mod.json");
            verify("powergridminimap", "pgmm", Timestamp.ATTEMPT, null);
            verify("stealthpath", "sp", Timestamp.RESPONSE, null);
            verify("radialbuildmenu", "rbm", Timestamp.ATTEMPT, null);
        }finally{
            Core.settings = previous;
        }

        Random random = new Random(0x4e454f4eL);
        for(int i = 0; i < 4096; i++){
            int major = random.nextInt(10000);
            int minor = random.nextInt(10000);
            int patch = random.nextInt(10000);
            String version = major + "." + minor + "." + patch;
            String label = (random.nextBoolean() ? " V " : " v") + version + "  ";
            String next = major + "." + (minor + 1);
            if(!normalizeVersion(label).equals(version)
                || compareVersions(label, version + ".0.0") != 0
                || compareVersions(label, next) >= 0
                || compareVersions(next, label) <= 0){
                throw new AssertionError("Standalone version ordering for " + label + " and " + next);
            }
        }
    }

    private static void verifyOneWinnerPerModule() throws InterruptedException{
        StandaloneUpdateCheck[] checks = new StandaloneUpdateCheck[512];
        for(int i = 0; i < checks.length; i++){
            checks[i] = new LatestUpdateCheck("test", "mod" + i, "test" + i, Timestamp.ATTEMPT, "mod.json");
        }

        AtomicIntegerArray wins = new AtomicIntegerArray(checks.length);
        CountDownLatch start = new CountDownLatch(1);
        Thread[] workers = new Thread[4];
        for(int i = 0; i < workers.length; i++){
            workers[i] = new Thread(() -> {
                try{
                    start.await();
                }catch(InterruptedException e){
                    Thread.currentThread().interrupt();
                    return;
                }
                for(int j = 0; j < checks.length; j++){
                    if(checks[j].tryBegin()) wins.incrementAndGet(j);
                }
            });
            workers[i].start();
        }
        start.countDown();
        for(Thread worker : workers) worker.join();
        for(int i = 0; i < checks.length; i++){
            if(wins.get(i) != 1 || checks[i].tryBegin()){
                throw new AssertionError("Concurrent check guard failed for module " + i);
            }
        }
    }

    private static void verify(String pkg, String prefix, Timestamp when, String descriptor) throws Exception{
        Field field = Class.forName(pkg + ".GithubUpdateCheck").getDeclaredField("check");
        field.setAccessible(true);
        StandaloneUpdateCheck check = (StandaloneUpdateCheck)field.get(null);
        String key = prefix + "-updatecheck";
        if(!key.equals(check.enabledKey()) || !(key + "-dialog").equals(check.showDialogKey())){
            throw new AssertionError("Incorrect setting keys for " + pkg);
        }

        if(descriptor == null){
            if(!(check instanceof ReleaseUpdateCheck) || !"v2".equals(check.localVersion("v2"))){
                throw new AssertionError("Release picker must preserve labels for " + pkg);
            }
        }else if(!(check instanceof LatestUpdateCheck latest) || !descriptor.equals(latest.descriptor)
            || !"2".equals(check.localVersion("v2"))){
            throw new AssertionError("Latest release configuration for " + pkg);
        }

        String last = key + "-lastAt";
        Random random = new Random(prefix.hashCode());
        long expected = 0L;
        for(int i = 0; i < 256; i++){
            Timestamp event = random.nextBoolean() ? Timestamp.ATTEMPT : Timestamp.RESPONSE;
            long value = random.nextLong();
            check.recordTimestamp(event, value);
            if(event == when) expected = value;
            if(Core.settings.getLong(last, 0L) != expected){
                throw new AssertionError("Incorrect timestamp for " + pkg + " at event " + i);
            }
        }
    }
}
