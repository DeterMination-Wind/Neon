package bektools;

import arc.ApplicationListener;
import arc.Core;
import arc.Events;
import arc.func.Cons;
import arc.util.Log;
import arc.util.Strings;
import mindustry.Vars;
import mindustry.core.Version;
import mindustry.game.EventType;
import mindustry.mod.Mod;
import mindustry.mod.Mods;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Reports anonymous usage telemetry to PostHog: a per-local-day presence event and wall-clock
 * active-play minutes (with a bundled-module availability snapshot). Player UUIDs are hashed
 * locally; the raw identifier is never uploaded or persisted.
 *
 * <p>Presence ({@code mod_daily_active}) is emitted once per player per local day as soon as
 * active play starts and is retried until accepted, so DAU no longer depends on whether the
 * player exits cleanly or an exit-time upload succeeds. Duration ({@code mod_session_end}) is
 * accumulated in wall-clock time while the game is actively playing (not paused, not in the
 * editor), bucketed per local day and uploaded in incremental chunks only on the 15-minute
 * active-play checkpoint, when active play ends (leaving play, app pause, dispose, shutdown),
 * or when retrying a previously failed upload after at least 60 seconds. Newly accumulated
 * usage never triggers a per-minute upload on its own. Failed uploads remain persisted per day
 * and are retried on the next launch; {@code mod_session_end} carries the checkpoint/upload
 * timestamp while {@code active_date} remains the local-day bucket key.</p>
 */
final class PostHogUsageReporter{
    static final String keyTelemetryEnabled = "neon-telemetry-enabled";
    /**
     * Duration stream. Kept as {@code mod_session_end} for dashboard compatibility even though it
     * is emitted incrementally (15-minute checkpoint, end of active play, or retry of a failed
     * upload) rather than only at session end. The event {@code timestamp} is the actual
     * checkpoint/upload moment in UTC; {@code active_date} stays the local day the minutes belong
     * to. The {@code neon-telemetry-enabled} opt-out suppresses all usage/presence uploads;
     * feedback is unaffected by the opt-out.
     */
    static final String eventName = "mod_session_end";
    /**
     * Presence stream, one event per player per local day, timestamped at that day's first active
     * play moment; retried until accepted so DAU does not depend on a clean exit.
     */
    static final String eventDailyActive = "mod_daily_active";
    /**
     * User-submitted feedback from the in-app dialog; delivered even when
     * {@code neon-telemetry-enabled=false}.
     */
    static final String eventFeedback = "mod_feedback";
    /** Bumped whenever the meaning/unit of a property changes; PostHog queries key on this. */
    static final int telemetryVersion = 2;

    private static final String logTag = "[Neon/PostHog]";
    private static final String apiKey = "phc_ry3vePCjmUFcy9oQ765tTDA2FagUXVrMcw3DWPsVCkn9";
    private static final String endpoint = "https://us.i.posthog.com/i/v0/e/";
    private static final String feedbackUserAgent = "Neon-PostHog";
    private static final int feedbackHttpTimeoutMs = 2500;

    static final String keyPendingActive = "bek-posthog-pending-active.v2";
    static final String keyPendingUsage = "bek-posthog-pending-usage.v2";
    static final String keyReportedDates = "bek-posthog-reported-active-dates.v2";
    static final String keyStablePlayerId = "bek-posthog-stable-player-id";
    private static final String keyFeedbackPlayerId = "bek-posthog-feedback-id";
    /** Prefix marking a distinct id that is already a local SHA-256 digest. */
    static final String hashedIdPrefix = "sha256:";

    static final int checkpointSeconds = 30;
    static final int uploadIntervalSeconds = 15 * 60;
    static final int retryPendingMillis = 60 * 1000;
    static final long maxTickGapNanos = 5_000_000_000L;
    static final int maxReportedDates = 16;
    static final long maxPendingSeconds = 2L * 24L * 3600L;
    static final int uploadRequestTimeoutMs = 1200;
    static final long exitFlushBudgetMs = 1300L;
    static final long mobilePauseFlushBudgetMs = 1000L;

    private final Class<? extends Mod> modType;
    private final Supplier<Map<String, Boolean>> submodStateSupplier;

    private final Object stateLock = new Object();
    private boolean installed;
    private ExecutorService uploadExecutor;
    private volatile UploadTask lastTask;
    private volatile long lastUploadAttemptMillis;
    /** True only after an actual upload task failed; gates periodic retries while active. */
    private volatile boolean lastUploadFailed;
    private volatile PlayerIdResolution cachedIdResolution;

    // Main-thread timing state, also guarded by stateLock when snapshots/persists are built.
    private long lastTickNanos;
    private long activeNanos;
    private long activeSinceUploadNanos;
    private String activeDate = "";
    private String activeTimestamp = "";
    private long lastDateCheckMillis;

    // Persistent state: pending retries plus presence de-duplication per local day.
    private final Map<String, String> pendingActive = new LinkedHashMap<>();
    private final Map<String, UsageEntry> pendingUsage = new LinkedHashMap<>();
    private final LinkedHashSet<String> reportedDates = new LinkedHashSet<>();
    private final LinkedHashSet<String> inFlightActive = new LinkedHashSet<>();

    PostHogUsageReporter(Class<? extends Mod> modType){
        this(modType, Collections::emptyMap);
    }

    PostHogUsageReporter(Class<? extends Mod> modType, Supplier<Map<String, Boolean>> submodStateSupplier){
        this.modType = modType;
        this.submodStateSupplier = submodStateSupplier == null ? Collections::emptyMap : submodStateSupplier;
    }

    static boolean isTelemetryEnabled(){
        return Core.settings == null || Core.settings.getBool(keyTelemetryEnabled, true);
    }

    void onClientLoad(){
        if(installed || Vars.headless) return;
        installed = true;

        Core.settings.defaults(keyTelemetryEnabled, true);
        Core.settings.defaults(keyStablePlayerId, "");
        Core.settings.defaults(keyPendingActive, "");
        Core.settings.defaults(keyPendingUsage, "");
        Core.settings.defaults(keyReportedDates, "");
        if(!isTelemetryEnabled()){
            Log.info(logTag + " disabled by " + keyTelemetryEnabled + "=false; skipping telemetry and shutdown hook.");
            return;
        }
        synchronized(stateLock){
            loadStateLocked();
        }

        uploadExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread thread = new Thread(r, "neon-posthog-upload");
            thread.setDaemon(true);
            return thread;
        });
        Events.run(EventType.Trigger.update, this::onUpdate);
        Events.on(EventType.DisposeEvent.class, e -> flushSync("dispose-event", exitFlushBudgetMs));
        ApplicationListener lifecycle = new ApplicationListener(){
            // Android desugars ApplicationListener default methods to abstract; override them explicitly.
            @Override public void init(){}
            @Override public void resize(int width, int height){}
            @Override public void update(){}
            @Override public void dispose(){}
            @Override public void exit(){}
            @Override public void fileDropped(arc.files.Fi file){}

            @Override
            public void pause(){
                onAppPause();
            }

            @Override
            public void resume(){
                onAppResume();
            }
        };
        try{
            Core.app.addListener(lifecycle);
        }catch(Throwable t){
            Log.warn(logTag + " failed to install lifecycle listener", t);
        }
        installShutdownHook();

        cachedIdResolution = resolvePlayerId();
        boolean hasPending;
        int activeCount;
        int usageCount;
        synchronized(stateLock){
            hasPending = hasUploadablePendingLocked();
            activeCount = pendingActive.size();
            usageCount = pendingUsage.size();
        }
        Log.info(logTag + " initialized. pendingActiveDays=" + activeCount + ", pendingUsageDays=" + usageCount
            + ", player_id_source=" + cachedIdResolution.source);
        if(hasPending) scheduleAsyncUpload();
    }

    private static boolean isActivePlay(){
        return Vars.state != null && Vars.state.isPlaying() && !Vars.state.isEditor();
    }

    private void onUpdate(){
        if(!installed || !isTelemetryEnabled()) return;
        long nano = System.nanoTime();
        long millis = System.currentTimeMillis();
        boolean active = isActivePlay();
        boolean schedule = false;
        boolean persist = false;

        synchronized(stateLock){
            if(active){
                if(lastTickNanos == 0L){
                    lastTickNanos = nano;
                }else{
                    long delta = nano - lastTickNanos;
                    lastTickNanos = nano;
                    long counted = countableDeltaNanos(delta, maxTickGapNanos);
                    if(counted > 0L){
                        activeNanos += counted;
                        activeSinceUploadNanos += counted;
                    }
                }

                if(activeDate.isEmpty() || millis - lastDateCheckMillis >= 1000L){
                    lastDateCheckMillis = millis;
                    String today = localDate(millis, TimeZone.getDefault());
                    if(!today.equals(activeDate)){
                        rollActiveLocked();
                        activeDate = today;
                        activeTimestamp = utcTimestamp(millis);
                        if(recordPresenceLocked(today, activeTimestamp)){
                            persist = true;
                            schedule = true;
                        }
                    }
                }

                if(activeNanos >= checkpointSeconds * 1_000_000_000L){
                    rollActiveLocked();
                    persist = true;
                }
                if(shouldCheckpointUsage(activeSinceUploadNanos)){
                    rollActiveLocked();
                    activeSinceUploadNanos = 0L;
                    persist = true;
                    schedule = true;
                }
                if(shouldRetryFailedUpload(lastUploadFailed, hasUploadablePendingLocked(),
                    millis - lastUploadAttemptMillis)){
                    schedule = true;
                }
            }else if(shouldHandleInactiveTransition(lastTickNanos, activeNanos)){
                lastTickNanos = 0L;
                // Discard the sub-second remainder so this branch runs once on leaving play,
                // not every frame while paused/in menus.
                rollActiveLocked(true);
                activeSinceUploadNanos = 0L;
                persist = true;
                if(hasUploadablePendingLocked()) schedule = true;
            }

            if(persist) persistStateLocked();
        }

        if(schedule) scheduleAsyncUpload();
    }

    /**
     * Usage is uploaded on the 15-minute active-play checkpoint, never because usage alone has
     * accumulated past a minute.
     */
    static boolean shouldCheckpointUsage(long activeSinceUploadNanos){
        return activeSinceUploadNanos >= uploadIntervalSeconds * 1_000_000_000L;
    }

    /**
     * Retries while actively playing are allowed only after an actual upload failure and wait at
     * least {@link #retryPendingMillis} since the last attempt.
     */
    static boolean shouldRetryFailedUpload(boolean lastUploadFailed, boolean hasUploadablePending, long millisSinceLastAttempt){
        return lastUploadFailed && hasUploadablePending && millisSinceLastAttempt >= retryPendingMillis;
    }

    /** Whether a frame still needs the one-shot leave-active roll/persist/schedule transition. */
    static boolean shouldHandleInactiveTransition(long lastTickNanos, long activeNanos){
        return lastTickNanos != 0L || activeNanos > 0L;
    }

    /**
     * Remainder left in the active accumulator after rolling whole seconds. Leaving active play,
     * pausing or flushing discards the sub-second remainder so the inactive branch runs once.
     */
    static long activeRemainderNanos(long activeNanos, boolean discardRemainder){
        if(activeNanos <= 0L || discardRemainder) return 0L;
        return activeNanos % 1_000_000_000L;
    }

    /** A successful upload task clears the retry flag; any incomplete/failed task sets it. */
    static boolean nextUploadFailedFlag(boolean allOk){
        return !allOk;
    }

    /** Runtime opt-out check applied before each upload in a submitted batch. */
    static boolean shouldAbortUploadBatch(boolean telemetryEnabled){
        return !telemetryEnabled;
    }

    /** Caller must hold {@link #stateLock}. Keeps the sub-second remainder for while-active rolls. */
    private void rollActiveLocked(){
        rollActiveLocked(false);
    }

    /** Caller must hold {@link #stateLock}. */
    private void rollActiveLocked(boolean discardRemainder){
        if(activeNanos <= 0L || activeDate.isEmpty()){
            if(discardRemainder) activeNanos = 0L;
            return;
        }
        long seconds = activeNanos / 1_000_000_000L;
        activeNanos = activeRemainderNanos(activeNanos, discardRemainder);
        if(seconds <= 0L) return;
        UsageEntry entry = pendingUsage.get(activeDate);
        if(entry == null){
            entry = new UsageEntry(activeTimestamp, 0L);
            pendingUsage.put(activeDate, entry);
        }
        entry.seconds = Math.min(maxPendingSeconds, saturatedAdd(entry.seconds, seconds));
    }

    /** Caller must hold {@link #stateLock}. Returns true when a new day was recorded. */
    private boolean recordPresenceLocked(String date, String timestamp){
        if(!validDate(date) || reportedDates.contains(date)) return false;
        reportedDates.add(date);
        while(reportedDates.size() > maxReportedDates){
            String oldest = reportedDates.iterator().next();
            reportedDates.remove(oldest);
        }
        pendingActive.put(date, timestamp);
        return true;
    }

    /** Caller must hold {@link #stateLock}. */
    private boolean hasUploadablePendingLocked(){
        for(String date : pendingActive.keySet()){
            if(!inFlightActive.contains(date)) return true;
        }
        for(UsageEntry entry : pendingUsage.values()){
            if(entry.seconds - entry.inFlightSeconds >= 60L) return true;
        }
        return false;
    }

    /** Caller must hold {@link #stateLock}. */
    private void loadStateLocked(){
        pendingActive.clear();
        pendingActive.putAll(decodePendingActive(Core.settings.getString(keyPendingActive, "")));
        pendingUsage.clear();
        pendingUsage.putAll(decodePendingUsage(Core.settings.getString(keyPendingUsage, "")));
        reportedDates.clear();
        reportedDates.addAll(decodeReportedDates(Core.settings.getString(keyReportedDates, "")));
        while(reportedDates.size() > maxReportedDates){
            String oldest = reportedDates.iterator().next();
            reportedDates.remove(oldest);
        }
    }

    /** Caller must hold {@link #stateLock}. */
    private void persistStateLocked(){
        if(Core.settings == null) return;
        Core.settings.put(keyPendingActive, encodePendingActive(pendingActive));
        Core.settings.put(keyPendingUsage, encodePendingUsage(pendingUsage));
        Core.settings.put(keyReportedDates, encodeReportedDates(reportedDates));
        try{
            Core.settings.forceSave();
        }catch(Throwable t){
            Log.warn(logTag + " forceSave failed", t);
        }
    }

    private void onAppPause(){
        if(!installed || !isTelemetryEnabled()) return;
        try{
            if(Vars.mobile){
                flushSync("app-pause", mobilePauseFlushBudgetMs);
                return;
            }
            boolean schedule;
            synchronized(stateLock){
                lastTickNanos = 0L;
                rollActiveLocked(true);
                activeSinceUploadNanos = 0L;
                persistStateLocked();
                schedule = hasUploadablePendingLocked();
            }
            if(schedule) scheduleAsyncUpload();
        }catch(Throwable t){
            Log.warn(logTag + " pause flush exception", t);
        }
    }

    private void onAppResume(){
        if(!installed || !isTelemetryEnabled()) return;
        boolean schedule;
        synchronized(stateLock){
            lastTickNanos = 0L;
            schedule = shouldRetryFailedUpload(lastUploadFailed, hasUploadablePendingLocked(),
                System.currentTimeMillis() - lastUploadAttemptMillis);
        }
        if(schedule) scheduleAsyncUpload();
    }

    /** Roll, persist and wait up to {@code budgetMs} for pending events to be accepted. */
    private void flushSync(String source, long budgetMs){
        if(!installed || Vars.headless || !isTelemetryEnabled()) return;
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Math.max(0L, budgetMs));
        int activeCount;
        int usageCount;
        synchronized(stateLock){
            lastTickNanos = 0L;
            rollActiveLocked(true);
            activeSinceUploadNanos = 0L;
            persistStateLocked();
            activeCount = pendingActive.size();
            usageCount = pendingUsage.size();
        }
        Log.info(logTag + " flush start. source=" + source + ", pendingActiveDays=" + activeCount
            + ", pendingUsageDays=" + usageCount + ", budgetMs=" + budgetMs);
        drainWithin(deadline);
    }

    /** Caller is on a non-render thread (or gave up rendering for shutdown); waits within deadline. */
    private void drainWithin(long deadlineNanos){
        for(int round = 0; round < 3; round++){
            UploadTask task;
            boolean submittedNew = false;
            synchronized(stateLock){
                List<Upload> batch = buildUploadsLocked();
                if(!batch.isEmpty()){
                    task = new UploadTask(batch);
                    lastTask = task;
                    lastUploadAttemptMillis = System.currentTimeMillis();
                    submittedNew = true;
                }else{
                    task = lastTask;
                    if(task == null) return;
                    if(task.done.getCount() == 0L && task.allOk) return;
                }
            }

            if(submittedNew){
                ExecutorService executor = uploadExecutor;
                if(executor == null || executor.isShutdown()){
                    task.releaseAll();
                    return;
                }
                try{
                    executor.execute(task);
                }catch(Throwable t){
                    task.releaseAll();
                    Log.warn(logTag + " failed to schedule flush upload", t);
                    return;
                }
            }

            long remaining = deadlineNanos - System.nanoTime();
            if(remaining <= 0L) return;
            try{
                if(!task.done.await(remaining, TimeUnit.NANOSECONDS)) return;
            }catch(InterruptedException e){
                Thread.currentThread().interrupt();
                return;
            }
            if(!task.allOk) return;
        }
    }

    private void scheduleAsyncUpload(){
        if(!installed || Vars.headless || !isTelemetryEnabled()) return;
        ExecutorService executor = uploadExecutor;
        if(executor == null || executor.isShutdown()) return;

        UploadTask task = null;
        synchronized(stateLock){
            List<Upload> batch = buildUploadsLocked();
            if(!batch.isEmpty()){
                task = new UploadTask(batch);
                lastTask = task;
                lastUploadAttemptMillis = System.currentTimeMillis();
            }
        }
        if(task == null) return;
        try{
            executor.execute(task);
        }catch(Throwable t){
            task.releaseAll();
            Log.warn(logTag + " failed to schedule upload", t);
        }
    }

    /** Caller must hold {@link #stateLock}. Builds payloads on the calling thread so the worker never touches game state. */
    private List<Upload> buildUploadsLocked(){
        List<Upload> uploads = new ArrayList<>();
        if(pendingActive.isEmpty() && pendingUsage.isEmpty()) return uploads;

        PlayerIdResolution idResolution = cachedIdResolution != null ? cachedIdResolution : new PlayerIdResolution("", "none");
        String distinctId = normalize(idResolution.playerId, "unknown");
        String gameVersion = normalize(Version.buildString(), "unknown");
        String modVersion = resolveModMeta().modVersion;
        String locale = localeName();
        String platform = platformName();

        for(Map.Entry<String, String> entry : pendingActive.entrySet()){
            String date = entry.getKey();
            String timestamp = entry.getValue();
            if(inFlightActive.contains(date)) continue;
            inFlightActive.add(date);
            uploads.add(Upload.active(date, timestamp, dailyActivePayload(distinctId, gameVersion, modVersion,
                timestamp, date, locale, platform)));
        }

        if(!pendingUsage.isEmpty()){
            Map<String, Boolean> submods = resolveSubmodStates();
            // Event time is the checkpoint/upload moment; active_date remains the local-day bucket.
            String uploadTimestamp = utcTimestamp(System.currentTimeMillis());
            for(Map.Entry<String, UsageEntry> entry : pendingUsage.entrySet()){
                String date = entry.getKey();
                UsageEntry usage = entry.getValue();
                long available = usage.seconds - usage.inFlightSeconds;
                long minutes = available / 60L;
                if(minutes <= 0L) continue;
                long sentSeconds = minutes * 60L;
                usage.inFlightSeconds += sentSeconds;
                uploads.add(Upload.usage(date, sentSeconds, usagePayload(distinctId, gameVersion, modVersion,
                    minutes, uploadTimestamp, date, submods)));
            }
        }
        return uploads;
    }

    private void markUploadSuccess(Upload upload){
        boolean changed = false;
        synchronized(stateLock){
            if(upload.kind == Upload.KIND_ACTIVE){
                inFlightActive.remove(upload.key);
                if(upload.timestamp.equals(pendingActive.get(upload.key))){
                    pendingActive.remove(upload.key);
                    changed = true;
                }
            }else{
                UsageEntry entry = pendingUsage.get(upload.key);
                if(entry != null){
                    entry.seconds = Math.max(0L, entry.seconds - upload.sentSeconds);
                    entry.inFlightSeconds = Math.max(0L, entry.inFlightSeconds - upload.sentSeconds);
                    if(entry.seconds <= 0L) pendingUsage.remove(upload.key);
                    changed = true;
                }
            }
            if(changed) persistStateLocked();
        }
        if(upload.kind == Upload.KIND_ACTIVE){
            Log.info(logTag + " uploaded daily_active date=" + upload.key);
        }else{
            Log.info(logTag + " uploaded usage date=" + upload.key + ", minutes=" + (upload.sentSeconds / 60L));
        }
    }

    private void releaseInFlight(List<Upload> uploads, int fromIndex){
        if(uploads == null || fromIndex >= uploads.size()) return;
        synchronized(stateLock){
            for(int i = fromIndex; i < uploads.size(); i++){
                Upload upload = uploads.get(i);
                if(upload.kind == Upload.KIND_ACTIVE){
                    inFlightActive.remove(upload.key);
                }else{
                    UsageEntry entry = pendingUsage.get(upload.key);
                    if(entry != null){
                        entry.inFlightSeconds = Math.max(0L, entry.inFlightSeconds - upload.sentSeconds);
                    }
                }
            }
        }
    }

    /**
     * Sends the feedback text as a dedicated PostHog event. HTTP runs on a daemon thread so the
     * settings dialog never blocks the render thread; {@code callback} is delivered on the app
     * thread with the request result. User-initiated feedback is sent even when background usage
     * telemetry is switched off.
     */
    void sendFeedback(String message, Cons<Boolean> callback){
        String text = message == null ? "" : message.trim();
        if(text.isEmpty()){
            postResult(callback, false);
            return;
        }

        // Read every game-side value on the caller (UI/app) thread; the worker only does HTTP.
        String distinctId = feedbackDistinctId();
        ModMeta meta = resolveModMeta();
        String payload = feedbackPayload(
            distinctId,
            playerName(),
            normalize(Version.buildString(), "unknown"),
            meta.modVersion,
            text,
            utcTimestamp(System.currentTimeMillis()),
            localeName(),
            platformName(),
            resolveSubmodStates()
        );
        Log.info(logTag + " feedback prepared. length=" + text.length() + ", distinct_id=" + distinctId);

        Thread thread = new Thread(() -> {
            boolean ok = false;
            try{
                ok = postJson(payload, feedbackUserAgent, feedbackHttpTimeoutMs);
            }catch(Throwable t){
                Log.warn(logTag + " feedback request exception: " + t);
            }
            postResult(callback, ok);
        }, "neon-posthog-feedback");
        thread.setDaemon(true);
        thread.start();
    }

    /**
     * Resolves the distinct id for a feedback event. Offline singleplayer can expose "[LOCAL]"
     * from both player and platform lookups, so user-submitted feedback falls back to a locally
     * generated, hashed per-install id instead of sending "unknown".
     */
    private String feedbackDistinctId(){
        PlayerIdResolution cached = cachedIdResolution;
        if(cached != null && !normalizeRaw(cached.playerId).isEmpty()){
            return cached.playerId;
        }
        PlayerIdResolution resolved = resolvePlayerId();
        if(!resolved.playerId.isEmpty()){
            return resolved.playerId;
        }

        String fallback = Core.settings == null ? "" : normalizeRaw(Core.settings.getString(keyFeedbackPlayerId, ""));
        if(!fallback.isEmpty()){
            return fallback;
        }
        String generated = hashId("neon-" + UUID.randomUUID());
        if(Core.settings != null){
            Core.settings.put(keyFeedbackPlayerId, generated);
            try{
                Core.settings.forceSave();
            }catch(Throwable t){
                Log.warn(logTag + " feedback id forceSave failed", t);
            }
        }
        return generated;
    }

    static String feedbackPayload(String distinctId, String playerName, String gameVersion, String modVersion,
                                   String message, String timestamp, String locale, String platform,
                                   Map<String, Boolean> submods){
        return "{"
            + "\"api_key\":\"" + escapeJson(apiKey) + "\","
            + "\"event\":\"" + eventFeedback + "\","
            + "\"distinct_id\":\"" + escapeJson(distinctId) + "\","
            + "\"timestamp\":\"" + escapeJson(timestamp) + "\","
            + "\"properties\":{"
            + "\"message\":\"" + escapeJson(message) + "\","
            + "\"player_id\":\"" + escapeJson(distinctId) + "\","
            + "\"player_name\":\"" + escapeJson(playerName) + "\","
            + "\"game_version\":\"" + escapeJson(gameVersion) + "\","
            + "\"mod_version\":\"" + escapeJson(modVersion) + "\","
            + "\"locale\":\"" + escapeJson(locale) + "\","
            + "\"platform\":\"" + escapeJson(platform) + "\","
            + "\"submods\":" + encodeSubmods(submods)
            + "}}";
    }

    static String usagePayload(String distinctId, String gameVersion, String modVersion, long usageMinutes,
                               String timestamp, String activeDate, Map<String, Boolean> submods){
        return "{"
            + "\"api_key\":\"" + escapeJson(apiKey) + "\","
            + "\"event\":\"" + eventName + "\","
            + "\"distinct_id\":\"" + escapeJson(distinctId) + "\","
            + "\"timestamp\":\"" + escapeJson(timestamp) + "\","
            + "\"properties\":{"
            + "\"player_id\":\"" + escapeJson(distinctId) + "\","
            + "\"game_version\":\"" + escapeJson(gameVersion) + "\","
            + "\"mod_version\":\"" + escapeJson(modVersion) + "\","
            + "\"usage_minutes\":" + Math.max(0L, usageMinutes) + ","
            + "\"active_date\":\"" + escapeJson(activeDate) + "\","
            + "\"telemetry_version\":" + telemetryVersion + ","
            + "\"submods\":" + encodeSubmods(submods)
            + "}}";
    }

    static String dailyActivePayload(String distinctId, String gameVersion, String modVersion,
                                     String timestamp, String activeDate, String locale, String platform){
        return "{"
            + "\"api_key\":\"" + escapeJson(apiKey) + "\","
            + "\"event\":\"" + eventDailyActive + "\","
            + "\"distinct_id\":\"" + escapeJson(distinctId) + "\","
            + "\"timestamp\":\"" + escapeJson(timestamp) + "\","
            + "\"properties\":{"
            + "\"player_id\":\"" + escapeJson(distinctId) + "\","
            + "\"game_version\":\"" + escapeJson(gameVersion) + "\","
            + "\"mod_version\":\"" + escapeJson(modVersion) + "\","
            + "\"active_date\":\"" + escapeJson(activeDate) + "\","
            + "\"telemetry_version\":" + telemetryVersion + ","
            + "\"locale\":\"" + escapeJson(locale) + "\","
            + "\"platform\":\"" + escapeJson(platform) + "\""
            + "}}";
    }

    private static boolean postJson(String json, String userAgent, int timeoutMs){
        HttpURLConnection conn = null;
        try{
            conn = (HttpURLConnection)new URL(endpoint).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("User-Agent", userAgent);
            conn.setDoOutput(true);

            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(bytes.length);
            try(OutputStream out = conn.getOutputStream()){
                out.write(bytes);
            }

            int code = conn.getResponseCode();
            String body = readBody(code >= 200 && code < 400 ? conn.getInputStream() : conn.getErrorStream());
            boolean ok = code >= 200 && code < 300;
            if(ok){
                Log.info(logTag + " HTTP " + code + " response=" + snippet(body));
            }else{
                Log.warn(logTag + " HTTP " + code + " response=" + snippet(body));
            }
            return ok;
        }catch(Throwable t){
            Log.warn(logTag + " request exception: " + t);
            return false;
        }finally{
            if(conn != null) conn.disconnect();
        }
    }

    private Map<String, Boolean> resolveSubmodStates(){
        try{
            Map<String, Boolean> states = submodStateSupplier.get();
            if(states == null || states.isEmpty()) return Collections.emptyMap();
            return new LinkedHashMap<>(states);
        }catch(Throwable t){
            Log.warn(logTag + " failed to resolve submod states", t);
            return Collections.emptyMap();
        }
    }

    private void installShutdownHook(){
        Thread shutdownHook = new Thread(() -> {
            try{
                flushSync("shutdown-hook", exitFlushBudgetMs);
            }catch(Throwable t){
                Log.warn(logTag + " shutdown hook flush exception", t);
            }
        }, "neon-posthog-shutdown");
        shutdownHook.setDaemon(true);
        try{
            Runtime.getRuntime().addShutdownHook(shutdownHook);
        }catch(Throwable t){
            Log.warn(logTag + " failed to install shutdown hook", t);
        }
    }

    private ModMeta resolveModMeta(){
        String modName = "Neon";
        String modVersion = "unknown";
        if(Vars.mods != null){
            Mods.LoadedMod mod = Vars.mods.getMod(modType);
            if(mod != null && mod.meta != null){
                modName = normalize(mod.meta.name, modName);
                modVersion = normalize(mod.meta.version, modVersion);
            }
        }
        return new ModMeta(modName, modVersion);
    }

    private PlayerIdResolution resolvePlayerId(){
        String cachedPlayerId = normalizeRaw(Core.settings.getString(keyStablePlayerId, ""));
        if(isOnlineUuid(cachedPlayerId)){
            // Older builds cached the raw UUID; rewrite it as the local hash on first use.
            String hashed = hashId(cachedPlayerId);
            persistStablePlayerId(hashed);
            return new PlayerIdResolution(hashed, "stable-cache");
        }

        if(Vars.player != null){
            String rawPlayerUuid = normalizeRaw(Vars.player.uuid());
            if(isOnlineUuid(rawPlayerUuid)){
                persistStablePlayerId(rawPlayerUuid);
                return new PlayerIdResolution(hashId(rawPlayerUuid), "player.uuid->stable-cache");
            }
        }
        String platformUuid = Vars.platform == null ? "" : normalizeRaw(Vars.platform.getUUID());
        if(isOnlineUuid(platformUuid)){
            persistStablePlayerId(platformUuid);
            return new PlayerIdResolution(hashId(platformUuid), "platform.uuid->stable-cache");
        }
        return new PlayerIdResolution("", "none");
    }

    /**
     * Hashes a raw player identifier locally so PostHog only ever receives a pseudonymous id.
     * Idempotent: a value already carrying {@link #hashedIdPrefix} passes through unchanged.
     */
    static String hashId(String value){
        String normalized = normalizeRaw(value);
        if(normalized.isEmpty() || normalized.startsWith(hashedIdPrefix)) return normalized;
        byte[] digest;
        try{
            digest = MessageDigest.getInstance("SHA-256").digest(normalized.getBytes(StandardCharsets.UTF_8));
        }catch(NoSuchAlgorithmException e){
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
        StringBuilder out = new StringBuilder(hashedIdPrefix.length() + digest.length * 2);
        out.append(hashedIdPrefix);
        for(byte b : digest){
            int v = b & 0xFF;
            out.append(Character.forDigit(v >>> 4, 16)).append(Character.forDigit(v & 0x0F, 16));
        }
        return out.toString();
    }

    private static boolean isOnlineUuid(String value){
        if(value == null) return false;
        String normalized = value.trim();
        if(normalized.isEmpty()) return false;
        return !"[LOCAL]".equalsIgnoreCase(normalized) && !"LOCAL".equalsIgnoreCase(normalized);
    }

    private static String normalizeRaw(String value){
        return value == null ? "" : value.trim();
    }

    private static String normalize(String value, String fallback){
        if(value == null) return fallback;
        String stripped = Strings.stripColors(value).trim();
        return stripped.isEmpty() ? fallback : stripped;
    }

    private static String playerName(){
        if(Vars.player == null || Vars.player.name == null) return "";
        return normalize(Vars.player.name, "");
    }

    private static String localeName(){
        try{
            if(Core.bundle != null) return Core.bundle.getLocale().toString();
        }catch(Throwable ignored){
        }
        return Locale.getDefault().toString();
    }

    private static String platformName(){
        return Vars.mobile ? "android" : "desktop";
    }

    /** Wall-clock nanoseconds that may count as active play; long frame stalls/suspends are ignored. */
    static long countableDeltaNanos(long deltaNanos, long maxGapNanos){
        return deltaNanos > 0L && deltaNanos <= maxGapNanos ? deltaNanos : 0L;
    }

    static String localDate(long epochMillis, TimeZone zone){
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
        format.setTimeZone(zone == null ? TimeZone.getDefault() : zone);
        return format.format(new Date(epochMillis));
    }

    static String utcTimestamp(long epochMillis){
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        return format.format(new Date(epochMillis));
    }

    static String encodePendingActive(Map<String, String> pending){
        if(pending == null || pending.isEmpty()) return "";
        StringBuilder out = new StringBuilder();
        for(Map.Entry<String, String> entry : pending.entrySet()){
            String date = entry.getKey();
            String timestamp = entry.getValue();
            if(!validDate(date) || !validTimestamp(timestamp)) continue;
            if(out.length() > 0) out.append(';');
            out.append(date).append(',').append(timestamp);
        }
        return out.toString();
    }

    static LinkedHashMap<String, String> decodePendingActive(String encoded){
        LinkedHashMap<String, String> out = new LinkedHashMap<>();
        if(encoded == null || encoded.trim().isEmpty()) return out;
        for(String item : encoded.split(";")){
            String[] parts = item.trim().split(",", -1);
            if(parts.length != 2) continue;
            String date = parts[0].trim();
            String timestamp = parts[1].trim();
            if(!validDate(date) || !validTimestamp(timestamp)) continue;
            out.put(date, timestamp);
        }
        return out;
    }

    static String encodePendingUsage(Map<String, UsageEntry> pending){
        if(pending == null || pending.isEmpty()) return "";
        StringBuilder out = new StringBuilder();
        for(Map.Entry<String, UsageEntry> mapEntry : pending.entrySet()){
            String date = mapEntry.getKey();
            UsageEntry entry = mapEntry.getValue();
            if(entry == null || !validDate(date) || !validTimestamp(entry.timestamp) || entry.seconds <= 0L) continue;
            if(out.length() > 0) out.append(';');
            out.append(date).append(',').append(entry.timestamp).append(',').append(entry.seconds);
        }
        return out.toString();
    }

    static LinkedHashMap<String, UsageEntry> decodePendingUsage(String encoded){
        LinkedHashMap<String, UsageEntry> out = new LinkedHashMap<>();
        if(encoded == null || encoded.trim().isEmpty()) return out;
        for(String item : encoded.split(";")){
            String[] parts = item.trim().split(",", -1);
            if(parts.length != 3) continue;
            String date = parts[0].trim();
            String timestamp = parts[1].trim();
            if(!validDate(date) || !validTimestamp(timestamp)) continue;
            long seconds;
            try{
                seconds = Long.parseLong(parts[2].trim());
            }catch(NumberFormatException ignored){
                continue;
            }
            if(seconds <= 0L) continue;
            out.put(date, new UsageEntry(timestamp, Math.min(maxPendingSeconds, seconds)));
        }
        return out;
    }

    static String encodeReportedDates(Iterable<String> dates){
        if(dates == null) return "";
        StringBuilder out = new StringBuilder();
        for(String date : dates){
            if(!validDate(date)) continue;
            if(out.length() > 0) out.append(';');
            out.append(date);
        }
        return out.toString();
    }

    static LinkedHashSet<String> decodeReportedDates(String encoded){
        LinkedHashSet<String> out = new LinkedHashSet<>();
        if(encoded == null || encoded.trim().isEmpty()) return out;
        for(String item : encoded.split(";")){
            String date = item.trim();
            if(validDate(date)) out.add(date);
        }
        return out;
    }

    private static boolean validDate(String value){
        if(value == null || value.length() != 10) return false;
        return value.charAt(4) == '-' && value.charAt(7) == '-';
    }

    private static boolean validTimestamp(String value){
        if(value == null || value.length() < 20 || value.length() > 24) return false;
        return value.charAt(10) == 'T' && value.endsWith("Z");
    }

    private static long saturatedAdd(long a, long b){
        long result = a + b;
        return result < 0L ? Long.MAX_VALUE : result;
    }

    static String escapeJson(String value){
        if(value == null) return "";
        StringBuilder out = new StringBuilder(value.length() + 16);
        for(int i = 0; i < value.length(); i++){
            char c = value.charAt(i);
            switch(c){
                case '"': out.append("\\\""); break;
                case '\\': out.append("\\\\"); break;
                case '\b': out.append("\\b"); break;
                case '\f': out.append("\\f"); break;
                case '\n': out.append("\\n"); break;
                case '\r': out.append("\\r"); break;
                case '\t': out.append("\\t"); break;
                default:
                    if(c < 0x20){
                        out.append(String.format("\\u%04x", (int)c));
                    }else{
                        out.append(c);
                    }
            }
        }
        return out.toString();
    }

    private static String encodeSubmods(Map<String, Boolean> submods){
        StringBuilder out = new StringBuilder("{");
        boolean first = true;
        if(submods != null){
            for(Map.Entry<String, Boolean> entry : submods.entrySet()){
                if(entry.getKey() == null) continue;
                if(!first) out.append(',');
                out.append('"').append(escapeJson(entry.getKey())).append("\":");
                out.append(Boolean.TRUE.equals(entry.getValue()));
                first = false;
            }
        }
        return out.append('}').toString();
    }

    private static String readBody(InputStream stream){
        if(stream == null) return "";
        try(InputStream in = stream; ByteArrayOutputStream out = new ByteArrayOutputStream(256)){
            byte[] buffer = new byte[1024];
            int len;
            while((len = in.read(buffer)) >= 0){
                out.write(buffer, 0, len);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }catch(Throwable ignored){
            return "";
        }
    }

    private static String snippet(String text){
        if(text == null) return "";
        String oneLine = text.replace('\n', ' ').replace('\r', ' ').trim();
        if(oneLine.length() <= 220) return oneLine;
        return oneLine.substring(0, 220) + "...";
    }

    private static void postResult(Cons<Boolean> callback, boolean ok){
        if(callback == null) return;
        if(Core.app != null){
            Core.app.post(() -> callback.get(ok));
        }else{
            callback.get(ok);
        }
    }

    private void persistStablePlayerId(String value){
        if(!isOnlineUuid(value)) return;
        String normalized = hashId(value);
        if(normalized.equals(normalizeRaw(Core.settings.getString(keyStablePlayerId, "")))) return;
        Core.settings.put(keyStablePlayerId, normalized);
        try{
            Core.settings.forceSave();
        }catch(Throwable t){
            Log.warn(logTag + " stable player id forceSave failed", t);
        }
    }

    /** One local-day usage bucket; {@code inFlightSeconds} is transient and never persisted. */
    static final class UsageEntry{
        final String timestamp;
        long seconds;
        long inFlightSeconds;

        UsageEntry(String timestamp, long seconds){
            this.timestamp = timestamp == null ? "" : timestamp;
            this.seconds = Math.max(0L, seconds);
        }
    }

    private static final class Upload{
        static final int KIND_ACTIVE = 0;
        static final int KIND_USAGE = 1;

        final int kind;
        final String key;
        final String timestamp;
        final long sentSeconds;
        final String json;

        private Upload(int kind, String key, String timestamp, long sentSeconds, String json){
            this.kind = kind;
            this.key = key;
            this.timestamp = timestamp;
            this.sentSeconds = sentSeconds;
            this.json = json;
        }

        static Upload active(String date, String timestamp, String json){
            return new Upload(KIND_ACTIVE, date, timestamp, 0L, json);
        }

        static Upload usage(String date, long sentSeconds, String json){
            return new Upload(KIND_USAGE, date, "", sentSeconds, json);
        }
    }

    private final class UploadTask implements Runnable{
        final List<Upload> uploads;
        final CountDownLatch done = new CountDownLatch(1);
        volatile boolean allOk;

        UploadTask(List<Upload> uploads){
            this.uploads = uploads;
        }

        void releaseAll(){
            releaseInFlight(uploads, 0);
            lastUploadFailed = true;
        }

        @Override
        public void run(){
            boolean ok = true;
            int index = 0;
            try{
                for(; index < uploads.size(); index++){
                    if(shouldAbortUploadBatch(isTelemetryEnabled())){
                        ok = false;
                        Log.info(logTag + " telemetry disabled; aborting remaining uploads in batch.");
                        break;
                    }
                    Upload upload = uploads.get(index);
                    if(!postJson(upload.json, feedbackUserAgent, uploadRequestTimeoutMs)){
                        ok = false;
                        break;
                    }
                    markUploadSuccess(upload);
                }
            }catch(Throwable t){
                ok = false;
                Log.warn(logTag + " upload task exception", t);
            }finally{
                releaseInFlight(uploads, index);
                allOk = ok && index == uploads.size();
                lastUploadFailed = nextUploadFailedFlag(allOk);
                done.countDown();
            }
        }
    }

    private static final class ModMeta{
        final String name;
        final String modVersion;

        ModMeta(String name, String modVersion){
            this.name = name;
            this.modVersion = modVersion;
        }
    }

    private static final class PlayerIdResolution{
        final String playerId;
        final String source;

        PlayerIdResolution(String playerId, String source){
            this.playerId = playerId;
            this.source = source;
        }
    }
}
