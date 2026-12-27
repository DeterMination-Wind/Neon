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
        timeAndPendingState();
        sourceContract(root);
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

        String mod = read(root.resolve("src/main/java/bektools/BekToolsMod.java"));
        check(mod.contains("addSubmodState(states, \"LogicSugar\", moduleLogicSugar, logicSugar != null, logicSugar != null)"),
            "the LogicSugar submod snapshot flag must reflect whether the module is loaded");
    }

    private static String read(Path path) throws IOException{
        check(Files.isRegularFile(path), "missing source file: " + path);
        return Files.readString(path, StandardCharsets.UTF_8);
    }

    private static void require(String json, String needle, String what){
        check(json.contains(needle), what + " missing from " + json);
    }

    private static void check(boolean condition, String message){
        if(!condition) throw new AssertionError(message);
    }
}
