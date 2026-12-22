package local.weixindigest;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Single source of truth for unified single-root directory layout across LAN & WebDAV sync:
 *   <Root>/
 *     ├── 日报/        (Notification Daily Digest Markdown)
 *     ├── 语音日记/    (Voice Diary, Topic Summaries & Skill Cards Markdown)
 *     ├── 随身相机/    (Wearable Camera JPEGs: YYYY-MM/YYYY-MM-DD/<file>.jpg)
 *     └── 随手拍/      (Optional Photo Note & Meal JPEGs: YYYY-MM/YYYY-MM-DD/<file>.jpg)
 */
public final class SyncPathResolver {
    public static final String CAT_DAILY = "通知日记";
    public static final String CAT_VOICE = "语音日记";
    public static final String CAT_VOICE_CALL = "知识通话";
    public static final String CAT_CAMERA = "随身相机";
    public static final String CAT_SNAPSHOT = "随手拍";

    private static final String DEFAULT_LAN_ROOT = "raw/sources";
    private static final String[] LEGACY_LEAF_SUFFIXES = new String[]{
            "/日迹日报", "/日报", "/通知日记", "/语音日记", "/知识通话", "/随身相机", "/随手拍", "/vision"
    };

    private SyncPathResolver() {}

    /**
     * Normalizes the user's configured LAN root directory.
     * Empty -> "raw/sources". Legacy leaf names like "raw/sources/日迹日报" are stripped back
     * to their parent root ("raw/sources") so all 4 category folders live cleanly as siblings.
     */
    public static String normalizeLanRoot(String rawTargetDir) {
        if (rawTargetDir == null) return DEFAULT_LAN_ROOT;
        String s = rawTargetDir.trim().replace('\\', '/');
        while (s.startsWith("/")) s = s.substring(1);
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        if (s.isEmpty()) return DEFAULT_LAN_ROOT;

        for (String suf : LEGACY_LEAF_SUFFIXES) {
            if (s.endsWith(suf)) {
                s = s.substring(0, s.length() - suf.length());
                while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
                return s.isEmpty() ? DEFAULT_LAN_ROOT : s;
            }
            String bare = suf.substring(1);
            if (s.equals(bare)) {
                return DEFAULT_LAN_ROOT;
            }
        }
        return s;
    }

    /**
     * Resolves the full LAN targetSubdir for Markdown sync endpoints (lan-sync/daily):
     * e.g., "raw/sources/日报", "raw/sources/语音日记", or "<customRoot>/语音日记".
     */
    public static String resolveLanCategoryDir(String rawTargetDir, String category) {
        String root = normalizeLanRoot(rawTargetDir);
        return root + "/" + category;
    }

    /**
     * Resolves the relative subdir for /api/v1/projects/current/sources/upload (which is already
     * rooted at raw/sources/), including YYYY-MM/YYYY-MM-DD stratification for media files:
     * e.g., "随身相机/2026-12/2026-12-16" or "<customRoot>/随手拍/2026-12/2026-12-16".
     */
    public static String resolveLanSourcesSubdir(String rawTargetDir, String category, String day) {
        String root = normalizeLanRoot(rawTargetDir);
        String prefix = "";
        if (DEFAULT_LAN_ROOT.equals(root)) {
            prefix = "";
        } else if (root.startsWith(DEFAULT_LAN_ROOT + "/")) {
            prefix = root.substring((DEFAULT_LAN_ROOT + "/").length()) + "/";
        } else {
            prefix = root + "/";
        }
        String safeDay = (day == null || day.trim().isEmpty()) ? "unsynced" : day.trim();
        String ym = yearMonthOf(safeDay);
        if ("unsynced".equals(safeDay) || ym.isEmpty()) {
            return prefix + category + "/" + safeDay;
        }
        return prefix + category + "/" + ym + "/" + safeDay;
    }

    /**
     * Resolves the WebDAV category directory URL under the user's single mounted WebDAV root.
     */
    public static String resolveWebDavCategoryUrl(String rawRootUrl, String category) {
        if (rawRootUrl == null) return "";
        String base = rawRootUrl.trim();
        if (base.isEmpty()) return "";
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);

        // Avoid double-nesting if user's URL already ends with a legacy category segment
        String[] legacyRaw = new String[]{"/日迹日报", "/日报", "/通知日记", "/语音日记", "/知识通话", "/随身相机", "/随手拍"};
        for (String seg : legacyRaw) {
            String encSeg = "/" + encodeSegment(seg.substring(1));
            if (base.endsWith(seg)) {
                base = base.substring(0, base.length() - seg.length());
                break;
            } else if (base.endsWith(encSeg)) {
                base = base.substring(0, base.length() - encSeg.length());
                break;
            }
        }
        return base + "/" + encodeSegment(category) + "/";
    }

    /**
     * Subdirectory chain under WebDAV root for media files: [category, YYYY-MM, YYYY-MM-DD].
     */
    public static String[] buildWebDavMediaSubdirs(String category, String day) {
        String safeDay = (day == null || day.trim().isEmpty()) ? "unsynced" : day.trim();
        String ym = yearMonthOf(safeDay);
        if ("unsynced".equals(safeDay) || ym.isEmpty()) {
            return new String[]{category, safeDay};
        }
        return new String[]{category, ym, safeDay};
    }

    public static String yearMonthOf(String day) {
        if (day != null && day.length() >= 7 && day.charAt(4) == '-') {
            return day.substring(0, 7);
        }
        return "";
    }

    private static String encodeSegment(String s) {
        try {
            return URLEncoder.encode(s, StandardCharsets.UTF_8.name()).replace("+", "%20");
        } catch (Exception e) {
            return s;
        }
    }
}
