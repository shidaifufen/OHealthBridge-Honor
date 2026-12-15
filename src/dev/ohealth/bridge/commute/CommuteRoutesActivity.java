package dev.ohealth.bridge.commute;
import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import org.json.*;
public final class CommuteRoutesActivity extends Activity {
    private final Handler main=new Handler(Looper.getMainLooper());private LinearLayout list;
    @Override public void onCreate(Bundle state){super.onCreate(state);
        if("route".equals(getIntent().getAction())){String id=getIntent().getStringExtra("id");if(id!=null&&id.length()<=160)launch("trackr://route/"+Uri.encode(id));finish();return;}
        ScrollView scroll=new ScrollView(this);list=new LinearLayout(this);list.setOrientation(1);int pad=(int)(20*getResources().getDisplayMetrics().density);list.setPadding(pad,pad,pad,pad);scroll.addView(list);setContentView(scroll);render();
    }
    private void button(String label,Runnable action){Button b=new Button(this);b.setText(label);b.setAllCaps(false);b.setOnClickListener(v->action.run());list.addView(b,new LinearLayout.LayoutParams(-1,-2));}
    private void render(){list.removeAllViews();TextView title=new TextView(this);title.setText("通勤路线");title.setTextSize(24);list.addView(title);
        TextView hint=new TextView(this);hint.setText("在 Trackr 添加并收藏路线，然后选择小组件和图标长按入口。首次使用须在 Trackr 配置数据源；未配置时不会生成到站预测。");list.addView(hint);
        button("添加路线 / 配置数据源",()->{launch(null);request();});button("刷新已收藏路线",this::request);
        SharedPreferences p=getSharedPreferences("commute_routes",0);JSONArray a=CommuteWidget.routes(this);
        for(int i=0;i<a.length();i++){JSONObject o=a.optJSONObject(i);if(o==null)continue;String id=o.optString("id"),name=o.optString("name");
            button(name,()->launch("trackr://route/"+Uri.encode(id)));
            LinearLayout options=new LinearLayout(this);list.addView(options);
            for(String key:new String[]{"widget","shortcuts"}){CheckBox box=new CheckBox(this);box.setText(key.equals("widget")?"桌面小组件":"图标长按");box.setChecked(p.getStringSet(key,Collections.emptySet()).contains(id));options.addView(box);
                box.setOnCheckedChangeListener((b,on)->{Set<String> values=new HashSet<>(p.getStringSet(key,Collections.emptySet()));
                    android.content.pm.ShortcutManager manager=getSystemService(android.content.pm.ShortcutManager.class);
                    int limit=key.equals("widget")?6:manager==null?3:Math.max(0,manager.getMaxShortcutCountPerActivity()-1);
                    if(on&&!values.contains(id)&&values.size()>=limit){box.setChecked(false);Toast.makeText(this,"此入口最多显示 "+limit+" 条路线",Toast.LENGTH_SHORT).show();return;}
                    if(on)values.add(id);else values.remove(id);p.edit().putStringSet(key,values).apply();CommuteWidget.refresh(this);});}
        }
        if(a.length()==0){TextView empty=new TextView(this);empty.setText("还没有同步到收藏路线。请先安装 Trackr、启用其 LSPosed 作用域并添加路线，再点刷新。");list.addView(empty);}
    }
    private void request(){sendBroadcast(new Intent("dev.ohealth.bridge.action.TRACKR_CATALOG").setPackage("com.github.u5151561.trackr"),null,android.app.BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle());main.postDelayed(()->{if(!isDestroyed())render();},1000);}
    private void launch(String uri){Intent intent=uri==null?getPackageManager().getLaunchIntentForPackage("com.github.u5151561.trackr"):new Intent(Intent.ACTION_VIEW,Uri.parse(uri)).setClassName("com.github.u5151561.trackr","com.trackr.MainActivity");
        if(intent==null){Toast.makeText(this,"请先安装 Trackr",Toast.LENGTH_LONG).show();return;}
        try{startActivity(intent);}catch(RuntimeException e){Toast.makeText(this,"Trackr 入口暂不可用",Toast.LENGTH_LONG).show();}}
    @Override protected void onResume(){super.onResume();if(list!=null)request();}
}
