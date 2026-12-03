package com.re.douyinparse;

import android.app.Application;

/**
 * 全局 Application：在进程最早阶段初始化日志与崩溃守卫。
 * 上一轮 MediaProvider 缺失的崩溃发生在 installContentProviders 阶段，
 * 比 MainActivity.onCreate 更早——装在 Activity 里的崩溃处理器根本来不及跑。
 * 崩溃捕获必须放在这里，才能覆盖 Provider / 组件初始化等一切阶段的崩溃。
 */
public class App extends Application {

    @Override public void onCreate(){
        super.onCreate();
        try{ DiagLog.init(this); }catch(Throwable t){}
        try{ AppInfo.init(this); }catch(Throwable t){}
        try{ CrashGuard.install(this); }catch(Throwable t){}
    }
}
