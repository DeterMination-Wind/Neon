package modupdater.features;

public final class VersionUtil{
    private VersionUtil(){
    }

    public static String normalizeVersion(String raw){
        if(raw == null) return "";
        String v = raw.trim();
        if(!v.isEmpty() && (v.charAt(0) == 'v' || v.charAt(0) == 'V')){
            v = v.substring(1).trim();
        }
        return v;
    }

    /**
     * Compares two version strings by their unsigned decimal numeric segments without regex or
     * integer-overflow drops. Arbitrary-length digit runs are compared by mathematical value,
     * with missing trailing segments treated as 0.
     */
    public static int compareVersions(String a, String b){
        int lenA = a == null ? 0 : a.length();
        int lenB = b == null ? 0 : b.length();
        int idxA = 0;
        int idxB = 0;

        while(true){
            while(idxA < lenA && !isAsciiDigit(a.charAt(idxA))) idxA++;
            while(idxB < lenB && !isAsciiDigit(b.charAt(idxB))) idxB++;

            boolean hasA = idxA < lenA;
            boolean hasB = idxB < lenB;
            if(!hasA && !hasB) return 0;

            int startA = idxA;
            if(hasA){
                while(idxA < lenA && isAsciiDigit(a.charAt(idxA))) idxA++;
            }
            int endA = idxA;

            int startB = idxB;
            if(hasB){
                while(idxB < lenB && isAsciiDigit(b.charAt(idxB))) idxB++;
            }
            int endB = idxB;

            int cmp = compareUnsignedDigits(a, startA, endA, b, startB, endB);
            if(cmp != 0) return cmp;
        }
    }

    public static int[] parseVersionParts(String v){
        if(v == null || v.isEmpty()) return new int[0];
        int len = v.length();
        int count = 0;
        int i = 0;
        while(i < len){
            while(i < len && !isAsciiDigit(v.charAt(i))) i++;
            if(i >= len) break;
            count++;
            while(i < len && isAsciiDigit(v.charAt(i))) i++;
        }
        if(count == 0) return new int[0];

        int[] out = new int[count];
        int pos = 0;
        i = 0;
        while(i < len){
            while(i < len && !isAsciiDigit(v.charAt(i))) i++;
            if(i >= len) break;
            long val = 0;
            while(i < len && isAsciiDigit(v.charAt(i))){
                int d = v.charAt(i++) - '0';
                if(val < Integer.MAX_VALUE){
                    val = val * 10L + d;
                    if(val > Integer.MAX_VALUE) val = Integer.MAX_VALUE;
                }
            }
            out[pos++] = (int)val;
        }
        return out;
    }

    private static int compareUnsignedDigits(String a, int startA, int endA, String b, int startB, int endB){
        while(startA < endA && a.charAt(startA) == '0') startA++;
        while(startB < endB && b.charAt(startB) == '0') startB++;

        int digitsA = endA - startA;
        int digitsB = endB - startB;
        if(digitsA != digitsB) return Integer.compare(digitsA, digitsB);

        for(int k = 0; k < digitsA; k++){
            char ca = a.charAt(startA + k);
            char cb = b.charAt(startB + k);
            if(ca != cb) return Character.compare(ca, cb);
        }
        return 0;
    }

    private static boolean isAsciiDigit(char c){
        return c >= '0' && c <= '9';
    }
}
