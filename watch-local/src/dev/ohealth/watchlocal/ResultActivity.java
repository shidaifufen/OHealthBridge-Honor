package dev.ohealth.watchlocal;
import android.app.*;import android.os.*;import android.content.*;import android.widget.*;
public final class ResultActivity extends Activity {
 private TextView text;
 private final BroadcastReceiver receiver=new BroadcastReceiver(){public void onReceive(Context c,Intent i){refresh();}};
 static void publish(Context c,String message){c.getSharedPreferences("result",0).edit().putString("message",message).apply();c.sendBroadcast(new Intent("dev.ohealth.watchlocal.RESULT").setPackage(c.getPackageName()));}
 public void onCreate(Bundle b){super.onCreate(b);ScrollView scroll=new ScrollView(this);scroll.setBackgroundColor(android.graphics.Color.BLACK);text=new TextView(this);text.setTextColor(0xffaaaaaa);text.setPadding(38,70,38,60);text.setTextSize(19);scroll.addView(text);setContentView(scroll);if(Build.VERSION.SDK_INT>=33)registerReceiver(receiver,new IntentFilter("dev.ohealth.watchlocal.RESULT"),Context.RECEIVER_NOT_EXPORTED);else registerReceiver(receiver,new IntentFilter("dev.ohealth.watchlocal.RESULT"));refresh();}
 protected void onNewIntent(Intent i){super.onNewIntent(i);refresh();}protected void onResume(){super.onResume();refresh();}
 private void refresh(){if(text!=null)text.setText("米家\n\n"+getSharedPreferences("result",0).getString("message","等待指令"));}
 protected void onDestroy(){unregisterReceiver(receiver);super.onDestroy();}
}
