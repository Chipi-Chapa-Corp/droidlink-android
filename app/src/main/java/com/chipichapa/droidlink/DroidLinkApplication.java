package com.chipichapa.droidlink;

import android.app.Application;
import android.util.Log;

import com.chipichapa.droidlink.remote.RemoteConnectionLayer;

public class DroidLinkApplication extends Application {
    private RemoteConnectionLayer remoteConnectionLayer;

    @Override
    public void onCreate() {
        super.onCreate();

        Thread.UncaughtExceptionHandler previousHandler =
                Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
            Log.e(DroidLinkLog.TAG, "Uncaught exception on " + thread.getName(), throwable);
            if (previousHandler != null) {
                previousHandler.uncaughtException(thread, throwable);
            }
        });

        remoteConnectionLayer = new RemoteConnectionLayer(this);
        try {
            RemoteConnectionService.start(this);
        } catch (RuntimeException exception) {
            Log.e(DroidLinkLog.TAG, "Failed to request remote service start", exception);
        }
    }

    public RemoteConnectionLayer getRemoteConnectionLayer() {
        return remoteConnectionLayer;
    }
}
