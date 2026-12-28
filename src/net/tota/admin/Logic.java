package net.tota.admin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.LinkedHashMap;

/** Pure logic: Arabic-normalized search and sequential IP suggestion. No Android deps. */
final class Logic {
    private Logic() {}

    /** Normalize Arabic text for search: unify alef/ya/ta-marbuta, strip diacritics/tatweel. */
    static String normalize(String s) {
        if (s == null) return "";
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch >= 0x064B && ch <= 0x0652) continue; // harakat
            if (ch == 0x0670 || ch == 0x0640) continue; // superscript alef, tatweel
            switch (ch) {
                case 'إ': case 'أ': case 'آ': case 'ٱ': ch = 'ا'; break;
                case 'ى': case 'ئ': ch = 'ي'; break;
                case 'ؤ': ch = 'و'; break;
                case 'ة': ch = 'ه'; break;
                case '٠': case '١': case '٢': case '٣': case '٤':
                case '٥': case '٦': case '٧': case '٨': case '٩':
                    ch = (char) ('0' + (ch - '٠')); break;
                default: break;
            }
            out.append(ch);
        }
        return out.toString().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
    }

    /** Multi-word partial search: every query token must appear in the normalized haystack. */
    static boolean matches(String haystack, String query) {
        String q = normalize(query);
        if (q.isEmpty()) return true;
        String hay = normalize(haystack);
        for (String token : q.split(" ")) {
            if (!token.isEmpty() && !hay.contains(token)) return false;
        }
        return true;
    }

    static boolean samePlace(String a, String b) {
        String na = normalize(a), nb = normalize(b);
        if (na.isEmpty() || nb.isEmpty()) return false;
        return na.equals(nb) || na.contains(nb) || nb.contains(na);
    }

    static final class IpSuggestion {
        String ip;          // suggested IP or null
        String basedOnIp;   // highest IP in the chosen range for the same address
        String range;       // e.g. 10.100.9
        boolean nextRange;  // true when the original range was full
        String note;
    }

    /**
     * Suggest the next sequential IP.
     * @param sameAddressIps IPs of existing customers with the same address/station (preferred field first)
     * @param allUsedIps     every IP used anywhere in the database
     */
    static IpSuggestion suggestNextIp(List<String> sameAddressIps, Set<String> allUsedIps) {
        IpSuggestion s = new IpSuggestion();
        Map<String, Integer> countByRange = new HashMap<>();
        Map<String, Integer> maxByRange = new HashMap<>();
        for (String ip : sameAddressIps) {
            if (!validIp(ip)) continue;
            String range = ip.substring(0, ip.lastIndexOf('.'));
            int last = Integer.parseInt(ip.substring(ip.lastIndexOf('.') + 1));
            if (last <= 0 || last >= 255) continue;
            Integer c = countByRange.get(range);
            countByRange.put(range, c == null ? 1 : c + 1);
            Integer m = maxByRange.get(range);
            if (m == null || last > m) maxByRange.put(range, last);
        }
        if (countByRange.isEmpty()) {
            s.note = "لا يوجد عميل سابق بنفس العنوان، أدخل IP يدويًا أو اختر عنوانًا/محطة موجودة.";
            return s;
        }
        // Dominant range: most customers; tie-break by highest last octet.
        String best = null;
        for (Map.Entry<String, Integer> e : countByRange.entrySet()) {
            if (best == null
                    || e.getValue() > countByRange.get(best)
                    || (e.getValue().equals(countByRange.get(best))
                        && maxByRange.get(e.getKey()) > maxByRange.get(best))) {
                best = e.getKey();
            }
        }
        s.range = best;
        int max = maxByRange.get(best);
        s.basedOnIp = best + "." + max;
        int candidate = max + 1;
        while (candidate <= 254 && allUsedIps.contains(best + "." + candidate)) candidate++;
        if (candidate <= 254) {
            s.ip = best + "." + candidate;
            s.note = "أعلى IP مستخدم لنفس العنوان: " + s.basedOnIp + " ← المقترح التالي: " + s.ip;
            return s;
        }
        // Range full: propose the next /24 range starting at .2, skipping used IPs.
        String[] p = best.split("\\.");
        int third = Integer.parseInt(p[2]);
        for (int t = third + 1; t <= 254; t++) {
            String range = p[0] + "." + p[1] + "." + t;
            int c = 2;
            while (c <= 254 && allUsedIps.contains(range + "." + c)) c++;
            if (c <= 254) {
                s.ip = range + "." + c;
                s.nextRange = true;
                s.note = "رينج " + best + " اكتمل حتى .254، فالمقترح من الرينج التالي: " + s.ip
                        + " — راجع الرينج قبل الحفظ.";
                return s;
            }
        }
        s.note = "الرينج " + best + " والرينجات التالية ممتلئة، أدخل IP يدويًا.";
        return s;
    }

    static boolean validIp(String ip) {
        if (ip == null) return false;
        String[] p = ip.split("\\.");
        if (p.length != 4) return false;
        for (String part : p) {
            if (part.isEmpty() || part.length() > 3) return false;
            for (char ch : part.toCharArray()) if (!Character.isDigit(ch)) return false;
            if (Integer.parseInt(part) > 255) return false;
            if (part.length() > 1 && part.charAt(0) == '0') return false;
        }
        return true;
    }

    // ---------------- Sequential broadband username (tota / MAN) ----------------

    static final class UsernameSuggestion {
        String username;    // suggested username, e.g. tota275 or MAN116
        String prefix;      // canonical prefix as written: tota or MAN
        long lastSerial;    // highest existing serial for the prefix (0 when none)
        boolean hasExisting;
        String note;
    }

    private static String canonicalPrefix(String prefix) {
        if (prefix == null) return null;
        String p = prefix.trim().toLowerCase(Locale.ROOT);
        if (p.equals("tota")) return "tota";
        if (p.equals("man")) return "MAN";
        return null;
    }

    /** Convert Arabic-Indic digits to ASCII so serials parse uniformly. */
    private static String asciiDigits(String s) {
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch >= '٠' && ch <= '٩') ch = (char) ('0' + (ch - '٠'));
            else if (ch >= '۰' && ch <= '۹') ch = (char) ('0' + (ch - '۰'));
            out.append(ch);
        }
        return out.toString();
    }

    /**
     * Parse a username of the form prefix + optional separator + serial,
     * case-insensitively, ignoring surrounding spaces.
     * Returns {writtenPrefix, separator, digitText} or null when it does not match
     * the requested prefix (or any known prefix when prefix is null).
     */
    static String[] parseSerialUsername(String username, String prefix) {
        if (username == null) return null;
        String v = asciiDigits(username.trim());
        String lower = v.toLowerCase(Locale.ROOT);
        String[] known = {"tota", "man"};
        for (String k : known) {
            if (prefix != null && !k.equals(prefix.trim().toLowerCase(Locale.ROOT))) continue;
            if (!lower.startsWith(k)) continue;
            String rest = v.substring(k.length());
            int i = 0;
            while (i < rest.length() && !Character.isDigit(rest.charAt(i))) {
                char ch = rest.charAt(i);
                if (Character.isLetter(ch)) return null; // e.g. total5 / manager1
                i++;
            }
            if (i >= rest.length()) return null; // prefix with no serial
            String digits = rest.substring(i);
            for (int j = 0; j < digits.length(); j++) {
                if (!Character.isDigit(digits.charAt(j))) return null;
            }
            if (digits.length() > 12) return null;
            return new String[]{v.substring(0, k.length()), rest.substring(0, i), digits};
        }
        return null;
    }

    /** Normalized form for duplicate checks: trimmed, ASCII digits, lower-case. */
    static String normalizeUsername(String username) {
        if (username == null) return "";
        return asciiDigits(username.trim()).toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
    }

    /**
     * True when candidate duplicates an existing username: exact normalized match,
     * or same tota/MAN prefix and serial in a different written form.
     */
    static boolean usernameTaken(List<String> existingUsernames, String candidate) {
        String cand = normalizeUsername(candidate);
        if (cand.isEmpty()) return false;
        String[] candParsed = parseSerialUsername(candidate, null);
        for (String existing : existingUsernames) {
            if (cand.equals(normalizeUsername(existing))) return true;
            if (candParsed != null) {
                String[] p = parseSerialUsername(existing,
                        candParsed[0].toLowerCase(Locale.ROOT));
                if (p != null && Long.parseLong(p[2]) == Long.parseLong(candParsed[2])) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Suggest the next sequential username for prefix tota or MAN:
     * highest existing serial for that prefix (case-insensitive, any separator
     * or leading-zero style) + 1, skipping anything already taken.
     * Written style follows the dominant existing form; with no history it is
     * tota1 / MAN1. Gaps in the sequence are not reused.
     */
    static UsernameSuggestion suggestNextUsername(List<String> existingUsernames, String prefix) {
        UsernameSuggestion s = new UsernameSuggestion();
        s.prefix = canonicalPrefix(prefix);
        if (s.prefix == null) {
            s.note = "اختر بادئة tota أو MAN أولًا.";
            return s;
        }
        long max = 0;
        Map<String, Integer> caseForms = new HashMap<>();
        Map<String, Integer> separators = new HashMap<>();
        Map<Integer, Integer> widths = new HashMap<>();
        int matched = 0;
        int leadingZeros = 0;
        for (String existing : existingUsernames) {
            String[] p = parseSerialUsername(existing, s.prefix);
            if (p == null) continue;
            matched++;
            long serial = Long.parseLong(p[2]);
            if (serial > max) max = serial;
            Integer c = caseForms.get(p[0]);
            caseForms.put(p[0], c == null ? 1 : c + 1);
            Integer sep = separators.get(p[1]);
            separators.put(p[1], sep == null ? 1 : sep + 1);
            Integer w = widths.get(p[2].length());
            widths.put(p[2].length(), w == null ? 1 : w + 1);
            if (p[2].length() > 1 && p[2].charAt(0) == '0') leadingZeros++;
        }
        s.hasExisting = matched > 0;
        s.lastSerial = max;

        // Dominant written form; ties keep the canonical tota / MAN spelling.
        String writtenPrefix = s.prefix;
        Integer canonicalCount = caseForms.get(s.prefix);
        int bestCase = canonicalCount == null ? 0 : canonicalCount;
        for (Map.Entry<String, Integer> e : caseForms.entrySet()) {
            if (e.getValue() > bestCase) { bestCase = e.getValue(); writtenPrefix = e.getKey(); }
        }
        String separator = "";
        int bestSep = 0;
        for (Map.Entry<String, Integer> e : separators.entrySet()) {
            if (e.getValue() > bestSep) { bestSep = e.getValue(); separator = e.getKey(); }
        }
        // Keep zero-padding only when it is the established style:
        // a dominant fixed width with leading zeros actually in use.
        int padWidth = 0;
        if (matched > 0 && leadingZeros * 2 >= matched) {
            int bestWidth = 0, bestWidthCount = 0;
            for (Map.Entry<Integer, Integer> e : widths.entrySet()) {
                if (e.getValue() > bestWidthCount) {
                    bestWidthCount = e.getValue();
                    bestWidth = e.getKey();
                }
            }
            if (bestWidthCount * 10 >= matched * 7) padWidth = bestWidth;
        }

        long candidate = max + 1;
        while (true) {
            String digits = String.valueOf(candidate);
            while (digits.length() < padWidth) digits = "0" + digits;
            String username = writtenPrefix + separator + digits;
            if (!usernameTaken(existingUsernames, username)) {
                s.username = username;
                break;
            }
            candidate++;
        }
        s.note = s.hasExisting
                ? "آخر مسلسل مستخدم للبادئة " + s.prefix + " هو " + max
                        + " ← اليوزر المقترح: " + s.username
                : "لا يوجد يوزر سابق بالبادئة " + s.prefix
                        + "، فالمقترح يبدأ من: " + s.username;
        return s;
    }

    static List<String> distinctSorted(List<String> values) {
        List<String> out = new ArrayList<>();
        for (String v : values) {
            if (v != null && !v.trim().isEmpty() && !out.contains(v.trim())) out.add(v.trim());
        }
        java.util.Collections.sort(out);
        return out;
    }

    // ---------------- Customer regions (العنوان) ----------------
    // Display names are kept exactly as written in Excel; only whitespace
    // variants are merged. Arabic normalization is for search only.

    static final class Region {
        String name;   // most frequent written form, exactly as in the data
        int count;
    }

    /** Whitespace-only cleanup: trim and collapse runs of spaces. No spelling changes. */
    static String cleanRegion(String s) {
        if (s == null) return "";
        return s.replaceAll("\\s+", " ").trim();
    }

    /** Same region when equal after whitespace cleanup only (ة/ه etc. stay distinct). */
    static boolean sameRegion(String a, String b) {
        String ca = cleanRegion(a), cb = cleanRegion(b);
        return !ca.isEmpty() && ca.equals(cb);
    }

    /** Exact place match with Arabic normalization (for IP suggestion), never substring. */
    static boolean samePlaceExact(String a, String b) {
        String na = normalize(a), nb = normalize(b);
        return !na.isEmpty() && na.equals(nb);
    }

    /**
     * Group customer addresses into regions. Whitespace variants of the same
     * written name merge under the most frequent form exactly as written;
     * different spellings (e.g. ة vs ه) remain separate regions.
     * Empty addresses form one group with name "". Sorted by count desc, then name.
     */
    static List<Region> groupRegions(List<String> addresses) {
        Map<String, Map<String, Integer>> variants = new LinkedHashMap<>();
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String raw : addresses) {
            String key = cleanRegion(raw);
            String written = raw == null ? "" : raw.trim();
            Integer c = counts.get(key);
            counts.put(key, c == null ? 1 : c + 1);
            Map<String, Integer> v = variants.get(key);
            if (v == null) { v = new LinkedHashMap<>(); variants.put(key, v); }
            Integer vc = v.get(written);
            v.put(written, vc == null ? 1 : vc + 1);
        }
        List<Region> out = new ArrayList<>();
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            Region r = new Region();
            r.count = e.getValue();
            if (e.getKey().isEmpty()) {
                r.name = "";
            } else {
                String best = e.getKey();
                Integer keyCount = variants.get(e.getKey()).get(e.getKey());
                int bestCount = keyCount == null ? 0 : keyCount;
                for (Map.Entry<String, Integer> v : variants.get(e.getKey()).entrySet()) {
                    if (v.getValue() > bestCount) { bestCount = v.getValue(); best = v.getKey(); }
                }
                r.name = best;
            }
            out.add(r);
        }
        out.sort((a, b) -> {
            if (a.name.isEmpty() != b.name.isEmpty()) return a.name.isEmpty() ? 1 : -1;
            int byCount = Integer.compare(b.count, a.count);
            return byCount != 0 ? byCount : a.name.compareTo(b.name);
        });
        return out;
    }
}
