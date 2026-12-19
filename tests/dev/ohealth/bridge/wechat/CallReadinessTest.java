package dev.ohealth.bridge.wechat;

import dev.ohealth.transfer.CallHistory;

public final class CallReadinessTest {
    public static void main(String[] args) {
        int checks=0;
        for(int mask=0;mask<32;mask++){
            boolean direct=(mask&1)!=0, answer=(mask&2)!=0, decline=(mask&4)!=0;
            boolean stable=(mask&8)!=0, failed=(mask&16)!=0;
            CallReadiness call=new CallReadiness();
            if(failed)call.failed();
            if(stable)call.ringingStable();
            if(call.canHold(direct,answer,decline)!=(!failed&&stable&&(direct||answer&&decline)))
                throw new AssertionError(mask);
            if(CallReadiness.hasControls(direct,answer,decline)!=(direct||answer&&decline))
                throw new AssertionError("uncontrollable call must not register: "+mask);
            checks+=2;
        }
        CallHistory history = new CallHistory();
        if (!history.first("first", 1000, 46000)) throw new AssertionError("first delivery");
        if (history.first("first", 1400, 46000)) throw new AssertionError("fallback duplicate");
        if (history.first("first", 3400, 46000)) throw new AssertionError("delayed duplicate");
        history.closed("first", 3500);
        if (history.first("first", 4000, 46000)) throw new AssertionError("reopened after close");
        history.closed("second", 4100);
        if (history.first("second", 4400, 47000)) throw new AssertionError("close before invitation");
        if (!history.first("third", 4500, 49000)) throw new AssertionError("new call blocked");
        if (history.first("expired", 5000, 4999)) throw new AssertionError("expired invitation");
        System.out.println("CallReadinessTest "+(checks + 7)+" passed");
    }
}
