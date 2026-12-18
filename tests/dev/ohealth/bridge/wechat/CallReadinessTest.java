package dev.ohealth.bridge.wechat;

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
            checks++;
        }
        System.out.println("CallReadinessTest "+checks+" passed");
    }
}
