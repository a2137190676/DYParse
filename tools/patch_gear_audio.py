# -*- coding: utf-8 -*-
"""v2.1.7 需求补丁：
1) 画质选择：actions 行加「画质」按钮，播放/下载前可选任意档；
   解析结果里列出全部画质的直链。
2) 音频提取：设置里加「转 BGM / 直接提取」开关，extractAudio 按开关走。
"""
import io, sys

ROOT = '/storage/emulated/0/MT2/mcp/DYParse/'
J = ROOT + 'java/com/re/douyinparse/MainActivity.java'
X = ROOT + 'res/layout/activity_main.xml'

def rd(p):
    return io.open(p, 'r', encoding='utf-8').read()

def wr(p, s):
    io.open(p, 'w', encoding='utf-8').write(s)

j = rd(J)
x = rd(X)
n = 0

def rep(old, new, tag, cnt=1):
    global j, n
    assert j.count(old) >= 1, 'NOT FOUND: ' + tag
    j = j.replace(old, new, cnt)
    n += 1
    print('  OK ' + tag)

# ============ 1. 常量 ============
rep(
"""    /** 快手：分享页给的独立音轨 m4a，非空时优先用它转 MP3 */
    String curMusic="";""",
"""    /** 快手：分享页给的独立音轨 m4a，非空时优先用它转 MP3 */
    String curMusic="";
    /** 音频提取方式：bgm=优先完整背景音乐原曲 / raw=直接抽视频音轨 */
    static final String KEY_AUDIO_MODE = "audio_mode";
    static final String AUDIO_BGM = "bgm";
    static final String AUDIO_RAW = "raw";
    /** 下载前是否弹画质选择（多档时） */
    static final String KEY_DL_PICK_GEAR = "dl_pick_gear";""",
    'const')

# ============ 2. 控件声明 ============
rep(
"    TextView btnPlay, btnDl, btnFull, btnAudio, btnMusic; LinearLayout actions; ImageView img;",
"    TextView btnPlay, btnDl, btnFull, btnAudio, btnMusic, btnGear; LinearLayout actions; ImageView img;",
    'field')

# ============ 3. onCreate 绑定 ============
rep(
"""        btnAudio=(TextView)findViewById(R.id.btnAudio);
        btnAudio.setOnClickListener(new View.OnClickListener(){ public void onClick(View v){ extractAudio(); }});""",
"""        btnGear=(TextView)findViewById(R.id.btnGear);
        if(btnGear != null){
            btnGear.setOnClickListener(new View.OnClickListener(){ public void onClick(View v){ showGearDialog(); }});
        }
        btnAudio=(TextView)findViewById(R.id.btnAudio);
        btnAudio.setOnClickListener(new View.OnClickListener(){ public void onClick(View v){ extractAudio(); }});""",
    'oncreate')

# ============ 4. 主题上色 ============
rep(
"        if(btnAudio != null){ btnAudio.setBackground(makeRoundRect(alt, stroke, 12)); btnAudio.setTextColor(textC); }",
"        if(btnGear  != null){ btnGear.setBackground(makeRoundRect(alt, stroke, 12));   btnGear.setTextColor(textC); }\n"
"        if(btnAudio != null){ btnAudio.setBackground(makeRoundRect(alt, stroke, 12)); btnAudio.setTextColor(textC); }",
    'theme')

# ============ 5. 设置页：音频方式 + 下载选画质 ============
rep(
"""        addSettingSection("解析后动作");""",
"""        addSettingSection("音频与画质");
        addSettingRow("音频提取方式", audioModeLabel(),
            new View.OnClickListener(){
                public void onClick(View v){ showAudioModeDialog(); }});
        addSettingRow("下载前选画质", dlPickGearOn()
                ? "已开启 · 多档时先让你选清晰度"
                : "已关闭 · 直接下当前播放档",
            new View.OnClickListener(){
                public void onClick(View v){ setDlPickGear(!dlPickGearOn()); buildSettingsPage(); }});

        addSettingSection("解析后动作");""",
    'settings')

# ============ 6. 音频方式读写 + 弹窗 + 画质弹窗 ============
rep(
"""    /** 下载 BGM：抖音 detail 给的完整背景音乐 MP3 直链，无需转码 */
    void downloadBgm(){""",
"""    // ==================== 画质与音频方式（v2.1.7） ====================

    /** 音频提取方式：bgm=优先完整背景音乐 / raw=直接抽视频音轨 */
    String audioMode(){
        try{
            String m = getSharedPreferences(SP, MODE_PRIVATE).getString(KEY_AUDIO_MODE, AUDIO_BGM);
            return (m == null || m.length() == 0) ? AUDIO_BGM : m;
        }catch(Throwable t){ return AUDIO_BGM; }
    }

    String audioModeLabel(){
        return AUDIO_RAW.equals(audioMode())
            ? "直接提取 · 抽视频里的原声音轨"
            : "转 BGM · 优先完整背景音乐原曲（无则抽原声）";
    }

    void showAudioModeDialog(){
        final String[] labels = {
            "转 BGM（推荐）· 优先下完整背景音乐原曲，没有才抽视频原声",
            "直接提取 · 只抽视频里的原声音轨"
        };
        int cur = AUDIO_RAW.equals(audioMode()) ? 1 : 0;
        dypDlg()
            .setTitle("音频提取方式")
            .setSingleChoiceItems(labels, cur, new android.content.DialogInterface.OnClickListener(){
                public void onClick(android.content.DialogInterface d, int which){
                    getSharedPreferences(SP, MODE_PRIVATE).edit()
                        .putString(KEY_AUDIO_MODE, which == 1 ? AUDIO_RAW : AUDIO_BGM).apply();
                    DypLog.i("AUDIO_MODE_SET " + (which == 1 ? AUDIO_RAW : AUDIO_BGM));
                    d.dismiss();
                    showHintToast(which == 1 ? "已切换：直接提取视频原声" : "已切换：优先转 BGM");
                    buildSettingsPage();
                }
            })
            .setNegativeButton("取消", null)
            .show();
    }

    /** 下载前是否弹画质选择（默认开） */
    boolean dlPickGearOn(){
        try{ return getSharedPreferences(SP, MODE_PRIVATE).getBoolean(KEY_DL_PICK_GEAR, true); }
        catch(Throwable t){ return true; }
    }

    void setDlPickGear(boolean on){
        getSharedPreferences(SP, MODE_PRIVATE).edit().putBoolean(KEY_DL_PICK_GEAR, on).apply();
    }

    /** 画质档位弹窗：播放与下载共用。
     *  选中后：切 curGearIdx / curPlay 并重播（play=true），或直接入队下载（play=false）。 */
    void showGearDialog(){
        if(curGears.size() == 0){
            showHintToast("这条没有多档画质信息");
            return;
        }
        final String[] labels = new String[curGears.size()];
        int cur = (curGearIdx >= 0 && curGearIdx < curGears.size()) ? curGearIdx : 0;
        for(int i = 0; i < curGears.size(); i++){
            String lb = gearLabel(i);
            if(lb.length() == 0) lb = "第 " + (i + 1) + " 档";
            labels[i] = (i == cur ? "▶ " : "") + lb;
        }
        dypDlg()
            .setTitle("选择画质（共 " + curGears.size() + " 档）")
            .setSingleChoiceItems(labels, cur, new android.content.DialogInterface.OnClickListener(){
                public void onClick(android.content.DialogInterface d, int which){
                    d.dismiss();
                    applyGear(which, true);
                }
            })
            .setNegativeButton("取消", null)
            .show();
    }

    /** 切到第 idx 档；play=true 立即重播 */
    void applyGear(final int idx, final boolean play){
        String u = gearUrl(idx);
        if(u == null || u.length() == 0){ showHintToast("这一档没有可用地址"); return; }
        curGearIdx = idx;
        curPlay = u;
        startedUrl = "";
        playFallbackDone = true;   // 用户手动选的档，不要再自动降级
        DypLog.i("GEAR_PICK idx=" + idx + " " + gearLabel(idx)
                + " url=" + u.substring(0, Math.min(70, u.length())));
        final String lbl = gearLabel(idx);
        if(play){
            try{ if(miniPlayer != null){ miniPlayer.release(); miniPlayer = null; } }catch(Throwable t){}
            miniProxyKey = null;
            doPlay();
            s("已切到 " + lbl);
        }
        showHintToast("画质：" + lbl);
    }

    /** 下载用：多档时让用户选，选完回调该档地址 */
    void pickGearThen(final Runnable2 cb){
        if(curGears.size() <= 1){ cb.run(curPlay == null ? "" : curPlay, curGearIdx); return; }
        final String[] labels = new String[curGears.size()];
        int cur = (curGearIdx >= 0 && curGearIdx < curGears.size()) ? curGearIdx : 0;
        for(int i = 0; i < curGears.size(); i++){
            String lb = gearLabel(i);
            if(lb.length() == 0) lb = "第 " + (i + 1) + " 档";
            labels[i] = (i == cur ? "▶ " : "") + lb;
        }
        dypDlg()
            .setTitle("选择要下载的画质（共 " + curGears.size() + " 档）")
            .setSingleChoiceItems(labels, cur, new android.content.DialogInterface.OnClickListener(){
                public void onClick(android.content.DialogInterface d, int which){
                    d.dismiss();
                    String u = gearUrl(which);
                    if(u == null || u.length() == 0){ showHintToast("这一档没有可用地址"); return; }
                    DypLog.i("GEAR_PICK_DL idx=" + which + " " + gearLabel(which));
                    cb.run(u, which);
                }
            })
            .setNegativeButton("取消", null)
            .show();
    }

    /** 两参回调（画质选择用，避免额外建接口文件） */
    interface Runnable2 { void run(String url, int idx); }

    /** 下载 BGM：抖音 detail 给的完整背景音乐 MP3 直链，无需转码 */
    void downloadBgm(){""",
    'gear_methods')

wr(J, j)
print('java patched: ' + str(n) + ' spots')

# ============ 7. 布局加「画质」按钮 ============
old_btn = """            <TextView android:id="@+id/btnFull"
                android:layout_width="0dp" android:layout_height="44dp" android:layout_weight="1"
                android:layout_marginLeft="7dp" android:background="@drawable/btn_primary"
                android:gravity="center" android:text="全屏" android:textColor="#FFFFFF"
                android:textSize="13sp" android:textStyle="bold"/>"""
new_btn = """            <TextView android:id="@+id/btnGear"
                android:layout_width="0dp" android:layout_height="44dp" android:layout_weight="1"
                android:layout_marginLeft="7dp" android:background="@drawable/btn_ghost"
                android:gravity="center" android:text="画质" android:textColor="@color/text"
                android:textSize="13sp"/>
            <TextView android:id="@+id/btnFull"
                android:layout_width="0dp" android:layout_height="44dp" android:layout_weight="1"
                android:layout_marginLeft="7dp" android:background="@drawable/btn_primary"
                android:gravity="center" android:text="全屏" android:textColor="#FFFFFF"
                android:textSize="13sp" android:textStyle="bold"/>"""
assert old_btn in x, 'layout btnFull not found'
x = x.replace(old_btn, new_btn, 1)
wr(X, x)
print('layout patched')
print('DONE')
