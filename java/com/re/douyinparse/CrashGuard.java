package com.re.douyinparse;

import android.content.Context;

import java.io.File;

/**
 * 崩溃 / 闪退自动导出守卫。
 *
 * 两个职责：
 * 1. 全局未捕获异常处理：在 Application.onCreate 就装上（比任何 Activity / Provider 都早），
 *    崩溃时先写 crash.log，再尽力把日志导出一份到公共 Download/DYParse/，
 *    最后交回系统默认处理（保留系统崩溃框）。
 * 2. 闪退检测：进程活着时存在 alive.flag 存活标记。
 *    用户正常按返回键退出（isFinishing）时删掉标记；
 *    进程被系统杀 / 崩溃 / 断电等「没来得及删标记」的退出，下次启动就会被判定为
 *    「上次异常退出」，自动导出一份日志，覆盖「崩溃日志没写出来」的场景。
 */
public class CrashGuard {

    static final String TAG = "DYP";
    static volatile boolean installed = false;
    static Context appCtx;

    /** Application.onCreate 里调一次 */
    public static void install(Context c){
        if(installed) return;
        installed = true;
        appCtx = c.getApplicationContext();

        // 1. 装全局崩溃处理器
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler(){
            public void uncaughtException(Thread th, Throwable ex){
                try{
                    DiagLog.crash(DiagLog.M_APP,
                            "未捕获异常导致崩溃 | 线程=" + (th != null ? th.getName() : "?"), ex);
                    try{
                        String p = DiagLog.exportToDownload(true);
                        if(p != null && p.length() > 0){
                            DiagLog.raw(DiagLog.LEVEL_E, DiagLog.M_APP,
                                    "崩溃日志已自动导出：" + p);
                        }
                    }catch(Throwable t2){}
                }catch(Throwable t){}
                // 交回系统默认处理，保留系统崩溃框
                if(prev != null){
                    try{ prev.uncaughtException(th, ex); }catch(Throwable t2){}
                }
            }
        });

        // 2. 上次进程没正常退出（被杀 / 崩溃）→ 本次启动自动导出上次日志
        if(!lastExitClean()){
            try{
                String p = DiagLog.exportToDownload(true);
                if(p != null && p.length() > 0){
                    DiagLog.raw(DiagLog.LEVEL_E, DiagLog.M_APP,
                            "检测到上次异常退出，已自动导出日志：" + p);
                }
            }catch(Throwable t){}
        }

        // 3. 落下本次存活标记
        touchAlive();
    }

    /** MainActivity 正常退出（isFinishing）时调用：清掉存活标记 */
    public static void markExitedNormally(){
        try{
            File f = flagFile();
            if(f != null && f.exists()){
                try{ f.delete(); }catch(Throwable t){}
            }
        }catch(Throwable t){}
    }

    static File flagFile(){
        try{
            if(appCtx == null) return null;
            File dir = appCtx.getFilesDir();
            return dir == null ? null : new File(dir, "alive.flag");
        }catch(Throwable t){ return null; }
    }

    static void touchAlive(){
        try{
            File f = flagFile();
            if(f == null) return;
            if(!f.exists()){
                try{ f.createNewFile(); }catch(Throwable t){}
            }
            try{ f.setLastModified(System.currentTimeMillis()); }catch(Throwable t){}
        }catch(Throwable t){}
    }

    static boolean lastExitClean(){
        try{
            File f = flagFile();
            return f == null || !f.exists();
        }catch(Throwable t){ return true; }
    }
}
