package dev.ohealth.bridge.widget;
public final class ResponsiveWidgetTest {
    static void check(boolean ok,String name){if(!ok)throw new AssertionError(name);}
    public static void main(String[] a){
        check(ResponsiveWidget.earbudLayout(160,100).equals("earbuds_widget_tiny"),"short narrow cell");
        check(ResponsiveWidget.earbudLayout(210,210).equals("earbuds_widget_square"),"square cell");
        check(ResponsiveWidget.earbudLayout(320,120).equals("earbuds_widget_strip"),"shallow wide cell");
        check(ResponsiveWidget.earbudLayout(320,220).equals("earbuds_widget_wide"),"wide medium cell");
        check(ResponsiveWidget.commuteRows(180,100)==1,"small commute retains a usable row");
        check(ResponsiveWidget.commuteRows(320,180)==3,"medium rows fit");
        check(ResponsiveWidget.commuteRows(400,800)==6,"large rows bounded");
        System.out.println("ResponsiveWidget: 7 passed");
    }
}
