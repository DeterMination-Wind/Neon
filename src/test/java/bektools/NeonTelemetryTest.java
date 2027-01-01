package bektools;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.TimeZone;

/**
 * Neon telemetry contract: wall-clock active time (not frame ticks), a separate presence stream
 * for DAU, per-day pending persistence, telemetry-version markers, and the LogicSugar submod
 * snapshot flag. No HTTP request is made here.
 */
public final class NeonTelemetryTest{
    private NeonTelemetryTest(){}

    public static void main(String[] args) throws IOException{
        Path root = args.length > 0 ? Paths.get(args[0]) : Paths.get(".").toAbsolutePath().normalize();
        escapingAndHashing();
        usagePayloadContract();
        dailyActivePayloadContract();
        uploadSchedulingContract();
        uploadLifecycleContract();
        checkpointTimestampContract();
        timeAndPendingState();
        sourceContract(root);
        optOutContract(root);
        embeddedLogicSugarContract(root);
        System.out.println("NeonTelemetryTest: all checks passed");
    }

    private static void escapingAndHashing(){
        check("".equals(PostHogUsageReporter.escapeJson(null)), "null must become an empty string");
        check("a\\\"b".equals(PostHogUsageReporter.escapeJson("a\"b")), "quotes must be escaped");
        check("中文".equals(PostHogUsageReporter.escapeJson("中文")), "non-ASCII text must stay readable");
        String expected = "sha256:b28f21b0bdbd3fab882a57f606ca6cc3a3d066f66cecc31af2c65c96748e7bad";
        check(expected.equals(PostHogUsageReporter.hashId("fz1DETuNXJI=")),
            "known Mindustry UUID must map to its lowercase SHA-256 digest");
        check(expected.equals(PostHogUsageReporter.hashId(expected)),
            "an already hashed id must pass through unchanged");
        check(PostHogUsageReporter.hashId("A").startsWith(PostHogUsageReporter.hashedIdPrefix),
            "hashed ids must carry the sha256: prefix");
    }

    private static void usagePayloadContract(){
        Map<String, Boolean> submods = new LinkedHashMap<>();
        submods.put("LogicSugar", true);
        submods.put("Smart Placement", false);
        String json = PostHogUsageReporter.usagePayload("player-1", "160.1", "200013", 17L,
            "2026-11-02T12:00:00Z", "2026-11-02", submods);
        require(json, "\"event\":\"mod_session_end\"", "usage event name");
        require(json, "\"distinct_id\":\"player-1\"", "distinct id");
        require(json, "\"timestamp\":\"2026-11-02T12:00:00Z\"", "timestamp");
        require(json, "\"player_id\":\"player-1\"", "player id property");
        require(json, "\"game_version\":\"160.1\"", "game version property");
        require(json, "\"mod_version\":\"200013\"", "mod version property");
        require(json, "\"usage_minutes\":17", "usage minutes must be a JSON number");
        require(json, "\"active_date\":\"2026-11-02\"", "active day bucket");
        require(json, "\"telemetry_version\":2", "telemetry version marker");
        require(json, "\"submods\":{\"LogicSugar\":true,\"Smart Placement\":false}", "submod snapshot");
        check(!json.contains("usage_minutes\":\"17\""), "usage_minutes must not be quoted");
        check(!json.contains("\"player_name\""), "usage events must stay free of player names");
        check(!json.contains("$geoip"), "country must be left to PostHog ingestion");
    }

    private static void dailyActivePayloadContract(){
        String json = PostHogUsageReporter.dailyActivePayload("player-1", "160.1", "200013",
            "2026-11-02T12:00:00Z", "2026-11-02", "zh_CN", "android");
        require(json, "\"event\":\"mod_daily_active\"", "daily active event name");
        require(json, "\"distinct_id\":\"player-1\"", "distinct id");
        require(json, "\"timestamp\":\"2026-11-02T12:00:00Z\"", "timestamp");
        require(json, "\"player_id\":\"player-1\"", "player id property");
        require(json, "\"game_version\":\"160.1\"", "game version property");
        require(json, "\"mod_version\":\"200013\"", "mod version property");
        require(json, "\"active_date\":\"2026-11-02\"", "active day bucket");
        require(json, "\"telemetry_version\":2", "telemetry version marker");
        require(json, "\"locale\":\"zh_CN\"", "locale property");
        require(json, "\"platform\":\"android\"", "platform property");
        check(!json.contains("\"usage_minutes\""), "daily active must not carry duration");
        check(!json.contains("\"player_name\""), "daily active must stay free of player names");
    }

    private static void uploadSchedulingContract(){
        long nanosPerSecond = 1_000_000_000L;
        long intervalNanos = PostHogUsageReporter.uploadIntervalSeconds * nanosPerSecond;
        // Continuous active play: usage accumulates every minute, but until the 15-minute
        // checkpoint no upload may be scheduled because nothing has failed.
        for(int minute = 1; minute < 15; minute++){
            long activeSinceUploadNanos = minute * 60L * nanosPerSecond;
            check(!PostHogUsageReporter.shouldCheckpointUsage(activeSinceUploadNanos),
                "usage must not checkpoint before the 15-minute interval (minute " + minute + ")");
            check(!PostHogUsageReporter.shouldRetryFailedUpload(false, true, minute * 60_000L),
                "newly accumulated usage without a failure must not trigger a per-minute retry");
        }
        check(!PostHogUsageReporter.shouldCheckpointUsage(intervalNanos - 1L),
            "checkpoint must wait for the full interval");
        check(PostHogUsageReporter.shouldCheckpointUsage(intervalNanos),
            "15-minute checkpoint must schedule a usage upload");

        check(!PostHogUsageReporter.shouldRetryFailedUpload(true, true,
                PostHogUsageReporter.retryPendingMillis - 1L),
            "a failed upload must wait at least 60 seconds before retrying");
        check(PostHogUsageReporter.shouldRetryFailedUpload(true, true,
                PostHogUsageReporter.retryPendingMillis),
            "a failed upload must retry after 60 seconds");
        check(!PostHogUsageReporter.shouldRetryFailedUpload(false, true,
                PostHogUsageReporter.retryPendingMillis),
            "retries require an actual prior failure");
        check(!PostHogUsageReporter.shouldRetryFailedUpload(true, false,
                PostHogUsageReporter.retryPendingMillis),
            "a failure flag alone must not schedule retries without uploadable pending usage");
    }

    private static void uploadLifecycleContract(){
        // The inactive branch must run at most once after leaving active play; a sub-second
        // remainder used to keep it re-entering every frame and forceSave()ing forever.
        long activeNanos = 1_500_000_000L;
        check(PostHogUsageReporter.shouldHandleInactiveTransition(0L, activeNanos),
            "first inactive frame after leaving active play must run the leave transition");
        long remainderAfterLeave = PostHogUsageReporter.activeRemainderNanos(activeNanos, true);
        check(remainderAfterLeave == 0L,
            "leaving active play must discard the sub-second remainder");
        for(int frame = 0; frame < 5; frame++){
            check(!PostHogUsageReporter.shouldHandleInactiveTransition(0L, remainderAfterLeave),
                "inactive branch must not re-enter on later paused/menu frames");
        }
        check(PostHogUsageReporter.activeRemainderNanos(activeNanos, false) == 500_000_000L,
            "while-active rolls/checkpoints must keep the sub-second remainder");
        check(!PostHogUsageReporter.shouldHandleInactiveTransition(0L, 0L),
            "clean inactive state must be a no-op");

        // Failure flag semantics: failed tasks set it, successful tasks clear it.
        check(!PostHogUsageReporter.nextUploadFailedFlag(true),
            "successful upload task must clear the failure/retry flag");
        check(PostHogUsageReporter.nextUploadFailedFlag(false),
            "failed or aborted upload task must set the failure/retry flag");

        // Runtime opt-out aborts a batch already submitted to the executor.
        check(PostHogUsageReporter.shouldAbortUploadBatch(false),
            "disabled telemetry must abort the remainder of an upload batch");
        check(!PostHogUsageReporter.shouldAbortUploadBatch(true),
            "enabled telemetry must keep sending upload batches");
    }

    private static void checkpointTimestampContract(){
        String dayFirstTimestamp = "2026-12-27T01:02:03Z";
        PostHogUsageReporter.UsageEntry entry =
            new PostHogUsageReporter.UsageEntry(dayFirstTimestamp, 17L * 60L);
        String checkpointTimestamp = PostHogUsageReporter.utcTimestamp(
            Instant.parse("2026-12-27T01:17:03Z").toEpochMilli());
        check(!checkpointTimestamp.equals(entry.timestamp),
            "usage event timestamp must be the checkpoint moment, not the day's first active moment");

        String json = PostHogUsageReporter.usagePayload("player-1", "160.1", "200013", 17L,
            checkpointTimestamp, "2026-12-27", null);
        require(json, "\"timestamp\":\"" + checkpointTimestamp + "\"",
            "usage timestamp must be the upload/checkpoint moment");
        check(!json.contains("\"timestamp\":\"" + dayFirstTimestamp + "\""),
            "usage timestamp must not reuse the day-first active timestamp");
        require(json, "\"active_date\":\"2026-12-27\"", "active_date must still be the local day bucket");
    }

    private static void timeAndPendingState(){
        check(PostHogUsageReporter.countableDeltaNanos(0L, PostHogUsageReporter.maxTickGapNanos) == 0L,
            "zero wall-clock delta counts nothing");
        check(PostHogUsageReporter.countableDeltaNanos(1_000_000_000L, PostHogUsageReporter.maxTickGapNanos) == 1_000_000_000L,
            "one second of wall-clock time counts");
        check(PostHogUsageReporter.countableDeltaNanos(PostHogUsageReporter.maxTickGapNanos + 1L,
            PostHogUsageReporter.maxTickGapNanos) == 0L, "long stall/suspend gaps must not count as play time");
        check(PostHogUsageReporter.countableDeltaNanos(-5L, PostHogUsageReporter.maxTickGapNanos) == 0L,
            "negative deltas must not count");

        long epochMillis = Instant.parse("2026-12-27T16:30:00Z").toEpochMilli();
        TimeZone utc = TimeZone.getTimeZone("UTC");
        TimeZone cst = TimeZone.getTimeZone("GMT+8");
        check("2026-12-27T16:30:00Z".equals(PostHogUsageReporter.utcTimestamp(epochMillis)),
            "UTC timestamps must stay canonical");
        check("2026-12-27".equals(PostHogUsageReporter.localDate(epochMillis, utc)), "UTC local date");
        check("2026-12-28".equals(PostHogUsageReporter.localDate(epochMillis, cst)),
            "local date must follow the device timezone across midnight");

        Map<String, String> active = new LinkedHashMap<>();
        active.put("2026-12-27", "2026-12-27T01:02:03Z");
        active.put("2026-12-28", "2026-12-28T04:05:06Z");
        String encodedActive = PostHogUsageReporter.encodePendingActive(active);
        check("2026-12-27,2026-12-27T01:02:03Z;2026-12-28,2026-12-28T04:05:06Z".equals(encodedActive),
            "pending daily-active entries must round-trip compactly");
        LinkedHashMap<String, String> decodedActive =
            PostHogUsageReporter.decodePendingActive(encodedActive + ";garbage;2026-12-29");
        check(decodedActive.size() == 2
                && "2026-12-28T04:05:06Z".equals(decodedActive.get("2026-12-28")),
            "malformed pending daily-active entries must be ignored");

        Map<String, PostHogUsageReporter.UsageEntry> usage = new LinkedHashMap<>();
        usage.put("2026-12-27", new PostHogUsageReporter.UsageEntry("2026-12-27T01:02:03Z", 3661L));
        usage.put("2026-12-28", new PostHogUsageReporter.UsageEntry("2026-12-28T04:05:06Z", 0L));
        String encodedUsage = PostHogUsageReporter.encodePendingUsage(usage);
        check("2026-12-27,2026-12-27T01:02:03Z,3661".equals(encodedUsage),
            "pending usage buckets must round-trip compactly");
        LinkedHashMap<String, PostHogUsageReporter.UsageEntry> decodedUsage = PostHogUsageReporter.decodePendingUsage(
            encodedUsage + ";bad,entry;2026-12-29,2026-12-29T00:00:00Z,-5;2026-12-30,2026-12-30T00:00:00Z,nan");
        check(decodedUsage.size() == 1
                && decodedUsage.get("2026-12-27").seconds == 3661L
                && decodedUsage.get("2026-12-27").inFlightSeconds == 0L,
            "malformed/negative pending usage entries must be ignored");

        LinkedHashSet<String> dates = PostHogUsageReporter.decodeReportedDates("2026-12-27;2026-12-28;bad;2026-12-27");
        check(dates.size() == 2 && dates.contains("2026-12-27") && dates.contains("2026-12-28"),
            "reported daily-active dates must be deduplicated and validated");
        check("2026-12-27;2026-12-28".equals(PostHogUsageReporter.encodeReportedDates(dates)),
            "reported daily-active dates must round-trip");
    }

    private static void sourceContract(Path root) throws IOException{
        String reporter = read(root.resolve("src/main/java/bektools/PostHogUsageReporter.java"));
        check(!reporter.contains("Time.delta"),
            "usage must not depend on frame-tick delta; wall-clock timing is required");
        check(reporter.contains("System.nanoTime()"), "usage accumulation must use wall-clock nanoTime");
        check(reporter.contains("isPlaying() && !Vars.state.isEditor()"),
            "only unpaused gameplay must count as usage/presence");
        check(reporter.contains("mod_daily_active") && reporter.contains("usage_minutes"),
            "presence and usage streams must stay separate");
        check(reporter.contains("Core.app.addListener"),
            "app pause/resume must be handled for mobile background kills");
        check(reporter.contains("telemetry_version"), "wire payloads must carry the telemetry version marker");
        check(reporter.contains("keyPendingActive") && reporter.contains("keyPendingUsage"),
            "pending presence and usage state must be persisted separately");
        check(!reporter.contains("keyPendingMinutes"), "the legacy pending-minutes accumulator must be gone");
        check(reporter.contains("shouldCheckpointUsage(activeSinceUploadNanos)"),
            "active-play usage uploads must be driven by the 15-minute checkpoint helper");
        check(compactContains(reporter, "shouldRetryFailedUpload(lastUploadFailed,"),
            "active-play retries must require the actual failure flag");
        check(compactContains(reporter, "lastUploadFailed = nextUploadFailedFlag(allOk)"),
            "the retry flag must be set from real upload task results");
        String update = methodBody(reporter, "private void onUpdate(){");
        check(!compactContains(update, "if(!schedule && hasUploadablePendingLocked()"),
            "newly accumulated usage alone must not schedule per-minute uploads");
        check(compactContains(update, "rollActiveLocked(true)"),
            "leaving active play must discard the sub-second remainder for a one-shot transition");
        String buildUploads = methodBody(reporter, "private List<Upload> buildUploadsLocked(){");
        check(compactContains(buildUploads, "utcTimestamp(System.currentTimeMillis())"),
            "usage checkpoint timestamp must come from the actual upload moment");
        check(!buildUploads.contains("usage.timestamp"),
            "usage event timestamp must not use the persisted day-first active moment");
        check(compactContains(buildUploads, "minutes, uploadTimestamp, date, submods"),
            "usage event timestamp must use the upload/checkpoint capture time");

        String mod = read(root.resolve("src/main/java/bektools/BekToolsMod.java"));
        check(mod.contains("addSubmodState(states, \"LogicSugar\", moduleLogicSugar, logicSugar != null, logicSugar != null)"),
            "the LogicSugar submod snapshot flag must reflect whether the module is loaded");
    }

    private static void optOutContract(Path root) throws IOException{
        String reporter = read(root.resolve("src/main/java/bektools/PostHogUsageReporter.java"));
        String load = methodBody(reporter, "void onClientLoad(){");
        int guard = load.indexOf("!isTelemetryEnabled()");
        check(guard >= 0 && load.indexOf("return;", guard) >= 0,
            "opt-out must return before installing telemetry");
        int returnIndex = load.indexOf("return;", guard);
        check(load.indexOf("uploadExecutor =") > returnIndex
                && load.indexOf("Core.app.addListener") > returnIndex
                && load.indexOf("installShutdownHook()") > returnIndex,
            "opt-out must skip executor, update listener, lifecycle listener and shutdown hook");

        String update = methodBody(reporter, "private void onUpdate(){");
        check(update.contains("if(!installed || !isTelemetryEnabled()) return;"),
            "onUpdate must bail out when telemetry is disabled");
        String schedule = methodBody(reporter, "private void scheduleAsyncUpload(){");
        check(schedule.contains("if(!installed || Vars.headless || !isTelemetryEnabled()) return;"),
            "async uploads must bail out when telemetry is disabled");
        String flush = methodBody(reporter, "private void flushSync(String source, long budgetMs){");
        check(flush.contains("!isTelemetryEnabled()"),
            "sync flush must bail out when telemetry is disabled");
        String pause = methodBody(reporter, "private void onAppPause(){");
        check(pause.contains("!isTelemetryEnabled()"),
            "pause flush must bail out when telemetry is disabled");
        String resume = methodBody(reporter, "private void onAppResume(){");
        check(resume.contains("!isTelemetryEnabled()"),
            "resume retry must bail out when telemetry is disabled");

        String feedback = methodBody(reporter, "void sendFeedback(String message, Cons<Boolean> callback){");
        check(!feedback.contains("isTelemetryEnabled"),
            "user-initiated feedback must still work when background telemetry is opted out");

        String taskRun = methodBody(reporter, "public void run(){");
        String compactRun = compact(taskRun);
        int abortAt = compactRun.indexOf(compact("if(shouldAbortUploadBatch(isTelemetryEnabled()))"));
        int postAt = compactRun.indexOf("postJson(");
        check(abortAt >= 0 && postAt >= 0 && abortAt < postAt,
            "each upload must re-check the runtime opt-out before sending");
        check(compactContains(taskRun, "releaseInFlight(uploads, index)"),
            "aborted upload batches must release their remaining in-flight markers");
    }

    /**
     * In the Neon aggregate, embedded LogicSugar must never install its own reporter; Neon's
     * mod_* reporter owns telemetry, and LogicSugar's standalone opt-out/toggle stays out of the
     * bundled settings page while its bundle keys remain present for parity.
     */
    private static void embeddedLogicSugarContract(Path root) throws IOException{
        String mod = read(root.resolve("src/main/java/logicsugar/LogicSugarMod.java"));
        String init = methodBody(mod, "public void init(){");
        int guard = init.indexOf("if(bekBundled) return;");
        int install = init.indexOf("PostHogReporter.install()");
        check(guard >= 0 && install >= 0 && guard < install,
            "embedded LogicSugar must skip installing its reporter when bundled");

        String reporter = read(root.resolve("src/main/java/logicsugar/PostHogReporter.java"));
        String load = methodBody(reporter, "private void onClientLoad(){");
        check(load.contains("LogicSugarMod.bekBundled"),
            "embedded LogicSugar reporter must defensively skip installation when bundled");
        check(reporter.contains("keyTelemetryEnabled = \"logicsugar-telemetry-enabled\""),
            "embedded LogicSugar telemetry opt-out key must be preserved");
        check(load.contains("Core.settings.defaults(keyTelemetryEnabled, true)")
                && load.contains("if(!isTelemetryEnabled())"),
            "embedded LogicSugar telemetry must default on and honor its standalone opt-out");

        String settings = read(root.resolve("src/main/java/logicsugar/LogicSugarSettings.java"));
        String settingsBuild = methodBody(settings,
            "private static void build(SettingsMenuDialog.SettingsTable table, boolean includeJumpLines)");
        check(settingsBuild.contains("if(!LogicSugarMod.bekBundled)")
                && settingsBuild.contains("addTelemetryPref(table)"),
            "LogicSugar telemetry toggle must be standalone-only");
        check(!methodBody(mod, "public void bekBuildSettings(").contains("keyTelemetryEnabled"),
            "bundled Neon LogicSugar settings must not duplicate the standalone telemetry toggle");

        String embeddedUpdate = methodBody(reporter, "private void onUpdate(){");
        check(compactContains(embeddedUpdate, "shouldEnterInactiveTransition(lastTickNanos, activeNanos)")
                && compactContains(embeddedUpdate, "rollActiveForExitLocked()"),
            "embedded LogicSugar must use the one-shot leave-play transition that discards sub-second remainder");
        String embeddedResume = methodBody(reporter, "private void onAppResume(){");
        check(compactContains(embeddedResume, "shouldRetryFailedUploadLocked(lastUploadFailed,"),
            "embedded LogicSugar app resume must be failure-gated like Neon");
        String embeddedTaskRun = methodBody(reporter, "public void run(){");
        String compactEmbeddedRun = compact(embeddedTaskRun);
        int embeddedAbortAt = compactEmbeddedRun.indexOf(compact("if(!isTelemetryEnabled())"));
        int embeddedSendAt = compactEmbeddedRun.indexOf("sendJson(");
        check(embeddedAbortAt >= 0 && embeddedSendAt >= 0 && embeddedAbortAt < embeddedSendAt,
            "embedded LogicSugar upload task must re-check the runtime opt-out before each upload");
        check(compactContains(embeddedTaskRun, "releaseInFlight(uploads, index)"),
            "embedded LogicSugar aborted batches must release remaining in-flight markers");

        String host = read(root.resolve("src/main/java/bektools/BekToolsMod.java"));
        int markBundledAt = host.indexOf("markBundled(moduleLogicSugar, () -> LogicSugarMod.bekBundled = true)");
        int initAt = host.indexOf("logicSugar = initializeModule(moduleLogicSugar");
        check(markBundledAt >= 0 && initAt >= 0 && markBundledAt < initAt,
            "Neon must set LogicSugarMod.bekBundled before constructing/initializing embedded LogicSugar");

        String[] telemetryKeys = {
            "setting.logicsugar-telemetry-enabled.name",
            "setting.logicsugar-telemetry-enabled.description"
        };
        for(String bundle : new String[]{"bundle.properties", "bundle_zh_CN.properties", "bundle_zh_TW.properties"}){
            String text = read(root.resolve("src/main/resources/bundles").resolve(bundle));
            for(String key : telemetryKeys){
                check(text.contains(key + "="), bundle + " is missing " + key);
            }
            if("bundle.properties".equals(bundle)){
                check(text.contains("turning it back on takes effect after a game restart"),
                    "embedded English telemetry description must document restart-to-enable");
            }
        }
    }

    private static String methodBody(String source, String signature){
        int start = source.indexOf(signature);
        check(start >= 0, "missing source signature: " + signature);
        int brace = source.indexOf('{', start);
        check(brace >= 0, "missing body for: " + signature);
        int depth = 0;
        for(int i = brace; i < source.length(); i++){
            char c = source.charAt(i);
            if(c == '{') depth++;
            if(c == '}' && --depth == 0){
                return source.substring(brace, i + 1);
            }
        }
        throw new AssertionError("unclosed body for: " + signature);
    }

    private static String read(Path path) throws IOException{
        check(Files.isRegularFile(path), "missing source file: " + path);
        return Files.readString(path, StandardCharsets.UTF_8);
    }

    /** Whitespace-independent source nail so formatting/wrapping cannot break the contract. */
    private static String compact(String source){
        return source == null ? "" : source.replaceAll("\\s+", "");
    }

    private static boolean compactContains(String source, String needle){
        return compact(source).contains(compact(needle));
    }

    private static void require(String json, String needle, String what){
        check(json.contains(needle), what + " missing from " + json);
    }

    private static void check(boolean condition, String message){
        if(!condition) throw new AssertionError(message);
    }
}
