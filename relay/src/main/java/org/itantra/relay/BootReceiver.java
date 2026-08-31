package org.itantra.relay;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;

/** Starts the firmware relay without requiring a launcher activity or user interaction. */
public final class BootReceiver extends BroadcastReceiver {
    private static final String TAG = "ITantraBoot";

    @Override public void onReceive(Context context, Intent intent) {
        String action = intent == null ? "" : intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(action)
                && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) return;

        Intent service = new Intent(context, RelayService.class).setAction(RelayService.ACTION_START);
        try {
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(service);
            else context.startService(service);
            Log.i(TAG, "Emergency relay start requested after " + action);
        } catch (RuntimeException error) {
            Log.e(TAG, "Unable to start emergency relay", error);
        }
    }
}
