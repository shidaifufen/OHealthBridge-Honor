package dev.ohealth.bridge.earbuds;
import android.app.Activity;
import android.appwidget.AppWidgetManager;
import android.content.*;
import android.os.Bundle;
import android.widget.*;
public final class EarbudsActivity extends Activity implements SharedPreferences.OnSharedPreferenceChangeListener {
    private LinearLayout preview;
    protected void onCreate(Bundle b){super.onCreate(b);setTitle("耳机控制");ScrollView scroll=new ScrollView(this);LinearLayout layout=new LinearLayout(this);layout.setOrientation(1);int p=(int)(16*getResources().getDisplayMetrics().density);layout.setPadding(p,p,p,p);scroll.addView(layout);setContentView(scroll);
        preview=new LinearLayout(this);preview.setOrientation(1);layout.addView(preview,new LinearLayout.LayoutParams(-1,-2));update();
        Switch notification=new Switch(this);notification.setPadding(0,p,0,p);notification.setText("连接时在通知中心显示");notification.setChecked(getSharedPreferences("native_earbuds",0).getBoolean("notification",false));layout.addView(notification);
        notification.setOnCheckedChangeListener((v,on)->{getSharedPreferences("native_earbuds",0).edit().putBoolean("notification",on).apply();EarbudsWidget.refresh(this);});
        TextView cycleTitle = new TextView(this);
        cycleTitle.setText("通知中心循环切换的模式");
        cycleTitle.setPadding(0, p, 0, 0);
        layout.addView(cycleTitle);
        for (int mode : EarbudCycle.ORDER) {
            int bit = 1 << mode;
            CheckBox included = new CheckBox(this);
            included.setText(EarbudsWidget.MODES[mode]);
            included.setChecked((EarbudsWidget.cycleMask(this) & bit) != 0);
            included.setOnClickListener(v -> {
                int mask = EarbudsWidget.cycleMask(this);
                int updated = included.isChecked() ? mask | bit : mask & ~bit;
                if (updated == 0) {
                    included.setChecked(true);
                    Toast.makeText(this, "至少保留一项模式", Toast.LENGTH_SHORT).show();
                    return;
                }
                getSharedPreferences("native_earbuds", 0).edit().putInt(EarbudsWidget.CYCLE_MASK, updated).apply();
                EarbudsWidget.refresh(this);
            });
            layout.addView(included);
        }
        org.json.JSONObject state=EarbudsWidget.state(this);String[] keys={"ear_detection","dialogue_awareness"};String[] labels={"自动入耳检测","对话感知"};
        for(int i=0;i<keys.length;i++){String key=keys[i];Switch option=new Switch(this);option.setPadding(0,p/2,0,p/2);option.setText(labels[i]);option.setChecked(state.optInt(key,-1)==1);option.setEnabled(EarbudsWidget.connected(state)&&state.optInt(key,-1)>=0);layout.addView(option);option.setOnCheckedChangeListener((v,on)->EarbudsWidget.request(this,key,on?1:0));}
        Button widget=new Button(this);widget.setText("添加桌面组件");widget.setOnClickListener(v->{AppWidgetManager manager=getSystemService(AppWidgetManager.class);if(manager.isRequestPinAppWidgetSupported())manager.requestPinAppWidget(new ComponentName(this,EarbudsWidget.class),null,null);else Toast.makeText(this,"请在桌面小组件列表添加耳机控制",Toast.LENGTH_LONG).show();});layout.addView(widget);
        Button nativeSettings=new Button(this);nativeSettings.setText("系统蓝牙设置");nativeSettings.setOnClickListener(v->startActivity(new Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)));layout.addView(nativeSettings);
        getSharedPreferences("native_earbuds",0).registerOnSharedPreferenceChangeListener(this);EarbudsWidget.request(this,"refresh",-1);
    }
    private void update(){if(preview!=null){preview.removeAllViews();preview.addView(EarbudsWidget.view(this,false).apply(this,preview));}}
    public void onSharedPreferenceChanged(SharedPreferences p,String key){if("state".equals(key))runOnUiThread(this::update);}
    protected void onDestroy(){getSharedPreferences("native_earbuds",0).unregisterOnSharedPreferenceChangeListener(this);super.onDestroy();}
}
