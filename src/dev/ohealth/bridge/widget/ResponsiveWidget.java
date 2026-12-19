package dev.ohealth.bridge.widget;
import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.os.Bundle;
import android.util.SizeF;
import android.widget.RemoteViews;
import java.util.*;
/** Uses launcher-provided dp bounds rather than assuming the grid cell's aspect ratio. */
public final class ResponsiveWidget {
    public interface Factory { RemoteViews create(float width,float height); }
    public static RemoteViews render(Context context,Bundle options,Factory factory){
        if(options==null)options=Bundle.EMPTY;
        ArrayList<SizeF> sizes=options.getParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES);
        if(sizes!=null&&!sizes.isEmpty()){
            Map<SizeF,RemoteViews> layouts=new LinkedHashMap<>();
            for(SizeF size:sizes)if(size!=null&&valid(size.getWidth(),size.getHeight())&&layouts.size()<16)
                layouts.put(size,factory.create(size.getWidth(),size.getHeight()));
            if(!layouts.isEmpty())return new RemoteViews(layouts);
        }
        boolean landscape=context.getResources().getConfiguration().orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        int width=options.getInt(landscape?AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH:AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH,280);
        int height=options.getInt(landscape?AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT:AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT,160);
        if(!valid(width,height)){width=280;height=160;}
        return factory.create(width,height);
    }
    private static boolean valid(float w,float h){return Float.isFinite(w)&&Float.isFinite(h)&&w>=80&&h>=60&&w<=2000&&h<=2000;}
    public static String earbudLayout(float width,float height){
        return width<240?(height<145?"earbuds_widget_tiny":"earbuds_widget_square"):height<155?"earbuds_widget_strip":"earbuds_widget_wide";
    }
    public static int commuteRows(float width,float height){return Math.max(1,Math.min(6,(int)((height-54)/40)));}
}
