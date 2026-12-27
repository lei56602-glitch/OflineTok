package com.github.catvod.utils;

import android.app.Application;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.os.Process;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.RandomAccessFile;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 应用内错误日志：主进程与 :catalog 引擎进程共用同一 filesDir 下的 diagnostics 目录，
 * 但按进程分文件，避免并发写乱。Java 未捕获异常写入 crash-*.log；关键步骤写入
 * last-*.log 与 diag-*.log。原生崩溃无法被 Java 捕获时，last-*.log 仍会留下最后一步。
 */
public final class DiagLog {

    private static final long MAX_DIAG = 384L * 1024;
    private static final long MAX_CRASH = 512L * 1024;
    private static final long MAX_STEP = 24L * 1024;
    private static final Object LOCK = new Object();

    private static volatile Context appContext;
    private static volatile boolean installed;

    private DiagLog() {
    }

    private static Context app(Context context) {
        if (context == null) return appContext;
        Context application = context.getApplicationContext();
        return application == null ? context : application;
    }

    /** Installs a chained uncaught exception handler; safe to call in every process. */
    public static void install(Context context) {
        Context application = app(context);
        if (application == null) return;
        appContext = application;
        synchronized (DiagLog.class) {
            if (installed) return;
            installed = true;
            final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
            Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
                try {
                    writeCrash(appContext == null ? application : appContext, thread, throwable);
                } catch (Throwable ignored) {
                }
                if (previous != null) previous.uncaughtException(thread, throwable);
            });
        }
        log(application, "app", "进程启动 " + version(application));
    }

    public static void log(Context context, String tag, String message) {
        Context application = app(context);
        if (application == null) return;
        String line = now() + " [" + processTag() + "] " + tag + ": " + safe(message) + "\n";
        append(new File(dir(application), "diag-" + processTag() + ".log"), line, MAX_DIAG);
    }

    /** Records a critical step; the latest steps survive a native crash. */
    public static void step(Context context, String tag, String message) {
        Context application = app(context);
        if (application == null) return;
        String line = now() + " [" + processTag() + "] " + tag + ": " + safe(message) + "\n";
        File folder = dir(application);
        append(new File(folder, "last-" + processTag() + ".log"), line, MAX_STEP);
        append(new File(folder, "diag-" + processTag() + ".log"), line, MAX_DIAG);
    }

    public static void logError(Context context, String tag, String message, Throwable error) {
        appendError(context, tag, message, error, false);
    }

    public static void stepError(Context context, String tag, String message, Throwable error) {
        appendError(context, tag, message, error, true);
    }

    private static void appendError(Context context, String tag, String message, Throwable error, boolean step) {
        Context application = app(context);
        if (application == null) return;
        StringBuilder text = new StringBuilder();
        text.append(now()).append(" [").append(processTag()).append("] ").append(tag).append(": ").append(safe(message));
        if (error != null) {
            text.append("\n");
            StringWriter sw = new StringWriter();
            error.printStackTrace(new PrintWriter(sw));
            text.append(sw);
        }
        text.append("\n");
        File folder = dir(application);
        if (step) append(new File(folder, "last-" + processTag() + ".log"), text.toString(), MAX_STEP);
        append(new File(folder, "diag-" + processTag() + ".log"), text.toString(), MAX_DIAG);
    }

    private static void writeCrash(Context context, Thread thread, Throwable throwable) {
        StringWriter sw = new StringWriter();
        PrintWriter pw = new PrintWriter(sw);
        pw.println("==== 崩溃 " + now() + " ====");
        pw.println("进程=" + processTag() + " pid=" + Process.myPid());
        pw.println("版本=" + version(context));
        pw.println("设备=" + device());
        pw.println("线程=" + thread.getName());
        throwable.printStackTrace(pw);
        pw.flush();
        String text = sw + "\n";
        File folder = dir(context);
        append(new File(folder, "crash-" + processTag() + ".log"), text, MAX_CRASH);
        append(new File(folder, "diag-" + processTag() + ".log"), text, MAX_DIAG);
    }

    /** Returns a compact, human-readable bundle for the in-app log viewer. */
    public static String readAll(Context context) {
        Context application = app(context);
        if (application == null) return "";
        File folder = dir(application);
        StringBuilder sb = new StringBuilder();
        sb.append("版本：").append(version(application)).append('\n');
        sb.append("设备：").append(device()).append('\n');
        summary(sb, folder, "last-", 16000, "【最后执行步骤】");
        summary(sb, folder, "crash-", 48000, "【崩溃堆栈】");
        summary(sb, folder, "diag-", 40000, "【运行日志】");
        String text = sb.toString().trim();
        return text.length() > 96 * 1024 ? text.substring(text.length() - 96 * 1024) : text;
    }

    public static void clear(Context context) {
        Context application = app(context);
        if (application == null) return;
        File[] files = dir(application).listFiles();
        if (files == null) return;
        for (File file : files) {
            if (file.isFile()) file.delete();
        }
    }

    private static void summary(StringBuilder sb, File folder, String prefix, int budget, String title) {
        File[] files = folder.listFiles((dir, name) -> name.startsWith(prefix) && name.endsWith(".log"));
        if (files == null || files.length == 0) return;
        List<File> list = new ArrayList<>(Arrays.asList(files));
        list.sort(Comparator.comparingLong(File::lastModified).reversed());
        sb.append('\n').append(title).append('\n');
        int remaining = budget;
        for (File file : list) {
            if (remaining <= 0) break;
            String content = tail(file, Math.min(remaining, prefix.equals("last-") ? 6000 : 20000));
            if (content.isEmpty()) continue;
            sb.append("--- ").append(file.getName()).append(" (").append(time(file.lastModified())).append(") ---\n");
            sb.append(content);
            if (!content.endsWith("\n")) sb.append('\n');
            remaining -= content.length();
        }
    }

    private static String tail(File file, int maxChars) {
        try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
            long length = raf.length();
            int maxBytes = Math.max(1, maxChars * 4);
            long start = Math.max(0, length - maxBytes);
            byte[] data = new byte[(int) (length - start)];
            raf.seek(start);
            raf.readFully(data);
            return new String(data, StandardCharsets.UTF_8);
        } catch (Throwable e) {
            return "";
        }
    }

    private static File dir(Context context) {
        File folder = new File(context.getFilesDir(), "diagnostics");
        if (!folder.isDirectory()) folder.mkdirs();
        return folder;
    }

    private static void append(File file, String text, long max) {
        if (text == null || text.isEmpty()) return;
        synchronized (LOCK) {
            try (FileOutputStream output = new FileOutputStream(file, true)) {
                output.write(text.getBytes(StandardCharsets.UTF_8));
            } catch (Throwable ignored) {
                return;
            }
            try {
                long length = file.length();
                if (length > max) {
                    int keep = (int) Math.max(1024, max * 2 / 3);
                    byte[] data = new byte[(int) Math.min(length, keep)];
                    try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
                        raf.seek(length - data.length);
                        raf.readFully(data);
                    }
                    int newline = 0;
                    while (newline < data.length && data[newline] != '\n') newline++;
                    if (newline > 0 && newline < data.length) newline++;
                    try (FileOutputStream output = new FileOutputStream(file, false)) {
                        output.write(data, newline, data.length - newline);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private static String processTag() {
        String name = "";
        try {
            if (Build.VERSION.SDK_INT >= 28) name = Application.getProcessName();
        } catch (Throwable ignored) {
        }
        if (name == null || name.isEmpty()) {
            try (RandomAccessFile raf = new RandomAccessFile("/proc/self/cmdline", "r")) {
                byte[] buffer = new byte[128];
                int count = raf.read(buffer);
                if (count > 0) name = new String(buffer, 0, count, StandardCharsets.UTF_8).trim();
            } catch (Throwable ignored) {
            }
        }
        if (name == null || name.isEmpty()) name = "pid" + Process.myPid();
        int colon = name.lastIndexOf(':');
        if (colon >= 0 && colon + 1 < name.length()) name = name.substring(colon + 1);
        String tag = name.replaceAll("[^A-Za-z0-9_.-]", "_");
        return tag.isEmpty() ? "main" : tag;
    }

    public static String version(Context context) {
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            long code = Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
            return info.versionName + " (" + code + ")";
        } catch (Throwable e) {
            return "unknown";
        }
    }

    private static String device() {
        String abis = "";
        try {
            abis = Arrays.toString(Build.SUPPORTED_ABIS);
        } catch (Throwable ignored) {
        }
        return Build.MANUFACTURER + " " + Build.MODEL + " Android " + Build.VERSION.RELEASE
                + " (SDK " + Build.VERSION.SDK_INT + ") ABI=" + abis;
    }

    private static String now() {
        return new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(new Date());
    }

    private static String time(long value) {
        return new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(new Date(value));
    }

    private static String safe(String value) {
        if (value == null) return "";
        return value.replace('\r', ' ');
    }
}