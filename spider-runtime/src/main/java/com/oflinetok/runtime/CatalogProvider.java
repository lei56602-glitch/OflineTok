package com.oflinetok.runtime;
import android.content.*;

import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import org.json.*;
import java.util.concurrent.*;
import com.github.catvod.crawler.Spider;
import com.github.catvod.utils.DiagLog;

/** Private in-app data service. JS/JAR registration is limited to same-app IPC. */
public final class CatalogProvider extends ContentProvider {
    private RegistrationStore store;
    private static volatile CatalogProvider instance;
    static CatalogProvider instance(){return instance;}
    private final ThreadPoolExecutor executor=new ThreadPoolExecutor(2,2,30,TimeUnit.SECONDS,new ArrayBlockingQueue<>(4),new ThreadPoolExecutor.AbortPolicy());
    @Override public boolean onCreate(){
        DiagLog.install(getContext());
        DiagLog.step(getContext(),"engine","CatalogProvider.onCreate");
        store=new RegistrationStore(getContext());
        instance=this;
        try{com.github.catvod.Runtime.set(getContext());}catch(Throwable ignored){}
        try{SpiderProxyServer.startOnce(getContext());}catch(Throwable ignored){}
        return true;
    }
    void ensureProxySite(String siteKey){try{store.ensureSite(getContext(),siteKey);}catch(Throwable ignored){}}
    private static Bundle failure(String message){Bundle b=new Bundle();b.putString("error",message);return b;}
    private static Bundle json(String id,JSONObject result){
        String raw=result.toString();
        if(raw.length()>RuntimeProtocol.MAX_RESULT)return failure("目录超过单次传输上限，请缩小分页");
        Bundle b=new Bundle();b.putString("id",id);b.putString("json",raw);return b;
    }
    private static String string(Bundle b,String key,int limit){String s=b.getString(key,"");if(s.length()>limit)throw new IllegalArgumentException("input too large");return s;}
    private static String brief(Bundle b){
        if(b==null)return "";
        String kind=b.getString("kind","http");
        return "kind="+kind+" key="+b.getString("key","")+" name="+b.getString("name","")+" api="+b.getString("api","")+" jar="+trim(b.getString("jar",""),180)+" extendLen="+b.getString("extend","").length();
    }
    private static String trim(String value,int limit){if(value==null)return "";return value.length()<=limit?value:value.substring(0,limit)+"…";}
    static String describe(Throwable error){
        StringBuilder sb=new StringBuilder();
        Throwable current=error;
        for(int depth=0;current!=null&&depth<4;depth++){
            if(depth>0)sb.append(" <- ");
            sb.append(current.getClass().getSimpleName());
            String message=current.getMessage();
            if(message!=null&&!message.isEmpty())sb.append(": ").append(message.split("\n")[0]);
            current=current.getCause();
        }
        String text=sb.toString();
        return text.length()>300?text.substring(0,300)+"…":text;
    }
    @Override public Bundle call(String method,String arg,Bundle input){
        // call() does not perform ordinary read/write permission checks automatically.
        if(android.os.Binder.getCallingUid()!=android.os.Process.myUid())throw new SecurityException("unauthorized client");
        if("status".equals(method)){Bundle b=new Bundle();b.putInt("version",2);return b;}
        if(input==null)return failure("缺少请求数据");
        Bundle request=new Bundle(input);
        DiagLog.step(getContext(),"rpc","开始 "+method+" "+brief(input));
        Future<Bundle> task=null;
        try{
            task=executor.submit(()->execute(method,request));
            Bundle answer=task.get(30,TimeUnit.SECONDS);
            if(answer!=null&&answer.getString("error")!=null)DiagLog.log(getContext(),"rpc","失败 "+method+" "+answer.getString("error"));
            else DiagLog.log(getContext(),"rpc","完成 "+method+" "+brief(input));
            return answer;
        }catch(TimeoutException e){if(task!=null)task.cancel(true);DiagLog.logError(getContext(),"rpc","超时 "+method+" "+brief(input),e);return failure("引擎请求超时（30 秒）");}
        catch(InterruptedException e){if(task!=null)task.cancel(true);Thread.currentThread().interrupt();DiagLog.logError(getContext(),"rpc","取消 "+method, e);return failure("请求取消");}
        catch(RejectedExecutionException e){DiagLog.logError(getContext(),"rpc","繁忙 "+method+" "+brief(input),e);return failure("运行引擎繁忙");}
        catch(ExecutionException e){
            Throwable cause=e.getCause();
            DiagLog.stepError(getContext(),"rpc-fail","执行失败 "+method+" "+brief(input),cause);
            String detail=describe(cause==null?e:cause);
            if(detail.isEmpty())detail="内置引擎未收到可用目录或播放地址";
            if(cause instanceof LinkageError||cause instanceof ClassNotFoundException)return failure(("插件运行失败："+detail).substring(0,Math.min(300,("插件运行失败："+detail).length())));
            return failure(detail.substring(0,Math.min(300,detail.length())));
        }
    }
    private static boolean hasHeaders(JSONObject row,String key){String value=row.optString(key,"").trim();return !value.isEmpty()&&!"{}".equals(value)&&!"null".equals(value);}
    private Bundle execute(String originalMethod,Bundle b) throws Exception{
        String id=string(b,"id",64);
        boolean registerOnly="registerOnly".equals(originalMethod);
        String method=registerOnly?"register":originalMethod;
        if("register".equals(method)){
            if("jar".equals(b.getString("kind","http"))){
                id=store.registerJar(string(b,"origin",8192),string(b,"key",256),string(b,"name",256),string(b,"jar",8192),string(b,"api",128),string(b,"extend",65536));
            }else if("js".equals(b.getString("kind","http"))){
                id=store.registerJs(string(b,"origin",8192),string(b,"key",256),string(b,"name",256),string(b,"api",8192),string(b,"extend",16000));
            }else if("py".equals(b.getString("kind","http"))){
                id=store.registerPy(string(b,"origin",8192),string(b,"key",256),string(b,"name",256),string(b,"api",8192),string(b,"extend",16000));
            }else if("node".equals(b.getString("kind","http"))){
                id=store.registerNode(string(b,"origin",8192),string(b,"key",256),string(b,"name",256),string(b,"api",8192));
            }else{
                id=store.register(string(b,"origin",8192),string(b,"key",256),string(b,"name",256),string(b,"endpoint",8192),string(b,"extend",16000));
            }
        }
        if(registerOnly){
            // FongMi loads a site's plugin only when it is opened. Importing a 40+ site
            // configuration must not download spiders or call homeContent for every site.
            DiagLog.log(getContext(),"rpc","仅登记 "+brief(b));
            return json(id,new JSONObject());
        }
        if("remove".equals(method)){store.remove(id);return new Bundle();}
        if(!java.util.Arrays.asList("register","catalog","detail","play","player").contains(method))return failure("未知方法");
        Context app=getContext().getApplicationContext();
        try(Spider spider=store.open(app==null?getContext():app,id)){
            JSONObject result;
            switch(method){
                case "register": result=RuntimeProtocol.catalog(spider,1,"","");break;
                case "catalog": result=RuntimeProtocol.catalog(spider,Math.max(1,b.getInt("page",1)),string(b,"category",256),string(b,"query",1024));break;
                case "detail": result=RuntimeProtocol.detail(spider,RegistrationStore.required(string(b,"remoteId",4096),4096));break;
                case "play":
                    result=RuntimeProtocol.play(spider,string(b,"flag",256),RegistrationStore.required(string(b,"remoteId",8192),8192));
                    if(result.optInt("parse",-1)!=0||result.optInt("jx",0)!=0||hasHeaders(result,"header")||hasHeaders(result,"headers"))return failure("该线路不是直接媒体或需要额外授权参数");
                    result=new JSONObject().put("parse",0).put("url",RegistrationStore.https(result.optString("url")));break;
                case "player":{
                    String flag=string(b,"flag",256),remote=RegistrationStore.required(string(b,"remoteId",8192),8192);
                    java.util.ArrayList<String> vip=b.getStringArrayList("vipFlags");
                    java.util.List<String> flags=new java.util.ArrayList<>();
                    if(vip!=null)for(String value:vip){
                        if(value==null || value.length()>128)throw new IllegalArgumentException("invalid VIP flag");
                        if(!value.isBlank()&&!flags.contains(value))flags.add(value);
                        if(flags.size()>80)throw new IllegalArgumentException("too many VIP flags");
                    }
                    result=store.isJar(id)?RuntimeProtocol.playerJar(spider,flag,remote,flags):RuntimeProtocol.player(spider,flag,remote,flags);
                    break;
                }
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
