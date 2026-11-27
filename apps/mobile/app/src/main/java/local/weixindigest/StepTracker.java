package local.weixindigest;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

final class StepTracker {
    static final long MAX_REASONABLE_DAILY_STEPS = 500_000L;
    static final long SAMPLE_THROTTLE_MS = 15L * 60L * 1000L;

    private static final Object LOCK = new Object();

    static final class StepState {
        final String lastDay;
        final long lastRawTotal;
        final long dayAccumulated;

        StepState(String lastDay, long lastRawTotal, long dayAccumulated) {
            this.lastDay = lastDay == null ? "" : lastDay;
            this.lastRawTotal = lastRawTotal;
            this.dayAccumulated = Math.max(0L, dayAccumulated);
        }
    }

    static final class StepUpdate {
        final StepState nextState;
        final String closedDayOrNull;
        final long closedDaySteps;
        final long currentDaySteps;

        StepUpdate(
                StepState nextState,
                String closedDayOrNull,
                long closedDaySteps,
                long currentDaySteps) {
            this.nextState = nextState;
            this.closedDayOrNull = closedDayOrNull;
            this.closedDaySteps = Math.max(0L, closedDaySteps);
            this.currentDaySteps = Math.max(0L, currentDaySteps);
        }
    }

    private StepTracker() {}

    private static long clampSteps(long steps) {
        if (steps <= 0L) return 0L;
        return Math.min(MAX_REASONABLE_DAILY_STEPS, steps);
    }

    static StepUpdate computeStepUpdate(
            StepState prev,
            String currentDay,
            long rawTotal,
            long nowMs,
            long elapsedRealtimeMs) {
        if (rawTotal < 0L) {
            StepState safePrev = prev != null ? prev : new StepState(currentDay, -1L, 0L);
            long cur = clampSteps(safePrev.dayAccumulated);
            return new StepUpdate(safePrev, null, 0L, cur);
        }

        long safeElapsed = Math.max(0L, elapsedRealtimeMs);
        long bootMs = nowMs - safeElapsed;
        long dayStartMs = SyncScheduler.startOfDayMillis(currentDay);

        if (prev == null || prev.lastRawTotal < 0L || prev.lastDay.isEmpty()) {
            long initSteps = (bootMs >= dayStartMs) ? clampSteps(rawTotal) : 0L;
            return new StepUpdate(
                    new StepState(currentDay, rawTotal, initSteps),
                    null,
                    0L,
                    initSteps);
        }

        if (currentDay.equals(prev.lastDay)) {
            long delta = (rawTotal >= prev.lastRawTotal)
                    ? (rawTotal - prev.lastRawTotal)
                    : rawTotal;
            long totalToday = clampSteps(prev.dayAccumulated + Math.max(0L, delta));
            return new StepUpdate(
                    new StepState(currentDay, rawTotal, totalToday),
                    null,
                    0L,
                    totalToday);
        }

        String closedDay = prev.lastDay;
        long closedSteps = clampSteps(prev.dayAccumulated);
        long newDaySteps;
        if (bootMs >= dayStartMs || rawTotal < prev.lastRawTotal) {
            newDaySteps = clampSteps(rawTotal);
        } else if (prev.lastDay.equals(SyncScheduler.daysAgo(currentDay, 1))) {
            newDaySteps = clampSteps(rawTotal - prev.lastRawTotal);
        } else {
            newDaySteps = 0L;
        }
        return new StepUpdate(
                new StepState(currentDay, rawTotal, newDaySteps),
                closedDay,
                closedSteps,
                newDaySteps);
    }

    static boolean hasPermission(Context context) {
        return AndroidStepBridge.hasPermission(context);
    }

    static boolean hasHardwareSensor(Context context) {
        return AndroidStepBridge.hasHardwareSensor(context);
    }

    static int sampleSync(Context context, long timeoutMs) {
        return AndroidStepBridge.sampleSync(context, timeoutMs);
    }

    static void sampleThrottledAsync(Context context) {
        if (context == null) return;
        final Context appCtx = context.getApplicationContext();
        AppConfig cfg = AppConfig.get(appCtx);
        if (!cfg.isStepsAutoEnabled() || !AndroidStepBridge.hasPermission(appCtx)) {
            return;
        }
        long now = System.currentTimeMillis();
        synchronized (LOCK) {
            long last = cfg.getStepLastSampleMs();
            if (last > 0L && now - last < SAMPLE_THROTTLE_MS) {
                return;
            }
            cfg.setStepLastSampleMs(now);
        }
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                sampleSync(appCtx, 2000L);
            }
        }, "rj-step-sample");
        t.setDaemon(true);
        t.start();
    }

    private static final class AndroidStepBridge {
        static boolean hasPermission(Context context) {
            if (context == null) return false;
            if (Build.VERSION.SDK_INT < 29) return true;
            return context.checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION)
                    == PackageManager.PERMISSION_GRANTED;
        }

        static boolean hasHardwareSensor(Context context) {
            if (context == null) return false;
            try {
                SensorManager sm = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
                return sm != null && sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) != null;
            } catch (Exception ignored) {
                return false;
            }
        }

        static int sampleSync(Context context, long timeoutMs) {
            if (context == null) return -1;
            final Context appCtx = context.getApplicationContext();
            AppConfig cfg = AppConfig.get(appCtx);
            if (!cfg.isStepsAutoEnabled() || !hasPermission(appCtx)) {
                return -1;
            }

            final SensorManager sm = (SensorManager) appCtx.getSystemService(Context.SENSOR_SERVICE);
            if (sm == null) return -1;
            Sensor stepSensor = sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER);
            if (stepSensor == null) return -1;

            final AtomicLong rawReading = new AtomicLong(-1L);
            final CountDownLatch latch = new CountDownLatch(1);
            HandlerThread ht = new HandlerThread("rj-step-read");
            ht.start();
            SensorEventListener listener = new SensorEventListener() {
                @Override
                public void onSensorChanged(SensorEvent event) {
                    if (event != null && event.values != null && event.values.length > 0) {
                        long val = Math.round((double) event.values[0]);
                        if (val >= 0L) {
                            rawReading.compareAndSet(-1L, val);
                            latch.countDown();
                        }
                    }
                }

                @Override
                public void onAccuracyChanged(Sensor sensor, int accuracy) {
                }
            };

            try {
                Handler handler = new Handler(ht.getLooper());
                boolean registered = sm.registerListener(
                        listener, stepSensor, SensorManager.SENSOR_DELAY_NORMAL, handler);
                if (!registered) {
                    return -1;
                }
                latch.await(Math.max(300L, timeoutMs), TimeUnit.MILLISECONDS);
            } catch (Exception ignored) {
                return -1;
            } finally {
                try {
                    sm.unregisterListener(listener);
                } catch (Exception ignored) {
                }
                ht.quitSafely();
            }

            long raw = rawReading.get();
            if (raw < 0L) {
                return -1;
            }

            synchronized (LOCK) {
                long now = System.currentTimeMillis();
                long elapsed = SystemClock.elapsedRealtime();
                String today = SyncScheduler.todayDay(now);
                StepState prev = cfg.getStepState();
                StepUpdate upd = computeStepUpdate(prev, today, raw, now, elapsed);
                cfg.saveStepState(upd.nextState, now);

                EventQueue queue = EventQueue.get(appCtx);
                if (upd.closedDayOrNull != null && !upd.closedDayOrNull.isEmpty()) {
                    queue.saveDailySensorSteps(upd.closedDayOrNull, (int) upd.closedDaySteps);
                }
                queue.saveDailySensorSteps(today, (int) upd.currentDaySteps);
                return (int) upd.currentDaySteps;
            }
        }
    }
}
