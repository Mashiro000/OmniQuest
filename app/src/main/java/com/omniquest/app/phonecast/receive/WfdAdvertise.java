package com.omniquest.app.phonecast.receive;

import android.content.Context;
import android.content.ContextWrapper;
import android.net.MacAddress;
import android.net.wifi.p2p.WifiP2pConfig;
import android.net.wifi.p2p.WifiP2pDevice;
import android.net.wifi.p2p.WifiP2pManager;
import android.net.wifi.p2p.WifiP2pWfdInfo;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

// Runs via Shizuku shell (uid=2000: CONFIGURE_WIFI_DISPLAY + MANAGE_WIFI_NETWORK_SELECTION).
public final class WfdAdvertise {
    private static final String TAG = "WfdAdvertise";

    public static void main(String[] args) throws Exception {
        String mode = args.length > 0 ? args[0] : "on";
        boolean enabled = !"off".equals(mode);
        boolean approveMode = "approve".equals(mode);

        Looper.prepareMainLooper();
        Handler handler = new Handler(Looper.getMainLooper());
        Class<?> at = Class.forName("android.app.ActivityThread");
        Context system = (Context) at.getMethod("getSystemContext").invoke(at.getMethod("systemMain").invoke(null));
        Context baseCtx = system.createPackageContext("com.android.shell", 0);
        Context ctx = new ContextWrapper(baseCtx) {
            @Override public String getPackageName() { return "com.android.shell"; }
            @Override public String getOpPackageName() { return "com.android.shell"; }
        };

        WifiP2pManager manager = ctx.getSystemService(WifiP2pManager.class);
        WifiP2pManager.Channel channel = manager.initialize(ctx, Looper.getMainLooper(), null);

        if (approveMode && args.length >= 2) {
            String macStr = args[1];
            registerApprover(manager, channel, macStr);
            // Keep alive for up to 90s while the peer connects
            handler.postDelayed(() -> System.exit(0), 90_000L);
            Looper.loop();
            return;
        }

        WifiP2pWfdInfo info = new WifiP2pWfdInfo();
        info.setEnabled(enabled);
        info.setDeviceType(1); // PRIMARY_SINK
        info.setSessionAvailable(enabled);
        info.setControlPort(7236);
        info.setMaxThroughput(50);

        handler.postDelayed(() -> System.exit(2), 7000);

        manager.setWfdInfo(channel, info, new WifiP2pManager.ActionListener() {
            @Override
            public void onSuccess() {
                System.out.println("WFD_OK");
                System.out.flush();
                System.exit(0);
            }

            @Override
            public void onFailure(int reason) {
                System.out.println("WFD_ERROR " + reason);
                System.out.flush();
                System.exit(1);
            }
        });

        Looper.loop();
    }

    private static void registerApprover(
            WifiP2pManager manager,
            WifiP2pManager.Channel channel,
            String macStr
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return;
        try {
            MacAddress mac = MacAddress.fromString(macStr);
            manager.addExternalApprover(channel, mac, new WifiP2pManager.ExternalApproverRequestListener() {
                @Override
                public void onAttached(MacAddress deviceAddress) {
                    Log.i(TAG, "ExternalApprover ATTACHED for " + deviceAddress);
                }

                @Override
                public void onDetached(MacAddress deviceAddress, int reason) {
                    Log.i(TAG, "ExternalApprover detached for " + deviceAddress + " reason=" + reason);
                }

                @Override
                public void onConnectionRequested(int requestType, WifiP2pConfig config, WifiP2pDevice device) {
                    try {
                        MacAddress target = (device != null && device.deviceAddress != null)
                                ? MacAddress.fromString(device.deviceAddress)
                                : mac;
                        Log.i(TAG, "Auto-accepting P2P request type=" + requestType + " from " + target);
                        manager.setConnectionRequestResult(
                                channel,
                                target,
                                WifiP2pManager.CONNECTION_REQUEST_ACCEPT,
                                new WifiP2pManager.ActionListener() {
                                    @Override public void onSuccess() { Log.i(TAG, "Auto-accept OK for " + target); }
                                    @Override public void onFailure(int reason) { Log.w(TAG, "Auto-accept failed: " + reason); }
                                }
                        );
                    } catch (Throwable t) {
                        Log.w(TAG, "Auto-accept error: " + t.getMessage());
                    }
                }

                @Override
                public void onPinGenerated(MacAddress deviceAddress, String pin) {}
            });
        } catch (Throwable t) {
            Log.w(TAG, "addExternalApprover failed for " + macStr + ": " + t.getMessage());
        }
    }
}
