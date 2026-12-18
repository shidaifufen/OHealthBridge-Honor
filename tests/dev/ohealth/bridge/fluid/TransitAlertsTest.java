package dev.ohealth.bridge.fluid;

public final class TransitAlertsTest {
    private static int checks;
    private static void check(boolean valid) { if (!valid) throw new AssertionError("case "+checks); checks++; }
    private static void kind(String title,String state,String expected) {
        check(TransitAlerts.kind(title,state,title,false).equals(expected));
    }
    public static void main(String[] args) {
        check(TransitAlerts.stops("还有十二站下车")==12);
        check(TransitAlerts.stops("十二站后下车")==12);
        check(TransitAlerts.stops("还有12站下车")==12);
        check(TransitAlerts.stops("二十二站后换乘")==22);
        check(TransitAlerts.stops("还有两站")==2);
        check(TransitAlerts.stops("还有十站")==10);
        check(TransitAlerts.stops("还有101站")==101);
        check(TransitAlerts.stops("换乘")==-1);
        kind("换乘地铁","transfer","");
        kind("下车","alight","");
        kind("下一站换乘","transfer","transfer");
        kind("3站后换乘","transfer","");
        kind("2站后换乘","transfer","transfer");
        kind("下一站下车","alight","alight-1");
        kind("还有十二站下车","alight","");
        kind("已到站","alight","arrived");
        kind("2分钟到站","wait","vehicle-near");
        kind("3分钟到站","wait","");
        kind("3分钟到站 下一班1分钟到站","wait","");
        TransitAlerts alerts=new TransitAlerts();
        String k="transfer|0";
        check(alerts.reserve(k,true)==null);
        Object first=alerts.reserve(k,false);
        check(first!=null);
        check(alerts.reserve(k,false)==null);
        alerts.failed(k,first);
        Object second=alerts.reserve(k,false);
        check(second!=null);
        alerts.clear();
        check(alerts.reserve(k,false)!=null);
        alerts.failed(k,second);
        check(alerts.reserve(k,false)==null);
        System.out.println("TransitAlertsTest "+checks+" passed");
    }
}
