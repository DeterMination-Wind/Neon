package bektools;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;

/**
 * Neon feedback contract: the Neon settings feedback button opens an in-app dialog (instead of
 * jumping to a QQ group), the dialog submits one {@code mod_feedback} PostHog event, and its
 * bundle keys exist in both the Neon-local source bundles and the merged runtime bundles.
 *
 * <p>No HTTP request is made here. The wire shape is pinned as text so a rename cannot silently
 * break the Neon feedback query; country is enriched by PostHog from the request IP and therefore
 * must never appear in our payload.</p>
 */
public final class NeonFeedbackTest{
    private static final String[] feedbackKeys = {
        "bektools.feedback",
        "bektools.feedback.title",
        "bektools.feedback.hint",
        "bektools.feedback.placeholder",
        "bektools.feedback.privacy",
        "bektools.feedback.send",
        "bektools.feedback.sending",
        "bektools.feedback.sent",
        "bektools.feedback.failed",
        "bektools.feedback.empty"
    };

    public static void main(String[] args) throws IOException{
        Path root = args.length > 0 ? Paths.get(args[0]) : Paths.get(".").toAbsolutePath().normalize();
        escaping();
        idHashing();
        payloadContract();
        bundleContract(root);
        sourceContract(root);
        System.out.println("NeonFeedbackTest: all checks passed");
    }

    private static void escaping(){
        check("plain".equals(PostHogUsageReporter.escapeJson("plain")), "plain text must pass through");
        check("a\\\"b".equals(PostHogUsageReporter.escapeJson("a\"b")), "quotes must be escaped");
        check("a\\\\b".equals(PostHogUsageReporter.escapeJson("a\\b")), "backslashes must be escaped");
        check("a\\nb\\tc\\rd".equals(PostHogUsageReporter.escapeJson("a\nb\tc\rd")),
            "control characters must use JSON escapes");
        check("\\u0001".equals(PostHogUsageReporter.escapeJson("\u0001")),
            "other control characters must use \\u escapes");
        check("中文反馈".equals(PostHogUsageReporter.escapeJson("中文反馈")),
            "non-ASCII text must stay readable UTF-8, not be escaped");
        check("".equals(PostHogUsageReporter.escapeJson(null)), "null must become an empty string");
    }

    private static void idHashing(){
        String expected = "sha256:b28f21b0bdbd3fab882a57f606ca6cc3a3d066f66cecc31af2c65c96748e7bad";
        check(expected.equals(PostHogUsageReporter.hashId("fz1DETuNXJI=")),
            "known Mindustry UUID must map to its lowercase SHA-256 digest");
        check(expected.equals(PostHogUsageReporter.hashId("  fz1DETuNXJI=  ")),
            "surrounding whitespace must not change the digest");
        check(expected.equals(PostHogUsageReporter.hashId(expected)),
            "an already hashed id must pass through unchanged");
        check("".equals(PostHogUsageReporter.hashId("")), "empty ids stay empty");
        check(PostHogUsageReporter.hashId("A").startsWith("sha256:"),
            "generated ids must carry the sha256: prefix so they are never hashed twice");
        check(!PostHogUsageReporter.hashId("A").contains("A"),
            "the raw identifier must not survive inside the digest");
    }

    private static void payloadContract(){
        Map<String, Boolean> submods = new LinkedHashMap<>();
        submods.put("LogicSugar", true);
        submods.put("Smart Placement", false);
        String message = "第一行\n第二行 \"quoted\" \\ tail";
        String json = PostHogUsageReporter.feedbackPayload("player-2", "name", "160.1", "200013",
            message, "2026-12-27T12:00:00Z", "zh_CN", "desktop", submods);

        require(json, "\"event\":\"mod_feedback\"", "feedback event name");
        require(json, "\"distinct_id\":\"player-2\"", "feedback distinct id");
        require(json, "\"timestamp\":\"2026-12-27T12:00:00Z\"", "timestamp");
        require(json, "\"message\":\"第一行\\n第二行 \\\"quoted\\\" \\\\ tail\"",
            "feedback text must be JSON escaped");
        require(json, "\"player_id\":\"player-2\"", "player id property");
        require(json, "\"player_name\":\"name\"", "player name property");
        require(json, "\"game_version\":\"160.1\"", "game version property");
        require(json, "\"mod_version\":\"200013\"", "Neon version must stay a JSON string");
        require(json, "\"locale\":\"zh_CN\"", "locale property");
        require(json, "\"platform\":\"desktop\"", "platform property");
        require(json, "\"submods\":{\"LogicSugar\":true,\"Smart Placement\":false}",
            "bundled-module snapshot");
        check(!json.contains("\"usage_minutes\""), "feedback is not a usage event");
        check(!json.contains("$geoip"), "country must be left to PostHog ingestion, not sent by the mod");
    }

    private static void bundleContract(Path root) throws IOException{
        checkFeedbackBundles(root.resolve("tools/bektools-bundles"), "Neon-local");
        checkFeedbackBundles(root.resolve("src/main/resources/bundles"), "merged");
    }

    private static void checkFeedbackBundles(Path dir, String label) throws IOException{
        for(String name : new String[]{"bundle.properties", "bundle_zh_CN.properties", "bundle_zh_TW.properties"}){
            Properties bundle = load(dir.resolve(name));
            for(String key : feedbackKeys){
                check(bundle.getProperty(key) != null && !bundle.getProperty(key).trim().isEmpty(),
                    label + " " + name + " is missing " + key);
            }
        }
    }

    private static void sourceContract(Path root) throws IOException{
        String mod = read(root.resolve("src/main/java/bektools/BekToolsMod.java"));
        String openFeedback = methodBody(mod, "private void openFeedback()");
        check(openFeedback.contains("new NeonFeedbackDialog("),
            "Neon's feedback action must open NeonFeedbackDialog");
        check(openFeedback.contains("postHogUsageReporter::sendFeedback"),
            "NeonFeedbackDialog must submit through PostHogUsageReporter.sendFeedback");
        check(!openFeedback.contains("openURI"),
            "Neon's feedback action must not jump to an external URL");
        check(!mod.contains("qm.qq.com") && !mod.contains("discord.com/channels/391020510269669376"),
            "BekToolsMod must not keep the old QQ/Discord feedback jump URLs");

        String dialog = read(root.resolve("src/main/java/bektools/ui/NeonFeedbackDialog.java"));
        check(dialog.contains("extends Dialog"), "NeonFeedbackDialog must be a Dialog");
        check(dialog.contains("@bektools.feedback.title"), "dialog title key");
        check(dialog.contains("@bektools.feedback.send"), "send button key");
        check(dialog.contains("@bektools.feedback.sent"), "success toast key");
        check(dialog.contains("@bektools.feedback.failed"), "failure status key");
        check(dialog.contains("@bektools.feedback.empty"), "empty-message status key");
        check(dialog.contains("maxLength = 2000"), "feedback message length limit");

        String reporter = read(root.resolve("src/main/java/bektools/PostHogUsageReporter.java"));
        check(reporter.contains("void sendFeedback(String message, Cons<Boolean> callback)"),
            "PostHogUsageReporter must expose sendFeedback");
        check(reporter.contains("static final String eventFeedback = \"mod_feedback\""),
            "feedback event name must be mod_feedback");

        String overview = read(root.resolve("src/main/java/bektools/ui/NeonOverviewPane.java"));
        check(overview.contains("context::openFeedback"), "overview footer feedback button must stay wired");
        String workbench = read(root.resolve("src/main/java/bektools/ui/NeonSettingsWorkbench.java"));
        check(workbench.contains("context::openFeedback"), "workbench feedback tile must stay wired");
    }

    private static String methodBody(String source, String signature){
        int start = source.indexOf(signature);
        check(start >= 0, "missing method: " + signature);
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
        throw new AssertionError("unclosed method body: " + signature);
    }

    private static String read(Path path) throws IOException{
        check(Files.isRegularFile(path), "missing source file: " + path);
        return Files.readString(path, StandardCharsets.UTF_8);
    }

    private static Properties load(Path path) throws IOException{
        Properties properties = new Properties();
        try(Reader reader = new InputStreamReader(Files.newInputStream(path), StandardCharsets.UTF_8)){
            properties.load(reader);
        }
        return properties;
    }

    private static void require(String json, String needle, String what){
        check(json.contains(needle), what + " missing from " + json);
    }

    private static void check(boolean condition, String message){
        if(!condition) throw new AssertionError(message);
    }
}
