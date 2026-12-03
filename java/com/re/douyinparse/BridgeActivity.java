package com.re.douyinparse;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

/**
 * 透明桥接 Activity（v2.1.9 新增）：
 * 单击悬浮球时拉起，借「前台 Activity」身份短暂获得系统焦点读剪贴板，
 * 读完立即无动画销毁，焦点自动回到原应用，视觉无感。
 * 前台 Activity 读剪贴板 100% 豁免系统焦点限制，不依赖无障碍授权。
 */
public class BridgeActivity extends Activity {
    static final String TAG = "FWSBR";

    /** 跨通道共享的剪贴板去重标记（无障碍服务与悬浮球服务共用，避免同一条链接被处理两次） */
    static volatile String lastSeen = "";

    /** 上次拉起时间戳：事件驱动通道（无障碍/悬浮球服务）1.2 秒内只拉一次桥，防叠加 */
    static volatile long lastLaunchTs = 0;

    /** 静默模式：复制事件自动触发时无链接/空剪贴板不弹提示，读完无感退场 */
    boolean silent = false;

    @Override protected void onCreate(Bundle b){
        super.onCreate(b);
        try{ silent = getIntent().getBooleanExtra("silent", false); }catch(Throwable t){}
        lastLaunchTs = System.currentTimeMillis();
        // 等 600ms 让系统完成窗口焦点授予（透明页刚 onCreate 时焦点可能还没到位，
        // ColorOS 对无焦点窗口读剪贴板会返回空，这会让「剪贴板为空」误报）。
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(new Runnable(){
            public void run(){ readAndDispatch(); }
        }, 600);
    }

    void readAndDispatch(){
        try{
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            String txt = null;
            boolean hasFocus = hasWindowFocus();
            Log.i(TAG, "read start hasFocus=" + hasFocus + " hasClip=" + (cm != null && cm.hasPrimaryClip()));
            if(cm != null && cm.hasPrimaryClip()){
                ClipData clip = cm.getPrimaryClip();
                if(clip != null && clip.getItemCount() > 0){
                    CharSequence cs = clip.getItemAt(0).coerceToText(this);
                    if(cs != null) txt = cs.toString();
                }
            }
            if(txt == null || txt.trim().length() == 0){
                // 一次空读不算数：再等 500ms 重读一次，避免焦点未到位误报
                new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(new Runnable(){
                    public void run(){
                        try{
                            ClipboardManager cm2 = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                            String txt2 = null;
                            if(cm2 != null && cm2.hasPrimaryClip()){
                                ClipData clip2 = cm2.getPrimaryClip();
                                if(clip2 != null && clip2.getItemCount() > 0){
                                    CharSequence cs2 = clip2.getItemAt(0).coerceToText(BridgeActivity.this);
                                    if(cs2 != null) txt2 = cs2.toString();
                                }
                            }
                            Log.i(TAG, "retry hasFocus=" + hasWindowFocus() + " hasClip=" + (cm2 != null && cm2.hasPrimaryClip()));
                            if(txt2 == null || txt2.trim().length() == 0){
                                if(!silent) toast("剪贴板为空");
                                finishNow();
                                return;
                            }
                            handleTxt(txt2);
                        }catch(Throwable t){
                            Log.i(TAG, "retry err " + t);
                            finishNow();
                        }
                    }
                }, 500);
                return;
            }
            handleTxt(txt);
        }catch(Throwable t){
            Log.i(TAG, "bridge err " + t);
            try{ toast("识别失败：" + t); }catch(Throwable t2){}
            finishNow();
        }
    }

    void handleTxt(String txt){
        try{
            java.util.List<String> urls = MainActivity.extractUrlsSt(txt);
            if(urls == null || urls.isEmpty()){
                if(!silent) toast("剪贴板里没有识别到链接");
                finishNow();
                return;
            }
            if(txt.equals(lastSeen)){
                if(!silent) toast("这条链接已识别过，复制新链接后再点");
                finishNow();
                return;
            }
            lastSeen = txt;
            Log.i(TAG, "BRIDGE_HIT n=" + urls.size());
            final String[] arr = urls.toArray(new String[urls.size()]);
            MainActivity m = MainActivity.liveInst;
            if(m != null){
                m.h.post(new Runnable(){ public void run(){ m.handleFloatUrls(arr, true); }});
                toast("已识别 " + urls.size() + " 条链接，后台解析下载中");
                finishNow();
                return;
            }
            // 进程已死：冷启动 MainActivity 后台静默解析（onCreate 处理完会 moveTaskToBack 自动退后台）
            Intent it = new Intent(this, MainActivity.class);
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            it.putExtra("float_urls", arr);
            it.putExtra("float_bg", true);
            startActivity(it);
            finishNow();
        }catch(Throwable t){
            Log.i(TAG, "bridge err " + t);
            try{ toast("识别失败：" + t); }catch(Throwable t2){}
            finishNow();
        }
    }

    void toast(String msg){
        android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show();
    }

    void finishNow(){
        try{ overridePendingTransition(0, 0); }catch(Throwable t){}
        try{ finish(); }catch(Throwable t){}
    }
}
