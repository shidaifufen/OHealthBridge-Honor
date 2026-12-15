package dev.ohealth.watchlocal;
import android.content.Context;
import android.os.PowerManager;

/** Keeps a single active exchange awake; never holds a lock while merely listening. */
final class RequestWake implements AutoCloseable {
 private final PowerManager.WakeLock lock;
 RequestWake(Context context,String role){
  PowerManager pm=(PowerManager)context.getSystemService(Context.POWER_SERVICE);
  lock=pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"watchvoice:"+role);
  lock.setReferenceCounted(false);lock.acquire(30000);
 }
 public void close(){try{if(lock.isHeld())lock.release();}catch(RuntimeException ignored){}}
}
