package dev.ohealth.transfer;

import android.os.Bundle;
import android.os.Parcel;
import android.os.ResultReceiver;

/** Receipt for handing a call state to the phone companion, separate from watch visibility. */
public final class CallDelivery {
    public static final String ACTION = "dev.ohealth.watchlocal.WECHAT_INCOMING";
    public static final String RECEIPT = "call_delivery_receipt";
    public static final String SNAPSHOT = "call_snapshot";
    public static final long VALID_MS = 45000;
    public static final long RETRY_MS = 300;

    public static ResultReceiver portable(ResultReceiver receiver) {
        Parcel parcel = Parcel.obtain();
        try {
            receiver.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            return ResultReceiver.CREATOR.createFromParcel(parcel);
        } finally {
            parcel.recycle();
        }
    }

    public static void acknowledge(Bundle data) {
        ResultReceiver receipt = data.getParcelable(RECEIPT, ResultReceiver.class);
        if (receipt != null) receipt.send(1, Bundle.EMPTY);
    }

    private CallDelivery() {}
}
