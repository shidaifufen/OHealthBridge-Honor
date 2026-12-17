package dev.ohealth.watchlocal;

import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.os.Bundle;
import android.text.InputType;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Sets up the authenticated Bluetooth link for the selected bonded peer. */
public final class PairingActivity extends WatchPage {
    private BluetoothDevice peer;
    private TextView selected, status;
    private EditText code;
    private boolean watch;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        watch = CompanionFeatures.isWatch(this);
        LinearLayout controls = card(page("蓝牙联动配对"));
        body(controls, watch ? "选择已绑定的手机，输入手机上生成的配对码。"
                : "选择已绑定的手表，将生成的配对码输入手表。两端都要保存。");
        selected = action(controls, "选择已绑定设备 ›", this::choose);
        code = new EditText(this);
        code.setHint("32 位配对码");
        code.setSingleLine(true);
        code.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        code.setTextColor(0xFFFFFFFF);
        code.setHintTextColor(0xFFCCD2DB);
        code.setSaveEnabled(false);
        if (!watch) code.setKeyListener(null);
        controls.addView(code);
        if (!watch) action(controls, "生成新配对码", () ->
                code.setText(Pairing.pairingCode().replaceAll("(.{8})(?!$)", "$1-")));
        action(controls, "保存配对", this::confirm);
        status = body(controls, "");
        try {
            Pairing current = Pairing.load(this);
            for (BluetoothDevice device : devices()) {
                if (current.peer.equalsIgnoreCase(device.getAddress())) select(device);
            }
            status.setText("已有联动配对。更换配对码后，另一端也要更新。");
        } catch (Exception ignored) {}
    }

    private List<BluetoothDevice> devices() {
        List<BluetoothDevice> bonded = new ArrayList<>();
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null) return bonded;
        for (BluetoothDevice device : adapter.getBondedDevices()) {
            if (device.getType() == BluetoothDevice.DEVICE_TYPE_CLASSIC
                    || device.getType() == BluetoothDevice.DEVICE_TYPE_DUAL) bonded.add(device);
        }
        bonded.sort(Comparator.comparing(this::name));
        return bonded;
    }

    private String name(BluetoothDevice device) {
        String label = device.getName();
        return (label == null ? "蓝牙设备" : label) + "  ·  " + device.getAddress().substring(12);
    }

    private void choose() {
        try {
            List<BluetoothDevice> choices = devices();
            if (choices.isEmpty()) {
                status.setText("请先在系统蓝牙中绑定支持经典蓝牙的对端。");
                return;
            }
            String[] labels = choices.stream().map(this::name).toArray(String[]::new);
            new AlertDialog.Builder(this).setTitle("选择对端").setItems(labels, (dialog, index) ->
                    select(choices.get(index))).setNegativeButton("取消", null).show();
        } catch (SecurityException error) {
            status.setText("请授权附近设备权限后重试。");
        }
    }

    private void select(BluetoothDevice device) {
        peer = device;
        selected.setText(name(device) + " ›");
    }

    private void confirm() {
        if (peer == null) {
            status.setText("请先选择已绑定的对端。");
            return;
        }
        if (!Pairing.normalizeCode(code.getText().toString()).matches("[0-9a-f]{32}")) {
            status.setText("请输入 32 位十六进制配对码。");
            return;
        }
        try {
            Pairing.load(this);
            new AlertDialog.Builder(this).setTitle("替换现有配对")
                    .setMessage("需在两端保存同一配对码，修改前请确认另一端可操作。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("替换", (dialog, which) -> save()).show();
        } catch (Exception missing) { save(); }
    }

    private void save() {
        try {
            if (peer.getBondState() != BluetoothDevice.BOND_BONDED) {
                status.setText("该设备当前未绑定，请重新选择。");
                return;
            }
            Pairing.save(this, watch ? "watch" : "phone", peer.getAddress(), code.getText().toString());
            status.setText(watch ? "配对已保存。返回联动桥开始使用。"
                    : "配对已保存。请把上方配对码输入手表并保存。");
            setResult(RESULT_OK);
        } catch (Exception error) {
            status.setText("无法保存配对，请确认蓝牙权限后重试。");
        }
    }
}
