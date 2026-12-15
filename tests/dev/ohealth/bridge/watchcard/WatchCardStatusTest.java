package dev.ohealth.bridge.watchcard;
public final class WatchCardStatusTest {
 private static int count;
 private static void check(boolean value,String label){count++;if(!value)throw new AssertionError(label);}
 public static void main(String[] args){
  check(WatchCardStatus.same("ab:12:cd:34:ef:56","AB-12-CD-34-EF-56"),"formatted identity");
  check(!WatchCardStatus.same("",""),"empty identity");
  check(!WatchCardStatus.same(null,null),"null identity");
  check(!WatchCardStatus.same("AB12CD34EF56","AB12CD34EF57"),"different watch");
  for(String bad:new String[]{"AB12CD34EF5","AB12CD34EF567","AB12CD34EF5Z"," AB12CD34EF56"})check(WatchCardStatus.normalize(bad).isEmpty(),"reject malformed");
  check(WatchCardStatus.fresh(0,1000,46000),"zero percent at boundary");
  check(WatchCardStatus.fresh(100,1000,1000),"full fresh");
  check(!WatchCardStatus.fresh(50,1000,46001),"expired");
  check(!WatchCardStatus.fresh(50,1001,1000),"clock moved backwards");
  check(!WatchCardStatus.fresh(50,0,1000),"unknown timestamp");
  check(!WatchCardStatus.fresh(-1,1000,1000),"unknown battery");
  check(!WatchCardStatus.fresh(101,1000,1000),"invalid battery");
  check(!WatchCardStatus.refreshRoster(false,false,"","","","OPPO 手表"),"offline poll must not reset scrolling");
  check(!WatchCardStatus.refreshRoster(false,false,"old","old","old watch","OPPO 手表"),"expired watch does not rebuild every poll");
  check(WatchCardStatus.refreshRoster(false,true,"","new","","OPPO 手表"),"reconnect refreshes");
  check(WatchCardStatus.refreshRoster(true,false,"old","old","OPPO 手表","OPPO 手表"),"disconnect removes bubble once");
  check(!WatchCardStatus.refreshRoster(true,true,"id","id","watch","watch"),"battery-only change retains scroll");
  check(WatchCardStatus.refreshRoster(true,true,"old","new","watch","watch"),"new watch refreshes");
  check(WatchCardStatus.refreshRoster(true,true,"id","id","old","new"),"renamed watch refreshes");
  System.out.println("WatchCardStatus: "+count+" checks passed");
 }
}
