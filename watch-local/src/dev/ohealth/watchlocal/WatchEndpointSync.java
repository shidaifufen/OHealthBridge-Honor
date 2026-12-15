package dev.ohealth.watchlocal;

import android.bluetooth.BluetoothDevice;
import android.content.*;
import android.net.*;
import android.os.*;
import java.net.*;
import java.util.*;
import org.json.JSONObject;

/** Passive Wi-Fi/paired-Bluetooth callbacks reuse the existing authenticated relay. */
final class WatchEndpointSync {
    private static WatchEndpointSync instance;
    private final Context context;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final java.util.concurrent.ExecutorService jobs=java.util.concurrent.Executors.newSingleThreadExecutor();
    private ConnectivityManager networks;
    private String acknowledged="";
    private boolean sending, again;
    private int attempt;
    private final Runnable publish=this::submit;
    private WatchEndpointSync(Context c){context=c.getApplicationContext();}
    static synchronized void start(Context c){
        try{if(!Pairing.load(c).role.equals("watch"))return;}catch(Exception e){return;}
        if(instance==null){instance=new WatchEndpointSync(c);instance.register();}
        // Explicit opening/manual sync refreshes the phone's freshness timestamp even if IP is unchanged.
        instance.acknowledged="";
        instance.changed();
    }
    private void changed(){attempt=0;main.removeCallbacks(publish);main.postDelayed(publish,1500);}
    private void register(){
        try{
            networks=context.getSystemService(ConnectivityManager.class);
            NetworkRequest request=new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build();
            networks.registerNetworkCallback(request,new ConnectivityManager.NetworkCallback(){
                public void onAvailable(Network n){main.post(()->changed());}
                public void onLost(Network n){main.post(()->changed());}
                public void onLinkPropertiesChanged(Network n,LinkProperties p){main.post(()->changed());}
            });
            context.registerReceiver(new BroadcastReceiver(){public void onReceive(Context c,Intent i){
                try{BluetoothDevice peer=i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                    if(peer!=null&&peer.getAddress().equals(Pairing.load(c).peer))main.post(()->{acknowledged="";changed();});
                }catch(Exception ignored){}
            }},new IntentFilter(BluetoothDevice.ACTION_ACL_CONNECTED));
        }catch(RuntimeException e){android.util.Log.w("WatchEndpointSync","network_callback_unavailable "+e.getClass().getSimpleName());}
    }
    private JSONObject endpoint()throws Exception{
        String host="";
        if(networks!=null)for(Network network:networks.getAllNetworks()){
            NetworkCapabilities caps=networks.getNetworkCapabilities(network);
            if(caps==null||!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))continue;
            LinkProperties properties=networks.getLinkProperties(network);if(properties==null)continue;
            for(LinkAddress link:properties.getLinkAddresses())if(link.getAddress() instanceof Inet4Address&&link.getAddress().isSiteLocalAddress())host=link.getAddress().getHostAddress();
        }
        int port=0;
        java.lang.Process getprop=Runtime.getRuntime().exec(new String[]{"getprop","service.adb.tcp.port"});
        try(java.io.BufferedReader reader=new java.io.BufferedReader(new java.io.InputStreamReader(getprop.getInputStream()))){String value=reader.readLine();try{port=Integer.parseInt(value==null?"":value.trim());}catch(NumberFormatException ignored){}}
        finally{getprop.destroy();}
        if(port<1||port>65535)port=0;
        return new JSONObject().put("host",host).put("port",port).put("wifi",!host.isEmpty()).put("debugReady",!host.isEmpty()&&port>0);
    }
    private void submit(){
        if(sending){again=true;return;}sending=true;
        jobs.execute(()->{
            String signature="";boolean ok=false;
            try{
                JSONObject endpoint=endpoint();signature=endpoint.toString();
                if(signature.equals(acknowledged)){ok=true;}
                else{JSONObject response=RelayClient.request(context,signature,"endpoint",UUID.randomUUID().toString());ok=response.optBoolean("ok");}
            }catch(Exception e){android.util.Log.w("WatchEndpointSync","sync_failed "+e.getClass().getSimpleName());}
            final String value=signature;final boolean success=ok;
            main.post(()->{
                sending=false;if(success){acknowledged=value;attempt=0;android.util.Log.i("WatchEndpointSync","endpoint_acknowledged");}
                if(again){again=false;changed();}
                else if(!success&&attempt++<2)main.postDelayed(publish,10000);
            });
        });
    }
}
