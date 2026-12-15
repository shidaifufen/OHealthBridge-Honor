package dev.ohealth.bridge.sleep;
public final class SnoreSessionTest {
    private static int checks;
    private static void check(boolean b,String m){checks++;if(!b)throw new AssertionError(m);}
    public static void main(String[] args){
        check(SnoreSession.actualSleepStart(1,1000,0,1001),"actual falling asleep signal");
        check(!SnoreSession.actualSleepStart(0,1000,1100,1101),"wake signal never starts recording");
        check(!SnoreSession.actualSleepStart(2,1000,0,1001),"unknown state never starts recording");
        check(SnoreSession.actualSleepStart(1,1000,1100,1101),"live state transition remains authoritative with end metadata");
        check(SnoreSession.actualSleepStart(1,1000,900,1101),"prior interval end retained by firmware");
        check(!SnoreSession.actualSleepStart(0,1000,1100,1101),"wake interval never starts recording");
        check(SnoreSession.signalSeconds(1797355383000L)==1797355383L,"milliseconds normalized");
        check(SnoreSession.signalSeconds(-1)==0&&SnoreSession.signalSeconds(0xffffffffL)==0,"unknown timestamp sentinel");
        check(!SnoreSession.stopFromMode(false,"asleep"),"sleep mode switch does not cancel actual sleep recording");
        check(SnoreSession.stopFromMode(false,"mode"),"mode-triggered recording stops with mode");
        check(!SnoreSession.stopFromMode(true,"mode"),"entering mode does not stop recording");
        check(!SnoreSession.actualSleepStart(1,1000,0,100000),"stale sleep state excluded");
        check(SnoreSession.reserveAllowed(1000,1000,0,false,false),"fresh sleep signal");
        check(!SnoreSession.reserveAllowed(1000,1000,1000,false,false),"duplicate after process restart");
        check(!SnoreSession.reserveAllowed(999,1000,1000,false,false),"out of order");
        check(SnoreSession.reserveAllowed(1000,8200,0,false,false),"ongoing sleep after reconnect");
        check(!SnoreSession.reserveAllowed(1000,1000+14*60*60+1,0,false,false),"stale prior night");
        check(!SnoreSession.reserveAllowed(1121,1000,0,false,false),"future signal");
        check(!SnoreSession.reserveAllowed(1000,1000,0,true,false),"pending foreground request");
        check(!SnoreSession.reserveAllowed(1000,1000,0,false,true),"recording already active");
        check(SnoreSession.fresh(1000,1001,60000),"shared pending valid");
        check(!SnoreSession.fresh(1000,61000,60000),"pending expired");
        check(!SnoreSession.fresh(1000,999,60000),"device restarted");
        check(!SnoreSession.fresh(0,1000,60000),"absent creation time");
        check(SnoreSession.owns("token","token",false),"other process same session");
        check(!SnoreSession.owns("token","other",false),"other session rejected");
        check(!SnoreSession.owns("token","token",true),"manual recording protected");
        check(!SnoreSession.owns("","",false),"empty ownership rejected");
        check(!SnoreSession.owns(null,null,false),"no ownership rejected");
        System.out.println("SnoreSession: "+checks+" checks passed");
    }
}
