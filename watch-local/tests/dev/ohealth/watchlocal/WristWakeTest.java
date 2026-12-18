package dev.ohealth.watchlocal;

public final class WristWakeTest {
    private static int checks;
    private static void check(boolean valid){ if(!valid)throw new AssertionError(checks); checks++; }
    public static void main(String[] args) {
        for(Gesture g: Gesture.values()){
            check(WristGestureRules.recoverableFlip(g,true,false,true,false,230)==g.isFlip());
            check(!WristGestureRules.recoverableFlip(g,false,false,true,false,230));
            check(!WristGestureRules.recoverableFlip(g,true,true,true,false,230));
            check(!WristGestureRules.recoverableFlip(g,true,false,false,false,230));
            check(!WristGestureRules.recoverableFlip(g,true,false,true,true,230));
            check(!WristGestureRules.recoverableFlip(g,true,false,true,false,1201));
        }
        check(WristGestureRules.retrySensors(650,false,false));
        check(!WristGestureRules.retrySensors(649,false,false));
        check(!WristGestureRules.retrySensors(650,true,false));
        check(!WristGestureRules.retrySensors(800,false,true));
        check(WristGestureRules.nativePinchListenerRequired(true,true,false,false));
        check(WristGestureRules.nativePinchListenerRequired(true,true,false,true));
        check(WristGestureRules.nativePinchListenerRequired(true,false,true,true));
        check(!WristGestureRules.nativePinchListenerRequired(true,false,false,false));
        check(!WristGestureRules.nativePinchListenerRequired(false,true,true,true));
        check(WristGestureRules.nativePinchMayWake(true,true,true,false,true));
        check(!WristGestureRules.nativePinchMayWake(true,true,false,false,true));
        check(!WristGestureRules.nativePinchMayWake(true,true,true,true,true));
        check(!WristGestureRules.nativePinchMayWake(true,false,true,false,true));
        check(!WristGestureRules.nativePinchMayWake(true,true,true,false,false));
        WristMotionGate authoritative=new WristMotionGate();
        authoritative.reset();
        authoritative.authoritativeWearingChanged(true,1000);
        authoritative.wearingChanged(false,1100);
        check(authoritative.permitsPinch(1260));
        authoritative.authoritativeWearingChanged(false,1400);
        check(!authoritative.permitsPinch(1660));
        authoritative.authoritativeWearingChanged(true,2000);
        authoritative.wearingChanged(false,2100);
        check(authoritative.permitsPinch(2420));
        WristMotionGate gate=new WristMotionGate();
        gate.reset();
        for(long time=100; time<200; time+=20) check(!gate.sample(time,0,0,0));
        check(gate.sample(200,0,0,0));
        gate.wearingChanged(false,220);
        check(!gate.sample(240,0,0,0));
        gate.wearingChanged(true,260);
        for(long time=280; time<680; time+=20) check(!gate.sample(time,0,0,0));
        for(long time=680; time<900; time+=20) gate.sample(time,0,0,0);
        check(gate.sample(900,0,0,0));
        System.out.println("WristWakeTest "+checks+" passed");
    }
}
