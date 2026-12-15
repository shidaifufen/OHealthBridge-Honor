package dev.ohealth.bridge;
import java.lang.reflect.Method;
public final class HealthInterfaceResolverTest {
 static int n;static void check(boolean b,String s){n++;if(!b)throw new AssertionError(s);}
 public static class Old {public static void d(){} public void instance(){} public static void change(long at,boolean value){} public static void wrong(boolean value){} public static void overloaded(long at,boolean value,int more){} public static int notVoid(){return 1;} public static void device(int at,boolean value,boolean sleep){} public void alarm(boolean bound){} public void unrelated(int at,boolean value,boolean sleep){}}
 public static void main(String[] args)throws Exception{
  check(HealthInterfaceResolver.matches("dnd_init",Old.class.getMethod("d")),"obfuscated static init");
  check(!HealthInterfaceResolver.matches("dnd_init",Old.class.getMethod("instance")),"instance init rejected");
  check(!HealthInterfaceResolver.matches("dnd_init",Old.class.getMethod("notVoid")),"wrong return rejected");
  check(HealthInterfaceResolver.matches("dnd_change",Old.class.getMethod("change",long.class,boolean.class)),"new signature accepted");
  check(!HealthInterfaceResolver.matches("dnd_change",Old.class.getMethod("wrong",boolean.class)),"legacy signature not misbound");
  check(!HealthInterfaceResolver.matches("dnd_change",Old.class.getMethod("overloaded",long.class,boolean.class,int.class)),"overload rejected");
  check(!HealthInterfaceResolver.matches("sleep_mode",Old.class.getMethod("change",long.class,boolean.class)),"unrelated candidate rejected");
  check(!HealthInterfaceResolver.matches("unknown",Old.class.getMethod("d")),"unknown interface rejected");
  check(HealthInterfaceResolver.matches("dnd_device",Old.class.getMethod("device",int.class,boolean.class,boolean.class)),"device dnd typed");
  check(!HealthInterfaceResolver.matches("dnd_device",Old.class.getMethod("unrelated",int.class,boolean.class,boolean.class)),"instance device rejected");
  check(HealthInterfaceResolver.matches("alarm_controller",Old.class.getMethod("alarm",boolean.class)),"alarm typed");
  check(!HealthInterfaceResolver.matches("alarm_controller",Old.class.getMethod("wrong",boolean.class)),"static alarm rejected");
  System.out.println("HealthInterfaceResolver: "+n+" signature checks passed");
 }
}
