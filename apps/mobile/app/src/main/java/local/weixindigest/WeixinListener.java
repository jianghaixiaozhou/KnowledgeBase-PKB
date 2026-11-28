package local.weixindigest;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.Person;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.RemoteViews;
import android.widget.TextView;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;

public final class WeixinListener extends NotificationListenerService {
    private static final long MIN_VALID_TS = 946684800000L;
    private static final long FORCE_REBIND_COOLDOWN_MS = 15_000L;
    private static volatile WeakReference<WeixinListener> activeRef;
    private static volatile long lastConnectedAtMs = 0L;
    private static volatile long lastNotificationAtMs = 0L;
    private static volatile long lastForceRebindAtMs = 0L;
    private static final CopyOnWriteArraySet<Runnable> stateListeners = new CopyOnWriteArraySet<Runnable>();

    static boolean enabled(Context context) {
        if (context == null) return false;
        ComponentName ours = new ComponentName(context, WeixinListener.class);
        if (Build.VERSION.SDK_INT >= 27) {
            try {
                NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm != null) {
                    return nm.isNotificationListenerAccessGranted(ours);
                }
            } catch (Exception ignored) {
            }
        }
        String raw = Settings.Secure.getString(context.getContentResolver(), "enabled_notification_listeners");
        if (raw == null) return false;
        for (String component : raw.split(":"))
            if (ours.equals(ComponentName.unflattenFromString(component))) return true;
        return false;
    }

    static boolean isConnected() {
        return activeRef != null && activeRef.get() != null;
    }

    static long getLastConnectedAtMs() {
        return lastConnectedAtMs;
    }

    static long getLastNotificationAtMs() {
        return lastNotificationAtMs;
    }

    static void addStateListener(Runnable listener) {
        if (listener != null) {
            stateListeners.add(listener);
        }
    }

    static void removeStateListener(Runnable listener) {
        if (listener != null) {
            stateListeners.remove(listener);
        }
    }

    private static void notifyStateChanged() {
        if (stateListeners.isEmpty()) return;
        Handler mainHandler = new Handler(Looper.getMainLooper());
        for (final Runnable listener : stateListeners) {
            mainHandler.post(listener);
        }
    }

    static void requestRebindIfEnabled(Context context) {
        if (context == null || isConnected() || Build.VERSION.SDK_INT < Build.VERSION_CODES.N || !enabled(context)) {
            return;
        }
        try {
            NotificationListenerService.requestRebind(new ComponentName(context, WeixinListener.class));
        } catch (Exception ignored) {
        }
    }

    static boolean forceReconnectIfDisconnected(Context context, boolean ignoreCooldown) {
        if (context == null || !enabled(context) || isConnected()) {
            return false;
        }
        long now = System.currentTimeMillis();
        if (!ignoreCooldown && lastForceRebindAtMs > 0L
                && (now - lastForceRebindAtMs) < FORCE_REBIND_COOLDOWN_MS) {
            requestRebindIfEnabled(context);
            return false;
        }
        lastForceRebindAtMs = now;
        Context appCtx = context.getApplicationContext();
        ComponentName comp = new ComponentName(appCtx, WeixinListener.class);
        PackageManager pm = appCtx.getPackageManager();
        if (pm != null) {
            try {
                pm.setComponentEnabledSetting(
                        comp,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP);
                pm.setComponentEnabledSetting(
                        comp,
                        PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                        PackageManager.DONT_KILL_APP);
            } catch (Exception ignored) {
                try {
                    pm.setComponentEnabledSetting(
                            comp,
                            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                            PackageManager.DONT_KILL_APP);
                } catch (Exception ignored2) {
                }
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                NotificationListenerService.requestRebind(comp);
            } catch (Exception ignored) {
            }
        }
        return true;
    }

    static int scanActiveHealthNotifications(Context context) {
        WeixinListener svc = activeRef != null ? activeRef.get() : null;
        if (svc == null) {
            if (context != null) {
                forceReconnectIfDisconnected(context, false);
            }
            return -1;
        }
        return svc.scanActiveHealthNotificationsInternal();
    }

    @Override
    public void onListenerConnected() {
        activeRef = new WeakReference<WeixinListener>(this);
        lastConnectedAtMs = System.currentTimeMillis();
        notifyStateChanged();
        UploadJob.reschedule(this);
        StepTracker.sampleThrottledAsync(this);
        final Context appCtx = getApplicationContext();
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    int changed = scanActiveHealthNotificationsInternal();
                    if (changed > 0) {
                        UploadJob.refreshTodayDigestAfterDataChange(appCtx, false);
                        notifyStateChanged();
                    }
                } catch (Throwable ignored) {
                }
            }
        }, "rj-health-init-scan");
        t.setDaemon(true);
        t.start();
    }

    @Override
    public void onListenerDisconnected() {
        super.onListenerDisconnected();
        WeakReference<WeixinListener> cur = activeRef;
        if (cur != null && cur.get() == this) {
            activeRef = null;
        }
        notifyStateChanged();
        requestRebindIfEnabled(this);
    }

    @Override
    public void onDestroy() {
        WeakReference<WeixinListener> cur = activeRef;
        if (cur != null && cur.get() == this) {
            activeRef = null;
        }
        notifyStateChanged();
        super.onDestroy();
    }

    private static String limited(CharSequence value, int max) {
        if (value == null) return "";
        String s = value.toString().trim();
        return s.codePointCount(0, s.length()) > max ? s.substring(0, s.offsetByCodePoints(0, max)) : s;
    }

    private static long sanitizePosted(long raw, long now) {
        if (raw >= MIN_VALID_TS && raw <= now + 86400000L) return raw;
        return now;
    }

    private static long sanitizeEventTs(long raw, long posted) {
        if (raw >= MIN_VALID_TS && raw <= posted) return raw;
        return posted;
    }

    private static String resolveSelfName(Bundle extras) {
        String selfName = "";
        if (Build.VERSION.SDK_INT >= 28) {
            Person me = extras.getParcelable(Notification.EXTRA_MESSAGING_PERSON);
            if (me != null) selfName = limited(me.getName(), 256);
        }
        if (selfName.isEmpty()) {
            selfName = limited(extras.getCharSequence(Notification.EXTRA_SELF_DISPLAY_NAME), 256);
        }
        return selfName;
    }

    @Override
    public void onNotificationPosted(StatusBarNotification item) {
        try {
            if (item == null) return;
            String pkg = item.getPackageName();
            if (pkg == null || pkg.isEmpty() || getPackageName().equals(pkg)) return;

            lastNotificationAtMs = System.currentTimeMillis();

            Notification n = item.getNotification();
            if (n == null || (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) {
                return;
            }

            boolean isOngoing = (n.flags & (Notification.FLAG_ONGOING_EVENT
                    | Notification.FLAG_FOREGROUND_SERVICE)) != 0;
            long now = System.currentTimeMillis();
            long posted = sanitizePosted(item.getPostTime(), now);
            AppConfig cfg = AppConfig.get(this);
            EventQueue queue = EventQueue.get(this);

            if (SourceCatalog.isHealthPackage(pkg, cfg.getCustomHealthPkgs())) {
                if (handleHealthNotification(item, n, pkg, isOngoing, posted, now, cfg, queue)) {
                    notifyStateChanged();
                }
                return;
            }

            Bundle extras = n.extras;
            String baseTitle = extras == null ? "" : limited(extras.getCharSequence(Notification.EXTRA_TITLE), 256);
            if (isOngoing) {
                if (SourceCatalog.looksLikeHealthPackage(pkg)) {
                    queue.recordSeenPackage(pkg, posted, baseTitle);
                }
                return;
            }
            if (extras == null) return;

            String conversation = limited(extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE), 256);
            long fallbackAt = sanitizeEventTs(n.when, posted);
            StepTracker.sampleThrottledAsync(this);

            if (!"android".equals(pkg) && !"com.android.systemui".equals(pkg)) {
                queue.recordSeenPackage(pkg, posted, baseTitle);
            }

            String source = SourceCatalog.classifyPackage(pkg, cfg.getCustomCcworkPkgs());
            if (source == null) {
                if (cfg.isAppMonitored(pkg)) {
                    source = SourceCatalog.appSourceId(pkg);
                } else {
                    return;
                }
            }

            String selfName = resolveSelfName(extras);
            Parcelable[] packed = extras.getParcelableArray(Notification.EXTRA_MESSAGES);
            if (packed != null && packed.length > 0) {
                List<Notification.MessagingStyle.Message> msgs =
                        Notification.MessagingStyle.Message.getMessagesFromBundleArray(packed);
                if (!msgs.isEmpty()) {
                    boolean addedAny = false;
                    for (Notification.MessagingStyle.Message msg : msgs) {
                        String text = limited(msg.getText(), 4096);
                        if (text.isEmpty()) continue;
                        String sender = "";
                        if (Build.VERSION.SDK_INT >= 28) {
                            Person person = msg.getSenderPerson();
                            if (person != null) sender = limited(person.getName(), 256);
                        }
                        if (sender.isEmpty()) sender = limited(msg.getSender(), 256);

                        NotificationParser.Parsed parsed = NotificationParser.parseMessagingMessage(
                                conversation, baseTitle, sender, selfName, text);
                        if (parsed.body.isEmpty() && parsed.chatTitle.isEmpty()) continue;
                        long msgAt = sanitizeEventTs(msg.getTimestamp(), posted);
                        if (queue.addEvent(
                                item.getKey(),
                                msgAt,
                                source,
                                pkg,
                                limited(parsed.chatTitle, 256),
                                limited(parsed.sender, 256),
                                parsed.direction,
                                limited(parsed.body, 4096))) {
                            addedAny = true;
                        }
                    }
                    if (addedAny) {
                        notifyStateChanged();
                    }
                    return;
                }
            }

            String body = limited(extras.getCharSequence(Notification.EXTRA_BIG_TEXT), 4096);
            if (body.isEmpty()) body = limited(extras.getCharSequence(Notification.EXTRA_TEXT), 4096);
            if (body.isEmpty()) {
                CharSequence[] lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
                if (lines != null && lines.length > 0) {
                    StringBuilder sb = new StringBuilder();
                    for (CharSequence line : lines) {
                        String part = limited(line, 4096);
                        if (part.isEmpty()) continue;
                        if (sb.length() > 0) sb.append(" / ");
                        sb.append(part);
                        if (sb.length() >= 4096) break;
                    }
                    body = limited(sb.toString(), 4096);
                }
            }
            if (body.isEmpty() && baseTitle.isEmpty()) return;

            NotificationParser.Parsed parsed = NotificationParser.parsePlain(baseTitle, body);
            if (queue.addEvent(
                    item.getKey(),
                    fallbackAt,
                    source,
                    pkg,
                    limited(parsed.chatTitle, 256),
                    limited(parsed.sender, 256),
                    parsed.direction,
                    limited(parsed.body, 4096))) {
                notifyStateChanged();
            }
        } catch (Throwable ignored) {
        }
    }

    private int scanActiveHealthNotificationsInternal() {
        StatusBarNotification[] active;
        try {
            active = getActiveNotifications();
        } catch (RuntimeException ex) {
            return 0;
        }
        if (active == null || active.length == 0) {
            return 0;
        }
        AppConfig cfg = AppConfig.get(this);
        EventQueue queue = EventQueue.get(this);
        long now = System.currentTimeMillis();
        int updated = 0;
        for (StatusBarNotification item : active) {
            if (item == null) continue;
            String pkg = item.getPackageName();
            if (pkg == null || pkg.isEmpty() || getPackageName().equals(pkg)) continue;
            Notification n = item.getNotification();
            if (n == null || (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) continue;

            boolean isOngoing = (n.flags & (Notification.FLAG_ONGOING_EVENT
                    | Notification.FLAG_FOREGROUND_SERVICE)) != 0;
            long posted = sanitizePosted(item.getPostTime(), now);
            boolean isHealthPkg = SourceCatalog.isHealthPackage(pkg, cfg.getCustomHealthPkgs());
            if (!isHealthPkg) {
                if (isOngoing && SourceCatalog.looksLikeHealthPackage(pkg) && n.extras != null) {
                    queue.recordSeenPackage(
                            pkg, posted, limited(n.extras.getCharSequence(Notification.EXTRA_TITLE), 256));
                }
                continue;
            }
            if (handleHealthNotification(item, n, pkg, isOngoing, posted, now, cfg, queue)) {
                updated++;
            }
        }
        return updated;
    }

    private boolean handleHealthNotification(
            StatusBarNotification item,
            Notification n,
            String pkg,
            boolean isOngoing,
            long posted,
            long now,
            AppConfig cfg,
            EventQueue queue) {
        String[] parts = extractHealthNotificationParts(this, pkg, n, isOngoing);
        String title = parts[0];
        String body = parts[1];
        String sampleTitle = !title.isEmpty() ? title : limited(body, 64);
        queue.recordSeenPackage(pkg, posted, sampleTitle);

        if (!cfg.isHealthNotifEnabled()) {
            return false;
        }
        HealthNotificationParser.ParsedHealth parsed =
                HealthNotificationParser.parse(title, body, isOngoing);
        if (!parsed.relevant) {
            return false;
        }
        long eventAt = isOngoing ? now : sanitizeEventTs(n.when, posted);
        String day = SyncScheduler.formatDay(eventAt, SyncScheduler.BJ_TZ);
        return queue.applyParsedHealthNotification(day, eventAt, pkg, parsed, isOngoing);
    }

    private static String[] extractHealthNotificationParts(
            Context ctx, String pkg, Notification n, boolean isOngoing) {
        Bundle extras = n.extras;
        String title = "";
        Set<String> seenParts = new LinkedHashSet<String>();
        if (extras != null) {
            title = limited(extras.getCharSequence(Notification.EXTRA_TITLE), 256);
            addUniquePart(seenParts, limited(extras.getCharSequence(Notification.EXTRA_BIG_TEXT), 4096));
            addUniquePart(seenParts, limited(extras.getCharSequence(Notification.EXTRA_TEXT), 4096));
            addUniquePart(seenParts, limited(extras.getCharSequence(Notification.EXTRA_SUB_TEXT), 512));
            addUniquePart(seenParts, limited(extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT), 512));
            addUniquePart(seenParts, limited(extras.getCharSequence(Notification.EXTRA_INFO_TEXT), 512));
            CharSequence[] lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
            if (lines != null) {
                for (CharSequence line : lines) {
                    addUniquePart(seenParts, limited(line, 1024));
                }
            }
        }
        addUniquePart(seenParts, limited(n.tickerText, 1024));

        String body = joinParts(seenParts, 4096);
        HealthNotificationParser.ParsedHealth preview =
                HealthNotificationParser.parse(title, body, isOngoing);
        if ((body.isEmpty() && title.isEmpty()) || !preview.hasAnyMetric()) {
            List<String> rvTexts = extractRemoteViewsTexts(ctx, pkg, n);
            if (title.isEmpty() && !rvTexts.isEmpty()) {
                String candidate = limited(rvTexts.get(0), 256);
                if (!HealthNotificationParser.isNumericOrMetricFragment(candidate)) {
                    title = candidate;
                }
            }
            for (String t : rvTexts) {
                if (!t.equals(title)) {
                    addUniquePart(seenParts, t);
                }
            }
            body = joinParts(seenParts, 4096);
        }
        return new String[]{title, body};
    }

    private static void addUniquePart(Set<String> set, String part) {
        if (part == null) return;
        String trimmed = part.trim();
        if (!trimmed.isEmpty()) {
            set.add(trimmed);
        }
    }

    private static String joinParts(Set<String> parts, int maxLen) {
        if (parts.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(p);
            if (sb.length() >= maxLen) break;
        }
        return limited(sb.toString(), maxLen);
    }

    @SuppressWarnings("deprecation")
    private static List<String> extractRemoteViewsTexts(Context ctx, String pkg, Notification n) {
        Set<String> out = new LinkedHashSet<String>();
        List<RemoteViews> views = new ArrayList<RemoteViews>(3);
        if (n.bigContentView != null) views.add(n.bigContentView);
        if (n.contentView != null) views.add(n.contentView);
        if (Build.VERSION.SDK_INT >= 24 && n.headsUpContentView != null) {
            views.add(n.headsUpContentView);
        }
        if (views.isEmpty()) return new ArrayList<String>(out);

        for (RemoteViews rv : views) {
            boolean collectedFromApply = false;
            try {
                Context pkgCtx = ctx.createPackageContext(pkg, Context.CONTEXT_IGNORE_SECURITY);
                View root = rv.apply(pkgCtx, new FrameLayout(ctx));
                collectTextViewStrings(root, out);
                collectedFromApply = !out.isEmpty();
            } catch (Throwable ignored) {
            }
            if (!collectedFromApply) {
                try {
                    collectRemoteViewsActionsViaReflection(rv, out);
                } catch (Throwable ignored) {
                }
            }
        }
        return new ArrayList<String>(out);
    }

    private static void collectTextViewStrings(View view, Set<String> out) {
        if (view == null || out.size() >= 24) return;
        if (view instanceof TextView) {
            CharSequence cs = ((TextView) view).getText();
            String s = cs == null ? "" : cs.toString().trim();
            if (!s.isEmpty()) {
                out.add(limited(s, 512));
            }
        } else if (view instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) view;
            for (int i = 0; i < vg.getChildCount(); i++) {
                collectTextViewStrings(vg.getChildAt(i), out);
            }
        }
    }

    private static void collectRemoteViewsActionsViaReflection(RemoteViews rv, Set<String> out) {
        try {
            Field actionsField = RemoteViews.class.getDeclaredField("mActions");
            actionsField.setAccessible(true);
            Object raw = actionsField.get(rv);
            if (!(raw instanceof List)) return;
            List<?> actions = (List<?>) raw;
            for (Object action : actions) {
                if (action == null || out.size() >= 24) continue;
                try {
                    Field methodField = action.getClass().getDeclaredField("methodName");
                    methodField.setAccessible(true);
                    Object methodName = methodField.get(action);
                    if ("setText".equals(methodName)) {
                        Field valueField = action.getClass().getDeclaredField("value");
                        valueField.setAccessible(true);
                        Object val = valueField.get(action);
                        if (val instanceof CharSequence) {
                            String s = val.toString().trim();
                            if (!s.isEmpty()) out.add(limited(s, 512));
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
    }
}
