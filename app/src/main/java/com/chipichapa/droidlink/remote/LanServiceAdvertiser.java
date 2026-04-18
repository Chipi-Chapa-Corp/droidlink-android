package com.chipichapa.droidlink.remote;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.util.Log;

import com.chipichapa.droidlink.DroidLinkLog;

final class LanServiceAdvertiser {
    private final NsdManager nsdManager;
    private final String serviceName;
    private final String serviceType;

    private NsdManager.RegistrationListener registrationListener;
    private boolean registered;
    private String registeredServiceName;

    LanServiceAdvertiser(Context context, String serviceName, String serviceType) {
        this.nsdManager = (NsdManager) context.getSystemService(Context.NSD_SERVICE);
        this.serviceName = serviceName;
        this.serviceType = serviceType;
        this.registeredServiceName = serviceName;
    }

    synchronized void start(int port) {
        if (registered || registrationListener != null) {
            return;
        }

        if (nsdManager == null) {
            Log.e(DroidLinkLog.TAG, "NSD manager is unavailable");
            return;
        }

        NsdServiceInfo serviceInfo = new NsdServiceInfo();
        serviceInfo.setServiceName(serviceName);
        serviceInfo.setServiceType(serviceType);
        serviceInfo.setPort(port);
        serviceInfo.setAttribute("protocol", RemoteConnectionLayer.PROTOCOL);
        serviceInfo.setAttribute("transport", "websocket");

        registrationListener = new NsdManager.RegistrationListener() {
            @Override
            public void onServiceRegistered(NsdServiceInfo info) {
                synchronized (LanServiceAdvertiser.this) {
                    registered = true;
                    registeredServiceName = info.getServiceName();
                }
                Log.i(DroidLinkLog.TAG, "NSD registered " + info.getServiceName()
                        + " on port " + port);
            }

            @Override
            public void onRegistrationFailed(NsdServiceInfo info, int errorCode) {
                synchronized (LanServiceAdvertiser.this) {
                    registered = false;
                    registrationListener = null;
                }
                Log.e(DroidLinkLog.TAG, "NSD registration failed: " + errorCode);
            }

            @Override
            public void onServiceUnregistered(NsdServiceInfo info) {
                synchronized (LanServiceAdvertiser.this) {
                    registered = false;
                    registrationListener = null;
                }
                Log.i(DroidLinkLog.TAG, "NSD unregistered " + info.getServiceName());
            }

            @Override
            public void onUnregistrationFailed(NsdServiceInfo info, int errorCode) {
                Log.e(DroidLinkLog.TAG, "NSD unregistration failed: " + errorCode);
            }
        };

        nsdManager.registerService(
                serviceInfo,
                NsdManager.PROTOCOL_DNS_SD,
                registrationListener
        );
    }

    synchronized void stop() {
        if (registrationListener == null) {
            return;
        }

        try {
            nsdManager.unregisterService(registrationListener);
        } catch (RuntimeException exception) {
            Log.w(DroidLinkLog.TAG, "NSD service was already unregistered or unavailable",
                    exception);
            registrationListener = null;
            registered = false;
        }
    }

    synchronized String getRegisteredServiceName() {
        return registeredServiceName;
    }
}
