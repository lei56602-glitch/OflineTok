package com.oflinetok.runtime;

import com.github.catvod.crawler.Spider;
import okhttp3.*;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** TVBox type-4 JSON wire protocol. This class only exchanges data with the declared endpoint. */
final class HttpCatalogSpider extends Spider {
    private static final int MAX_BYTES=480_000;
    private static final OkHttpClient CLIENT=new OkHttpClient.Builder()
        .connectTimeout(8,TimeUnit.SECONDS).readTimeout(10,TimeUnit.SECONDS)
        .callTimeout(16,TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).build();
    private final HttpUrl endpoint;
    private final String extend;
    private final OkHttpClient client;
    HttpCatalogSpider(String endpoint,String extend){this(HttpUrl.get(endpoint),extend,CLIENT);}
    HttpCatalogSpider(HttpUrl endpoint,String extend,OkHttpClient client){
        this.endpoint=endpoint;this.extend=extend;this.client=client;
    }
    static Map<String,String> params(String... pairs){
        Map<String,String> result=new LinkedHashMap<>();
        for(int i=0;i<pairs.length;i+=2)result.put(pairs[i],pairs[i+1]);
        return result;
    }
    private String get(Map<String,String> params) throws Exception {
        if(!extend.isEmpty())params.put("extend",extend);
        HttpUrl.Builder url=endpoint.newBuilder();
        for(String key:params.keySet())url.removeAllQueryParameters(key);
        Request.Builder request=new Request.Builder().header("Accept","application/json").header("User-Agent","XiaoLiVideo/3.0");
        // Keep large extension data out of URL query strings.
        if(extend.length()>1000){
            FormBody.Builder body=new FormBody.Builder();
            params.forEach(body::add);
            request.url(url.build()).post(body.build());
        }else{
            params.forEach(url::addQueryParameter);
            request.url(url.build());
        }
        try(Response response=client.newCall(request.build()).execute()){
            if(!response.isSuccessful()||response.body()==null)throw new IOException("endpoint did not return catalogue data");
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            try(InputStream in=response.body().byteStream()){
                byte[] buffer=new byte[8192];int n;
                while((n=in.read(buffer))!=-1){if(out.size()+n>MAX_BYTES)throw new IOException("catalog response too large");out.write(buffer,0,n);}
            }
            JSONObject obj=RuntimeProtocol.parse(out.toString(StandardCharsets.UTF_8.name()));
            JSONArray rows=obj.optJSONArray("list");
            if(rows!=null)for(int i=0;i<Math.min(rows.length(),500);i++){
                JSONObject row=rows.optJSONObject(i);if(row==null)continue;
                String pic=row.optString("vod_pic").trim();
                if(pic.isEmpty())continue;
                HttpUrl image=endpoint.resolve(pic);
                if(image!=null&&image.username().isEmpty()&&image.password().isEmpty())row.put("vod_pic",image.toString());
                else row.remove("vod_pic");
            }
            return obj.toString();
        }
    }
    @Override public String homeContent(boolean filter) throws Exception{return get(params("filter",String.valueOf(filter)));}
    @Override public String categoryContent(String tid,String pg,boolean filter,HashMap<String,String> filters) throws Exception{
        String encoded=Base64.getUrlEncoder().encodeToString(new JSONObject(filters).toString().getBytes(StandardCharsets.UTF_8));
        return get(params("ac","detail","t",tid,"pg",pg,"ext",encoded));
    }
    @Override public String detailContent(List<String> ids) throws Exception{return get(params("ac","detail","ids",String.join(",",ids)));}
    @Override public String searchContent(String key,boolean quick,String pg) throws Exception{return get(params("wd",key,"quick",String.valueOf(quick),"pg",pg));}
    @Override public String playerContent(String flag,String id,List<String> flags) throws Exception{return get(params("play",id,"flag",flag));}
}
