package com.re.douyinparse;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;
/**
 * 下载前台服务：切后台也继续下，通知栏显示实时进度。
 * 下载队列仍由 MainActivity 的 downloadQueue 驱动（避免大改），
 * 本服务负责：①持 WakeLock 防休眠 ②前台通知 + 进度同步。
 *
 * 进度同步方式：MainActivity 每次 progSet() 时调 DownloadService.updateProgress()，
 * 通过静态引用拿到正在运行的服务实例，直接更新通知栏（不额外起线程）。
 */
public class DownloadService extends Service {
    static final String CHANNEL_ID = "dyparse_dl";
    static final int NOTIFY_ID = 1001;
    PowerManager.WakeLock wakeLock;
    /** 当前运行实例（可能为 null，服务没起来时进度只更新界面） */
    static volatile DownloadService inst;
    /** 最近一次进度状态，服务重连时用它恢复通知 */
    static volatile String lastTitle = "下载准备中";
    static volatile String lastText = "";
    static volatile int lastPct = -1;          // -1 = 不确定进度
    static volatile boolean lastRunning = false;
    /** 通知栏刷新节流：避免每个字节 chunk 都 push 一次 */
    long lastNotifyAt = 0;
    /** 是否已经进入前台（防止重复 startForegroundService 触发 5 秒超时崩溃） */
    static volatile boolean foregroundStarted = false;

    @Override public void onCreate(){
        super.onCreate();
        inst = this;
        // 渠道必须先建再 startForeground：Android 12+ 由系统进程异步校验
        // 前台通知合法性（渠道缺失 / 小图标非法 → CannotPostForegroundServiceNotificationException，
        // 通过 RemoteServiceException 远端抛出，本地 try-catch 拦不住，直接杀进程）
        try{ ensureChannel(); }catch(Throwable t){ Log.i("DYP", "DLS_CH_ERR " + t); }
        // 双保险：onCreate 就进前台，不等 onStartCommand 派发（主线程忙时会被延迟）
        try{
            startForeground(NOTIFY_ID, buildNotification(lastTitle, lastText, lastPct, true));
            foregroundStarted = true;
        }catch(Throwable te){ Log.i("DYP", "DLS_FG_CREATE_ERR " + te); }
        try{
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if(pm != null){
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "dyp:download");
                wakeLock.acquire(12 * 60 * 60 * 1000L);   // 最长 12 小时
            }
        }catch(Throwable t){}
    }
    /** 建通知渠道（幂等）。必须在任何 startForeground / notify 之前调用，
     *  否则 Android 12+ 会判「Bad notification for startForeground」并远端崩溃。 */
    void ensureChannel(){
        if(android.os.Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if(nm == null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL_ID,
                "下载", NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("DYParse 下载进行中");
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
    }
    @Override public int onStartCommand(Intent intent, int flags, int startId){
        try{ ensureChannel(); }catch(Throwable t){}
        try{
            startForeground(NOTIFY_ID, buildNotification(lastTitle, lastText, lastPct, true));
            foregroundStarted = true;
        }catch(Throwable te){ Log.i("DYP", "DLS_FG_CMD_ERR " + te); }
        // START_STICKY：被系统杀掉后系统会尝试重建，配合 .part 断点续传能接着下
        return START_STICKY;
    }

    @Override public void onDestroy(){
        if(inst == this) inst = null;
        foregroundStarted = false;
        try{
            if(wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        }catch(Throwable t){}
        try{ stopForeground(true); }catch(Throwable t){}
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent){ return null; }

    // ===== 供 MainActivity 调用的进度同步接口 =====

    /** 更新通知栏进度。pct<0 表示不确定进度（转圈） */
    static void updateProgress(String title, String text, int pct){
        lastTitle = title != null ? title : lastTitle;
        lastText = text != null ? text : lastText;
        lastPct = pct;
        lastRunning = true;
        DownloadService s = inst;
        if(s == null) return;
        s.pushNotify(false);
    }

    /** 下载开始：标记运行中并拉起前台服务 */
    static void markStart(Context c){
        lastRunning = true;
        // 服务已在前台：绝不重复 startForegroundService。
        // 重复拉起会重置系统 5 秒计时，主线程忙时必然超时崩溃。
        if(foregroundStarted && inst != null) return;
        try{
            Intent it = new Intent(c, DownloadService.class);
            if(android.os.Build.VERSION.SDK_INT >= 26) c.startForegroundService(it);
            else c.startService(it);
        }catch(Throwable t){}
    }

    /** 下载全部结束：收起前台通知 */
    static void markStop(Context c, String finalText){
        lastRunning = false;
        DownloadService s = inst;
        if(s != null){
            try{
                if(finalText != null){
                    lastText = finalText;
                    lastPct = 100;
                    s.pushNotify(true);
                }
                s.stopForeground(true);
            }catch(Throwable t){}
            try{ s.stopSelf(); }catch(Throwable t){}
        }
    }

    /** 内部：真正 push 通知（带节流，避免刷屏） */
    void pushNotify(boolean force){
        try{
            long now = System.currentTimeMillis();
            if(!force && now - lastNotifyAt < 400) return;   // 400ms 节流
            lastNotifyAt = now;
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if(nm == null) return;
            ensureChannel();   // 渠道被用户清掉后 notify 会炸，先补上
            nm.notify(NOTIFY_ID, buildNotification(lastTitle, lastText, lastPct, !force));
        }catch(Throwable t){}
    }

    Notification buildNotification(String title, String text, int pct, boolean ongoing){
        // 注意：new Notification.Builder(ctx, channelId) 双参构造是 API 26+ 才有的，
        // Android 7/8（API 24/25/26 以下）会抛 NoSuchMethodError 导致前台服务起不来、下载失败。
        // 所以按版本分别构造。
        Notification.Builder b;
        if(android.os.Build.VERSION.SDK_INT >= 26){
            b = new Notification.Builder(this, CHANNEL_ID);
        }else{
            b = new Notification.Builder(this);
        }
        b.setSmallIcon(R.drawable.ic_launcher)
         .setContentTitle(title == null ? "DYParse 下载" : title)
         .setContentText(text == null ? "" : text)
         .setOngoing(ongoing)
         .setPriority(Notification.PRIORITY_LOW)
         .setCategory(Notification.CATEGORY_PROGRESS);
        if(pct >= 0){
            b.setProgress(100, Math.max(0, Math.min(100, pct)), false);
        }else{
            b.setProgress(0, 0, true);   // 不确定进度
        }
        if(android.os.Build.VERSION.SDK_INT >= 16){
            return b.build();
        }
        return b.getNotification();
    }
}