package com.larry.musicplayer;

import android.Manifest;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothA2dp;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

/** Starts playback when the chosen car Bluetooth connects. */
public class BtReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                && ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        String action = intent.getAction();
        BluetoothDevice dev = null;
        if (BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED.equals(action)) {
            int state = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1);
            if (state != BluetoothProfile.STATE_CONNECTED) return;
            dev = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
        } else if (BluetoothDevice.ACTION_ACL_CONNECTED.equals(action)) {
            dev = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
        }
        if (dev == null) return;

        String mac = Prefs.carMac(ctx);
        if (mac.isEmpty() || !mac.equalsIgnoreCase(dev.getAddress())) return;
        if (!Prefs.autoStart(ctx)) return;

        Intent svc = new Intent(ctx, PlayerService.class).setAction(PlayerService.ACTION_PLAY);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(svc);
        else ctx.startService(svc);
    }
}
