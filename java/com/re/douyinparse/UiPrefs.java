package com.re.douyinparse;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import java.io.File;

/**
 * 外观偏好：主题色（预设 / 自定义 / 跟随壁纸）、全局字体大小、
 * 自定义字体（TTF/OTF 导入）、下载文件名去表情开关。
 * 全部存 dyp_pref，与 MainActivity 共用同一份 SharedPreferences。
 */
final class UiPrefs {
    private UiPrefs(){}

    static final String SP = "dyp_pref";
    static final int BRAND = 0xFFFE2C55;

    static final String KEY_ACCENT_MODE = "accent_mode";   // preset / wallpaper / custom
    static final String KEY_ACCENT_COLOR = "accent_color"; // preset/custom 的颜色值
    static final String KEY_FONT_SCALE = "font_scale";     // 0.85 ~ 1.30
    static final String KEY_FONT_NAME = "font_name";       // 导入字体显示名，空=系统默认
    static final String KEY_THEME = "ui_theme"; // 0紫毛玻璃 1深海霓虹 2樱花奶油 3黑金
    static final String[] THEME_NAMES = {"紫色毛玻璃","深海霓虹","樱花奶油","黑金极简","MD3 动态色","抖音红","葡萄紫","薄荷绿","活力橙"};
    // bg1,bg2,surface,alt,stroke,text,sub,hint,accent
    static final int[][] THEMES = {
        {0xFF1A1033,0xFF0D2B4D,0x33FFFFFF,0x26FFFFFF,0x40FFFFFF,0xFFFFFFFF,0xB3FFFFFF,0x80FFFFFF,0xFFFE2C55},
        {0xFF0F2027,0xFF2C5364,0x1A00E5FF,0x1400E5FF,0x6600E5FF,0xFFE0F7FA,0xB3E0F7FA,0x80E0F7FA,0xFF00E5FF},
        {0xFFFFF1F2,0xFFFBCFE8,0xA6FFFFFF,0x8CFFFFFF,0xFFFFFFFF,0xFF831843,0xB3831843,0x80831843,0xFFFB7185},
        {0xFF0A0A0A,0xFF1C1917,0xFF171717,0xFF1C1917,0xFF44403C,0xFFF5F5F4,0xB3F5F5F4,0x80F5F5F4,0xFFD4AF37},
        {0xFF141218,0xFF211F26,0xFF211F26,0xFF2B2930,0xFF49454F,0xFFE6E0E9,0xFFCAC4D0,0xFF938F99,0xFFD0BCFF},
        {0xFF2B0A12,0xFF4A0E1E,0x33FFFFFF,0x26FFFFFF,0x40FFFFFF,0xFFFFFFFF,0xB3FFFFFF,0x80FFFFFF,0xFFFE2C55},
        {0xFF2E1065,0xFF4C1D95,0x33FFFFFF,0x26FFFFFF,0x40FFFFFF,0xFFFFFFFF,0xB3FFFFFF,0x80FFFFFF,0xFFA78BFA},
        {0xFF052E22,0xFF065F46,0x33FFFFFF,0x26FFFFFF,0x40FFFFFF,0xFFFFFFFF,0xB3FFFFFF,0x80FFFFFF,0xFF34D399},
        {0xFF431407,0xFF7C2D12,0x33FFFFFF,0x26FFFFFF,0x40FFFFFF,0xFFFFFFFF,0xB3FFFFFF,0x80FFFFFF,0xFFFB923C},
    };
    static int themeIndex(Context ctx){
        int i = prefs(ctx).getInt(KEY_THEME, 0);
        return (i < 0 || i >= THEMES.length) ? 0 : i;
    }
    static void setTheme(Context ctx, int i){
        prefs(ctx).edit().putInt(KEY_THEME, i).apply();
        setAccentPreset(ctx, THEMES[i][8]);
    }
    static int[] palette(Context ctx){ return THEMES[themeIndex(ctx)]; }
    static boolean themeDark(Context ctx){ return themeIndex(ctx) != 2; }
    static final String KEY_STRIP_EMOJI = "strip_emoji_name"; // 文件名去表情，默认开

    /** 预设主题色：名称 + 颜色 */
    static final String[] ACCENT_NAMES = {
        "抖音红（默认）", "天空蓝", "葡萄紫", "薄荷绿", "活力橙", "樱花粉", "湖水青", "高级灰"
    };
    static final int[] ACCENT_COLORS = {
        0xFFFE2C55, 0xFF2F7CF6, 0xFF7C4DFF, 0xFF12B76A,
        0xFFFF7A1A, 0xFFFF5C8A, 0xFF00A8A8, 0xFF5B6472
    };

    private static SharedPreferences prefs(Context ctx){
        return ctx.getSharedPreferences(SP, Context.MODE_PRIVATE);
    }

    // ================= 主题色 =================
    static String accentMode(Context ctx){
        return prefs(ctx).getString(KEY_ACCENT_MODE, "preset");
    }

    static void setAccentPreset(Context ctx, int color){
        prefs(ctx).edit().putString(KEY_ACCENT_MODE, "preset")
                .putInt(KEY_ACCENT_COLOR, color).apply();
    }

    static void setAccentCustom(Context ctx, int color){
        prefs(ctx).edit().putString(KEY_ACCENT_MODE, "custom")
                .putInt(KEY_ACCENT_COLOR, color).apply();
    }

    static void setAccentWallpaper(Context ctx){
        prefs(ctx).edit().putString(KEY_ACCENT_MODE, "wallpaper").apply();
    }

    /** 当前生效的主题色。跟随壁纸：Android 12+ 用系统动态取色，
     *  Android 8.1+ 用 WallpaperColors 主色，再不行回落品牌红。 */
    static int accentColor(Context ctx){
        try{
            String mode = accentMode(ctx);
            if("wallpaper".equals(mode)){
                int c = wallpaperColor(ctx);
                if(c != 0) return c;
                return BRAND;
            }
            return prefs(ctx).getInt(KEY_ACCENT_COLOR, BRAND);
        }catch(Throwable t){ return BRAND; }
    }

    /** 主题色的半透明版（选中态底色等），alpha 0~255。 */
    static int accentSoft(Context ctx, int alpha){
        int c = accentColor(ctx);
        return (alpha << 24) | (c & 0x00FFFFFF);
    }

    private static int wallpaperColor(Context ctx){
        // Android 12+：Material You 系统取色（跟随壁纸）
        if(Build.VERSION.SDK_INT >= 31){
            try{
                boolean dark = (ctx.getResources().getConfiguration().uiMode
                        & Configuration.UI_MODE_NIGHT_MASK)
                        == Configuration.UI_MODE_NIGHT_YES;
                int id = dark ? android.R.color.system_accent1_300
                              : android.R.color.system_accent1_600;
                return ctx.getResources().getColor(id, null);
            }catch(Throwable t){}
        }
        // Android 8.1+：壁纸主色
        if(Build.VERSION.SDK_INT >= 27){
            try{
                android.app.WallpaperManager wm =
                        (android.app.WallpaperManager) ctx.getSystemService(Context.WALLPAPER_SERVICE);
                if(wm != null){
                    android.app.WallpaperColors wc =
                            wm.getWallpaperColors(android.app.WallpaperManager.FLAG_SYSTEM);
                    if(wc != null && wc.getPrimaryColor() != null){
                        int c = wc.getPrimaryColor().toArgb();
                        // 太浅/太灰的主色不适合做强调色，压暗并提饱和
                        float[] hsv = new float[3];
                        Color.colorToHSV(c, hsv);
                        if(hsv[1] < 0.25f) hsv[1] = 0.25f;
                        if(hsv[2] > 0.85f) hsv[2] = 0.85f;
                        if(hsv[2] < 0.35f) hsv[2] = 0.35f;
                        return Color.HSVToColor(hsv);
                    }
                }
            }catch(Throwable t){}
        }
        return 0;
    }

    static String accentLabel(Context ctx){
        String mode = accentMode(ctx);
        if("wallpaper".equals(mode)) return "跟随壁纸 · 系统取色";
        int c = accentColor(ctx);
        for(int i = 0; i < ACCENT_COLORS.length; i++){
            if(ACCENT_COLORS[i] == c) return ACCENT_NAMES[i];
        }
        return String.format("自定义 #%06X", c & 0xFFFFFF);
    }

    // ================= 字体大小 =================
    static float fontScale(Context ctx){
        float v = prefs(ctx).getFloat(KEY_FONT_SCALE, 1.0f);
        if(v < 0.8f) v = 0.8f;
        if(v > 1.4f) v = 1.4f;
        return v;
    }

    static void setFontScale(Context ctx, float v){
        prefs(ctx).edit().putFloat(KEY_FONT_SCALE, v).apply();
    }

    /** attachBaseContext 里调用：按用户设置缩放全局字号（sp 全部生效）。 */
    static Context wrapFontScale(Context base){
        try{
            float scale = fontScale(base);
            if(Math.abs(scale - 1.0f) < 0.001f) return base;
            Configuration cfg = new Configuration(base.getResources().getConfiguration());
            cfg.fontScale = base.getResources().getConfiguration().fontScale * scale;
            return base.createConfigurationContext(cfg);
        }catch(Throwable t){ return base; }
    }

    // ================= 自定义字体 =================
    static File fontFile(Context ctx){
        File ttf = new File(ctx.getFilesDir(), "custom_font.ttf");
        if(ttf.exists()) return ttf;
        File otf = new File(ctx.getFilesDir(), "custom_font.otf");
        if(otf.exists()) return otf;
        return null;
    }

    static String fontName(Context ctx){
        return prefs(ctx).getString(KEY_FONT_NAME, "");
    }

    static void setFontName(Context ctx, String name){
        prefs(ctx).edit().putString(KEY_FONT_NAME, name == null ? "" : name).apply();
        cachedTypeface = null;
        cachedPath = null;
    }

    private static Typeface cachedTypeface;
    private static String cachedPath;

    /** 当前自定义字体，null = 用系统默认。 */
    static Typeface typeface(Context ctx){
        try{
            File f = fontFile(ctx);
            if(f == null) return null;
            if(cachedTypeface != null && f.getAbsolutePath().equals(cachedPath)
                    && f.lastModified() == cachedMtime){
                return cachedTypeface;
            }
            Typeface tf = Typeface.createFromFile(f);
            cachedTypeface = tf;
            cachedPath = f.getAbsolutePath();
            cachedMtime = f.lastModified();
            return tf;
        }catch(Throwable t){ return null; }
    }
    private static long cachedMtime;

    /** 把自定义字体刷到整棵视图树（保留原有粗细样式）。 */
    static void applyFontTree(Context ctx, View root){
        Typeface tf = typeface(ctx);
        if(tf == null || root == null) return;
        applyFontTree(tf, root);
    }

    private static void applyFontTree(Typeface tf, View v){
        try{
            if(v instanceof TextView){
                TextView tv = (TextView) v;
                int style = Typeface.NORMAL;
                try{
                    if(tv.getTypeface() != null) style = tv.getTypeface().getStyle();
                }catch(Throwable t){}
                tv.setTypeface(Typeface.create(tf, style));
            }
            if(v instanceof ViewGroup){
                ViewGroup g = (ViewGroup) v;
                for(int i = 0; i < g.getChildCount(); i++){
                    applyFontTree(tf, g.getChildAt(i));
                }
            }
        }catch(Throwable t){}
    }

    // ================= 文件名去表情 =================
    /** safeFileTitle 是静态方法读不到 prefs，用这个静态开关同步。 */
    static volatile boolean stripEmojiInName = true;

    static boolean stripEmoji(Context ctx){
        return prefs(ctx).getBoolean(KEY_STRIP_EMOJI, true);
    }

    static void setStripEmoji(Context ctx, boolean on){
        prefs(ctx).edit().putBoolean(KEY_STRIP_EMOJI, on).apply();
        stripEmojiInName = on;
    }

    static void init(Context ctx){
        stripEmojiInName = stripEmoji(ctx);
    }
}
