package com.chipichapa.droidlink.remote;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.util.Log;

import com.chipichapa.droidlink.DroidLinkLog;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;

public final class RemoteConnectionLayer {
    public interface ConnectionStateListener {
        void onConnectionStateChanged(boolean connected, int clientCount);
    }

    static final String PROTOCOL = "droidlink.remote.v1";

    private static final String SERVICE_NAME = "DroidLink";
    private static final String SERVICE_TYPE = "_droidlink._tcp.";

    private final Context appContext;
    private final Object lifecycleLock = new Object();
    private final Set<ConnectionStateListener> connectionStateListeners =
            new CopyOnWriteArraySet<>();

    private volatile SimpleWebSocketServer webSocketServer;
    private volatile LanServiceAdvertiser serviceAdvertiser;
    private BroadcastReceiver batteryReceiver;
    private volatile String lastBatteryStatusAndValueKey = "";
    private volatile int connectedClientCount;
    private boolean running;

    public RemoteConnectionLayer(Context context) {
        this.appContext = context.getApplicationContext();
    }

    public void start() throws IOException {
        synchronized (lifecycleLock) {
            if (running) {
                return;
            }

            try {
                Log.i(DroidLinkLog.TAG, "Starting remote layer");
                webSocketServer = new SimpleWebSocketServer(
                        this::sendHello,
                        this::handleClientCountChanged
                );
                serviceAdvertiser = new LanServiceAdvertiser(
                        appContext,
                        SERVICE_NAME,
                        SERVICE_TYPE
                );

                int port = webSocketServer.start();
                serviceAdvertiser.start(port);
                registerBatteryReceiver();
                running = true;
                Log.i(DroidLinkLog.TAG, "Remote layer started on WebSocket port " + port);
            } catch (IOException | RuntimeException exception) {
                stopLocked();
                throw exception;
            }
        }
    }

    public boolean isRunning() {
        synchronized (lifecycleLock) {
            return running;
        }
    }

    public void addConnectionStateListener(ConnectionStateListener listener) {
        connectionStateListeners.add(listener);
        listener.onConnectionStateChanged(isConnected(), connectedClientCount);
    }

    public void removeConnectionStateListener(ConnectionStateListener listener) {
        connectionStateListeners.remove(listener);
    }

    public boolean isConnected() {
        return connectedClientCount > 0;
    }

    public void stop() {
        synchronized (lifecycleLock) {
            stopLocked();
        }
    }

    private void stopLocked() {
        try {
            unregisterBatteryReceiver();
        } catch (RuntimeException exception) {
            Log.w(DroidLinkLog.TAG, "Failed to unregister battery receiver", exception);
        }

        try {
            LanServiceAdvertiser advertiser = serviceAdvertiser;
            if (advertiser != null) {
                advertiser.stop();
            }
        } catch (RuntimeException exception) {
            Log.w(DroidLinkLog.TAG, "Failed to stop NSD advertiser", exception);
        } finally {
            serviceAdvertiser = null;
        }

        try {
            SimpleWebSocketServer server = webSocketServer;
            if (server != null) {
                server.stop();
            }
        } catch (RuntimeException exception) {
            Log.w(DroidLinkLog.TAG, "Failed to stop WebSocket server", exception);
        } finally {
            webSocketServer = null;
        }

        if (connectedClientCount != 0) {
            handleClientCountChanged(0);
        }
        running = false;
    }

    private void registerBatteryReceiver() {
        if (batteryReceiver != null) {
            return;
        }

        Log.i(DroidLinkLog.TAG, "Registering battery change receiver");
        IntentFilter filter = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
        BatterySnapshot initialSnapshot = currentBatterySnapshot();
        lastBatteryStatusAndValueKey = initialSnapshot.statusAndValueKey();

        batteryReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                handleBatteryChanged(BatterySnapshot.fromIntent(intent));
            }
        };
        registerBatteryReceiverCompat(batteryReceiver, filter);
    }

    private void unregisterBatteryReceiver() {
        if (batteryReceiver == null) {
            return;
        }

        try {
            appContext.unregisterReceiver(batteryReceiver);
        } catch (IllegalArgumentException exception) {
            Log.w(DroidLinkLog.TAG, "Battery receiver was already unregistered", exception);
        } finally {
            batteryReceiver = null;
        }
    }

    private void handleBatteryChanged(BatterySnapshot snapshot) {
        String nextStatusAndValueKey = snapshot.statusAndValueKey();
        if (nextStatusAndValueKey.equals(lastBatteryStatusAndValueKey)) {
            return;
        }
        lastBatteryStatusAndValueKey = nextStatusAndValueKey;

        SimpleWebSocketServer server = webSocketServer;
        if (server == null || !server.hasClients()) {
            Log.i(DroidLinkLog.TAG, "Battery changed with no connected clients");
            return;
        }

        Log.i(DroidLinkLog.TAG, "Sending changed battery report to "
                + connectedClientCount
                + " connected clients");
        server.sendToAll(batteryMessage(snapshot));
    }

    private void sendHello(SimpleWebSocketServer.WebSocketClient client) {
        BatterySnapshot batterySnapshot = currentBatterySnapshot();
        Log.i(DroidLinkLog.TAG, "Sending hello snapshot to WebSocket client");
        client.sendText(helloMessage(batterySnapshot));
        Log.i(DroidLinkLog.TAG, "Sending battery report to new WebSocket client");
        client.sendText(batteryMessage(batterySnapshot));
    }

    private void handleClientCountChanged(int clientCount) {
        connectedClientCount = clientCount;
        Log.i(DroidLinkLog.TAG, "WebSocket clients connected: " + clientCount);
        for (ConnectionStateListener listener : connectionStateListeners) {
            listener.onConnectionStateChanged(isConnected(), clientCount);
        }
    }

    private BatterySnapshot currentBatterySnapshot() {
        return BatterySnapshot.fromIntent(registerBatteryReceiverCompat(
                null,
                new IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        ));
    }

    private Intent registerBatteryReceiverCompat(
            BroadcastReceiver receiver,
            IntentFilter filter
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return appContext.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        }
        return appContext.registerReceiver(receiver, filter);
    }

    private String helloMessage(BatterySnapshot batterySnapshot) {
        try {
            JSONObject service = new JSONObject();
            SimpleWebSocketServer server = webSocketServer;
            service.put("name", currentServiceName());
            service.put("type", SERVICE_TYPE);
            service.put("transport", "websocket");
            service.put("port", server == null ? -1 : server.getPort());

            JSONObject state = new JSONObject();
            state.put("battery", batterySnapshot.toJson());

            JSONObject message = new JSONObject();
            message.put("type", "hello");
            message.put("protocol", PROTOCOL);
            message.put("service", service);
            message.put("state", state);
            return message.toString();
        } catch (JSONException exception) {
            throw new IllegalStateException("Failed to build hello message", exception);
        }
    }

    private String currentServiceName() {
        LanServiceAdvertiser advertiser = serviceAdvertiser;
        if (advertiser == null) {
            return SERVICE_NAME;
        }
        return advertiser.getRegisteredServiceName();
    }

    private String batteryMessage(BatterySnapshot snapshot) {
        try {
            JSONObject message = new JSONObject();
            message.put("type", "battery");
            message.put("battery", snapshot.toJson());
            return message.toString();
        } catch (JSONException exception) {
            throw new IllegalStateException("Failed to build battery message", exception);
        }
    }
}
