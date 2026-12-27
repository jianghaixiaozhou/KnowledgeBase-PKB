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
 * Foreground service that runs BOTH:
 *   1. Zero-hotspot Bluetooth Classic SPP listener (`VisionBluetoothRelay.BtAcceptServer`) so
 *      M5Stack Timer Camera X automatically pushes photos to the phone in the background without
 *      needing a phone Wi-Fi hotspot;
 *   2. Local HTTP receiver (port 19829) as an optional hotspot/LAN fallback.
 *
 * Received photos are screened locally, aligned with voiceprints, distilled into today's single
 * `随身相机/.../YYYY-MM-DD.md` diary, and burned after reading via `VisionDiaryProcessor`.
 */
public final class VisionRelayService extends Service {
    static final String ACTION_START = "local.weixindigest.VISION_RELAY_START";
    static final String ACTION_STOP = "local.weixindigest.VISION_RELAY_STOP";
    private static final String CHANNEL_ID = "arkmind_vision_relay";
    private static final int NOTIFICATION_ID = 3901;

    private static volatile boolean sRunning = false;
    private static volatile boolean sBtListening = false;
    private static volatile int sBoundPort = VisionRelayManager.DEFAULT_PORT;
    private static final AtomicInteger sSessionReceived = new AtomicInteger(0);
    private static volatile Runnable sStatusListener;

    private VisionRelayManager.RelayServer server;
    private VisionBluetoothRelay.BtAcceptServer btServer;
    private static volatile VisionBluetoothRelay.ArmedOta sPendingOta;

    static void armInteractiveOta(
            Context ctx,
            VisionBluetoothProtocol.OtaPayload payload,
            VisionBluetoothRelay.OtaSessionCallback callback) {
        final Context appCtx = ctx.getApplicationContext();
        VisionBluetoothRelay.ArmedOta armed =
                new VisionBluetoothRelay.ArmedOta(payload, callback, 95000L);
        sPendingOta = armed;
        if (!isRunning()) {
            startRelay(appCtx);
        }
        // BtAcceptServer picks up sPendingOta on startup or immediately via instance ref
        VisionRelayService inst = sInstance;
        if (inst != null && inst.btServer != null) {
            inst.btServer.armOta(armed);
        }
    }

    static void disarmInteractiveOta() {
        sPendingOta = null;
        VisionRelayService inst = sInstance;
        if (inst != null && inst.btServer != null) {
            inst.btServer.disarmOta();
        }
    }

    private static volatile VisionRelayService sInstance;

    static boolean isRunning() {
        return sRunning;
    }

    static boolean isBtListening() {
        return sRunning && sBtListening;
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

    private static VisionRelayManager.OnPhotoReceivedListener createIntakeListener(
            final Context appCtx,
            final VisionRelayService serviceOrNull) {
        return new VisionRelayManager.OnPhotoReceivedListener() {
            @Override
            public void onPhotoReceived(VisionRelayManager.QueuedPhotoMeta meta, int totalQueued) {
                int rec = sSessionReceived.incrementAndGet();
                if (serviceOrNull != null) {
                    serviceOrNull.updateNotification("本次已收 " + rec + " 张 · 待提炼 " + totalQueued + " 张");
                }
                notifyUiChanged();
                Thread t = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        VisionRelayManager.FlushResult fr = flushPending(appCtx, false);
                        if (serviceOrNull != null) {
                            serviceOrNull.updateNotification("本次已收 " + sSessionReceived.get()
                                    + " 张 · 待提炼 " + fr.remaining + " 张");
                        }
                        notifyUiChanged();
                    }
                }, "vision-relay-distill");
                t.setDaemon(true);
                t.start();
            }
        };
    }

    /**
     * Active 1-tap Bluetooth scan + bind + pull from `SetupActivity`.
     * Automatically ensures the background receiver service is running so subsequent camera
     * wakeups push directly over Bluetooth without hotspot.
     */
    static VisionBluetoothRelay.ConnectResult scanAndBindBluetoothCamera(Context ctx) {
        final Context appCtx = ctx.getApplicationContext();
        AppConfig cfg = AppConfig.get(appCtx);
        cfg.setVisionRelayAutoStart(true);
        if (!isRunning()) {
            startRelay(appCtx);
        }
        VisionBluetoothRelay.ConnectResult res = VisionBluetoothRelay.scanAndConnectNow(
                appCtx,
                getQueueDir(appCtx),
                cfg.getVisionRelayToken(),
                createIntakeListener(appCtx, null));
        notifyUiChanged();
        return res;
    }

    static VisionBluetoothRelay.ConnectResult pushFirmwareOverBluetooth(
            Context ctx,
            VisionBluetoothProtocol.OtaPayload otaPayload) {
        final Context appCtx = ctx.getApplicationContext();
        AppConfig cfg = AppConfig.get(appCtx);
        cfg.setVisionRelayAutoStart(true);
        if (!isRunning()) {
            startRelay(appCtx);
        }
        VisionBluetoothRelay.ConnectResult res = VisionBluetoothRelay.scanAndConnectNow(
                appCtx,
                getQueueDir(appCtx),
                cfg.getVisionRelayToken(),
                createIntakeListener(appCtx, null),
                otaPayload);
        notifyUiChanged();
        return res;
    }

    static void startRelay(Context ctx) {
        AppConfig.get(ctx).setVisionRelayAutoStart(true);
        Intent intent = new Intent(ctx.getApplicationContext(), VisionRelayService.class);
        intent.setAction(ACTION_START);
        if (Build.VERSION.SDK_INT >= 26) {
            ctx.getApplicationContext().startForegroundService(intent);
        } else {
            ctx.getApplicationContext().startService(intent);
        }
    }

    static void stopRelay(Context ctx) {
        AppConfig.get(ctx).setVisionRelayAutoStart(false);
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
            AppConfig.get(this).setVisionRelayAutoStart(false);
            stopSelf();
            return START_NOT_STICKY;
        }

        ensureNotificationChannel();
        Notification notif = buildNotification("蓝牙免热点 + 局域网接收准备中...");
        if (Build.VERSION.SDK_INT >= 34) {
            if (VisionBluetoothRelay.hasConnectPermission(this)) {
                try {
                    startForeground(NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
                } catch (SecurityException secEx) {
                    startForeground(NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
                }
            } else {
                startForeground(NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            }
        } else {
            startForeground(NOTIFICATION_ID, notif);
        }

        final Context appCtx = getApplicationContext();
        AppConfig cfg = AppConfig.get(appCtx);
        int port = cfg.getVisionRelayPort();
        String token = cfg.getVisionRelayToken();
        VisionRelayManager.OnPhotoReceivedListener intakeListener = createIntakeListener(appCtx, this);

        if (server == null || !server.isRunning()) {
            try {
                server = new VisionRelayManager.RelayServer(
                        getQueueDir(appCtx),
                        port,
                        token,
                        intakeListener,
                        new VisionRelayManager.OnTelemetryReceivedListener() {
                            @Override
                            public void onTelemetryReceived(VisionBluetoothProtocol.CameraTelemetry telemetry) {
                                AppConfig.get(appCtx).saveVisionCameraTelemetry(null, telemetry.cameraName, telemetry);
                                notifyUiChanged();
                            }
                        });
                sBoundPort = server.start();
                sRunning = true;
            } catch (Exception ex) {
                sRunning = false;
                cfg.setVisionRelayLastStatus("HTTP 端口启动失败：" + ex.getMessage());
                notifyUiChanged();
                stopSelf();
                return START_NOT_STICKY;
            }
        }

        sInstance = this;
        if (btServer == null) {
            btServer = new VisionBluetoothRelay.BtAcceptServer(
                    appCtx,
                    getQueueDir(appCtx),
                    token,
                    intakeListener,
                    new Runnable() {
                        @Override
                        public void run() {
                            sBtListening = btServer != null && btServer.isListening();
                            refreshIdleNotification(appCtx);
                            notifyUiChanged();
                        }
                    });
            VisionBluetoothRelay.ArmedOta waiting = sPendingOta;
            if (waiting != null) {
                btServer.armOta(waiting);
            }
            btServer.start();
        }

        sBtListening = btServer != null && btServer.isListening();
        cfg.setVisionRelayLastStatus("接收服务运行中（蓝牙免热点 + 端口 " + sBoundPort + "）");
        refreshIdleNotification(appCtx);
        notifyUiChanged();
        return START_STICKY;
    }

    private void refreshIdleNotification(Context appCtx) {
        int pending = pendingCount(appCtx);
        AppConfig cfg = AppConfig.get(appCtx);
        int batPct = cfg.getVisionBtLastBatteryPct();
        String mode = (btServer != null && btServer.isListening())
                ? "蓝牙免热点就绪"
                : ("端口 " + sBoundPort + " 就绪");
        String batNote = batPct >= 0 ? (" · 相机电量 " + batPct + "%") : "";
        String detail = mode + batNote + " · 待提炼 " + pending + " 张";
        int rec = sSessionReceived.get();
        if (rec > 0) {
            detail = mode + batNote + " · 本次已收 " + rec + " 张 · 待提炼 " + pending + " 张";
        }
        updateNotification(detail);
    }

    @Override
    public void onDestroy() {
        sInstance = null;
        sRunning = false;
        sBtListening = false;
        if (btServer != null) {
            btServer.stop();
            btServer = null;
        }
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
                CHANNEL_ID, "随身相机蓝牙与热点接收", NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("免热点蓝牙接收 Timer Camera X 照片并在端侧提炼为每日视觉日记");
        ch.setSound(null, null);
        ch.enableVibration(false);
        ch.setShowBadge(false);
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
                .setOnlyAlertOnce(true)
                .setContentIntent(contentPi)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "停止接收", stopPi);
        return b.build();
    }
}
