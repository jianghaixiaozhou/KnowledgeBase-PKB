package local.weixindigest;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.Build;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Android Bluetooth Classic RFCOMM/SPP receiver & 1-tap scanner/binder for the ArkMind
 * wearable camera (M5Stack Timer Camera X).
 *
 * Supports two zero-hotspot modes:
 *   1. Passive Background RFCOMM Server (`BtAcceptServer`):
 *      Listens on standard SPP UUID (`00001101-0000-1000-8000-00805F9B34FB`) with 0% idle
 *      battery cost. Whenever the sleeping camera wakes up and pages the phone's bound BT MAC,
 *      photos stream silently in the background without phone hotspot.
 *   2. Active 1-Tap Bind / Manual Pull (`scanAndConnectNow`):
 *      Finds `ArkMind-Cam-XXXX` (paired or nearby discoverable), connects via RFCOMM, sends
 *      `HELLO ARKMIND_PHONE <epoch> <token>` so the camera automatically learns & persists the
 *      phone's real 6-byte BT MAC in NVS, calibrates its RTC, and flushes queued photos.
 */
final class VisionBluetoothRelay {
    static final String PERM_BT_CONNECT = "android.permission.BLUETOOTH_CONNECT";
    static final String PERM_BT_SCAN = "android.permission.BLUETOOTH_SCAN";
    private static final String SERVICE_RECORD_NAME = "ArkMindVisionRelay";

    static final class ConnectResult {
        final boolean ok;
        final String deviceName;
        final String deviceMac;
        final int receivedCount;
        final int batteryMv;
        final String message;

        ConnectResult(
                boolean ok,
                String deviceName,
                String deviceMac,
                int receivedCount,
                int batteryMv,
                String message) {
            this.ok = ok;
            this.deviceName = deviceName == null ? "" : deviceName;
            this.deviceMac = deviceMac == null ? "" : deviceMac;
            this.receivedCount = receivedCount;
            this.batteryMv = batteryMv;
            this.message = message == null ? "" : message;
        }
    }

    interface OtaSessionCallback {
        void onOtaFinished(ConnectResult result);
    }

    static final class ArmedOta {
        final VisionBluetoothProtocol.OtaPayload payload;
        final OtaSessionCallback callback;
        final AtomicBoolean claimed = new AtomicBoolean(false);
        final long expiresAtMs;

        ArmedOta(
                VisionBluetoothProtocol.OtaPayload payload,
                OtaSessionCallback callback,
                long ttlMs) {
            this.payload = payload;
            this.callback = callback;
            this.expiresAtMs = System.currentTimeMillis() + ttlMs;
        }

        VisionBluetoothProtocol.OtaPayload tryClaim() {
            if (System.currentTimeMillis() > expiresAtMs) return null;
            return claimed.compareAndSet(false, true) ? payload : null;
        }

        boolean isExpired() {
            return System.currentTimeMillis() > expiresAtMs;
        }
    }

    private VisionBluetoothRelay() {}

    static boolean hasConnectPermission(Context ctx) {
        if (Build.VERSION.SDK_INT >= 31) {
            return ctx.checkSelfPermission(PERM_BT_CONNECT) == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    static boolean hasScanPermission(Context ctx) {
        if (Build.VERSION.SDK_INT >= 31) {
            return ctx.checkSelfPermission(PERM_BT_CONNECT) == PackageManager.PERMISSION_GRANTED
                    && ctx.checkSelfPermission(PERM_BT_SCAN) == PackageManager.PERMISSION_GRANTED;
        }
        return ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    static String[] requiredPermissions() {
        if (Build.VERSION.SDK_INT >= 31) {
            return new String[]{PERM_BT_CONNECT, PERM_BT_SCAN};
        }
        return new String[]{Manifest.permission.ACCESS_COARSE_LOCATION};
    }

    static boolean isBluetoothEnabled() {
        try {
            BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
            return adapter != null && adapter.isEnabled();
        } catch (SecurityException ignored) {
            return false;
        }
    }

    private static String safeDeviceName(Context ctx, BluetoothDevice dev) {
        if (dev == null || !hasConnectPermission(ctx)) return "";
        try {
            String n = dev.getName();
            return n == null ? "" : n.trim();
        } catch (SecurityException ignored) {
            return "";
        }
    }

    private static void recordBoundCamera(
            Context ctx,
            String mac,
            String name,
            VisionBluetoothProtocol.SessionSummary sum) {
        AppConfig cfg = AppConfig.get(ctx);
        String bestName = (sum != null && !sum.cameraName.isEmpty()) ? sum.cameraName : name;
        VisionBluetoothProtocol.CameraTelemetry tel = sum != null ? sum.telemetry : null;
        if (tel == null && sum != null && sum.batteryMv > 0) {
            tel = new VisionBluetoothProtocol.CameraTelemetry(
                    sum.batteryMv,
                    VisionBluetoothProtocol.estimateBatteryPercent(sum.batteryMv),
                    sum.batteryMv >= 4205,
                    -1L, -1L, -1, -1, 0, 0, sum.chipId, bestName);
        }
        cfg.saveVisionCameraTelemetry(mac, bestName, tel);
    }

    /**
     * Background RFCOMM listener hosted inside `VisionRelayService`.
     * Automatically re-binds if the user toggles phone Bluetooth off and back on.
     */
    static final class BtAcceptServer {
        private final Context appCtx;
        private final File queueDir;
        private final String sharedToken;
        private final VisionRelayManager.OnPhotoReceivedListener photoListener;
        private final Runnable onSessionFinished;
        private final AtomicBoolean running = new AtomicBoolean(false);
        private final AtomicReference<ArmedOta> armedOtaRef = new AtomicReference<ArmedOta>(null);
        private volatile BluetoothServerSocket serverSocket;
        private Thread acceptThread;

        void armOta(ArmedOta ota) {
            armedOtaRef.set(ota);
        }

        void disarmOta() {
            armedOtaRef.set(null);
        }

        BtAcceptServer(
                Context ctx,
                File queueDir,
                String sharedToken,
                VisionRelayManager.OnPhotoReceivedListener photoListener,
                Runnable onSessionFinished) {
            this.appCtx = ctx.getApplicationContext();
            this.queueDir = queueDir;
            this.sharedToken = sharedToken == null ? "" : sharedToken.trim();
            this.photoListener = photoListener;
            this.onSessionFinished = onSessionFinished;
        }

        boolean isListening() {
            return running.get() && serverSocket != null;
        }

        void start() {
            if (!running.compareAndSet(false, true)) return;
            acceptThread = new Thread(new Runnable() {
                @Override
                public void run() {
                    acceptLoop();
                }
            }, "arkmind-vision-bt-accept");
            acceptThread.setDaemon(true);
            acceptThread.start();
        }

        void stop() {
            running.set(false);
            closeServerSocketQuietly();
            if (acceptThread != null) {
                acceptThread.interrupt();
            }
        }

        private void closeServerSocketQuietly() {
            BluetoothServerSocket ss = serverSocket;
            serverSocket = null;
            if (ss != null) {
                try {
                    ss.close();
                } catch (Exception ignored) {
                }
            }
        }

        private BluetoothServerSocket openServerSocket(BluetoothAdapter adapter) throws IOException {
            try {
                return adapter.listenUsingInsecureRfcommWithServiceRecord(
                        SERVICE_RECORD_NAME, VisionBluetoothProtocol.SPP_UUID);
            } catch (IOException insecureErr) {
                return adapter.listenUsingRfcommWithServiceRecord(
                        SERVICE_RECORD_NAME, VisionBluetoothProtocol.SPP_UUID);
            }
        }

        private void acceptLoop() {
            while (running.get()) {
                if (!hasConnectPermission(appCtx)) {
                    sleepQuietly(4000L);
                    continue;
                }
                BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
                if (adapter == null || !adapter.isEnabled()) {
                    closeServerSocketQuietly();
                    sleepQuietly(3500L);
                    continue;
                }

                try {
                    if (serverSocket == null) {
                        serverSocket = openServerSocket(adapter);
                        if (onSessionFinished != null) {
                            onSessionFinished.run();
                        }
                    }
                    BluetoothSocket client = serverSocket.accept();
                    if (client != null) {
                        handleAcceptedClient(client);
                    }
                } catch (SecurityException secEx) {
                    closeServerSocketQuietly();
                    sleepQuietly(5000L);
                } catch (IOException ioEx) {
                    closeServerSocketQuietly();
                    if (running.get()) {
                        sleepQuietly(2000L);
                    }
                }
            }
            closeServerSocketQuietly();
        }

        private void handleAcceptedClient(final BluetoothSocket socket) {
            Thread worker = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        BluetoothDevice dev = socket.getRemoteDevice();
                        String mac = dev != null ? dev.getAddress() : "";
                        String name = safeDeviceName(appCtx, dev);
                        AppConfig cfgLocal = AppConfig.get(appCtx);
                        ArmedOta armed = armedOtaRef.get();
                        VisionBluetoothProtocol.OtaPayload claimedOta =
                                (armed != null) ? armed.tryClaim() : null;
                        if (armed != null && armed.isExpired()) {
                            armedOtaRef.compareAndSet(armed, null);
                        }
                        VisionBluetoothProtocol.SessionSummary sum =
                                VisionBluetoothProtocol.handleStreamSession(
                                        socket.getInputStream(),
                                        socket.getOutputStream(),
                                        queueDir,
                                        sharedToken,
                                        photoListener,
                                        cfgLocal.buildPendingCamConfigCommand(),
                                        claimedOta);
                        if (sum.configApplied) {
                            cfgLocal.markCamConfigSynced();
                        }
                        if (claimedOta != null) {
                            armedOtaRef.compareAndSet(armed, null);
                            if (sum.otaApplied) {
                                cfgLocal.clearPendingCamOta();
                            }
                            if (sum.ok || sum.receivedCount > 0) {
                                recordBoundCamera(appCtx, mac, name, sum);
                            }
                            String otaMsg;
                            boolean otaOk;
                            if (sum.otaApplied) {
                                otaOk = true;
                                otaMsg = "固件升级成功！相机正在重启切换到新版本 v" + claimedOta.targetVersionName;
                            } else if (!sum.otaError.isEmpty()) {
                                otaOk = false;
                                otaMsg = sum.otaError;
                            } else {
                                otaOk = true;
                                otaMsg = "相机已是目标固件 v" + claimedOta.targetVersionName;
                            }
                            cfgLocal.setVisionRelayLastStatus(otaMsg);
                            if (armed.callback != null) {
                                armed.callback.onOtaFinished(new ConnectResult(
                                        otaOk,
                                        !sum.cameraName.isEmpty() ? sum.cameraName : name,
                                        mac,
                                        sum.receivedCount,
                                        sum.batteryMv,
                                        otaMsg));
                            }
                        } else if (sum.ok || sum.receivedCount > 0) {
                            recordBoundCamera(appCtx, mac, name, sum);
                            int pct = (sum.telemetry != null && sum.telemetry.batteryPct >= 0)
                                    ? sum.telemetry.batteryPct
                                    : VisionBluetoothProtocol.estimateBatteryPercent(sum.batteryMv);
                            cfgLocal.setVisionRelayLastStatus(
                                    "蓝牙免热点已收 " + sum.receivedCount + " 张"
                                            + (pct >= 0 ? (" · 电量 " + pct + "%") : "")
                                            + (sum.configApplied ? " · 已下发相机配置" : ""));
                        }
                    } catch (Exception ignored) {
                    } finally {
                        try {
                            socket.close();
                        } catch (Exception ignored) {
                        }
                        if (onSessionFinished != null) {
                            onSessionFinished.run();
                        }
                    }
                }
            }, "arkmind-vision-bt-client");
            worker.setDaemon(true);
            worker.start();
        }

        private static void sleepQuietly(long ms) {
            try {
                Thread.sleep(ms);
            } catch (InterruptedException ignored) {
            }
        }
    }

    /**
     * One-tap active scan + bind + pull invoked from `SetupActivity` (`设置 -> 随身相机`).
     */
    static ConnectResult scanAndConnectNow(
            Context ctx,
            File queueDir,
            String sharedToken,
            VisionRelayManager.OnPhotoReceivedListener photoListener) {
        return scanAndConnectNow(ctx, queueDir, sharedToken, photoListener, null);
    }

    static ConnectResult scanAndConnectNow(
            Context ctx,
            File queueDir,
            String sharedToken,
            VisionRelayManager.OnPhotoReceivedListener photoListener,
            VisionBluetoothProtocol.OtaPayload otaPayload) {
        Context appCtx = ctx.getApplicationContext();
        if (!hasScanPermission(appCtx)) {
            return new ConnectResult(false, "", "", 0, 0, "请先授予「附近设备 / 蓝牙」权限");
        }
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null) {
            return new ConnectResult(false, "", "", 0, 0, "当前设备不支持蓝牙");
        }
        if (!adapter.isEnabled()) {
            return new ConnectResult(false, "", "", 0, 0, "请先打开手机系统蓝牙开关");
        }

        AppConfig cfg = AppConfig.get(appCtx);
        List<BluetoothDevice> candidates = new ArrayList<BluetoothDevice>();

        // 1. Bound camera MAC first (fast direct page if camera is currently awake)
        String boundMac = cfg.getVisionBtBoundMac();
        if (!boundMac.isEmpty() && BluetoothAdapter.checkBluetoothAddress(boundMac)) {
            try {
                candidates.add(adapter.getRemoteDevice(boundMac));
            } catch (Exception ignored) {
            }
        }

        // 2. Any already-paired ArkMind-Cam-* device in system Bluetooth settings
        try {
            Set<BluetoothDevice> bonded = adapter.getBondedDevices();
            if (bonded != null) {
                for (BluetoothDevice d : bonded) {
                    String n = safeDeviceName(appCtx, d);
                    if (VisionBluetoothProtocol.isArkMindCameraName(n) && !containsDevice(candidates, d)) {
                        candidates.add(d);
                    }
                }
            }
        } catch (SecurityException ignored) {
        }

        // Try quick direct connection to known candidate first (only ~3.5s if camera is awake)
        for (BluetoothDevice known : candidates) {
            ConnectResult quick = tryConnectAndSyncDevice(appCtx, adapter, known, queueDir, sharedToken, photoListener, otaPayload);
            if (quick.ok) {
                return quick;
            }
        }

        // 3. Run live 10-second Classic Bluetooth discovery for `ArkMind-Cam-*`
        BluetoothDevice discovered = discoverCameraNearby(appCtx, adapter, 10500L);
        if (discovered != null) {
            return tryConnectAndSyncDevice(appCtx, adapter, discovered, queueDir, sharedToken, photoListener, otaPayload);
        }

        return new ConnectResult(
                false,
                cfg.getVisionBtBoundName(),
                boundMac,
                0,
                0,
                "未搜到唤醒中的随身相机：请按住相机侧面按键 1 秒（或插上 USB 电）看到蓝灯慢闪后再点一次");
    }

    private static boolean containsDevice(List<BluetoothDevice> list, BluetoothDevice target) {
        if (target == null) return false;
        String addr = target.getAddress();
        for (BluetoothDevice d : list) {
            if (addr != null && addr.equalsIgnoreCase(d.getAddress())) return true;
        }
        return false;
    }

    private static BluetoothDevice discoverCameraNearby(
            final Context appCtx,
            final BluetoothAdapter adapter,
            long timeoutMs) {
        final AtomicReference<BluetoothDevice> foundRef = new AtomicReference<BluetoothDevice>(null);
        final CountDownLatch latch = new CountDownLatch(1);

        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent == null) return;
                String action = intent.getAction();
                if (BluetoothDevice.ACTION_FOUND.equals(action)) {
                    BluetoothDevice dev = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                    if (dev == null) return;
                    String name = safeDeviceName(appCtx, dev);
                    if (name.isEmpty()) {
                        String extraName = intent.getStringExtra(BluetoothDevice.EXTRA_NAME);
                        if (extraName != null) name = extraName.trim();
                    }
                    if (VisionBluetoothProtocol.isArkMindCameraName(name)) {
                        if (foundRef.compareAndSet(null, dev)) {
                            latch.countDown();
                        }
                    }
                } else if (BluetoothAdapter.ACTION_DISCOVERY_FINISHED.equals(action)) {
                    if (foundRef.get() != null) {
                        latch.countDown();
                    }
                }
            }
        };

        IntentFilter filter = new IntentFilter();
        filter.addAction(BluetoothDevice.ACTION_FOUND);
        filter.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);

        boolean registered = false;
        try {
            appCtx.registerReceiver(receiver, filter);
            registered = true;
            if (adapter.isDiscovering()) {
                adapter.cancelDiscovery();
            }
            if (!adapter.startDiscovery()) {
                return null;
            }
            latch.await(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (Exception ignored) {
        } finally {
            try {
                if (adapter.isDiscovering()) {
                    adapter.cancelDiscovery();
                }
            } catch (SecurityException ignored) {
            }
            if (registered) {
                try {
                    appCtx.unregisterReceiver(receiver);
                } catch (Exception ignored) {
                }
            }
        }
        return foundRef.get();
    }

    private static ConnectResult tryConnectAndSyncDevice(
            Context appCtx,
            BluetoothAdapter adapter,
            BluetoothDevice device,
            File queueDir,
            String sharedToken,
            VisionRelayManager.OnPhotoReceivedListener photoListener,
            VisionBluetoothProtocol.OtaPayload otaPayload) {
        String mac = device.getAddress();
        String name = safeDeviceName(appCtx, device);
        try {
            if (adapter.isDiscovering()) {
                adapter.cancelDiscovery();
            }
        } catch (SecurityException ignored) {
        }

        BluetoothSocket socket = null;
        IOException lastErr = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                socket = (attempt == 0)
                        ? device.createInsecureRfcommSocketToServiceRecord(VisionBluetoothProtocol.SPP_UUID)
                        : device.createRfcommSocketToServiceRecord(VisionBluetoothProtocol.SPP_UUID);
                socket.connect();
                lastErr = null;
                break;
            } catch (IOException ioEx) {
                lastErr = ioEx;
                if (socket != null) {
                    try {
                        socket.close();
                    } catch (Exception ignored) {
                    }
                    socket = null;
                }
            } catch (SecurityException secEx) {
                return new ConnectResult(false, name, mac, 0, 0, "蓝牙连接权限被拒绝：" + secEx.getMessage());
            }
        }

        if (socket == null) {
            String msg = lastErr != null && lastErr.getMessage() != null ? lastErr.getMessage() : "未响应";
            if (msg.contains("read failed") || msg.contains("timeout") || msg.contains("closed")) {
                msg = "未连上相机（相机可能正在深度休眠）：请按 1 下侧键看到蓝灯闪 1 下后等待自动连入，或 2 秒内再按第 2 下进 60 秒慢闪窗口";
                return new ConnectResult(false, name, mac, 0, 0, msg);
            }
            return new ConnectResult(false, name, mac, 0, 0, "连接相机失败：" + msg);
        }

        try {
            AppConfig cfgPull = AppConfig.get(appCtx);
            VisionBluetoothProtocol.SessionSummary sum =
                    VisionBluetoothProtocol.handleStreamSession(
                            socket.getInputStream(),
                            socket.getOutputStream(),
                            queueDir,
                            sharedToken,
                            photoListener,
                            cfgPull.buildPendingCamConfigCommand(),
                            otaPayload);
            if (sum.configApplied) {
                cfgPull.markCamConfigSynced();
            }
            if (sum.otaApplied) {
                cfgPull.clearPendingCamOta();
            }
            String resolvedName = !sum.cameraName.isEmpty()
                    ? sum.cameraName
                    : (!name.isEmpty() ? name : "ArkMind-Cam");
            if (!sum.ok && sum.receivedCount == 0) {
                return new ConnectResult(false, resolvedName, mac, 0, sum.batteryMv,
                        "蓝牙握手失败：" + sum.error);
            }
            recordBoundCamera(appCtx, mac, resolvedName, sum);
            int pct = (sum.telemetry != null && sum.telemetry.batteryPct >= 0)
                    ? sum.telemetry.batteryPct
                    : VisionBluetoothProtocol.estimateBatteryPercent(sum.batteryMv);
            String statusMsg;
            if (otaPayload != null && !sum.otaError.isEmpty()) {
                statusMsg = sum.otaError;
                AppConfig.get(appCtx).setVisionRelayLastStatus(statusMsg);
                return new ConnectResult(false, resolvedName, mac, sum.receivedCount, sum.batteryMv, statusMsg);
            } else if (sum.otaApplied) {
                statusMsg = "固件升级成功！相机正在重启切换到新版本 v" + otaPayload.targetVersionName;
            } else {
                statusMsg = "蓝牙已同步 " + resolvedName + "（本次收图 " + sum.receivedCount + " 张"
                        + (pct >= 0 ? (" · 电量 " + pct + "%") : "") + "）";
            }
            AppConfig.get(appCtx).setVisionRelayLastStatus(statusMsg);
            return new ConnectResult(true, resolvedName, mac, sum.receivedCount, sum.batteryMv, statusMsg);
        } catch (Exception ex) {
            return new ConnectResult(false, name, mac, 0, 0, "蓝牙读取异常：" + ex.getMessage());
        } finally {
            try {
                socket.close();
            } catch (Exception ignored) {
            }
        }
    }
}
