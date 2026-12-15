package dev.ohealth.bridge.scan;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import java.io.*;
import java.util.UUID;
/** Single-use, short-lived access to the one image explicitly shared by the user. */
public final class ScanShareProvider extends ContentProvider {
    private static String token;private static long expires;private static boolean claimed;
    static synchronized Uri prepare(Context c,Uri source)throws IOException{
        File dir=new File(c.getCacheDir(),"wechat_scan");dir.mkdirs();File[] old=dir.listFiles();if(old!=null)for(File f:old)f.delete();
        String next=UUID.randomUUID().toString();File file=new File(dir,next);
        try(InputStream in=c.getContentResolver().openInputStream(source);OutputStream out=new FileOutputStream(file)){
            if(in==null)throw new IOException("No image stream");byte[] bytes=new byte[16384];int read,total=0;while((read=in.read(bytes))!=-1){total+=read;if(total>15*1024*1024)throw new IOException("Image too large");out.write(bytes,0,read);}
        }catch(IOException e){file.delete();throw e;}
        android.graphics.BitmapFactory.Options options=new android.graphics.BitmapFactory.Options();options.inJustDecodeBounds=true;android.graphics.BitmapFactory.decodeFile(file.getPath(),options);
        if(options.outWidth<=0||options.outHeight<=0||(long)options.outWidth*options.outHeight>40_000_000){file.delete();throw new IOException("Unsupported image");}
        token=next;expires=SystemClock.elapsedRealtime()+60_000;claimed=false;
        new Handler(Looper.getMainLooper()).postDelayed(file::delete,120_000);
        return uri(next);
    }
    private static void cleanup(Context c){File dir=new File(c.getCacheDir(),"wechat_scan");File[] files=dir.listFiles();if(files!=null)for(File f:files)if(System.currentTimeMillis()-f.lastModified()>120_000)f.delete();}
    private static Uri uri(String value){return Uri.parse("content://dev.ohealth.bridge.scan/"+value);}
    public boolean onCreate(){cleanup(getContext());return true;}
    private void trusted(){try{if(Binder.getCallingUid()!=getContext().getPackageManager().getPackageUid("com.tencent.mm",0)&&Binder.getCallingUid()!=android.os.Process.myUid())throw new SecurityException("WeChat only");}catch(android.content.pm.PackageManager.NameNotFoundException e){throw new SecurityException(e);}}
    public synchronized Bundle call(String method,String arg,Bundle extras){trusted();Bundle result=new Bundle();if("pending".equals(method)&&token!=null&&!claimed&&SystemClock.elapsedRealtime()<expires){claimed=true;result.putString("uri",uri(token).toString());}return result;}
    public synchronized ParcelFileDescriptor openFile(Uri uri,String mode)throws FileNotFoundException{trusted();if(!"r".equals(mode)||token==null||!token.equals(uri.getLastPathSegment())||SystemClock.elapsedRealtime()>expires)throw new FileNotFoundException();return ParcelFileDescriptor.open(new File(new File(getContext().getCacheDir(),"wechat_scan"),token),ParcelFileDescriptor.MODE_READ_ONLY);}
    public Cursor query(Uri u,String[] p,String s,String[] a,String o){return null;}public String getType(Uri u){return "image/*";}
    public Uri insert(Uri u,ContentValues v){throw new UnsupportedOperationException();}public int delete(Uri u,String s,String[] a){throw new UnsupportedOperationException();}public int update(Uri u,ContentValues v,String s,String[] a){throw new UnsupportedOperationException();}
}
