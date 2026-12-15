package dev.ohealth.watchlocal;
import android.content.Context;
import android.os.SystemClock;

/** Fixed-size private diagnostics: phases only, no utterance, key, address, or account. */
final class RelayTrace {
 static void mark(Context c,String side,String phase){
  c.getSharedPreferences("relay_trace",0).edit().putString(side,phase)
   .putLong(side+"Time",System.currentTimeMillis()).putLong(side+"Elapsed",SystemClock.elapsedRealtime()).commit();
 }
}
