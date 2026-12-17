package dev.ohealth.watchlocal;
import android.content.*;
public final class BootReceiver extends BroadcastReceiver {public void onReceive(Context c,Intent i){try{AccessibilityGuard.ensure(c);Pairing p=Pairing.load(c);if(c.getSharedPreferences("relay",0).getBoolean(p.role.equals("phone")?"enabled":"navigation_enabled",true))c.startForegroundService(new Intent(c,RelayService.class));}catch(Exception ignored){}}}
