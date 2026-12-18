package dev.ohealth.watchlocal;

import android.content.BroadcastReceiver;
import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.content.Intent;

public final class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        boolean watch = CompanionFeatures.isWatch(context);
        if (watch && Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) AccessibilityGuard.ensure(context);
        if (android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED.equals(intent.getAction())
                && intent.getIntExtra(android.bluetooth.BluetoothAdapter.EXTRA_STATE, -1)
                != android.bluetooth.BluetoothAdapter.STATE_ON) return;
        restore(context, intent);
    }

    static void restore(Context context, Intent intent) {
        boolean watch = CompanionFeatures.isWatch(context);
        if (RelayService.listening()) return;
        if (!CompanionFeatures.has(context, watch ? CompanionFeatures.NAVIGATION : CompanionFeatures.VOICE)) return;
        try {
            Pairing pairing = Pairing.load(context);
            if (!(watch ? "watch" : "phone").equals(pairing.role)) return;
            if (intent != null && BluetoothDevice.ACTION_ACL_CONNECTED.equals(intent.getAction())) {
                BluetoothDevice peer = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                if (peer == null
                        || peer.getBondState() != BluetoothDevice.BOND_BONDED
                        || !pairing.peer.equalsIgnoreCase(peer.getAddress())) return;
            }
            String setting = "phone".equals(pairing.role) ? "enabled" : "navigation_enabled";
            if (context.getSharedPreferences("relay", Context.MODE_PRIVATE).getBoolean(setting, true)) {
                RelayTrace.mark(context, "startup", intent == null ? "provider" : intent.getAction());
                context.startForegroundService(new Intent(context, RelayService.class));
            }
        } catch (Exception error) {
            RelayTrace.mark(context, "startup", "failed:" + error.getClass().getSimpleName());
            android.util.Log.i("WatchVoiceRelay", "relay startup skipped: " + error.getClass().getSimpleName());
        }
    }
}
