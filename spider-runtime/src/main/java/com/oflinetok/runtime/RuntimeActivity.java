package com.oflinetok.runtime;
import android.app.*;
import android.os.Bundle;
import android.content.*;
import android.net.Uri;
import android.graphics.Color;
import android.view.View;
import android.widget.*;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

/** Registration is an explicit phone-side action. Imported configs never start code. */
public final class RuntimeActivity extends Activity {
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private RegistrationStore store; private Uri picked;
    private EditText origin,key,name,cls,ext,sha,media,cover;
    private TextView state,selected; private CheckBox confirmed; private LinearLayout plugin,own;
    private Button save,pick; private boolean usePlugin;
    @Override public void onCreate(Bundle b){super.onCreate(b);store=new RegistrationStore(this);
        ScrollView scroll=new ScrollView(this); LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(dp(22),dp(30),dp(22),dp(28));scroll.addView(root);setContentView(scroll);
        TextView title=new TextView(this);title.setText("独立运行引擎");title.setTextSize(27);root.addView(title);
        state=new TextView(this);root.addView(state);refresh();
        TextView info=new TextView(this);info.setText("仅注册自有媒体或来源明确、已审查并核对 SHA-256 的本地插件。不会自动下载配置文件指定的程序。主应用和引擎使用独立应用身份。");root.addView(info);
        origin=field(root,"源配置原始地址（与主应用完全一致）");key=field(root,"站源 key（旧站源可填写名称）");name=field(root,"站源名称");
        origin.setText(getIntent().getStringExtra("origin"));key.setText(getIntent().getStringExtra("key"));name.setText(getIntent().getStringExtra("name"));
        RadioGroup modes=new RadioGroup(this);modes.setOrientation(RadioGroup.HORIZONTAL);
        RadioButton direct=new RadioButton(this);direct.setId(View.generateViewId());direct.setText("自有媒体");modes.addView(direct);
        RadioButton local=new RadioButton(this);local.setId(View.generateViewId());local.setText("已审查插件");modes.addView(local);root.addView(modes);
        own=new LinearLayout(this);own.setOrientation(LinearLayout.VERTICAL);root.addView(own);media=field(own,"HTTPS 直接媒体地址");cover=field(own,"HTTPS 封面地址（可选）");
        plugin=new LinearLayout(this);plugin.setOrientation(LinearLayout.VERTICAL);root.addView(plugin);
        cls=field(plugin,"完整 Spider 类名");ext=field(plugin,"插件 extend（可选）");sha=field(plugin,"独立核验的 SHA-256");
        pick=new Button(this);pick.setText("选择本地 DEX / 含 classes.dex 的 JAR");plugin.addView(pick);
        selected=new TextView(this);plugin.addView(selected);
        pick.setOnClickListener(v->{Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);startActivityForResult(i,10);});
        confirmed=new CheckBox(this);confirmed.setText("我有权使用此插件，并已审查来源和核对独立校验值；插件可访问本引擎自己的数据并联网。");plugin.addView(confirmed);
        modes.setOnCheckedChangeListener((g,id)->{usePlugin=id==local.getId();plugin.setVisibility(usePlugin?View.VISIBLE:View.GONE);own.setVisibility(usePlugin?View.GONE:View.VISIBLE);});modes.check(direct.getId());
        plugin.setVisibility(View.GONE);
        save=new Button(this);save.setText("注册站源");root.addView(save);save.setOnClickListener(v->register());
        Button clear=new Button(this);clear.setText("撤销全部注册");root.addView(clear);clear.setOnClickListener(v->new AlertDialog.Builder(this).setTitle("撤销所有引擎站源？").setMessage("主应用中原来的源记录不会删除，但需要重新注册才可使用。").setNegativeButton("取消",null).setPositiveButton("撤销",(d,w)->{store.clear();refresh();}).show());
    }
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private EditText field(LinearLayout box,String hint){EditText e=new EditText(this);e.setHint(hint);e.setSingleLine(true);box.addView(e);return e;}
    private String value(EditText e){return e.getText().toString().trim();}
    private void refresh(){state.setText("已注册 "+store.count()+" 个站源");}
    @Override protected void onActivityResult(int req,int result,Intent data){super.onActivityResult(req,result,data);if(req==10&&result==RESULT_OK&&data!=null){picked=data.getData();selected.setText("已选择本地文件");}}
    private void register(){
        boolean local=usePlugin;
        if(local&&(picked==null||!confirmed.isChecked())){notice("请选择已审查的本地插件并确认授权。");return;}
        String o=value(origin),n=value(name),k=value(key).isEmpty()?n:value(key),c=value(cls),e=value(ext),h=value(sha),u=value(media),p=value(cover);Uri file=local?picked:null;
        save.setEnabled(false);
        io.execute(()->{
          boolean ok=false;
          try{store.add(o,k,n,c,e,file,h,u,p);ok=true;}catch(Exception ignored){}
          boolean success=ok;
          runOnUiThread(()->{if(isFinishing()||isDestroyed())return;save.setEnabled(true);refresh();if(success){origin.setText("");key.setText("");name.setText("");cls.setText("");ext.setText("");sha.setText("");media.setText("");cover.setText("");picked=null;selected.setText("");confirmed.setChecked(false);notice("已注册。回到小李视频的播放源管理，选择连接独立引擎。实际兼容性将在读取目录时验证。");}else notice("注册失败：请检查必要字段、HTTPS 地址、插件格式、类名和独立 SHA-256。");});
        });
    }
    private void notice(String message){new AlertDialog.Builder(this).setMessage(message).setPositiveButton("确定",null).show();}
    @Override protected void onDestroy(){io.shutdownNow();super.onDestroy();}
}
