package dev.ohealth.watchlocal;
import android.content.*;
public final class BootReceiver extends BroadcastReceiver {public void onReceive(Context c,Intent i){try{Pairing p=Pairing.load(c);if(p.role.equals("phone")&&c.getSharedPreferences("relay",0).getBoolean("enabled",true))c.startForegroundService(new Intent(c,RelayService.class));}catch(Exception ignored){}}}
