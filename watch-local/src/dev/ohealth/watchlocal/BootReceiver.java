package dev.ohealth.watchlocal;

import android.content.BroadcastReceiver;
import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.content.Intent;

public final class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) AccessibilityGuard.ensure(context);
        try {
            Pairing pairing = Pairing.load(context);
            if (BluetoothDevice.ACTION_ACL_CONNECTED.equals(intent.getAction())) {
                BluetoothDevice peer = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                if (!"phone".equals(pairing.role) || peer == null
                        || peer.getBondState() != BluetoothDevice.BOND_BONDED
                        || !pairing.peer.equalsIgnoreCase(peer.getAddress())) return;
            }
            String setting = "phone".equals(pairing.role) ? "enabled" : "navigation_enabled";
            if (context.getSharedPreferences("relay", Context.MODE_PRIVATE).getBoolean(setting, true)) {
                context.startForegroundService(new Intent(context, RelayService.class));
            }
        } catch (Exception error) {
            android.util.Log.i("WatchVoiceRelay", "relay startup skipped: " + error.getClass().getSimpleName());
        }
    }
}
