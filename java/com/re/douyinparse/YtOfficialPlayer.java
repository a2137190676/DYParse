package com.re.douyinparse;

import android.app.Activity;
import android.graphics.Color;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 用户手动播放的官方 IFrame。只接收播放器状态，不从预览页读取媒体地址。 */
final class YtOfficialPlayer {
    private final LinearLayout panel;
    private final TextView state;
    private final WebView view;
    private final String id;
    private boolean gone;
    private boolean reported;
    private final Runnable slow = new Runnable(){ public void run(){
        if(!gone && !reported) state.setText("官方播放器加载较慢，可打开原页");
    }};

    static String html(String id, String origin){
        if(!id.matches("[A-Za-z0-9_-]{11}") || !origin.matches("https://[a-zA-Z0-9._-]+"))
            throw new IllegalArgumentException("invalid video or origin");
        return "<!doctype html><html><head><meta name='viewport' content='width=device-width,initial-scale=1'>"
            + "<meta name='referrer' content='strict-origin-when-cross-origin'>"
            + "<style>html,body,#player{background:#000;width:100%;height:100%;margin:0;border:0}</style>"
            + "</head><body><div id='player'></div><script>var player,timer;"
            + "function report(s){document.title='DYPYT_'+s}"
            + "function onYouTubeIframeAPIReady(){player=new YT.Player('player',{width:'100%',height:'100%',"
            + "videoId:'" + id + "',playerVars:{playsinline:1,autoplay:0,controls:1,fs:0,origin:'" + origin + "'},"
            + "events:{onReady:function(){report('READY')},onError:function(e){clearInterval(timer);report('ERROR_'+e.data)},"
            + "onStateChange:function(e){clearInterval(timer);if(e.data===1){report('PLAYING');var n=0;"
            + "timer=setInterval(function(){var t=Math.floor(player.getCurrentTime()*1000);"
            + "report('TIME_'+t);if(++n>=4)clearInterval(timer)},1200)}"
            + "else if(e.data===0)report('ENDED');else if(e.data===2)report('PAUSED');"
            + "else if(e.data===3)report('BUFFERING')}}})}</script>"
            + "<script src='https://www.youtube.com/iframe_api'></script></body></html>";
    }

    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    YtOfficialPlayer(final Activity a, View anchor, final String videoId, boolean dark,
                     final Runnable original, final Runnable retry, final Runnable audio){
        id = videoId;
        final String origin = "https://" + a.getPackageName();
        final String content = html(id,origin);
        final float density = a.getResources().getDisplayMetrics().density;
        int height = Math.round(Math.max(216f,Math.min(340f,
                (a.getResources().getDisplayMetrics().widthPixels/density - 36f)*9f/16f))*density);
        ViewGroup parent = (ViewGroup)anchor.getParent();
        panel = new LinearLayout(a);
        panel.setOrientation(LinearLayout.VERTICAL);
        state = new TextView(a);
        state.setTextColor(dark ? 0xFFE8EAF0 : 0xFF1A1C22);
        state.setTextSize(14);
        state.setText("正在加载 YouTube 官方播放器…");
        state.setGravity(Gravity.CENTER);
        view = new WebView(a);
        view.setBackgroundColor(Color.BLACK);
        WebSettings settings = view.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMediaPlaybackRequiresUserGesture(true);
        view.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView w,String url){
                if(url == null) return true;
                if(url.startsWith("https://www.youtube.com/embed/") || url.equals("about:blank")) return false;
                if(url.startsWith("https://")){
                    try{ a.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(url))); }
                    catch(RuntimeException ignored){ state.setText("未找到浏览器，请打开原页"); }
                }
                return true;
            }
        });
        view.setWebChromeClient(new WebChromeClient(){
            @Override public void onReceivedTitle(WebView w,String title){
                if(gone || title == null || !title.matches("DYPYT_(READY|PLAYING|ENDED|PAUSED|BUFFERING|TIME_[0-9]{1,12}|ERROR_[0-9]{1,4})")) return;
                reported = true;
                String event = title.substring(6);
                DypLog.i("YT_OFFICIAL id=" + id + " event=" + event);
                if(event.equals("READY")) state.setText("轻触视频播放 · YouTube");
                else if(event.equals("BUFFERING")) state.setText("YouTube 缓冲中…");
                else if(event.equals("PLAYING") || event.startsWith("TIME_")) state.setText("YouTube 播放中");
                else if(event.equals("ENDED")) state.setText("播放结束");
                else if(event.equals("PAUSED")) state.setText("已暂停");
                else state.setText("YouTube 播放错误 " + event.substring(6) + "，可打开原页");
            }
        });
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for(int i=0; i<(audio == null ? 2 : 3); i++){
            TextView button = new TextView(a);
            button.setText(i==0 ? "打开原页" : i==1 ? "重新解析" : "转 MP3");
            button.setTextColor(dark ? 0xFF9BC6FF : 0xFF1959A7);
            button.setTextSize(15);
            button.setGravity(Gravity.CENTER);
            final Runnable action = i==0 ? original : i==1 ? retry : audio;
            button.setOnClickListener(new View.OnClickListener(){ public void onClick(View v){ if(!gone) action.run(); }});
            row.addView(button,new LinearLayout.LayoutParams(0,Math.round(48*density),1f));
        }
        panel.addView(view,new LinearLayout.LayoutParams(-1,height));
        panel.addView(state,new LinearLayout.LayoutParams(-1,Math.round(36*density)));
        panel.addView(row,new LinearLayout.LayoutParams(-1,-2));
        parent.addView(panel,parent.indexOfChild(anchor),new LinearLayout.LayoutParams(-1,-2));
        view.postDelayed(slow,15000);
        try{
            view.loadDataWithBaseURL(origin + "/",content,"text/html","UTF-8",null);
            DypLog.i("YT_PREVIEW_OPEN id=" + id);
        }catch(RuntimeException ex){ close(); throw ex; }
    }
    void pause(){
        if(gone) return;
        view.evaluateJavascript("if(window.player&&typeof player.pauseVideo==='function')player.pauseVideo()",null);
        view.onPause();
    }
    void resume(){ if(!gone) view.onResume(); }
    void close(){
        if(gone) return;
        gone = true;
        view.removeCallbacks(slow);
        view.stopLoading();
        view.setWebChromeClient(null);
        view.setWebViewClient(new WebViewClient());
        if(panel.getParent() instanceof ViewGroup) ((ViewGroup)panel.getParent()).removeView(panel);
        panel.removeView(view);
        view.destroy();
    }
}