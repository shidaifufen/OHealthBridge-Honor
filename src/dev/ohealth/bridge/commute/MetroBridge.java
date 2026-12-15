package dev.ohealth.bridge.commute;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import dev.ohealth.bridge.Xp;
import io.github.libxposed.api.XposedInterface;
import org.json.*;
import java.io.*;
import java.net.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;

/** Trackr 0.2.4 adapter: only the explicitly selected local metro rule is intercepted. */
public final class MetroBridge {
    public static final String BASE="https://szmc-intapi.shenzhenmc.com/ohealthbridge-local/v1";
    private static final ExecutorService worker=Executors.newFixedThreadPool(2);
    private static final Map<String,Cache> cache=new LinkedHashMap<>();
    private static MetroData data;
    private static String moduleApk;
    private static final class Cache { final long time; final JSONObject value;Cache(long t,JSONObject v){time=t;value=v;} }
    public static void install(XposedInterface xp,ClassLoader loader){
        try{
            moduleApk=xp.getModuleApplicationInfo().sourceDir;
            Class<?> provider=Class.forName("com.trackr.internal.gc4",false,loader);
            Method request=provider.getDeclaredMethod("P",Class.forName("com.trackr.internal.bp0",false,loader),Class.forName("com.trackr.internal.bd4",false,loader),Class.forName("com.trackr.internal.qe4",false,loader),Map.class,Class.forName("com.trackr.internal.em0",false,loader));
            Method resume=Class.forName("com.trackr.internal.em0",false,loader).getMethod("l",Object.class);
            Object suspended=Class.forName("com.trackr.internal.bo0",false,loader).getField("a").get(null);
            Constructor<?> failure=Class.forName("com.trackr.internal.q14",false,loader).getConstructor(Throwable.class);
            xp.hook(request).intercept(chain->{
                Object doc=chain.getArg(1);String base=(String)doc.getClass().getField("d").get(doc);
                if(!BASE.equals(base))return chain.proceed();
                Object req=chain.getArg(2);String url=(String)req.getClass().getField("b").get(req);
                String endpoint=url.substring(url.lastIndexOf('/')+1);
                if(!Arrays.asList("search","stop","line","arrivals","nearby").contains(endpoint))throw new IllegalArgumentException("Invalid metro endpoint");
                Map<String,?> vars=new HashMap<>((Map<String,?>)chain.getArg(3));Object continuation=chain.getArg(4);
                worker.execute(()->{
                    Object result;
                    try{JSONObject payload=local().dispatch(endpoint,vars,System.currentTimeMillis());
                        if(endpoint.equals("arrivals"))dev.ohealth.bridge.fluid.TrackrSource.metroUpdate(payload);
                        result=toTrackr(payload,loader);
                        int etas=payload.optJSONArray("buses")==null?0:payload.optJSONArray("buses").length();
                        JSONArray stations=payload.optJSONArray("stops");
                        if(endpoint.equals("stop")&&stations!=null&&stations.length()>0){JSONArray options=stations.getJSONObject(0).optJSONArray("lines");if(options!=null)for(int i=0;i<options.length();i++){JSONArray b=options.getJSONObject(i).optJSONArray("buses");etas+=b==null?0:b.length();}}
                        Xp.log("OHealthBridge.Metro","local_"+endpoint+"_ok etaCount="+etas);}
                    catch(Throwable e){try{result=failure.newInstance(new IOException("地铁数据暂不可用",e));}catch(Exception impossible){return;}Xp.log("OHealthBridge.Metro","local_"+endpoint+"_failed "+e.getClass().getSimpleName());}
                    final Object delivered=result;
                    new Handler(Looper.getMainLooper()).post(()->{try{resume.invoke(continuation,delivered);}catch(Exception e){Xp.log("OHealthBridge.Metro","resume_failed "+e.getClass().getSimpleName());}});
                });return suspended;
            });
            Xp.log("OHealthBridge.Metro","local_source_ready");
        }catch(Throwable e){Xp.log("OHealthBridge.Metro","unsupported_trackr_version "+e.getClass().getSimpleName());}
    }
    private static synchronized MetroData local() throws Exception {
        if(data!=null)return data;
        // Read the module's own packaged asset; Android package visibility may hide its Context.
        try(java.util.zip.ZipFile apk=new java.util.zip.ZipFile(moduleApk);
            InputStream in=apk.getInputStream(apk.getEntry("res/raw/honor_metro_stations.json"))){
            data=new MetroData(new JSONObject(read(in,700000)),MetroBridge::fetch);
        }return data;
    }
    private static JSONObject fetch(String line,String station) throws Exception {
        // Only fixed operator HTTPS endpoints; no external rule can inject a URL or credentials.
        if(!line.matches("7|9|11")||!station.matches("[0-9]{10,24}"))throw new IllegalArgumentException("Invalid metro target");
        String key=line+":"+station;long now=System.currentTimeMillis();
        synchronized(cache){Cache c=cache.get(key);if(c!=null&&now-c.time<30000)return c.value;}
        URL url=new URL("https://szmc-intapi.shenzhenmc.com/szmc-wtas/digitalMetro/trainArrive?lineId="+line+"&stationId="+station);
        HttpURLConnection c=(HttpURLConnection)url.openConnection();c.setConnectTimeout(7000);c.setReadTimeout(7000);c.setInstanceFollowRedirects(false);c.setRequestProperty("Accept","application/json");
        try{
            if(c.getResponseCode()!=200)throw new IOException("Metro HTTP error");
            JSONObject raw;try(InputStream in=c.getInputStream()){raw=new JSONObject(read(in,65536));}
            if(!"200".equals(raw.optString("code")))throw new IOException("Metro data unavailable");
            synchronized(cache){if(cache.size()>=32)cache.remove(cache.keySet().iterator().next());cache.put(key,new Cache(now,raw));}
            return raw;
        }catch(Exception e){Xp.log("OHealthBridge.Metro","operator_fetch_failed "+e.getClass().getSimpleName()+" "+e.getMessage());throw e;}
        finally{c.disconnect();}
    }
    private static String read(InputStream in,int limit)throws IOException{
        ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] b=new byte[8192];int n;while((n=in.read(b))!=-1){if(out.size()+n>limit)throw new IOException("Metro response too large");out.write(b,0,n);}return out.toString("UTF-8");
    }
    private static Object toTrackr(Object o,ClassLoader l)throws Exception{
        String prefix="com.trackr.internal.";
        if(o==null||o==JSONObject.NULL)return Class.forName(prefix+"cc2",false,l).getField("INSTANCE").get(null);
        if(o instanceof JSONObject){Map<String,Object> m=new LinkedHashMap<>();JSONObject j=(JSONObject)o;Iterator<String> it=j.keys();while(it.hasNext()){String k=it.next();m.put(k,toTrackr(j.get(k),l));}return Class.forName(prefix+"fc2",false,l).getConstructor(Map.class).newInstance(m);}
        if(o instanceof JSONArray){List<Object> a=new ArrayList<>();JSONArray j=(JSONArray)o;for(int i=0;i<j.length();i++)a.add(toTrackr(j.get(i),l));return Class.forName(prefix+"ab2",false,l).getConstructor(List.class).newInstance(a);}
        return Class.forName(prefix+"zb2",false,l).getConstructor(Object.class,boolean.class).newInstance(o,o instanceof String);
    }
}
