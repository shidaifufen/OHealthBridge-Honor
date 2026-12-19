package dev.ohealth.watchlocal;

import android.app.AppOpsManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import dev.ohealth.transfer.CallDelivery;
import dev.ohealth.transfer.CallLabel;

/** Active only in the phone relay. Android 14 supplies the verified sender identity. */
final class PhoneCallInbox extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (!CallDelivery.ACTION.equals(intent.getAction())
                || !"com.tencent.mm".equals(getSentFromPackage()) || getSentFromUid() < 0) return;
        try {
            context.getSystemService(AppOpsManager.class).checkPackage(getSentFromUid(), "com.tencent.mm");
            Bundle source = intent.getExtras();
            if (source == null || !source.containsKey("ringing")) return;
            Bundle state = new Bundle();
            state.putString(CompanionCallState.CALL_ID, source.getString(CompanionCallState.CALL_ID));
            state.putLong(CompanionCallState.CALL_EXPIRES, source.getLong(CompanionCallState.CALL_EXPIRES));
            state.putBoolean("direct", true);
            state.putBoolean("ringing", source.getBoolean("ringing"));
            state.putBoolean("video", source.getBoolean("video"));
            state.putString(CallLabel.EXTRA, CallLabel.display(source.getString(CallLabel.EXTRA)));
            boolean accepted = CompanionCallProvider.call(context, state).getBoolean("ok");
            if (accepted) CallDelivery.acknowledge(source);
            Log.i("WatchVoiceCall", "foreground_handoff ringing=" + state.getBoolean("ringing")
                    + " accepted=" + accepted);
        } catch (RuntimeException failure) {
            Log.w("WatchVoiceCall", "foreground_handoff_failed " + failure.getClass().getSimpleName());
        }
    }
}
