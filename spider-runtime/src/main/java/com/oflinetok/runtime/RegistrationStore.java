package com.oflinetok.runtime;
import android.content.Context;
import java.io.File;
import java.nio.file.Files;
import com.github.catvod.crawler.Spider;
import okhttp3.HttpUrl;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Data-only registration. This process has the app's UID and never loads external code. */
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
    synchronized String register(String origin,String key,String name,String endpoint,String extend) throws Exception{
        origin=required(origin,8192);name=required(name,256);endpoint=https(endpoint);
        if(key.length()>256||extend.length()>16000)throw new IllegalArgumentException("station data too large");
        String id=identity(origin,key,name,endpoint);
        JSONObject value=new JSONObject().put("endpoint",endpoint).put("extend",extend);
        File target=file(id),tmp=File.createTempFile("catalog-", ".tmp",dir);
        try{Files.write(tmp.toPath(),value.toString().getBytes(StandardCharsets.UTF_8));if(!tmp.renameTo(target))throw new IllegalStateException("registration failed");}finally{tmp.delete();}
        return id;
    }
    synchronized void remove(String id){if(id!=null&&id.matches("[a-f0-9-]{36}"))file(id).delete();}
    Spider open(String id) throws Exception{
        if(id==null||!id.matches("[a-f0-9-]{36}"))throw new IllegalArgumentException("registration ID");
        File data=file(id);
        if(!data.isFile()||data.length()>100000)throw new IllegalArgumentException("not registered in this version");
        String raw=new String(Files.readAllBytes(data.toPath()),StandardCharsets.UTF_8);
        JSONObject value=new JSONObject(raw);
        return new HttpCatalogSpider(https(value.getString("endpoint")),value.optString("extend"));
    }
}
