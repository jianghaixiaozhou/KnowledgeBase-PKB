package local.weixindigest;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Automatically discovers installed apps on the user's Android device
 * (including real app icons) so each user can toggle notification monitoring per app.
 */
final class InstalledAppScanner {
    static final class AppEntry {
        final String packageName;
        final String label;
        final boolean isSystem;
        final String builtInSource; // non-null only for built-in wechat/qq
        final Drawable icon;

        AppEntry(String packageName, String label, boolean isSystem, String builtInSource, Drawable icon) {
            this.packageName = packageName;
            this.label = label;
            this.isSystem = isSystem;
            this.builtInSource = builtInSource;
            this.icon = icon;
        }
    }

    private InstalledAppScanner() {}

    static Drawable loadAppIcon(Context context, String packageName) {
        if (context == null || packageName == null || packageName.trim().isEmpty()) return null;
        try {
            return context.getApplicationContext().getPackageManager().getApplicationIcon(packageName.trim());
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String builtInOnlyWechatOrQq(String pkg) {
        String s = SourceCatalog.classifyPackage(pkg, "");
        if (SourceCatalog.SRC_WECHAT.equals(s) || SourceCatalog.SRC_QQ.equals(s)) {
            return s;
        }
        return null;
    }

    static List<AppEntry> scanApps(Context context, boolean includeSystem) {
        Context appCtx = context.getApplicationContext();
        PackageManager pm = appCtx.getPackageManager();
        AppConfig cfg = AppConfig.get(appCtx);
        String selfPkg = appCtx.getPackageName();

        Map<String, AppEntry> byPkg = new LinkedHashMap<String, AppEntry>();

        // 1. Scan all launchable apps (works reliably on Android 11-15 with <queries> MAIN/LAUNCHER)
        try {
            Intent launcherIntent = new Intent(Intent.ACTION_MAIN);
            launcherIntent.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> resolved = pm.queryIntentActivities(launcherIntent, 0);
            if (resolved != null) {
                for (ResolveInfo ri : resolved) {
                    if (ri == null || ri.activityInfo == null) continue;
                    String pkg = ri.activityInfo.packageName;
                    if (pkg == null || pkg.isEmpty() || pkg.equals(selfPkg) || byPkg.containsKey(pkg)) {
                        continue;
                    }
                    ApplicationInfo ai = ri.activityInfo.applicationInfo;
                    boolean sys = ai != null && ((ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0)
                            && ((ai.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0);
                    CharSequence labelCs = ri.loadLabel(pm);
                    String label = (labelCs != null && labelCs.length() > 0) ? labelCs.toString().trim() : pkg;
                    Drawable icon = null;
                    try {
                        icon = ri.loadIcon(pm);
                    } catch (Exception ignored) {
                        icon = loadAppIcon(appCtx, pkg);
                    }
                    byPkg.put(pkg, new AppEntry(pkg, label, sys, builtInOnlyWechatOrQq(pkg), icon));
                }
            }
        } catch (Exception ignored) {
        }

        // 2. Also scan getInstalledApplications to pick up non-launcher apps (or system apps if requested)
        try {
            List<ApplicationInfo> installed = pm.getInstalledApplications(0);
            if (installed != null) {
                for (ApplicationInfo ai : installed) {
                    if (ai == null || ai.packageName == null) continue;
                    String pkg = ai.packageName;
                    if (pkg.isEmpty() || pkg.equals(selfPkg) || byPkg.containsKey(pkg)) continue;
                    boolean sys = ((ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0)
                            && ((ai.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0);
                    if (sys && !includeSystem && !cfg.isAppMonitored(pkg)) continue;
                    CharSequence labelCs = pm.getApplicationLabel(ai);
                    String label = (labelCs != null && labelCs.length() > 0) ? labelCs.toString().trim() : pkg;
                    Drawable icon = null;
                    try {
                        icon = pm.getApplicationIcon(ai);
                    } catch (Exception ignored) {
                    }
                    byPkg.put(pkg, new AppEntry(pkg, label, sys, builtInOnlyWechatOrQq(pkg), icon));
                }
            }
        } catch (Exception ignored) {
        }

        // 3. Ensure previously monitored apps remain visible even if temporarily hidden
        Map<String, String> savedMonitored = cfg.getMonitoredAppsMap();
        for (Map.Entry<String, String> e : savedMonitored.entrySet()) {
            String pkg = e.getKey();
            if (!byPkg.containsKey(pkg)) {
                byPkg.put(pkg, new AppEntry(pkg, e.getValue(), false, builtInOnlyWechatOrQq(pkg), loadAppIcon(appCtx, pkg)));
            }
        }

        List<AppEntry> result = new ArrayList<AppEntry>();
        for (AppEntry entry : byPkg.values()) {
            if (entry.isSystem && !includeSystem && !isEntryEnabled(cfg, entry)) {
                continue;
            }
            result.add(entry);
        }

        Collections.sort(result, new Comparator<AppEntry>() {
            @Override
            public int compare(AppEntry a, AppEntry b) {
                boolean ea = isEntryEnabled(cfg, a);
                boolean eb = isEntryEnabled(cfg, b);
                if (ea != eb) return ea ? -1 : 1;
                return a.label.toLowerCase(Locale.ROOT).compareTo(b.label.toLowerCase(Locale.ROOT));
            }
        });
        return result;
    }

    static boolean isEntryEnabled(AppConfig cfg, AppEntry entry) {
        if (entry.builtInSource != null) {
            return cfg.isSourceEnabled(entry.builtInSource);
        }
        return cfg.isAppMonitored(entry.packageName);
    }

    static void setEntryEnabled(AppConfig cfg, AppEntry entry, boolean enabled) {
        if (entry.builtInSource != null) {
            cfg.setSourceEnabled(entry.builtInSource, enabled);
        } else {
            cfg.setAppMonitored(entry.packageName, entry.label, enabled);
        }
    }
}
