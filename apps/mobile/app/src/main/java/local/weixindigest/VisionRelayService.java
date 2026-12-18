package local.weixindigest;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import java.io.File;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Foreground service that runs the local HTTP receiver (port 19829) so the wearable
 * Timer Camera X can upload photos over the phone's personal hotspot without Android
 * killing the background process. Received photos are immediately forwarded in the
 * background to ArkMind Desktop over Tailscale or LAN.
 */
public final class VisionRelayService extends Service {
    static final String ACTION_START = "local.weixindigest.VISION_RELAY_START";
    static final String ACTION_STOP = "local.weixindigest.VISION_RELAY_STOP";
    private static final String CHANNEL_ID = "arkmind_vision_relay";
    private static final int NOTIFICATION_ID = 3901;

    private static volatile boolean sRunning = false;
    private static volatile int sBoundPort = VisionRelayManager.DEFAULT_PORT;
    private static final AtomicInteger sSessionReceived = new AtomicInteger(0);
    private static volatile Runnable sStatusListener;

    private VisionRelayManager.RelayServer server;

    static boolean isRunning() {
        return sRunning;
    }

    static int getBoundPort() {
        return sBoundPort;
    }

    static int getSessionReceivedCount() {
        return sSessionReceived.get();
    }

    static void setStatusListener(Runnable listener) {
        sStatusListener = listener;
    }

    static File getQueueDir(Context ctx) {
        File dir = new File(ctx.getApplicationContext().getFilesDir(), VisionRelayManager.QUEUE_DIR_NAME);
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    static int pendingCount(Context ctx) {
        return VisionRelayManager.listQueue(getQueueDir(ctx)).size();
    }

    static VisionRelayManager.FlushResult flushPending(Context ctx) {
        return flushPending(ctx, true);
    }

    static VisionRelayManager.FlushResult flushPending(Context ctx, boolean forceAll) {
        AppConfig cfg = AppConfig.get(ctx);
        VisionRelayManager.FlushResult res = VisionDiaryProcessor.processQueueAndSync(ctx, forceAll);
        if (res != null && res.message != null && !res.message.isEmpty()) {
            cfg.setVisionRelayLastStatus(res.message);
        }
        return res;
    }

    static void startRelay(Context ctx) {
        Intent intent = new Intent(ctx.getApplicationContext(), VisionRelayService.class);
        intent.setAction(ACTION_START);
        if (Build.VERSION.SDK_INT >= 26) {
            ctx.getApplicationContext().startForegroundService(intent);
        } else {
            ctx.getApplicationContext().startService(intent);
        }
    }

    static void stopRelay(Context ctx) {
        Intent intent = new Intent(ctx.getApplicationContext(), VisionRelayService.class);
        intent.setAction(ACTION_STOP);
        ctx.getApplicationContext().startService(intent);
    }

    private static void notifyUiChanged() {
        Runnable r = sStatusListener;
        if (r != null) {
            try {
                r.run();
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopSelf();
            return START_NOT_STICKY;
        }

        ensureNotificationChannel();
        Notification notif = buildNotification("等待相机连接热点传图...");
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIFICATION_ID, notif);
        }

        if (server == null || !server.isRunning()) {
            final Context appCtx = getApplicationContext();
            AppConfig cfg = AppConfig.get(appCtx);
            int port = cfg.getVisionRelayPort();
            String token = cfg.getVisionRelayToken();
            try {
                server = new VisionRelayManager.RelayServer(
                        getQueueDir(appCtx),
                        port,
                        token,
                        new VisionRelayManager.OnPhotoReceivedListener() {
                            @Override
                            public void onPhotoReceived(VisionRelayManager.QueuedPhotoMeta meta, int totalQueued) {
                                int rec = sSessionReceived.incrementAndGet();
                                updateNotification("本次已收 " + rec + " 张 · 待提炼 " + totalQueued + " 张");
                                notifyUiChanged();
                                // Screen immediately (zero-token) and batch-distill into daily .md when ready
                                Thread t = new Thread(new Runnable() {
                                    @Override
                                    public void run() {
                                        VisionRelayManager.FlushResult fr = flushPending(appCtx, false);
                                        updateNotification("本次已收 " + sSessionReceived.get()
                                                + " 张 · 待提炼 " + fr.remaining + " 张");
                                        notifyUiChanged();
                                    }
                                }, "vision-relay-distill");
                                t.setDaemon(true);
                                t.start();
                            }
                        });
                sBoundPort = server.start();
                sRunning = true;
                cfg.setVisionRelayLastStatus("接收服务运行中（端口 " + sBoundPort + "）");
                int pending = pendingCount(appCtx);
                updateNotification("端口 " + sBoundPort + " 就绪 · 待提炼 " + pending + " 张");
                notifyUiChanged();
            } catch (Exception ex) {
                sRunning = false;
                cfg.setVisionRelayLastStatus("启动失败：" + ex.getMessage());
                notifyUiChanged();
                stopSelf();
            }
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        sRunning = false;
        if (server != null) {
            server.stop();
            server = null;
        }
        notifyUiChanged();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID, "随身相机热点中转", NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("保持手机热点接收 Timer Camera X 照片并在端侧提炼为每日视觉日记");
        nm.createNotificationChannel(ch);
    }

    private void updateNotification(String detail) {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(NOTIFICATION_ID, buildNotification(detail));
        }
    }

    private Notification buildNotification(String detail) {
        Intent openIntent = new Intent(this, SetupActivity.class);
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent contentPi = PendingIntent.getActivity(this, 10, openIntent, piFlags);

        Intent stopIntent = new Intent(this, VisionRelayService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 11, stopIntent, piFlags);

        Notification.Builder b = (Build.VERSION.SDK_INT >= 26)
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        b.setContentTitle("ArkMind 随身相机接收中")
                .setContentText(detail)
                .setSmallIcon(android.R.drawable.ic_menu_camera)
                .setOngoing(true)
                .setContentIntent(contentPi)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "停止接收", stopPi);
        return b.build();
    }
}
