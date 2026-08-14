package com.cardpager.companion;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelUuid;
import android.net.Uri;
import android.database.Cursor;
import android.provider.ContactsContract;
import java.util.LinkedHashMap;
import java.util.Map;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Queue;
import java.util.UUID;

public class BleBridgeService extends Service {
    public static final String ACTION_CONNECT = "com.cardpager.CONNECT";
    public static final String ACTION_STOP = "com.cardpager.STOP";

    private static final UUID SERVICE_UUID = UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E");
    private static final UUID RX_UUID = UUID.fromString("6E400002-B5A3-F393-E0A9-E50E24DCCA9E");
    private static final UUID TX_UUID = UUID.fromString("6E400003-B5A3-F393-E0A9-E50E24DCCA9E");
    private static final UUID CCC_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private static final String CHANNEL = "cardpager_bridge";
    private static final String PREFS = "cardpager_prefs";
    private static final String PREF_ENABLED = "auto_reconnect_enabled";

    // Works with the minimum BLE ATT MTU and avoids Lenovo/Android MTU races.
    private static final int SAFE_CHUNK = 18;
    private static final long SCAN_WATCHDOG_MS = 30_000L;

    private static volatile BleBridgeService INSTANCE;
    private static volatile boolean LINK_READY = false;
    private static volatile boolean HANDSHAKE_OK = false;
    private static volatile String STATE = "Stopped";
    private static volatile String PENDING_JSON = null;

    private BluetoothLeScanner scanner;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic rx;
    private BluetoothGattCharacteristic tx;
    private final StringBuilder incoming = new StringBuilder();
    private final Queue<byte[]> writes = new ArrayDeque<>();
    private boolean writing = false;
    private boolean scanning = false;
    private boolean bluetoothReceiverRegistered = false;
    private final Handler handler = new Handler(Looper.getMainLooper());

    public static boolean isReady() { return HANDSHAKE_OK; }
    public static String getState() { return STATE; }

    public static boolean isAutoReconnectEnabled(Context context) {
        return context.getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(PREF_ENABLED, false);
    }

    public static void migrateEnableIfUnset(Context context) {
        SharedPreferences p = context.getSharedPreferences(PREFS, MODE_PRIVATE);
        if (!p.contains(PREF_ENABLED)) p.edit().putBoolean(PREF_ENABLED, true).apply();
    }

    public static void enableAutoReconnect(Context context) {
        context.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(PREF_ENABLED, true).apply();
        ensureStarted(context);
    }

    public static void disableAutoReconnect(Context context) {
        context.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(PREF_ENABLED, false).apply();
        try { context.stopService(new Intent(context, BleBridgeService.class)); } catch (Exception ignored) {}
    }

    public static void ensureStarted(Context context) {
        if (!isAutoReconnectEnabled(context)) return;
        Intent i = new Intent(context, BleBridgeService.class).setAction(ACTION_CONNECT);
        try {
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i);
            else context.startService(i);
        } catch (Exception ignored) {
            // Android can reject a background FGS start in some situations. The
            // sticky service / BOOT receiver / next visible app launch will retry.
        }
    }

    private static void setState(String state) {
        STATE = state;
        BleBridgeService s = INSTANCE;
        if (s != null) s.updateForeground(state);
    }

    public static boolean sendToCardputer(String json) {
        BleBridgeService s = INSTANCE;
        if (s == null || !HANDSHAKE_OK) {
            PENDING_JSON = json; // keep the latest notification for reconnect
            return false;
        }
        s.sendLine(json);
        return true;
    }

    public static boolean sendDirectTest() {
        BleBridgeService s = INSTANCE;
        if (s == null || !HANDSHAKE_OK) return false;
        try {
            JSONObject o = new JSONObject();
            o.put("type", "notification");
            o.put("id", "direct-test");
            o.put("title", "CardPager TEST");
            o.put("text", "BLE OK — Olá! Příliš žluťoučký kůň. Acentos UTF-8 funcionando.");
            o.put("reply", false);
            s.sendLine(o.toString());
            return true;
        } catch (Exception e) { return false; }
    }

    @Override public void onCreate() {
        super.onCreate();
        INSTANCE = this;
        createChannel();
        startForeground(7, foregroundNotification("Auto reconnect active"));
        registerBluetoothReceiver();
        setState("Auto reconnect active; looking for CardPager");
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            disableAutoReconnect(this);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (intent != null && ACTION_CONNECT.equals(intent.getAction())) {
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(PREF_ENABLED, true).apply();
        }
        if (!isAutoReconnectEnabled(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        startScan();
        return START_STICKY;
    }

    @Override public void onDestroy() {
        LINK_READY = false;
        HANDSHAKE_OK = false;
        handler.removeCallbacksAndMessages(null);
        stopScanQuietly();
        closeGattQuietly();
        unregisterBluetoothReceiver();
        INSTANCE = null;
        STATE = "Stopped";
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    private boolean hasBluetoothPermissions() {
        return Build.VERSION.SDK_INT < 31 ||
                (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
                 checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED);
    }

    private boolean bluetoothOn() {
        BluetoothManager bm = getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = bm == null ? null : bm.getAdapter();
        return adapter != null && adapter.isEnabled();
    }

    private void scheduleReconnect(long delayMs) {
        if (!isAutoReconnectEnabled(this)) return;
        handler.removeCallbacks(reconnectRunnable);
        handler.postDelayed(reconnectRunnable, Math.max(0, delayMs));
    }

    private final Runnable reconnectRunnable = () -> {
        if (!LINK_READY && isAutoReconnectEnabled(BleBridgeService.this)) startScan();
    };

    private final Runnable scanWatchdog = () -> {
        if (!LINK_READY && scanning && isAutoReconnectEnabled(BleBridgeService.this)) {
            // Some Android vendor BLE stacks occasionally leave a filtered scan stale.
            // Restarting a low-power scan every 30s avoids having to reopen the app.
            stopScanQuietly();
            scheduleReconnect(1200);
        }
    };

    private void startScan() {
        if (LINK_READY || scanning || !isAutoReconnectEnabled(this)) return;
        HANDSHAKE_OK = false;
        if (!hasBluetoothPermissions()) {
            setState("Bluetooth permission missing; open app once");
            return;
        }
        BluetoothManager bm = getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = bm == null ? null : bm.getAdapter();
        if (adapter == null) { setState("Bluetooth unavailable"); return; }
        if (!adapter.isEnabled()) {
            setState("Bluetooth off; waiting automatically");
            return;
        }
        scanner = adapter.getBluetoothLeScanner();
        if (scanner == null) {
            setState("BLE scanner unavailable; retrying");
            scheduleReconnect(5000);
            return;
        }
        try {
            ScanFilter filter = new ScanFilter.Builder().setServiceUuid(new ParcelUuid(SERVICE_UUID)).build();
            // LOW_POWER because this scan is intentionally persistent while the
            // Cardputer firmware is not running.
            ScanSettings settings = new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_POWER).build();
            scanner.startScan(Collections.singletonList(filter), settings, scanCallback);
            scanning = true;
            setState("Searching automatically for CardPager");
            handler.removeCallbacks(scanWatchdog);
            handler.postDelayed(scanWatchdog, SCAN_WATCHDOG_MS);
        } catch (SecurityException e) {
            scanning = false;
            setState("BLE scan permission error");
        } catch (Exception e) {
            scanning = false;
            setState("BLE scan error; retrying");
            scheduleReconnect(4000);
        }
    }

    private void stopScanQuietly() {
        handler.removeCallbacks(scanWatchdog);
        if (scanner != null && scanning) {
            try { scanner.stopScan(scanCallback); } catch (Exception ignored) {}
        }
        scanning = false;
    }

    private final ScanCallback scanCallback = new ScanCallback() {
        @Override public void onScanResult(int callbackType, ScanResult result) {
            if (!hasBluetoothPermissions() || LINK_READY) return;
            try {
                stopScanQuietly();
                BluetoothDevice d = result.getDevice();
                setState("CardPager found; connecting");
                closeGattQuietly();
                gatt = d.connectGatt(BleBridgeService.this, false, gattCallback, BluetoothDevice.TRANSPORT_LE);
            } catch (SecurityException e) {
                setState("BLE connect permission error");
            } catch (Exception e) {
                setState("Connect failed; retrying");
                scheduleReconnect(2500);
            }
        }

        @Override public void onScanFailed(int errorCode) {
            scanning = false;
            setState("BLE scan failed " + errorCode + "; retrying");
            scheduleReconnect(4000);
        }
    };

    private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                setState("BLE connected; discovering service");
                try {
                    g.requestMtu(247); // optimization only; protocol does not depend on it
                    g.discoverServices();
                } catch (SecurityException ignored) {}
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                LINK_READY = false;
                HANDSHAKE_OK = false;
                rx = null;
                tx = null;
                synchronized (writes) { writes.clear(); writing = false; }
                try { g.close(); } catch (Exception ignored) {}
                if (gatt == g) gatt = null;
                setState("Disconnected; auto reconnect active");
                scheduleReconnect(1200);
            }
        }

        @Override public void onServicesDiscovered(BluetoothGatt g, int status) {
            BluetoothGattService s = g.getService(SERVICE_UUID);
            if (s == null) {
                setState("CardPager BLE service missing; retrying");
                try { g.disconnect(); } catch (Exception ignored) {}
                return;
            }
            rx = s.getCharacteristic(RX_UUID);
            tx = s.getCharacteristic(TX_UUID);
            if (rx == null || tx == null) {
                setState("CardPager BLE characteristics missing");
                try { g.disconnect(); } catch (Exception ignored) {}
                return;
            }
            try {
                g.setCharacteristicNotification(tx, true);
                BluetoothGattDescriptor ccc = tx.getDescriptor(CCC_UUID);
                if (ccc != null) {
                    if (Build.VERSION.SDK_INT >= 33)
                        g.writeDescriptor(ccc, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                    else {
                        ccc.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                        g.writeDescriptor(ccc);
                    }
                } else markLinkReady();
            } catch (SecurityException e) {
                setState("Could not enable BLE notifications");
            }
        }

        @Override public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor descriptor, int status) {
            markLinkReady();
        }

        @Override public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic characteristic, int status) {
            synchronized (writes) { writing = false; }
            pumpWrites();
        }

        @SuppressWarnings("deprecation")
        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic characteristic) {
            consume(characteristic.getValue());
        }
    };

    private void markLinkReady() {
        LINK_READY = true;
        HANDSHAKE_OK = false;
        handler.removeCallbacks(reconnectRunnable);
        stopScanQuietly();
        setState("BLE link ready; handshaking");
        try {
            JSONObject o = new JSONObject();
            o.put("type", "bridge");
            o.put("state", "ready");
            o.put("text", "Android companion ready");
            sendLine(o.toString());
        } catch (Exception ignored) {}

        handler.postDelayed(() -> {
            if (LINK_READY && !HANDSHAKE_OK) {
                HANDSHAKE_OK = true;
                setState("CONNECTED - automatic reconnect ON");
                try {
                    JSONObject ready = new JSONObject();
                    ready.put("type", "notification");
                    ready.put("id", "bridge-ready");
                    ready.put("title", "CardPager ready");
                    ready.put("text", "Android reconnected automatically. Waiting for WhatsApp.");
                    ready.put("reply", false);
                    sendLine(ready.toString());
                } catch (Exception ignored) {}
                flushAfterReconnect();
            }
        }, 1500);
    }

    private void markHandshakeOK() {
        HANDSHAKE_OK = true;
        setState("CONNECTED - automatic reconnect ON");
        flushAfterReconnect();
    }

    private void flushAfterReconnect() {
        String pending = PENDING_JSON;
        PENDING_JSON = null;
        if (pending != null) sendLine(pending);
        NotificationRelayService.resendAllWhatsApp();
    }

    private void sendLine(String json) {
        if (!LINK_READY || rx == null || gatt == null) return;
        byte[] all = (json + "\n").getBytes(StandardCharsets.UTF_8);
        synchronized (writes) {
            int offset = 0;
            while (offset < all.length) {
                int n = Math.min(SAFE_CHUNK, all.length - offset);
                byte[] part = new byte[n];
                System.arraycopy(all, offset, part, 0, n);
                writes.add(part);
                offset += n;
            }
        }
        pumpWrites();
    }

    private void pumpWrites() {
        byte[] data;
        synchronized (writes) {
            if (writing || writes.isEmpty() || gatt == null || rx == null) return;
            data = writes.poll();
            writing = true;
        }
        try {
            int result;
            if (Build.VERSION.SDK_INT >= 33)
                result = gatt.writeCharacteristic(rx, data, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
            else {
                rx.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
                rx.setValue(data);
                result = gatt.writeCharacteristic(rx) ? 0 : -1;
            }
            if (result != 0) {
                synchronized (writes) { writing = false; }
                setState("BLE write failed: " + result);
            }
        } catch (SecurityException e) {
            synchronized (writes) { writing = false; }
            setState("BLE write permission error");
        }
    }

    private void consume(byte[] value) {
        if (value == null || value.length == 0) return;
        incoming.append(new String(value, StandardCharsets.UTF_8));
        int idx;
        while ((idx = incoming.indexOf("\n")) >= 0) {
            String line = incoming.substring(0, idx);
            incoming.delete(0, idx + 1);
            handleLine(line);
        }
    }

    private void handleLine(String line) {
        try {
            JSONObject o = new JSONObject(line);
            String type = o.optString("type", "");
            if ("ack".equals(type) && "bridge".equals(o.optString("what"))) {
                markHandshakeOK();
            } else if ("reply".equals(type)) {
                boolean ok = NotificationRelayService.reply(o.optString("id"), o.optString("text"));
                sendStatus(ok ? "Reply delivered" : "Reply action expired");
            } else if ("media".equals(type)) {
                boolean ok = MediaControl.run(this, o.optString("cmd"));
                sendStatus(ok ? "Media command sent" : "No active media session");
            } else if ("contacts_request".equals(type)) {
                sendContactsToCardputer();
            } else if ("new_message".equals(type)) {
                boolean ok = WhatsAppLauncher.prepare(this, o.optString("phone"), o.optString("text"), o.optString("name"));
                sendStatus(ok ? "WhatsApp prepared - confirm Send on Android" : "WhatsApp prepared as Android tap notification");
            } else if ("new_whatsapp".equals(type)) {
                boolean ok = WhatsAppLauncher.prepare(this, o.optString("number"), o.optString("text"), "WhatsApp");
                sendStatus(ok ? "WhatsApp prepared" : "Use Android tap notification to open WhatsApp");
            }
        } catch (Exception ignored) {}
    }

    private void sendContactsToCardputer() {
        try {
            if (!ContactBook.hasPermission(this)) {
                sendStatus("Allow Contacts permission in CardPager Companion");
                JSONObject done = new JSONObject(); done.put("type", "contacts_done"); sendLine(done.toString());
                return;
            }
            java.util.List<ContactBook.Item> list = ContactBook.load(this, 40);
            for (ContactBook.Item c : list) {
                JSONObject item = new JSONObject();
                item.put("type", "contact"); item.put("name", c.name); item.put("phone", c.phone);
                sendLine(item.toString());
            }
            JSONObject done = new JSONObject(); done.put("type", "contacts_done"); done.put("count", list.size()); sendLine(done.toString());
        } catch (Exception ex) {
            sendStatus("Could not read Android contacts");
            try { JSONObject done = new JSONObject(); done.put("type", "contacts_done"); sendLine(done.toString()); } catch (Exception ignored) {}
        }
    }

    private void sendStatus(String text) {
        try {
            JSONObject o = new JSONObject();
            o.put("type", "status");
            o.put("text", text);
            sendLine(o.toString());
        } catch (Exception ignored) {}
    }

    private void registerBluetoothReceiver() {
        if (bluetoothReceiverRegistered) return;
        IntentFilter filter = new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED);
        try {
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(bluetoothStateReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            else registerReceiver(bluetoothStateReceiver, filter);
            bluetoothReceiverRegistered = true;
        } catch (Exception ignored) {}
    }

    private void unregisterBluetoothReceiver() {
        if (!bluetoothReceiverRegistered) return;
        try { unregisterReceiver(bluetoothStateReceiver); } catch (Exception ignored) {}
        bluetoothReceiverRegistered = false;
    }

    private final BroadcastReceiver bluetoothStateReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (!BluetoothAdapter.ACTION_STATE_CHANGED.equals(intent.getAction())) return;
            int state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR);
            if (state == BluetoothAdapter.STATE_ON) {
                setState("Bluetooth on; reconnecting automatically");
                scheduleReconnect(500);
            } else if (state == BluetoothAdapter.STATE_OFF) {
                LINK_READY = false;
                HANDSHAKE_OK = false;
                stopScanQuietly();
                closeGattQuietly();
                setState("Bluetooth off; waiting automatically");
            }
        }
    };

    private void closeGattQuietly() {
        BluetoothGatt old = gatt;
        gatt = null;
        if (old != null) {
            try { old.disconnect(); } catch (Exception ignored) {}
            try { old.close(); } catch (Exception ignored) {}
        }
        rx = null;
        tx = null;
    }

    private void createChannel() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel c = new NotificationChannel(CHANNEL, "CardPager BLE bridge", NotificationManager.IMPORTANCE_LOW);
        c.setDescription("Keeps CardPager BLE auto-reconnect active");
        nm.createNotificationChannel(c);
    }

    private Notification foregroundNotification(String text) {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentTitle("CardPager • auto reconnect ON")
                .setContentText(text)
                .setContentIntent(pi)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build();
    }

    private void updateForeground(String text) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.notify(7, foregroundNotification(text));
    }
}
