package com.oflinetok.runtime;
import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import org.json.*;
import java.util.concurrent.*;
import com.github.catvod.crawler.Spider;

/** No socket server, no remote instructions, no exported file API. */
public final class CatalogProvider extends ContentProvider {
    private RegistrationStore store;
    private final ThreadPoolExecutor executor=new ThreadPoolExecutor(2,2,30,TimeUnit.SECONDS,new ArrayBlockingQueue<>(4),new ThreadPoolExecutor.AbortPolicy());
    @Override public boolean onCreate(){store=new RegistrationStore(getContext());return true;}
    private static Bundle failure(String message){Bundle b=new Bundle();b.putString("error",message);return b;}
    private static Bundle json(String id,JSONObject result){
        String raw=result.toString();
        if(raw.length()>RuntimeProtocol.MAX_RESULT)return failure("目录超过单次传输上限，请缩小分页");
        Bundle b=new Bundle();b.putString("id",id);b.putString("json",raw);return b;
    }
    private static String string(Bundle b,String key,int limit){String s=b.getString(key,"");if(s.length()>limit)throw new IllegalArgumentException("input too large");return s;}
    @Override public Bundle call(String method,String arg,Bundle input){
        // call() does not perform ordinary read/write permission checks automatically.
        if(!"com.oflinetok.app".equals(getCallingPackage())||getContext().getPackageManager().checkSignatures(android.os.Binder.getCallingUid(),android.os.Process.myUid())!=PackageManager.SIGNATURE_MATCH)throw new SecurityException("unauthorized client");
        getContext().enforceCallingPermission("com.oflinetok.runtime.CATALOG","signature required");
        if("status".equals(method)){Bundle b=new Bundle();b.putInt("version",1);return b;}
        if(input==null)return failure("缺少请求数据");
        Bundle request=new Bundle(input);
        Future<Bundle> task=null;
        try{
            task=executor.submit(()->execute(method,request));
            return task.get(22,TimeUnit.SECONDS);
        }catch(TimeoutException e){if(task!=null)task.cancel(true);return failure("引擎请求超时");}
        catch(InterruptedException e){if(task!=null)task.cancel(true);Thread.currentThread().interrupt();return failure("请求取消");}
        catch(RejectedExecutionException e){return failure("运行引擎繁忙");}
        catch(ExecutionException e){Throwable cause=e.getCause();if(cause instanceof LinkageError||cause instanceof ClassNotFoundException)return failure("此插件需要完整或不同版本的 Spider SDK");return failure("引擎调用失败，请确认插件与站源参数");}
    }
    private static boolean hasHeaders(JSONObject row,String key){String value=row.optString(key,"").trim();return !value.isEmpty()&&!"{}".equals(value)&&!"null".equals(value);}
    private Bundle execute(String method,Bundle b) throws Exception{
        String id=string(b,"id",64);
        if("connect".equals(method)){
            id=store.findId(string(b,"origin",8192),string(b,"key",256),string(b,"name",256));
            if(id==null)return failure("独立引擎没有匹配的已注册站源");
        }
        if(!java.util.Arrays.asList("connect","catalog","detail","play").contains(method))return failure("未知方法");
        try(Spider spider=store.open(id)){
            JSONObject result;
            switch(method){
                case "connect": result=RuntimeProtocol.catalog(spider,1,"","");break;
                case "catalog": result=RuntimeProtocol.catalog(spider,Math.max(1,b.getInt("page",1)),string(b,"category",256),string(b,"query",1024));break;
                case "detail": result=RuntimeProtocol.detail(spider,RegistrationStore.required(string(b,"remoteId",4096),4096));break;
                case "play":
                    result=RuntimeProtocol.play(spider,string(b,"flag",256),RegistrationStore.required(string(b,"remoteId",8192),8192));
                    if(result.optInt("parse",-1)!=0||result.optInt("jx",0)!=0||hasHeaders(result,"header")||hasHeaders(result,"headers"))return failure("该线路不是独立直接媒体或需要额外授权参数");
                    result=new JSONObject().put("parse",0).put("url",RegistrationStore.https(result.optString("url")));break;
                default: return failure("未知方法");
            }
            return json(id,result);
        }
    }
    @Override public Cursor query(Uri uri,String[] projection,String selection,String[] args,String sort){throw new UnsupportedOperationException();}
    @Override public String getType(Uri uri){return null;}
    @Override public Uri insert(Uri uri,ContentValues values){throw new UnsupportedOperationException();}
    @Override public int delete(Uri uri,String selection,String[] args){throw new UnsupportedOperationException();}
    @Override public int update(Uri uri,ContentValues values,String selection,String[] args){throw new UnsupportedOperationException();}
}
