package dev.ohealth.watchlocal;

final class HapticPattern {
 static long[] timings(String strength){long pulse="strong".equals(strength)?180:65;return new long[]{0,pulse,180,pulse};}
 static int[] amplitudes(String strength){int amp="strong".equals(strength)?200:80;return new int[]{0,amp,0,amp};}
 static boolean fresh(long at,long now){long age=now-at;return at>0&&age>=-30000&&age<=15000;}
 static boolean isEvent(String kind){return kind!=null&&kind.matches("start|end|turn|near|transit|off_route|pause|resume|state|settings|test|call");}
 static boolean shouldPulse(String kind){return isEvent(kind)&&!kind.matches("state|settings|resume|call");}
}
