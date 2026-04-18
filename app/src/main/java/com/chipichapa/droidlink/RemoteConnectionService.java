package com.chipichapa.droidlink;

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
import android.util.Log;

import com.chipichapa.droidlink.remote.RemoteConnectionLayer;

import java.io.IOException;

public class RemoteConnectionService extends Service {
    private static final String CHANNEL_ID = "droidlink_remote";
    private static final int NOTIFICATION_ID = 1;

    private RemoteConnectionLayer remoteConnectionLayer;
    private Thread remoteStartupThread;

    public static void start(Context context) {
        Intent intent = new Intent(context, RemoteConnectionService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent);
        } else {
            context.startService(intent);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();

        Log.i(DroidLinkLog.TAG, "Remote service created");
        remoteConnectionLayer =
                ((DroidLinkApplication) getApplication()).getRemoteConnectionLayer();
        startForegroundServiceNotification();
        startRemoteLayer();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Log.i(DroidLinkLog.TAG, "Remote service start command");
        startRemoteLayer();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        Log.i(DroidLinkLog.TAG, "Remote service destroyed");
        if (remoteConnectionLayer != null) {
            remoteConnectionLayer.stop();
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void startForegroundServiceNotification() {
        createNotificationChannel();
        Notification notification = buildNotification();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            );
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }

        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                getString(R.string.remote_service_channel_name),
                NotificationManager.IMPORTANCE_LOW
        );
        channel.setDescription(getString(R.string.remote_service_channel_description));
        NotificationManager notificationManager =
                (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (notificationManager != null) {
            notificationManager.createNotificationChannel(channel);
        }
    }

    private Notification buildNotification() {
        Intent activityIntent = new Intent(this, MainActivity.class);
        int pendingIntentFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            pendingIntentFlags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pendingIntent = PendingIntent.getActivity(
                this,
                0,
                activityIntent,
                pendingIntentFlags
        );

        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            builder = new Notification.Builder(this, CHANNEL_ID);
        } else {
            builder = new Notification.Builder(this);
        }

        return builder
                .setContentTitle(getString(R.string.remote_service_notification_title))
                .setContentText(getString(R.string.remote_service_notification_text))
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentIntent(pendingIntent)
                .setOngoing(true)
                .build();
    }

    private synchronized void startRemoteLayer() {
        if (remoteConnectionLayer == null || remoteConnectionLayer.isRunning()) {
            return;
        }
        if (remoteStartupThread != null && remoteStartupThread.isAlive()) {
            return;
        }

        remoteStartupThread = new Thread(() -> {
            try {
                remoteConnectionLayer.start();
            } catch (IOException | RuntimeException exception) {
                Log.e(DroidLinkLog.TAG, "Remote layer failed during service startup", exception);
            }
        }, "DroidLinkRemoteStart");
        remoteStartupThread.start();
    }
}
