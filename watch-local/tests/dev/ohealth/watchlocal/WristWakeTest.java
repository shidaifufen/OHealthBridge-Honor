package dev.ohealth.watchlocal;

public final class WristWakeTest {
    private static int checks;
    private static void check(boolean valid){ if(!valid)throw new AssertionError(checks); checks++; }
    public static void main(String[] args) {
        for(Gesture g: Gesture.values()){
            check(WristGestureRules.incomingShortcut(g, false, true) == WristGestureRules.INHERIT);
            check(WristGestureRules.incomingShortcut(g, true, false) == WristGestureRules.INHERIT);
            int expected = g == Gesture.PINCH ? WristGestureRules.ANSWER_CALL
                    : g == Gesture.DOUBLE_SHAKE ? WristGestureRules.DECLINE_CALL : WristGestureRules.INHERIT;
            check(WristGestureRules.incomingShortcut(g, true, true) == expected);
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
        check(WristGestureRules.raiseMayWake(true,true,false,false,20,2600));
        check(!WristGestureRules.raiseMayWake(false,true,false,false,20,2600));
        check(!WristGestureRules.raiseMayWake(true,false,false,false,20,2600));
        check(!WristGestureRules.raiseMayWake(true,true,true,false,20,2600));
        check(!WristGestureRules.raiseMayWake(true,true,false,true,20,2600));
        check(!WristGestureRules.raiseMayWake(true,true,false,false,601,2600));
        check(!WristGestureRules.raiseMayWake(true,true,false,false,20,100));
        WristFlipRecording first = new WristFlipRecording(null, false, 12, 1200);
        for (long t = 100; t <= 240; t += 20) first.observeRest(t,0,0,0);
        check(first.state == WristFlipRecording.State.READY);
        first.observeRest(260,3,0,0);
        check(first.state == WristFlipRecording.State.WAITING);
        check(WristGestureRules.nativePinchListenerRequired(true,true,false,false));
        check(WristGestureRules.nativePinchListenerRequired(true,true,false,true));
        check(WristGestureRules.nativePinchListenerRequired(true,false,true,true));
        check(!WristGestureRules.nativePinchListenerRequired(true,false,false,false));
        check(!WristGestureRules.nativePinchListenerRequired(false,true,true,true));
        check(WristGestureRules.pinchOnlyWakes(false, 5000, 5500));
        check(WristGestureRules.pinchOnlyWakes(true, 200, 5000));
        check(WristGestureRules.pinchOnlyWakes(true, 1800, 200));
        check(!WristGestureRules.pinchOnlyWakes(true, 850, 850));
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
        check(authoritative.permitsPinch(1660)); // brief MCU contact dropout
        check(!authoritative.permitsPinch(2050)); // sustained off-wrist still closes gate
        authoritative.authoritativeWearingChanged(true,2200);
        authoritative.wearingChanged(false,2300);
        check(authoritative.permitsPinch(2620));
        WristMotionGate glitch=new WristMotionGate();
        glitch.authoritativeWearingChanged(true,1000);
        for(long time=1100;time<=1700;time+=20)glitch.sample(time,0,0,0);
        check(glitch.armed());
        glitch.authoritativeWearingChanged(false,1800);
        glitch.authoritativeWearingChanged(true,1840);
        check(glitch.armed()&&glitch.permitsPinch(1900));
        glitch.authoritativeWearingChanged(false,2000);
        glitch.reset(); // Screen transition cannot turn a pending dropout into confirmed off-wrist.
        check(glitch.permitsPinch(2300));
        glitch.authoritativeWearingChanged(false,2400); // repeated false does not defer removal forever
        check(!glitch.permitsPinch(2650));
        glitch.authoritativeWearingChanged(true,2700);
        check(!glitch.permitsPinch(3000));
        check(glitch.permitsPinch(3120));
        WristMotionGate gate=new WristMotionGate();
        gate.reset();
        for(long time=100; time<200; time+=20) check(!gate.sample(time,0,0,0));
        check(gate.sample(200,0,0,0));
        gate.wearingChanged(false,220);
        check(!gate.sample(240,0,0,0)); // No prior confirmed wearing: first off-wrist is immediate.
        gate.wearingChanged(true,260);
        for(long time=280; time<680; time+=20) check(!gate.sample(time,0,0,0));
        for(long time=680; time<900; time+=20) gate.sample(time,0,0,0);
        check(gate.sample(900,0,0,0));
        System.out.println("WristWakeTest "+checks+" passed");
    }
}
