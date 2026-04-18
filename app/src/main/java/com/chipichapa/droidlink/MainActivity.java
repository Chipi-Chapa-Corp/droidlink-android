package com.chipichapa.droidlink;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import android.view.Gravity;
import android.widget.TextView;

import com.chipichapa.droidlink.remote.RemoteConnectionLayer;

public class MainActivity extends Activity implements RemoteConnectionLayer.ConnectionStateListener {
    private TextView stateTextView;
    private RemoteConnectionLayer remoteConnectionLayer;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        stateTextView = new TextView(this);
        stateTextView.setGravity(Gravity.CENTER);
        stateTextView.setTextSize(24);

        setContentView(stateTextView);
        if (getApplication() instanceof DroidLinkApplication) {
            remoteConnectionLayer =
                    ((DroidLinkApplication) getApplication()).getRemoteConnectionLayer();
        } else {
            Log.e(DroidLinkLog.TAG, "Unexpected application class: "
                    + getApplication().getClass().getName());
        }
        updateConnectionState(remoteConnectionLayer != null && remoteConnectionLayer.isConnected());
    }

    @Override
    protected void onStart() {
        super.onStart();

        if (remoteConnectionLayer != null) {
            remoteConnectionLayer.addConnectionStateListener(this);
        }
    }

    @Override
    protected void onStop() {
        if (remoteConnectionLayer != null) {
            remoteConnectionLayer.removeConnectionStateListener(this);
        }

        super.onStop();
    }

    @Override
    public void onConnectionStateChanged(boolean connected, int clientCount) {
        Log.i(DroidLinkLog.TAG, "UI connection state: connected="
                + connected
                + ", clients="
                + clientCount);
        runOnUiThread(() -> updateConnectionState(connected));
    }

    private void updateConnectionState(boolean connected) {
        stateTextView.setText(connected ? "connected" : "disconnected");
    }
}
