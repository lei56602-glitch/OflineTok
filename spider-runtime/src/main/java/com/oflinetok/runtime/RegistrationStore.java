package com.oflinetok.runtime;
import android.content.*;
import android.net.Uri;
import dalvik.system.DexClassLoader;
import com.github.catvod.crawler.Spider;
import org.json.*;
import java.io.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.Pattern;

final class RegistrationStore {
    private static final Pattern SHA=Pattern.compile("[a-fA-F0-9]{64}");
    private static final Pattern CLASS=Pattern.compile("com\\.github\\.catvod\\.spider\\.[A-Za-z_$][A-Za-z0-9_$]{0,127}");
    private static final long MAX_FILE=24L*1024*1024;
    private final Context context;
    private final android.content.SharedPreferences prefs;
    RegistrationStore(Context context){this.context=context.getApplicationContext();prefs=this.context.getSharedPreferences("approved_providers",Context.MODE_PRIVATE);}
    static String required(String s,int max){if(s==null||s.trim().isEmpty()||s.length()>max)throw new IllegalArgumentException("invalid input");return s.trim();}
    static String https(String s){
        String value=required(s,8192);
        Uri uri=Uri.parse(value);
        if(!"https".equalsIgnoreCase(uri.getScheme())||uri.getHost()==null||uri.getHost().isEmpty()||uri.getUserInfo()!=null||value.indexOf('\\')>=0||value.chars().anyMatch(c->c<=32||c==127))throw new IllegalArgumentException("HTTPS URL required");
        return value;
    }
    private File directory(){File d=new File(context.getFilesDir(),"approved");if(!d.isDirectory()&&!d.mkdirs())throw new IllegalStateException("private directory unavailable");return d;}
    private static String digest(File file) throws Exception{
        if(!file.isFile()||file.length()>MAX_FILE)throw new IllegalArgumentException("invalid plugin file");
        MessageDigest sha=MessageDigest.getInstance("SHA-256");
        try(InputStream in=new FileInputStream(file)){byte[] buf=new byte[32768];int n;while((n=in.read(buf))!=-1)sha.update(buf,0,n);}
        return hex(sha.digest());
    }
    private static String hex(byte[] bytes){StringBuilder b=new StringBuilder();for(byte v:bytes)b.append(String.format(Locale.ROOT,"%02x",v&255));return b.toString();}
    private static void checkFormat(File file) throws IOException{
        try(InputStream in=new FileInputStream(file)){
            byte[] b=new byte[4];if(in.read(b)!=4)throw new IOException("invalid archive");
            if(!((b[0]=='P'&&b[1]=='K'&&b[2]==3&&b[3]==4)||(b[0]=='d'&&b[1]=='e'&&b[2]=='x'&&b[3]==10)))throw new IOException("only local DEX/JAR supported");
        }
        try(java.util.zip.ZipFile zip=new java.util.zip.ZipFile(file)){if(zip.getEntry("classes.dex")==null)throw new IOException("JAR must contain classes.dex");}
        catch(java.util.zip.ZipException notZip){try(InputStream in=new FileInputStream(file)){if(in.read()!='d'||in.read()!='e'||in.read()!='x')throw notZip;}}
    }
    synchronized String add(String origin,String key,String name,String className,String extend,Uri local,String sha,String media,String cover) throws Exception{
        origin=required(origin,8192);key=required(key,256);name=required(name,256);
        if(extend.length()>16000)throw new IllegalArgumentException("extend too large");
        JSONObject record=new JSONObject().put("origin",origin).put("key",key).put("name",name);
        if(local!=null){
            if(!"content".equals(local.getScheme())||!SHA.matcher(sha).matches()||!CLASS.matcher(className).matches())throw new IllegalArgumentException("class or SHA-256 invalid");
            String expected=sha.toLowerCase(Locale.ROOT);
            File tmp=File.createTempFile("reviewed-", ".jar",directory()), finalFile=new File(directory(),expected+".jar");
            try{
                try(InputStream in=context.getContentResolver().openInputStream(local);FileOutputStream out=new FileOutputStream(tmp)){
                    if(in==null||!tmp.setReadOnly())throw new IOException("read-only file required");
                    long total=0;byte[] buf=new byte[32768];int n;
                    while((n=in.read(buf))!=-1){total+=n;if(total>MAX_FILE)throw new IOException("plugin too large");out.write(buf,0,n);}
                }
                if(!expected.equals(digest(tmp)))throw new SecurityException("SHA-256 mismatch");
                checkFormat(tmp);
                if(finalFile.exists()){if(!expected.equals(digest(finalFile)))throw new SecurityException("existing file mismatch");}
                else if(!tmp.renameTo(finalFile))throw new IOException("cannot store plugin");
                record.put("class",className).put("sha",expected).put("extend",extend);
            }finally{tmp.delete();}
        }else{
            record.put("media",https(media)).put("cover",cover.trim().isEmpty()?"":https(cover));
        }
        String existing=findId(origin,key,name);
        String id=existing==null?UUID.randomUUID().toString():existing;
        if(!prefs.edit().putString(id,record.toString()).commit())throw new IOException("registration not saved");
        return id;
    }
    synchronized String findId(String origin,String key,String name){
        String match=null;
        for(Map.Entry<String,?> e:prefs.getAll().entrySet()){
            try{
                JSONObject r=new JSONObject((String)e.getValue());
                if(!origin.trim().equals(r.optString("origin")))continue;
                boolean same=!key.trim().isEmpty()?key.equals(r.optString("key")):name.equals(r.optString("name"));
                if(same){if(match!=null)return null;match=e.getKey();}
            }catch(Exception ignored){}
        }
        return match;
    }
    JSONObject get(String id) throws Exception{
        if(id==null||!id.matches("[a-f0-9-]{36}"))throw new IllegalArgumentException("registration ID");
        String raw=prefs.getString(id,null);if(raw==null)throw new IllegalArgumentException("not registered");
        return new JSONObject(raw);
    }
    Spider open(String id) throws Exception{
        JSONObject r=get(id);
        if(r.has("media"))return new DirectCatalogSpider(r.getString("name"),r.getString("media"),r.optString("cover"));
        String sha=r.getString("sha"),name=r.getString("class");
        if(!SHA.matcher(sha).matches()||!CLASS.matcher(name).matches())throw new SecurityException("invalid registration");
        File archive=new File(directory(),sha+".jar");
        if(archive.canWrite()||!sha.equals(digest(archive)))throw new SecurityException("plugin modified");
        DexClassLoader loader=new DexClassLoader(archive.getAbsolutePath(),context.getCodeCacheDir().getAbsolutePath(),null,Spider.class.getClassLoader());
        Class<? extends Spider> type=Class.forName(name,false,loader).asSubclass(Spider.class);
        if(type.getClassLoader()!=loader)throw new SecurityException("not a registered plugin class");
        Spider spider=type.getDeclaredConstructor().newInstance();
        try{spider.siteKey=r.getString("key");spider.init(context,r.optString("extend"));return spider;}
        catch(Exception|LinkageError e){try{spider.close();}catch(Exception ignored){}throw e;}
    }
    int count(){return prefs.getAll().size();}
    synchronized void clear(){prefs.edit().clear().commit();File[] files=directory().listFiles();if(files!=null)for(File file:files)file.delete();}
}
