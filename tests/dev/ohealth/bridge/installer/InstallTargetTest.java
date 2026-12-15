package dev.ohealth.bridge.installer;
public final class InstallTargetTest {
    private static int n;
    private static void check(boolean ok){n++;if(!ok)throw new AssertionError(n);}
    public static void main(String[] args){
        check(InstallTarget.parse("192.168.6.197").port==5555);
        check(InstallTarget.parse("10.0.1.20:43210").port==43210);
        check(InstallTarget.parse("172.16.0.2:1").port==1);
        check(InstallTarget.parse("172.31.10.2:65535").port==65535);
        for(String bad:new String[]{"127.0.0.1","0.0.0.0","8.8.8.8","192.168.1.256","192.168.1.0","192.168.1.255","172.15.1.2","172.32.1.2","192.168.1.2:0","192.168.1.2:65536","192.168.1.2:abc","192.168.1.2;id","192.168.1.2:5:6","01.2.3.4"}){
            boolean rejected=false;try{InstallTarget.parse(bad);}catch(IllegalArgumentException e){rejected=true;}check(rejected);
        }
        System.out.println("InstallTarget: "+n+" checks passed");
    }
}
