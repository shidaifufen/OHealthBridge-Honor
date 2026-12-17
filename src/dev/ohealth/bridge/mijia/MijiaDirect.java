package dev.ohealth.bridge.mijia;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;

/** Opens the separately installed original application. */
public final class MijiaDirect {
    public static void open(Activity host) {
        Intent launch = host.getPackageManager().getLaunchIntentForPackage(HonorMijiaBridge.MIJIA);
        if (launch != null) {
            try {
                host.startActivity(launch);
                return;
            } catch (ActivityNotFoundException ignored) {}
        }
        new AlertDialog.Builder(host).setTitle("需要米家直连")
                .setMessage("请从原作者发布渠道安装米家直连并登录。应用包名为 io.github.mangi.mijiadirect。")
                .setPositiveButton("知道了", null).show();
    }

    private MijiaDirect() {}
}
