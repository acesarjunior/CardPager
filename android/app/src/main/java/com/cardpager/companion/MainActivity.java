package com.cardpager.companion;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationManager;
import android.bluetooth.BluetoothAdapter;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {
    private TextView status;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable refresh = new Runnable() {
        @Override public void run() { updateStatus(); handler.postDelayed(this, 750); }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        status = findViewById(R.id.status);

        Button access = findViewById(R.id.notificationAccess);
        Button contacts = findViewById(R.id.contactsAccess);
        Button start = findViewById(R.id.startBridge);
        Button stop = findViewById(R.id.stopBridge);
        Button battery = findViewById(R.id.batterySettings);
        Button testDirect = findViewById(R.id.testDirect);
        Button testNotification = findViewById(R.id.testNotification);
        Button testQueue = findViewById(R.id.testQueue);

        access.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        contacts.setOnClickListener(v -> {
            if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[]{Manifest.permission.READ_CONTACTS}, 44);
            else Toast.makeText(this, "Contacts permission already enabled", Toast.LENGTH_SHORT).show();
        });
        start.setOnClickListener(v -> {
            if (requestNeededPermissions()) return;
            BleBridgeService.enableAutoReconnect(this);
            startBridge();
        });
        stop.setOnClickListener(v -> { BleBridgeService.disableAutoReconnect(this); updateStatus(); });
        battery.setOnClickListener(v -> {
            try {
                Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()));
                startActivity(i);
                Toast.makeText(this, "Open Battery and choose Unrestricted / Allow background activity", Toast.LENGTH_LONG).show();
            } catch (Exception e) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
        });
        testDirect.setOnClickListener(v -> {
            boolean ok = BleBridgeService.sendDirectTest();
            Toast.makeText(this, ok ? "UTF-8 test sent to Cardputer" : "Bridge handshake not ready", Toast.LENGTH_SHORT).show();
        });
        testNotification.setOnClickListener(v -> {
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 43);
                Toast.makeText(this, "Allow notifications, then tap the test again", Toast.LENGTH_LONG).show(); return;
            }
            TestNotificationHelper.post(this);
            Toast.makeText(this, "Android test notification posted", Toast.LENGTH_SHORT).show();
        });
        testQueue.setOnClickListener(v -> {
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 43);
                Toast.makeText(this, "Allow notifications, then tap Queue Test again", Toast.LENGTH_LONG).show(); return;
            }
            TestNotificationHelper.postQueue(this);
            Toast.makeText(this, "Queue/history test posted", Toast.LENGTH_SHORT).show();
        });

        BleBridgeService.migrateEnableIfUnset(this);
        if (!requestNeededPermissions() && BleBridgeService.isAutoReconnectEnabled(this)) startBridge();
    }

    @Override protected void onResume() {
        super.onResume(); handler.removeCallbacks(refresh); handler.post(refresh);
        if (!requestNeededPermissions() && BleBridgeService.isAutoReconnectEnabled(this)) startBridge();
    }
    @Override protected void onPause() { handler.removeCallbacks(refresh); super.onPause(); }

    private boolean requestNeededPermissions() {
        if (Build.VERSION.SDK_INT < 23) return false;
        List<String> needed = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 31) {
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.BLUETOOTH_SCAN);
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.BLUETOOTH_CONNECT);
        } else if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.ACCESS_FINE_LOCATION);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.POST_NOTIFICATIONS);
        if (!needed.isEmpty()) { requestPermissions(needed.toArray(new String[0]), 42); return true; }
        return false;
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 42 && BleBridgeService.isAutoReconnectEnabled(this)) startBridge();
        if (requestCode == 44) Toast.makeText(this,
                ContactBook.hasPermission(this) ? "Contacts enabled — M on Cardputer opens New Message" : "Contacts not enabled; New Message remains unavailable",
                Toast.LENGTH_LONG).show();
    }

    private void startBridge() {
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter != null && !adapter.isEnabled()) try { startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)); } catch (Exception ignored) {}
        BleBridgeService.ensureStarted(this); updateStatus();
    }

    private void updateStatus() {
        boolean accessGranted;
        if (Build.VERSION.SDK_INT >= 27) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            accessGranted = nm.isNotificationListenerAccessGranted(new ComponentName(this, NotificationRelayService.class));
        } else {
            String enabled = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
            accessGranted = enabled != null && enabled.contains(getPackageName());
        }
        status.setText(
                "Notification access: " + (accessGranted ? "OK" : "NOT ENABLED") +
                "\nContacts for New Message: " + (ContactBook.hasPermission(this) ? "OK" : "optional / not enabled") +
                "\nNotification listener: " + (NotificationRelayService.isConnected() ? "CONNECTED" : "not connected") +
                "\nAuto reconnect: " + (BleBridgeService.isAutoReconnectEnabled(this) ? "ON" : "OFF") +
                "\nBLE: " + BleBridgeService.getState() +
                "\nBridge handshake: " + (BleBridgeService.isReady() ? "OK" : "waiting") +
                "\n\nLast notification event:\n" + NotificationRelayService.getLastEvent());
    }
}
