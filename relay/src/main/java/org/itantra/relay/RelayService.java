package org.itantra.relay;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.wifi.p2p.WifiP2pInfo;
import android.net.wifi.p2p.WifiP2pManager;
import android.os.Build;
import android.os.IBinder;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** Minimal, UI-independent Wi-Fi Direct group owner and opaque packet forwarder. */
public final class RelayService extends Service {
    public static final String ACTION_START = "org.itantra.relay.START";
    public static final String ACTION_STOP = "org.itantra.relay.STOP";
    private static final int PORT = 28973;
    private static final int NOTIFICATION_ID = 73;
    private static final int MAX_FRAME_CHARS = 48_000;
    private static final int MAX_PEERS = 8;
    private static final long MAX_PACKET_AGE_MS = 10 * 60_000L;
    private static final String CHANNEL = "itantra-relay";

    public static final class Snapshot {
        public final boolean running;
        public final String status;
        public final int peers;
        public final int forwarded;
        public final int dropped;
        Snapshot(boolean running, String status, int peers, int forwarded, int dropped) {
            this.running = running;
            this.status = status;
            this.peers = peers;
            this.forwarded = forwarded;
            this.dropped = dropped;
        }
    }

    private static volatile Snapshot current = new Snapshot(false, "Relay is stopped", 0, 0, 0);
    public static Snapshot snapshot() { return current; }

    private WifiP2pManager manager;
    private WifiP2pManager.Channel channel;
    private boolean receiverRegistered;
    private volatile boolean running;
    private ServerSocket server;
    private final ExecutorService io = Executors.newCachedThreadPool();
    private final ConcurrentHashMap<String, Peer> peers = new ConcurrentHashMap<>();
    private final AtomicInteger forwarded = new AtomicInteger();
    private final AtomicInteger dropped = new AtomicInteger();
    private final Map<String, Boolean> seen = new LinkedHashMap<String, Boolean>(600, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) { return size() > 512; }
    };
    private String relayId;

    private final BroadcastReceiver p2pReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION.equals(intent.getAction())) requestConnectionInfo();
            if (WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION.equals(intent.getAction())) {
                int state = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1);
                if (state != WifiP2pManager.WIFI_P2P_STATE_ENABLED) publish("Wi-Fi Direct is disabled");
            }
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        Context storage = Build.VERSION.SDK_INT >= 24 ? createDeviceProtectedStorageContext() : this;
        SharedPreferences preferences = storage.getSharedPreferences("relay", MODE_PRIVATE);
        relayId = preferences.getString("id", null);
        if (relayId == null) {
            relayId = "relay-" + UUID.randomUUID().toString().substring(0, 8);
            preferences.edit().putString("id", relayId).apply();
        }
        manager = (WifiP2pManager) getSystemService(WIFI_P2P_SERVICE);
        if (manager != null) channel = manager.initialize(this, getMainLooper(), () -> publish("Wi-Fi Direct channel lost · restart relay"));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopRelay();
            stopSelf();
            return START_NOT_STICKY;
        }
        startForeground(NOTIFICATION_ID, notification("Starting secure packet relay"));
        startRelay();
        return START_STICKY;
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onDestroy() {
        stopRelay();
        io.shutdownNow();
        super.onDestroy();
    }

    @SuppressLint("MissingPermission")
    private void startRelay() {
        if (running) return;
        if (manager == null || channel == null) {
            publish("Wi-Fi Direct is unavailable on this phone");
            return;
        }
        if (!hasRadioPermission()) {
            publish("Nearby-device permission is required");
            return;
        }
        registerP2pReceiver();
        running = true;
        publish("Preparing a private relay group…");
        manager.cancelConnect(channel, new SimpleAction(() -> manager.removeGroup(channel,
                new SimpleAction(this::createGroup, this::createGroup)), this::createGroup));
    }

    @SuppressLint("MissingPermission")
    private void createGroup() {
        if (!running || manager == null || channel == null) return;
        manager.createGroup(channel, new WifiP2pManager.ActionListener() {
            @Override public void onSuccess() {
                publish("Relay ready · connect A and D from their iTantra apps");
                requestConnectionInfo();
            }
            @Override public void onFailure(int reason) {
                publish(reason == WifiP2pManager.BUSY
                        ? "Wi-Fi is busy · turn Wi-Fi off/on and retry"
                        : "Could not create relay group (code " + reason + ")");
            }
        });
    }

    @SuppressLint("MissingPermission")
    private void requestConnectionInfo() {
        if (!running || manager == null || channel == null || !hasRadioPermission()) return;
        manager.requestConnectionInfo(channel, this::onConnectionInfo);
    }

    private synchronized void onConnectionInfo(WifiP2pInfo info) {
        if (!info.groupFormed || !info.isGroupOwner) return;
        if (server != null && !server.isClosed()) return;
        io.execute(() -> {
            try {
                server = new ServerSocket();
                server.setReuseAddress(true);
                server.bind(new InetSocketAddress(PORT));
                publish("Relay online · waiting for iTantra phones");
                while (running) {
                    Socket socket = server.accept();
                    if (peers.size() >= MAX_PEERS) { dropped.incrementAndGet(); socket.close(); continue; }
                    register(socket);
                }
            } catch (Exception error) {
                if (running) publish("Relay socket stopped · " + safe(error));
            }
        });
    }

    private void register(Socket socket) throws Exception {
        socket.setKeepAlive(true);
        socket.setTcpNoDelay(true);
        Peer peer = new Peer(socket);
        peers.put(peer.id, peer);
        peer.send(helloFrame());
        publish("Phone joined · waiting for its verified identity");
        io.execute(() -> readLoop(peer));
    }

    private void readLoop(Peer source) {
        try {
            DataInputStream input = new DataInputStream(source.socket.getInputStream());
            while (running && !source.socket.isClosed()) {
                String raw = input.readUTF();
                if (raw.length() > MAX_FRAME_CHARS) { dropped.incrementAndGet(); continue; }
                handle(source, new JSONObject(raw), raw);
            }
        } catch (Exception ignored) {
        } finally {
            peers.remove(source.id);
            source.close();
            broadcastDirectory();
            publish(peers.isEmpty() ? "Relay online · waiting for iTantra phones" : "Relay active");
        }
    }

    private void handle(Peer source, JSONObject frame, String raw) {
        String type = frame.optString("type", "message");
        if ("hello".equals(type)) {
            source.nodeId = clean(frame.optString("node", ""), 64);
            source.name = clean(frame.optString("name", "iTantra phone"), 80);
            source.language = clean(frame.optString("language", "hi"), 12);
            source.publicKey = clean(frame.optString("publicKey", ""), 512);
            broadcastDirectory();
            publish("Relay active · " + identifiedCount() + " verified phone(s)");
            return;
        }
        if ("probe".equals(type)) {
            JSONObject reply = new JSONObject();
            put(reply, "v", 3); put(reply, "type", "probe-reply");
            put(reply, "id", frame.optString("id")); put(reply, "sentAt", frame.optLong("sentAt"));
            source.send(reply.toString());
            return;
        }
        if ("message".equals(type) || "sealed-message".equals(type)) {
            String id = clean(frame.optString("id", ""), 100);
            int hop = frame.optInt("hop", 0);
            int maxHops = Math.min(8, Math.max(1, frame.optInt("maxHops", 1)));
            long sentAt = frame.optLong("sentAt", System.currentTimeMillis());
            if (id.isEmpty() || !markNew(id) || hop >= maxHops || Math.abs(System.currentTimeMillis() - sentAt) > MAX_PACKET_AGE_MS) {
                dropped.incrementAndGet(); publish(current.status); return;
            }
            put(frame, "hop", hop + 1);
            forward(source, frame.toString(), frame.optString("to", "*"));
            return;
        }
        if ("ack".equals(type) || "read".equals(type) || "probe-reply".equals(type)) forward(source, raw, "*");
        else dropped.incrementAndGet();
    }

    private void forward(Peer source, String raw, String destination) {
        int sent = 0;
        for (Peer target : peers.values()) {
            if (target == source || target.nodeId.isEmpty()) continue;
            if (!"*".equals(destination) && !destination.equals(target.nodeId)) continue;
            if (target.send(raw)) sent++;
        }
        if (sent > 0) forwarded.addAndGet(sent); else dropped.incrementAndGet();
        publish("Relay active · forwarding opaque packets");
    }

    private void broadcastDirectory() {
        JSONArray contacts = new JSONArray();
        for (Peer peer : peers.values()) {
            if (peer.nodeId.isEmpty()) continue;
            JSONObject contact = new JSONObject();
            put(contact, "id", peer.nodeId); put(contact, "name", peer.name); put(contact, "language", peer.language);
            if (!peer.publicKey.isEmpty()) put(contact, "publicKey", peer.publicKey);
            contacts.put(contact);
        }
        JSONObject directory = new JSONObject();
        put(directory, "v", 4); put(directory, "type", "directory"); put(directory, "contacts", contacts);
        String raw = directory.toString();
        for (Peer peer : peers.values()) peer.send(raw);
    }

    private String helloFrame() {
        JSONObject hello = new JSONObject();
        put(hello, "v", 4); put(hello, "type", "hello"); put(hello, "node", relayId);
        put(hello, "name", "iTantra blind relay"); put(hello, "language", "und"); put(hello, "role", "relay");
        return hello.toString();
    }

    @SuppressLint("MissingPermission")
    private void stopRelay() {
        running = false;
        try { if (server != null) server.close(); } catch (Exception ignored) {}
        server = null;
        for (Peer peer : new ArrayList<>(peers.values())) peer.close();
        peers.clear();
        if (manager != null && channel != null && hasRadioPermission()) {
            manager.removeGroup(channel, new SimpleAction(() -> {}, () -> {}));
        }
        if (receiverRegistered) {
            try { unregisterReceiver(p2pReceiver); } catch (Exception ignored) {}
            receiverRegistered = false;
        }
        current = new Snapshot(false, "Relay is stopped", 0, forwarded.get(), dropped.get());
        stopForeground(STOP_FOREGROUND_REMOVE);
    }

    private void registerP2pReceiver() {
        if (receiverRegistered) return;
        IntentFilter filter = new IntentFilter();
        filter.addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION);
        filter.addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(p2pReceiver, filter, Context.RECEIVER_EXPORTED);
        else registerReceiver(p2pReceiver, filter);
        receiverRegistered = true;
    }

    private boolean hasRadioPermission() {
        String permission = Build.VERSION.SDK_INT >= 33 ? Manifest.permission.NEARBY_WIFI_DEVICES : Manifest.permission.ACCESS_FINE_LOCATION;
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    private int identifiedCount() {
        int count = 0;
        for (Peer peer : peers.values()) if (!peer.nodeId.isEmpty()) count++;
        return count;
    }

    private synchronized boolean markNew(String id) {
        if (seen.containsKey(id)) return false;
        seen.put(id, true);
        return true;
    }

    private void publish(String status) {
        current = new Snapshot(running, status, identifiedCount(), forwarded.get(), dropped.get());
        if (running) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            nm.notify(NOTIFICATION_ID, notification(status));
        }
    }

    private Notification notification(String status) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        nm.createNotificationChannel(
                new NotificationChannel(CHANNEL, "iTantra safety relay", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_upload)
                .setContentTitle("iTantra relay active")
                .setContentText(status)
                .setOngoing(true)
                .setContentIntent(open)
                .build();
    }

    private static String clean(String value, int limit) {
        if (value == null) return "";
        return value.substring(0, Math.min(value.length(), limit));
    }
    private static String safe(Exception error) { return error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage(); }
    private static void put(JSONObject object, String key, Object value) { try { object.put(key, value); } catch (Exception ignored) {} }

    private static final class SimpleAction implements WifiP2pManager.ActionListener {
        private final Runnable success;
        private final Runnable failure;
        SimpleAction(Runnable success, Runnable failure) { this.success = success; this.failure = failure; }
        @Override public void onSuccess() { success.run(); }
        @Override public void onFailure(int reason) { failure.run(); }
    }

    private static final class Peer {
        final String id;
        final Socket socket;
        final DataOutputStream output;
        volatile String nodeId = "";
        volatile String name = "iTantra phone";
        volatile String language = "hi";
        volatile String publicKey = "";
        Peer(Socket socket) throws Exception {
            this.socket = socket;
            this.id = socket.getRemoteSocketAddress().toString();
            this.output = new DataOutputStream(socket.getOutputStream());
        }
        synchronized boolean send(String raw) {
            try { output.writeUTF(raw); output.flush(); return true; }
            catch (Exception ignored) { close(); return false; }
        }
        void close() { try { socket.close(); } catch (Exception ignored) {} }
    }
}
