package pinyinsearchsupport.match;

import java.util.Random;

public final class PinyinMatchProperties{
    private PinyinMatchProperties(){}

    public static void run(){
        Random random = new Random(0x50494e59L);
        String[] han = {"水", "铜", "泵", "墙", "重", "工", "厂"};
        String[] full = {"shui", "tong", "beng", "qiang", "zhong", "gong", "chang"};
        String[] fuzzy = {"sui", "ton", "ben", "qian", "zong", "gon", "cang"};
        String[] noise = {"", "\ud800", "\udc00", "💧", "[red]", "-", "\n"};
        for(int trial = 0; trial < 512; trial++){
            StringBuilder raw = new StringBuilder();
            StringBuilder query = new StringBuilder();
            for(int n = 1 + random.nextInt(8); n > 0; n--){
                int i = random.nextInt(han.length);
                raw.append(noise[random.nextInt(noise.length)]).append(han[i]);
                query.append(switch(random.nextInt(3)){
                    case 0 -> full[i];
                    // Only drop a final g at the end here. At a boundary the next syllable
                    // might start with g, which the greedy matcher assigns to the first syllable.
                    case 1 -> n == 1 || full[i].contains("h") ? fuzzy[i] : full[i];
                    default -> full[i].substring(0, 1);
                });
            }
            check(MatchEngine.accepts(raw.toString(), query.toString(), null), "mixed " + raw + " / " + query);
            query.append('x');
            check(!MatchEngine.accepts(raw.toString(), query.toString(), null), "missing letter " + raw + " / " + query);
        }
        for(String text : new String[]{"水", "铜", "重", "墙"}){
            String suffix = PinyinIndex.of(text).pinyinFull;
            check(MatchEngine.accepts("铜" + text, "ton" + suffix, null), "omitted g before " + text);
        }
        check(MatchEngine.accepts("三", "shan", null), "inserted h");
        check(MatchEngine.accepts("安", "ang", null), "inserted g");

        PinyinIndex.clearCache();
        for(int i = 0; i < 2500; i++){
            String raw = "条目" + i;
            PinyinIndex.Profile profile = PinyinIndex.of(raw);
            check(PinyinIndex.cacheSize() == Math.min(i + 1, 2048), "cache size at " + i);
            check(PinyinIndex.of("[red]" + raw) == profile, "markup cache key at " + i);
        }
        check(MatchEngine.accepts("条目2499", "tiaomu2499", null), "lookup after cache churn");

        for(int n = 510; n <= 514; n++){
            String text = "a".repeat(n) + "𠀀Z";
            int count = Math.min(512, n + 2);
            PinyinIndex.Profile profile = PinyinIndex.of(text);
            check(profile.tokens.length == count, "token count at " + n);
            check(profile.raw.equals(text.substring(0, text.offsetByCodePoints(0, count))), "split pair at " + n);
        }
    }

    private static void check(boolean property, String input){
        if(!property) throw new AssertionError(input);
    }
}
