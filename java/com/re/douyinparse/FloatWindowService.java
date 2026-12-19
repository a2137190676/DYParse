package com.re.douyinparse;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 悬浮球服务（v2.1.9 新增）：单击识别剪贴板、长按弹菜单。
 *
 * 职责：
 *  1. 屏幕边缘悬浮球（常驻，可拖动）。
 *  2. 单击悬浮球：拉起透明 BridgeActivity 读剪贴板识别分享链接，
 *     后台静默解析下载（前台 Activity 读剪贴板系统放行，不依赖无障碍）。
 *  3. 长按悬浮球：在当前应用上方弹悬浮面板（输入链接 / 返回应用 / 关闭悬浮窗）。
 *
 * 授权：悬浮窗需要 Settings.canDrawOverlays；服务由 MainActivity 里
 * FloatWindowService.start(ctx) 检查授权后拉起。
 */
public class FloatWindowService extends Service {
    static final String TAG = "FWS";
    static final String CH_ID = "dyparse_fws";

    /** 服务实例（静态，便于 MainActivity 判断运行状态） */
    static volatile FloatWindowService inst;

    /** 全局开关：悬浮窗开启时是否自动解析下载（默认开） */
    static final String KEY_FWS = "fws_on";
    /** 用户是否已授权悬浮窗权限 */
    static final String KEY_FWS_PERM = "fws_perm";

    WindowManager wm;
    View panel;
    View ball;
    TextView ballTv;
    WindowManager.LayoutParams lp;
    Handler h = new Handler(Looper.getMainLooper());
    long downTs = 0;
    /** 是否处于贴边收起状态（半透明、贴在左右边缘内侧） */
    boolean docked = false;
    /** 贴边在哪一侧：true=右，false=左 */
    boolean dockRight = true;
    Runnable snapAnim;


    /** 悬浮窗开关（用户点击切换；关闭后停止识别，球变灰） */
    volatile boolean on = true;

    // ================= 开关读写 =================
    static boolean isOn(Context ctx){
        return ctx.getSharedPreferences("dyp_pref", MODE_PRIVATE).getBoolean(KEY_FWS, false);
    }
    static void setOn(Context ctx, boolean v){
        ctx.getSharedPreferences("dyp_pref", MODE_PRIVATE).edit().putBoolean(KEY_FWS, v).apply();
    }

    /** 检查悬浮窗权限 */
    static boolean canDraw(Context ctx){
        if(Build.VERSION.SDK_INT >= 23){
            try{ return Settings.canDrawOverlays(ctx); }catch(Throwable t){ return false; }
        }
        return true;
    }

    /** 请求悬浮窗权限（跳系统设置页） */
    static void requestPerm(Context ctx){
        try{
            Intent it = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + ctx.getPackageName()));
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(it);
        }catch(Throwable t){ Log.i(TAG, "perm jump err " + t); }
    }

    /** 启动悬浮窗（无权限则只记开关并提示调用方去请求权限） */
    static boolean start(Context ctx){
        setOn(ctx, true);
        if(!canDraw(ctx)) return false;
        try{
            Intent it = new Intent(ctx, FloatWindowService.class);
            if(Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(it);
            else ctx.startService(it);
            return true;
        }catch(Throwable t){ Log.i(TAG, "start err " + t); return false; }
    }

    /** 停止悬浮窗 */
    static void stop(Context ctx){
        setOn(ctx, false);
        try{ ctx.stopService(new Intent(ctx, FloatWindowService.class)); }catch(Throwable t){}
    }

    @Override public void onCreate(){
        super.onCreate();
        inst = this;
        on = isOn(this);
        ensureChannel();
        goForeground();
        setupBall();
        Log.i(TAG, "onCreate on=" + on);
    }

    /** 按版本走前台化（26+ 双参；24/25 单参；21-23 单参兼容） */
    void goForeground(){
        try{
            if(Build.VERSION.SDK_INT >= 26) startForeground(1002, buildNotification());
            else startForeground(1002, buildNotification());
        }catch(Throwable t){}
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId){
        try{ ensureChannel(); }catch(Throwable t){}
        try{ goForeground(); }catch(Throwable t){}
        // 应用重启后状态同步
        on = isOn(this);
        updateBall();
        return START_STICKY;
    }

    @Override public void onDestroy(){
        if(inst == this) inst = null;
        try{ if(wm != null && panel != null) wm.removeView(panel); }catch(Throwable t){}
        try{ if(wm != null && ball != null) wm.removeView(ball); }catch(Throwable t){}
        wm = null; ball = null; panel = null;
        try{ if(android.os.Build.VERSION.SDK_INT >= 24) stopForeground(true); else stopForeground(false); }catch(Throwable t){}
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent){ return null; }

    void ensureChannel(){
        if(Build.VERSION.SDK_INT < 26) return;
        try{
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if(nm == null) return;
            NotificationChannel ch = new NotificationChannel(CH_ID, "悬浮窗监听", NotificationManager.IMPORTANCE_MIN);
            ch.setShowBadge(false);
            ch.setSound(null, null);
            nm.createNotificationChannel(ch);
        }catch(Throwable t){}
    }

    Notification buildNotification(){
        Intent main = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, main,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b;
        if(Build.VERSION.SDK_INT >= 26) b = new Notification.Builder(this, CH_ID);
        else b = new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_launcher)
         .setContentTitle("DYParse 悬浮球")
         .setContentText(on ? "悬浮球已开启：单击识别剪贴板，长按弹菜单" : "悬浮球已暂停：点击悬浮球重新开启")
         .setOngoing(true)
         .setPriority(Notification.PRIORITY_MIN)
         .setContentIntent(pi);
        if(Build.VERSION.SDK_INT >= 16) return b.build();
        return b.getNotification();
    }

    // ================= 悬浮球 =================
    void setupBall(){
        try{
            wm = (WindowManager) getSystemService(WINDOW_SERVICE);
            ballTv = new TextView(this);
            ballTv.setText("识");
            ballTv.setTextSize(13);
            ballTv.setGravity(Gravity.CENTER);
            ballTv.setTextColor(Color.WHITE);
            GradientDrawable gd = new GradientDrawable();
            gd.setShape(GradientDrawable.OVAL);
            gd.setColor(0xE6128CFF);
            gd.setStroke(dp(1), 0xCCFFFFFF);
            ballTv.setBackground(gd);
            ballTv.setPadding(dp(4), dp(4), dp(4), dp(4));

            lp = new WindowManager.LayoutParams(
                    dp(46), dp(46),
                    android.os.Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY : WindowManager.LayoutParams.TYPE_PHONE,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            // 初始位置：屏幕右侧中上（绝对坐标系，拖动方向才正确）
            int sw = wm.getDefaultDisplay().getWidth();
            lp.x = sw - dp(46) - dp(6);
            lp.y = dp(160);
            ballTv.setOnTouchListener(new View.OnTouchListener(){
                float dx, dy; int sx, sy; boolean moved; boolean longFired;
                Runnable longPress = new Runnable(){ public void run(){
                    if(!moved){
                        longFired = true;
                        try{ ballTv.performHapticFeedback(
                                android.view.HapticFeedbackConstants.LONG_PRESS); }catch(Throwable t){}
                        openMenu();
                    }
                }};
                @Override public boolean onTouch(View v, MotionEvent e){
                    try{
                        switch(e.getAction()){
                            case MotionEvent.ACTION_DOWN:
                                h.removeCallbacks(snapAnim);
                                dx = e.getRawX(); dy = e.getRawY();
                                sx = lp.x; sy = lp.y; moved = false; longFired = false;
                                downTs = System.currentTimeMillis();
                                ballTv.setAlpha(1f);
                                // 长按 0.55s 直接弹菜单，不用等松手
                                h.postDelayed(longPress, 550);
                                return true;
                            case MotionEvent.ACTION_MOVE:
                                float mx = e.getRawX() - dx, my = e.getRawY() - dy;
                                if(Math.abs(mx) > dp(5) || Math.abs(my) > dp(5)){
                                    if(!moved) h.removeCallbacks(longPress);
                                    moved = true;
                                }
                                if(moved){
                                    lp.x = sx + (int) mx;
                                    lp.y = sy + (int) my;
                                    try{ wm.updateViewLayout(ballTv, lp); }catch(Throwable t){}
                                }
                                return true;
                            case MotionEvent.ACTION_UP:
                                h.removeCallbacks(longPress);
                                if(longFired){
                                    // 菜单已弹，松手不再触发单击
                                } else if(!moved){
                                    // 单击：先从贴边状态滑出，再交桥接页读剪贴板
                                    // （放到 ACTION_UP 后派发，避免手指还没离开就抢焦点）
                                    undock();
                                    h.postDelayed(new Runnable(){ public void run(){
                                        grabAndDispatch();
                                    }}, 120);
                                } else {
                                    // 拖动结束：自动贴到最近的左右边缘
                                    snapToEdge();
                                }
                                return true;
                            case MotionEvent.ACTION_CANCEL:
                                // 系统手势抢走触摸（侧边返回等）：也要贴边收尾，
                                // 否则球会停在半屏外点不到
                                h.removeCallbacks(longPress);
                                snapToEdge();
                                return true;
                        }
                    }catch(Throwable t){}
                    return false;
                }
            });
            ball = ballTv;
            wm.addView(ballTv, lp);
            updateBall();
            docked = true;
            dockRight = true;
            ballTv.setAlpha(0.55f);
        }catch(Throwable t){
            Log.i(TAG, "ball err " + t);
            // 权限被回收：停掉服务
            try{ stopSelf(); }catch(Throwable te){}
        }
    }

    void updateBall(){
        if(ballTv == null) return;
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.OVAL);
        gd.setColor(on ? 0xE6128CFF : 0xE6888888);
        gd.setStroke(dp(1), 0xCCFFFFFF);
        ballTv.setBackground(gd);
    }

    int screenW(){
        try{ return wm.getDefaultDisplay().getWidth(); }
        catch(Throwable t){ return getResources().getDisplayMetrics().widthPixels; }
    }
    int screenH(){
        try{ return wm.getDefaultDisplay().getHeight(); }
        catch(Throwable t){ return getResources().getDisplayMetrics().heightPixels; }
    }

    /**
     * 拖动结束自动贴边：滑到最近的左右边缘。
     * 关键：贴边位置留 dp(8) 内边距、整球都在屏幕内，不进系统侧边
     * 返回手势区，否则点击会被手势吃掉，看起来「贴边后点不出来」。
     */
    void snapToEdge(){
        if(ballTv == null || lp == null) return;
        int size = dp(46);
        int sw = screenW();
        dockRight = (lp.x + size / 2) >= sw / 2;
        int targetX = dockRight ? sw - size - dp(8) : dp(8);
        int maxY = Math.max(dp(40), screenH() - size - dp(40));
        int targetY = Math.max(dp(40), Math.min(lp.y, maxY));
        animateBallTo(targetX, targetY, true);
    }

    /** 单击贴边球：先滑出到完整可见位置（离边 dp(20)）并恢复不透明。 */
    void undock(){
        if(ballTv == null || lp == null) return;
        ballTv.setAlpha(1f);
        if(!docked) return;
        int size = dp(46);
        int targetX = dockRight ? screenW() - size - dp(20) : dp(20);
        animateBallTo(targetX, lp.y, false);
        // 滑出后 3 秒没再操作，自动贴回去
        h.postDelayed(new Runnable(){ public void run(){
            if(!docked) snapToEdge();
        }}, 3000);
    }

    void animateBallTo(final int targetX, final int targetY, final boolean dockAfter){
        if(snapAnim != null) h.removeCallbacks(snapAnim);
        final int startX = lp.x, startY = lp.y;
        final long startTs = System.currentTimeMillis();
        snapAnim = new Runnable(){ public void run(){
            float k = Math.min(1f, (System.currentTimeMillis() - startTs) / 220f);
            float ease = 1f - (1f - k) * (1f - k);
            lp.x = startX + (int) ((targetX - startX) * ease);
            lp.y = startY + (int) ((targetY - startY) * ease);
            try{ wm.updateViewLayout(ballTv, lp); }catch(Throwable t){}
            if(k < 1f){
                h.postDelayed(this, 16);
            } else {
                docked = dockAfter;
                ballTv.setAlpha(docked ? 0.55f : 1f);
            }
        }};
        h.post(snapAnim);
    }

    /** 长按悬浮球：在当前应用上方直接弹悬浮面板（不切任务、不切前台）。
     *  输入链接 / 返回应用 / 关闭悬浮窗 三个兜底入口都在这块面板里。 */
    void openMenu(){
        try{
            if(wm == null){ wm = (WindowManager) getSystemService(WINDOW_SERVICE); }
            if(wm == null) return;
            // 已显示则直接返回，避免重复叠加
            if(panel != null){
                try{ wm.removeView(panel); }catch(Throwable t){}
                panel = null;
                return;
            }
            int pad = dp(14);
            LinearLayout root = new LinearLayout(this);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setPadding(pad, pad, pad, pad);
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setCornerRadius(dp(12));
            bg.setColor(0xF2282828);
            root.setBackground(bg);

            TextView title = new TextView(this);
            title.setText("悬浮球菜单");
            title.setTextSize(15);
            title.setTextColor(0xFFFFFFFF);
            title.setGravity(Gravity.CENTER);
            title.setPadding(0, 0, 0, pad);
            root.addView(title);

            final EditText et = new EditText(this);
            et.setHint("粘贴或输入链接");
            et.setHintTextColor(0xFFAAAAAA);
            et.setTextColor(0xFFFFFFFF);
            et.setSingleLine(true);
            et.setTextSize(13);
            et.setPadding(pad, dp(8), pad, dp(8));
            root.addView(et);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(0, pad, 0, 0);

            Button btnParse = new Button(this);
            btnParse.setText("解析链接");
            btnParse.setAllCaps(false);
            btnParse.setTextSize(13);
            LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            lp1.rightMargin = pad / 2;
            btnParse.setLayoutParams(lp1);
            btnParse.setOnClickListener(new View.OnClickListener(){ public void onClick(View v){
                String raw = et.getText() == null ? "" : et.getText().toString().trim();
                if(raw.length() == 0){
                    toastThis("先粘贴或输入一条链接");
                    return;
                }
                java.util.List<String> urls = MainActivity.extractUrlsSt(raw);
                if(urls == null || urls.isEmpty()){
                    toastThis("没识别到链接，检查后重试");
                    return;
                }
                final String[] arr = urls.toArray(new String[urls.size()]);
                MainActivity m = MainActivity.liveInst;
                if(m != null){
                    m.h.post(new Runnable(){ public void run(){ m.handleFloatUrls(arr, true); }});
                    toastThis("已识别 " + urls.size() + " 条，后台解析下载中");
                } else {
                    Intent it = new Intent(FloatWindowService.this, MainActivity.class);
                    it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    it.putExtra("float_urls", arr);
                    it.putExtra("float_bg", true);
                    startActivity(it);
                }
                hideMenu();
            }});
            row.addView(btnParse);

            Button btnApp = new Button(this);
            btnApp.setText("返回应用");
            btnApp.setAllCaps(false);
            btnApp.setTextSize(13);
            LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            lp2.leftMargin = pad / 2;
            btnApp.setLayoutParams(lp2);
            btnApp.setOnClickListener(new View.OnClickListener(){ public void onClick(View v){
                hideMenu();
                try{
                    Intent it = new Intent(FloatWindowService.this, MainActivity.class);
                    it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                    startActivity(it);
                }catch(Throwable t){}
            }});
            row.addView(btnApp);
            root.addView(row);

            Button btnClose = new Button(this);
            btnClose.setText("关闭悬浮窗");
            btnClose.setAllCaps(false);
            btnClose.setTextSize(13);
            LinearLayout.LayoutParams lp3 = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp3.topMargin = pad / 2;
            btnClose.setLayoutParams(lp3);
            btnClose.setOnClickListener(new View.OnClickListener(){ public void onClick(View v){
                hideMenu();
                stop(FloatWindowService.this);
            }});
            root.addView(btnClose);

            // 点击面板外自动收起：WATCH_OUTSIDE_TOUCH 会把面板外的点击以 ACTION_OUTSIDE
            // 送进 root 的触摸监听；配合 NOT_TOUCH_MODAL 让点击能穿透给下层应用
            root.setOnTouchListener(new View.OnTouchListener(){
                @Override public boolean onTouch(View v, MotionEvent e){
                    try{
                        if(e.getAction() == MotionEvent.ACTION_OUTSIDE){
                            hideMenu();
                            return true;
                        }
                    }catch(Throwable t){}
                    return false;
                }
            });
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    dp(300),
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    android.os.Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY : WindowManager.LayoutParams.TYPE_PHONE,
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.CENTER;
            panel = root;
            wm.addView(panel, lp);
        }catch(Throwable t){
            Log.i(TAG, "menu err " + t);
            toastThis("菜单打开失败：" + t);
        }
    }

    /** 收起悬浮面板 */
    void hideMenu(){
        try{
            if(wm != null && panel != null){
                wm.removeView(panel);
                panel = null;
            }
        }catch(Throwable t){}
    }

    void toggle(){
        if(!on){
            // 从暂停恢复：不清剪贴板去重标记，避免重复触发同一条
            on = true;
            setOn(this, on);
            updateBall();
            toastThis("已恢复：单击识别剪贴板");
            return;
        }
        on = !on;
        setOn(this, on);
        updateBall();
        try{
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if(nm != null) nm.notify(1002, buildNotification());
        }catch(Throwable t){}
        if(!on){
            try{
                android.widget.Toast.makeText(this, "已暂停：不再识别剪贴板", android.widget.Toast.LENGTH_SHORT).show();
            }catch(Throwable t){}
        } else {
            try{
                android.widget.Toast.makeText(this, "已开启：单击悬浮球识别剪贴板", android.widget.Toast.LENGTH_SHORT).show();
            }catch(Throwable t){}
        }
    }

    // ================= 单击识别剪贴板 =================
    /** 单击悬浮球：读剪贴板 → 识别链接 → 交给 MainActivity 后台静默解析下载。
     *  悬浮窗本身是前台窗口，读剪贴板无系统限制，不依赖无障碍授权。 */
    void grabAndDispatch(){
        try{
            if(!on){
                toastThis("已暂停，长按恢复");
                return;
            }
            // 直接拉起透明桥接 Activity 读剪贴板：前台 Activity 读剪贴板系统 100% 放行，
            // 不依赖无障碍授权（ColorOS 会回滚授权且对无焦点进程返回空剪贴板）。
            // 桥接页透明无动画，读完立即退出，焦点自动回到原应用，视觉无感；
            // 所有提示（空/无链接/已识别过/已派发）由 BridgeActivity 统一 Toast。
            Intent it = new Intent(this, BridgeActivity.class);
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(it);
        }catch(Throwable t){
            Log.i(TAG, "grab err " + t);
            toastThis("识别失败：" + t);
        }
    }

    void toastThis(String msg){
        try{
            android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show();
        }catch(Throwable t){}
    }

    int dp(float v){
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
