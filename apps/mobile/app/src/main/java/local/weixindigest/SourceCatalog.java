package local.weixindigest;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

final class SourceCatalog {
    static final String SRC_WECHAT = "wechat";
    static final String SRC_QQ = "qq";
    static final String SRC_CCWORK = "ccwork";

    static final List<String> ALL_SOURCES = Collections.unmodifiableList(
            Arrays.asList(SRC_WECHAT, SRC_QQ, SRC_CCWORK));

    private static final Set<String> QQ_PACKAGES = new HashSet<String>(Arrays.asList(
            "com.tencent.mobileqq",
            "com.tencent.mobileqqi",
            "com.tencent.tim",
            "com.tencent.qqlite"
    ));

    private static final String[] CCWORK_PREFIXES = new String[]{
            "com.inspur.playwork",
            "com.inspur.ccwork",
            "com.inspur.cloudwork",
            "com.inspur.htime"
    };

    private static final String[] HEALTH_PREFIXES = new String[]{
            "com.hihonor.health",
            "com.honor.health",
            "com.hihonor.sporthealth"
    };

    private SourceCatalog() {}

    static String labelOf(String source) {
        if (SRC_WECHAT.equals(source)) return "微信";
        if (SRC_QQ.equals(source)) return "QQ";
        if (SRC_CCWORK.equals(source)) return "云上协同";
        return "其他";
    }

    static int colorOf(String source) {
        if (SRC_WECHAT.equals(source)) return 0xFF07C160;
        if (SRC_QQ.equals(source)) return 0xFF12B7F5;
        if (SRC_CCWORK.equals(source)) return 0xFF4F46E5;
        return 0xFF64748B;
    }

    static String classifyPackage(String pkg, String customCcworkPkgs) {
        if (pkg == null) return null;
        String trimmed = pkg.trim();
        if (trimmed.isEmpty()) return null;

        if ("com.tencent.mm".equals(trimmed)) {
            return SRC_WECHAT;
        }
        if (QQ_PACKAGES.contains(trimmed)) {
            return SRC_QQ;
        }

        String lower = trimmed.toLowerCase(Locale.ROOT);
        for (String prefix : CCWORK_PREFIXES) {
            if (lower.startsWith(prefix)) {
                return SRC_CCWORK;
            }
        }
        if (matchesCustomToken(trimmed, customCcworkPkgs)) {
            return SRC_CCWORK;
        }
        return null;
    }

    static boolean isHealthPackage(String pkg, String customHealthPkgs) {
        if (pkg == null) return false;
        String trimmed = pkg.trim();
        if (trimmed.isEmpty()) return false;
        String lower = trimmed.toLowerCase(Locale.ROOT);
        for (String prefix : HEALTH_PREFIXES) {
            if (lower.startsWith(prefix)) {
                return true;
            }
        }
        return matchesCustomToken(trimmed, customHealthPkgs);
    }

    static boolean looksLikeHealthPackage(String pkg) {
        if (pkg == null) return false;
        String lower = pkg.trim().toLowerCase(Locale.ROOT);
        if (lower.isEmpty()) return false;
        return lower.contains("health")
                || lower.contains("sport")
                || lower.contains("wear")
                || lower.contains("fit");
    }

    private static boolean matchesCustomToken(String trimmedPkg, String customPkgs) {
        if (customPkgs == null || customPkgs.trim().isEmpty()) {
            return false;
        }
        String[] tokens = customPkgs.trim().split("[\\s,;，；]+");
        for (String token : tokens) {
            if (!token.isEmpty() && trimmedPkg.equalsIgnoreCase(token)) {
                return true;
            }
        }
        return false;
    }
}
