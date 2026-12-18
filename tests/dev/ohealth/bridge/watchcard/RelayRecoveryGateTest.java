package dev.ohealth.bridge.watchcard;

public final class RelayRecoveryGateTest {
    private static int checks;
    private static void check(boolean ok){if(!ok)throw new AssertionError(checks);checks++;}
    public static void main(String[] args){
        RelayRecoveryGate gate=new RelayRecoveryGate();
        check(gate.begin(0));
        check(!gate.begin(120000));
        gate.finish();
        check(gate.begin(120000));
        gate.finish();
        check(!gate.begin(120001));
        gate.offline();
        check(!gate.begin(129999));
        check(gate.begin(130000));
        gate.finish();
        check(!gate.begin(249999));
        check(gate.begin(250000));
        System.out.println("RelayRecoveryGateTest "+checks+" passed");
    }
}
