package org.itantra.relay;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

public final class MainActivity extends Activity {
    private static final int PERMISSIONS = 10;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView status;
    private TextView metrics;
    private Button action;

    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            RelayService.Snapshot snapshot = RelayService.snapshot();
            status.setText(snapshot.status);
            metrics.setText(snapshot.peers + " peers  •  " + snapshot.forwarded + " packets relayed\n" +
                    snapshot.dropped + " unsafe/duplicate packets dropped");
            action.setText(snapshot.running ? "STOP RELAY" : "START RELAY");
            handler.postDelayed(this, 750);
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(buildUi());
        action.setOnClickListener(v -> {
            if (RelayService.snapshot().running) {
                startService(new Intent(this, RelayService.class).setAction(RelayService.ACTION_STOP));
            } else if (hasRadioPermission()) {
                Intent intent = new Intent(this, RelayService.class).setAction(RelayService.ACTION_START);
                startForegroundService(intent);
            } else requestRadioPermission();
        });
        // Compatibility builds can be provisioned once by ADB/device-owner tooling while
        // remaining absent from the launcher. A firmware build receives boot directly.
        if (getIntent().getBooleanExtra("provision", false) && hasRadioPermission()) {
            startRelay();
            finish();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        handler.post(refresh);
    }

    @Override protected void onPause() {
        handler.removeCallbacks(refresh);
        super.onPause();
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == PERMISSIONS && hasRadioPermission()) action.performClick();
    }

    private boolean hasRadioPermission() {
        String permission = Build.VERSION.SDK_INT >= 33
                ? Manifest.permission.NEARBY_WIFI_DEVICES : Manifest.permission.ACCESS_FINE_LOCATION;
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    private void startRelay() {
        Intent relay = new Intent(this, RelayService.class).setAction(RelayService.ACTION_START);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(relay);
        else startService(relay);
    }

    private void requestRadioPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(
                    new String[]{Manifest.permission.NEARBY_WIFI_DEVICES, Manifest.permission.POST_NOTIFICATIONS}, PERMISSIONS);
        } else {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, PERMISSIONS);
            if (!isLocationEnabled()) {
                startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
            }
        }
    }

    private boolean isLocationEnabled() {
        return Settings.Secure.getInt(
                getContentResolver(), Settings.Secure.LOCATION_MODE, Settings.Secure.LOCATION_MODE_OFF
        ) != Settings.Secure.LOCATION_MODE_OFF;
    }

    private LinearLayout buildUi() {
        int pad = dp(28);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, dp(42), pad, pad);
        root.setBackgroundColor(Color.rgb(244, 247, 251));

        TextView brand = text("ITANTRA  /  RELAY AGENT", 14, Color.rgb(37, 99, 235));
        TextView title = text("Help emergency packets travel farther", 28, Color.rgb(20, 31, 48));
        title.setPadding(0, dp(18), 0, dp(12));
        TextView body = text("This phone forwards bounded iTantra protocol packets. It has no inbox, speech model or message viewer.", 16, Color.rgb(83, 99, 121));
        body.setPadding(0, 0, 0, dp(28));
        status = text("Relay is stopped", 20, Color.rgb(20, 31, 48));
        metrics = text("0 peers  •  0 packets relayed", 14, Color.rgb(83, 99, 121));
        metrics.setPadding(0, dp(10), 0, dp(26));
        action = new Button(this);
        action.setText("START RELAY");
        action.setTextSize(15);
        action.setTextColor(Color.WHITE);
        action.setBackgroundColor(Color.rgb(37, 99, 235));
        action.setMinHeight(dp(56));
        TextView privacy = text("PRIVACY BOUNDARY\nThe relay records counters only. Message frames are never rendered or spoken and are kept only in memory while being forwarded.", 13, Color.rgb(83, 99, 121));
        privacy.setPadding(0, dp(30), 0, 0);

        root.addView(brand);
        root.addView(title);
        root.addView(body);
        root.addView(status);
        root.addView(metrics);
        root.addView(action, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(58)));
        root.addView(privacy);
        return root;
    }

    private TextView text(String value, int sp, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(sp);
        view.setTextColor(color);
        view.setGravity(Gravity.START);
        view.setLineSpacing(0, 1.15f);
        return view;
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
