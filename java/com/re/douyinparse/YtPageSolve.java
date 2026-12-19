package com.re.douyinparse;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.ValueCallback;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/** 每次解析独占 WebView 和回调。所有生命周期操作都在主线程执行。 */
public final class YtPageSolve {
    public interface Cb { void onDone(String json, String err); }

    public static void resolve(Context ctx, String id, long timeoutMs, Cb cb){
        new Request(ctx, id, timeoutMs, cb).start();
    }

    // 只传回播放状态、标题和格式字段。页面脚本异步更新时优先采用已有视频地址的响应。
    static final String READ_PLAYER = "(function(){try{"
        + "var a=window.ytInitialPlayerResponse,b=null,p=document.getElementById('movie_player');"
        + "try{if(p&&p.getPlayerResponse)b=p.getPlayerResponse();}catch(ignore){}"
        + "function direct(f){return f&&/^video\\//.test(f.mimeType||f.type||'')&&/^https:\\/\\//.test(f.url||'');}"
        + "function select(f){return {url:f.url,mimeType:f.mimeType,type:f.type,height:f.height,"
        + "qualityLabel:f.qualityLabel,bitrate:f.bitrate,signatureCipher:f.signatureCipher||f.cipher?true:undefined};}"
        + "var best=null,score=0,bestAudio=false;[b,a].forEach(function(r){if(!r)return;"
        + "var d=r.videoDetails||{},s=r.streamingData||{},t=r.playabilityStatus||{};"
        + "if(d.videoId&&d.videoId!=='VIDEO_ID')return;"
        + "var f=Array.isArray(s.formats)?s.formats:[],g=Array.isArray(s.adaptiveFormats)?s.adaptiveFormats:[];"
        + "var rank=t.status&&t.status!=='OK'?1:f.some(direct)||g.some(direct)?3:r.streamingData?2:0;"
        + "var hasAudio=g.some(function(x){return x&&/^audio\\//.test(x.mimeType||x.type||'')&&/^https:\\/\\//.test(x.url||'');});"
        + "if(!rank||rank<score||(rank===score&&(!hasAudio||bestAudio)))return;score=rank;bestAudio=hasAudio;best={videoDetails:{videoId:d.videoId,title:d.title,author:d.author,lengthSeconds:d.lengthSeconds},"
        + "playabilityStatus:{status:t.status,reason:t.reason},streamingData:{formats:f.map(select),adaptiveFormats:g.map(select),"
        + "serverAbrStreamingUrl:s.serverAbrStreamingUrl?true:undefined,hlsManifestUrl:s.hlsManifestUrl?true:undefined,"
        + "dashManifestUrl:s.dashManifestUrl?true:undefined}};});"
        + "return best?String(score)+JSON.stringify(best):null;}catch(e){return null;}})()";

    private static final class Request extends WebViewClient implements Runnable, ValueCallback<String> {
        final Handler handler = new Handler(Looper.getMainLooper());
        final Context context;
        final String id;
        final long deadline;
        final Cb callback;
        private WebView view;
        private int attempts;
        private boolean done;
        private String pending;
        private long firstPending;
        final Runnable timeout = new Runnable(){ public void run(){
            finish(pending, pending == null ? "页面等待超时，检查次数 " + attempts : "");
        }};

        Request(Context ctx, String vid, long timeoutMs, Cb cb){
            context = ctx;
            id = vid;
            deadline = SystemClock.uptimeMillis() + timeoutMs;
            callback = cb;
        }

        void start(){
            handler.post(new Runnable(){ public void run(){ open(); }});
        }

        private boolean closed(){
            if(!(context instanceof Activity)) return false;
            Activity a = (Activity)context;
            return a.isFinishing() || a.isDestroyed();
        }

        @SuppressLint("SetJavaScriptEnabled")
        void open(){
            if(id == null || !id.matches("[A-Za-z0-9_-]{11}")){ finish(null,"视频 ID 无效"); return; }
            if(closed() || SystemClock.uptimeMillis() >= deadline){ finish(null,"页面已关闭或超时"); return; }
            handler.postAtTime(timeout,deadline);
            try{
                view = new WebView(context);
                WebSettings st = view.getSettings();
                st.setJavaScriptEnabled(true);
                st.setDomStorageEnabled(true);
                st.setLoadsImagesAutomatically(false);
                st.setAllowFileAccess(false);
                st.setAllowContentAccess(false);
                st.setMediaPlaybackRequiresUserGesture(true);
                st.setUserAgentString(YtParser.PAGE_UA);
                view.setWebViewClient(this);
                view.setFocusable(false);
                view.setAlpha(0f);
                view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
                if(context instanceof Activity){
                    View parent = ((Activity)context).findViewById(android.R.id.content);
                    if(parent instanceof ViewGroup) ((ViewGroup)parent).addView(view,1,1);
                }
                view.loadUrl("https://www.youtube.com/watch?v=" + id);
                handler.postDelayed(this,350);
            }catch(Throwable t){ finish(null,"页面初始化失败 " + t.getClass().getSimpleName()); }
        }

        @Override public void onReceivedError(WebView v,int code,String description,String url){
            finish(null,"网页加载失败 " + code);
        }

        @Override public void run(){
            if(done) return;
            if(closed()){ finish(null,"页面已关闭"); return; }
            try{
                String url = view.getUrl();
                if(url == null || "about:blank".equals(url)){ handler.postDelayed(this,400); return; }
                if(!url.startsWith("https://www.youtube.com/") && !url.startsWith("https://m.youtube.com/")){
                    finish(null,"页面跳转，请在 YouTube 确认播放状态"); return;
                }
                attempts++;
                view.evaluateJavascript(READ_PLAYER.replace("VIDEO_ID",id),this);
            }catch(Throwable t){ finish(null,"网页读取失败 " + t.getClass().getSimpleName()); }
        }

        @Override public void onReceiveValue(String value){
            if(done) return;
            if(value != null && !"null".equals(value)){
                try{
                    Object parsed = XParser.Json.parse(value);
                    if(parsed instanceof String){
                        String result = (String)parsed;
                        if(result.length()>2 && result.charAt(1)=='{'){
                            String body = result.substring(1);
                            if(result.charAt(0)=='3'){ finish(body,""); return; }
                            if(pending == null) firstPending = SystemClock.uptimeMillis();
                            pending = body;
                        }
                    }
                }catch(Exception e){ finish(null,"网页返回格式错误"); return; }
            }
            if(pending != null && SystemClock.uptimeMillis() - firstPending >= 2000){ finish(pending,""); return; }
            handler.postDelayed(this,500);
        }

        void finish(String json, String err){
            if(done) return;
            done = true;
            handler.removeCallbacksAndMessages(null);
            WebView old = view;
            view = null;
            pending = null;
            if(old != null){
                try{ old.stopLoading(); old.setWebViewClient(new WebViewClient()); }catch(Throwable ignored){}
                try{ if(old.getParent() instanceof ViewGroup) ((ViewGroup)old.getParent()).removeView(old); }catch(Throwable ignored){}
                try{ old.destroy(); }catch(Throwable ignored){}
            }
            callback.onDone(json,err);
        }
    }
}
