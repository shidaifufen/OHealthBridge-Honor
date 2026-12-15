package dev.ohealth.bridge.sleep;

/** Pure state guards shared by the UI, transport, and recording-service hooks. */
public final class SnoreSession {
    public static boolean actualSleepStart(int state,long start,long end,long now){
        // This is the live 5/32 transition, not an imported sleep-history interval.
        // Health dispatches FALL_ASLEEP for state=1 without requiring endTime to be empty.
        // Some firmware retains interval metadata in that field at the next transition.
        return state==1&&start>=0&&(start==0||now-start>=-120&&now-start<=14*60*60);
    }
    public static long signalSeconds(long value){return value==-1||value==0xffffffffL?0:value>100000000000L?value/1000:value;}
    public static boolean stopFromMode(boolean start,String trigger){return !start&&"mode".equals(trigger);}
    public static boolean fresh(long created,long now,long limit){return created>0&&now>=created&&now-created<limit;}
    public static boolean reserveAllowed(long signal,long nowSeconds,long previousSignal,boolean pending,boolean recording){
        // The watch reports when sleep mode started, not when this snapshot arrived.
        // An ongoing night remains valid after reconnecting or enabling this feature.
        long age=nowSeconds-signal;
        return signal>0&&signal>previousSignal&&age>=-120&&age<=14*60*60&&!pending&&!recording;
    }
    public static boolean owns(String stored,String supplied,boolean manualRecording){
        return !manualRecording&&stored!=null&&!stored.isEmpty()&&stored.equals(supplied);
    }
    private SnoreSession(){}
}
