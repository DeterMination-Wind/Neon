package modupdater.features;

import bektools.update.VersionNumbers;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class VersionUtil{
    private static final Pattern numberPattern = Pattern.compile("\\d+");

    private static final Pattern stable = Pattern.compile("(?i)N([0-9]+)");
    private static final Pattern beta = Pattern.compile("(?i)B([0-9]+)\\.([0-9]+)");
    private static final Pattern legacy = Pattern.compile("([0-9]+)\\.([0-9]+)\\.([0-9]+)(?:[-+].*)?");

    // Only Neon encodes the release label in the descriptor. Other mods use their own schemes.
    static int compareForRepo(String repo, String a, String b){
        if(!"DeterMination-Wind/Neon".equalsIgnoreCase(repo)) return compareVersions(a, b);
        long left = neonCode(a), right = neonCode(b);
        // Keep unsupported tags below valid versions, even in mixed lists. Pairwise fallback
        // between a label and an unrecognised tag can break comparator transitivity.
        return left == -1 && right == -1 ? compareVersions(a, b) : Long.compare(left, right);
    }

    /** Mirrors tools/neon_version.py for codes representable as a nonnegative long. */
    private static long neonCode(String raw){
        String value = normalizeVersion(raw);
        try{
            if(numberPattern.matcher(value).matches()) return Long.parseLong(value);
            Matcher label = stable.matcher(value);
            if(label.matches()) return Math.multiplyExact(Long.parseLong(label.group(1)), 10000L);
            label = beta.matcher(value);
            if(label.matches()){
                long build = Long.parseLong(label.group(2));
                if(build < 1 || build > 9999) return -1;
                return Math.addExact(Math.multiplyExact(Long.parseLong(label.group(1)), 10000L), build);
            }
            label = legacy.matcher(value);
            if(label.matches()){
                long major = Math.multiplyExact(Long.parseLong(label.group(1)), 10000L);
                long minor = Math.multiplyExact(Long.parseLong(label.group(2)), 100L);
                return Math.addExact(Math.addExact(major, minor), Long.parseLong(label.group(3)));
            }
        }catch(NumberFormatException | ArithmeticException overflow){
            return -1;
        }
        return -1;
    }

    private VersionUtil(){
    }

    public static String normalizeVersion(String raw){
        return VersionNumbers.normalizeVersion(raw);
    }

    public static int compareVersions(String a, String b){
        return VersionNumbers.compareVersions(a, b);
    }

    public static int[] parseVersionParts(String version){
        return VersionNumbers.parseVersionParts(version);
    }
}
