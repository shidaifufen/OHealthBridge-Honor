package dev.ohealth.watchlocal;
public final class HapticPatternTest {
 private static int count;private static void check(boolean value,String label){count++;if(!value)throw new AssertionError(label);}
 public static void main(String[] args){
  for(String event:new String[]{"start","end","turn","near","transit","off_route","pause","test"})check(HapticPattern.shouldPulse(event),event);
  for(String event:new String[]{"state","settings","resume","noise","",null})check(!HapticPattern.shouldPulse(event),"silent "+event);
  check(HapticPattern.timings("gentle").length==4,"two pulses");
  check(HapticPattern.timings("gentle")[1]<HapticPattern.timings("strong")[1],"fallback duration contrast");
  check(HapticPattern.amplitudes("gentle")[1]<HapticPattern.amplitudes("strong")[1],"amplitude contrast");
  check(HapticPattern.amplitudes("strong")[2]==0,"silent gap");
  check(HapticPattern.fresh(100000,115000),"expiry boundary");
  check(!HapticPattern.fresh(100000,115001),"stale notification");
  check(!HapticPattern.fresh(0,1000),"missing timestamp");
  check(!HapticPattern.fresh(200000,100000),"future timestamp");
  System.out.println("HapticPattern: "+count+" checks passed");
 }
}
