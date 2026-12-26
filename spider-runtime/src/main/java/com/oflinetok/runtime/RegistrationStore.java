package com.oflinetok.runtime;
import android.content.Context;
import java.io.File;
import java.nio.file.Files;
import com.github.catvod.crawler.Spider;
import okhttp3.HttpUrl;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Data-only registration. Only the private catalog process executes registered plugin code. */
final class RegistrationStore {
    private final File dir;
    RegistrationStore(Context context){dir=new File(context.getNoBackupFilesDir(),"embedded_catalog_v2");}
    private File file(String id){
        if(id==null||!id.matches("[a-f0-9-]{36}"))throw new IllegalArgumentException("registration ID");
        if(!dir.isDirectory()&&!dir.mkdirs())throw new IllegalStateException("registration directory unavailable");
        return new File(dir,id+".json");
    }
    static String required(String s,int max){if(s==null||s.trim().isEmpty()||s.length()>max)throw new IllegalArgumentException("invalid input");return s.trim();}
    static String https(String raw){
        String value=required(raw,8192);
        HttpUrl url=HttpUrl.parse(value);
        if(url==null||!url.isHttps()||!url.username().isEmpty()||!url.password().isEmpty()||url.fragment()!=null||value.indexOf('\\')>=0||value.chars().anyMatch(c->c<=32||c==127))throw new IllegalArgumentException("HTTPS URL required");
        return url.toString();
    }
    static String identity(String origin,String key,String name,String endpoint){
        return UUID.nameUUIDFromBytes((origin+"\n"+(key.isEmpty()?name:key)+"\n"+endpoint).getBytes(StandardCharsets.UTF_8)).toString();
    }
    private synchronized void write(String id,JSONObject value) throws Exception{
        File target=file(id),tmp=File.createTempFile("catalog-", ".tmp",dir);
        try{Files.write(tmp.toPath(),value.toString().getBytes(StandardCharsets.UTF_8));if(!tmp.renameTo(target))throw new IllegalStateException("registration failed");}finally{tmp.delete();}
    }
    synchronized String register(String origin,String key,String name,String endpoint,String extend) throws Exception{
        origin=required(origin,8192);name=required(name,256);endpoint=https(endpoint);
        if(key.length()>256||extend.length()>16000)throw new IllegalArgumentException("station data too large");
        String id=identity(origin,key,name,endpoint);
        write(id,new JSONObject().put("kind","http").put("endpoint",endpoint).put("extend",extend));
        return id;
    }
    /** Registers a TVBox spider JAR site (type 3 / csp_*). */
    synchronized String registerJar(String origin,String key,String name,String jar,String api,String extend) throws Exception{
        origin=required(origin,8192);name=required(name,256);
        String[] spec=JarCatalog.parseSpec(jar);
        if(spec==null)throw new IllegalArgumentException("spider 插件地址无效");
        String normalized=spec[0]+(spec[1].isEmpty()?"":";md5;"+spec[1]);
        if(key.length()>256||api.length()>128||!JarCatalog.isSupportedApi(api))throw new IllegalArgumentException("station data invalid");
        if(extend.length()>65536)throw new IllegalArgumentException("station data too large");
        String id=UUID.nameUUIDFromBytes((origin+"\n"+(key.isEmpty()?name:key)+"\n"+name+"\n"+normalized+"\n"+api).getBytes(StandardCharsets.UTF_8)).toString();
        write(id,new JSONObject().put("kind","jar").put("jar",normalized).put("api",api).put("extend",extend).put("siteKey",key.isEmpty()?id:key));
        return id;
    }
    /** Registers a simple QuickJS site. FongMi ESM modules need a separate host implementation. */
    synchronized String registerJs(String origin,String key,String name,String api,String extend) throws Exception {
        origin=required(origin,8192);name=required(name,256);
        api=QuickJsScriptPolicy.url(api);
        if(key.length()>256||extend.length()>16000)throw new IllegalArgumentException("JS 站源参数过长");
        String id=identity(origin,key,name,api);
        // A new configuration may replace a script or init settings for an existing site.
        QuickJsCatalog.remove(id);
        write(id,new JSONObject().put("kind","js").put("api",api)
                .put("extend",extend).put("siteKey",key.isBlank()?id:key));
        return id;
    }
    boolean isJar(String id){
        try{
            File data=file(id);
            if(!data.isFile())return false;
            JSONObject value=new JSONObject(new String(Files.readAllBytes(data.toPath()),StandardCharsets.UTF_8));
            return "jar".equals(value.optString("kind","http"));
        }catch(Throwable e){return false;}
    }
    synchronized void remove(String id){if(id!=null&&id.matches("[a-f0-9-]{36}")){JarCatalog.remove(id);QuickJsCatalog.remove(id);file(id).delete();}}
    Spider open(Context context,String id) throws Exception{
        if(id==null||!id.matches("[a-f0-9-]{36}"))throw new IllegalArgumentException("registration ID");
        File data=file(id);
        if(!data.isFile()||data.length()>200000)throw new IllegalArgumentException("not registered in this version");
        String raw=new String(Files.readAllBytes(data.toPath()),StandardCharsets.UTF_8);
        JSONObject value=new JSONObject(raw);
        if("js".equals(value.optString("kind","http"))){
            return new JarCatalogSpider(QuickJsCatalog.spider(id,value.getString("api"),
                    value.optString("extend"),value.optString("siteKey",id)));
        }
        if("jar".equals(value.optString("kind","http"))){
            return new JarCatalogSpider(JarCatalog.spider(context,id,value.getString("jar"),value.getString("api"),value.optString("extend"),value.optString("siteKey",id)));
        }
        return new HttpCatalogSpider(https(value.getString("endpoint")),value.optString("extend"));
    }
    /** Loads the jar spider that belongs to a proxy siteKey so /proxy?siteKey=... can reach it. */
    void ensureSite(Context context,String siteKey){
        if(siteKey==null||siteKey.isEmpty()||!dir.isDirectory())return;
        File[] files=dir.listFiles((d,n)->n.endsWith(".json"));
        if(files==null)return;
        for(File f:files){
            try{
                String id=f.getName().substring(0,f.getName().length()-5);
                JSONObject value=new JSONObject(new String(Files.readAllBytes(f.toPath()),StandardCharsets.UTF_8));
                if(!"jar".equals(value.optString("kind")))continue;
                if(!siteKey.equals(value.optString("siteKey")))continue;
                JarCatalog.spider(context,id,value.getString("jar"),value.getString("api"),value.optString("extend"),siteKey);
            }catch(Throwable ignored){
            }
        }
    }
}