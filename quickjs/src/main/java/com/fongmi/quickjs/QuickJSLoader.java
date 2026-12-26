package com.fongmi.quickjs;

public final class QuickJSLoader {

    private static volatile boolean loaded;

    private QuickJSLoader() {
    }

    public static synchronized void init() {
        if (loaded) return;
        System.loadLibrary("quickjs-wrapper");
        loaded = true;
    }
}
