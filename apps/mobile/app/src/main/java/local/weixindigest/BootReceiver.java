package local.weixindigest;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (Intent.ACTION_SHUTDOWN.equals(action)) {
            StepTracker.sampleSync(context, 1500L);
        } else if (Intent.ACTION_BOOT_COMPLETED.equals(action)) {
            UploadJob.reschedule(context);
            WeixinListener.requestRebindIfEnabled(context);
            StepTracker.sampleThrottledAsync(context);
        } else if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            UploadJob.reschedule(context);
            WeixinListener.forceReconnectIfDisconnected(context, true);
            StepTracker.sampleThrottledAsync(context);
        }
    }
}
