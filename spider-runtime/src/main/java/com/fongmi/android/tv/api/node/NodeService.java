package com.fongmi.android.tv.api.node;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.os.Process;

import com.github.catvod.Runtime;
import com.github.catvod.runtime.NodeRuntimeApi;
import com.github.catvod.utils.RuntimeModule;

/**
 * 宿主侧的 Node.js 运行时服务，类名/进程名与 FongMi TV 完全一致：
 * FongMi 的 Node.js 运行时模块（com.fongmi.runtime.nodejs）内部会按类名
 * {@code com.fongmi.android.tv.api.node.NodeService} 绑定本应用的服务，
 * 把 Node 进程放在独立的 :nodejs 进程里，避免拖慢界面和 :catalog 目录引擎。
 *
 * <p>本类本身不含 Node 代码；真正的 Node 模块只在模块 APK 里，宿主只负责
 * 设置 Runtime 上下文并把启动 Intent 交给 RuntimeModule.NODEJS。
 */
public final class NodeService extends Service {

    private final IBinder binder = new Binder();
    private boolean started;

    @Override
    public void onCreate() {
        super.onCreate();
        Runtime.set(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        start(intent);
        return START_NOT_STICKY;
    }

    private void start(Intent intent) {
        if (intent != null && NodeRuntimeApi.SERVICE_ACTION.equals(intent.getAction()) && !started) {
            started = true;
            RuntimeModule.NODEJS.entry(NodeRuntimeApi.class).startProcess(this, intent);
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        start(intent);
        return binder;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        Process.killProcess(Process.myPid());
    }
}