package com.re.douyinparse;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * 给系统应用（音乐播放器 / 图片查看器）提供下载目录内文件的 content:// URI。
 * Android 7+ 禁止 file:// 跨应用共享（FileUriExposedException），
 * 历史页打开 MP3 等文件必须走这里。
 *
 * URI 形如 content://com.re.douyinparse.media/media/抖音/音频/xxx.mp3
 */
public class MediaProvider extends ContentProvider {

    public static final String AUTH = "com.re.douyinparse.media";

    /** 下载根目录：与下载器落盘目录一致 */
    public static File dlRoot(Context ctx){
        return new File(android.os.Environment.getExternalStorageDirectory(), "Download/DYParse");
    }

    /** 文件 → content:// URI（相对路径逐段编码，保留目录结构） */
    public static Uri uriFor(Context ctx, File f){
        if(ctx == null || f == null || !f.exists()) return null;
        File root = dlRoot(ctx);
        String rp = root.getAbsolutePath();
        String fp = f.getAbsolutePath();
        if(fp.startsWith(rp)){
            String rel = fp.substring(rp.length());
            StringBuilder sb = new StringBuilder();
            String[] segs = rel.split("/");
            for(String seg : segs){
                if(seg.length() == 0) continue;
                sb.append('/').append(Uri.encode(seg));
            }
            return Uri.parse("content://" + AUTH + "/media" + sb.toString());
        }
        return null;   // 根目录外的文件不提供 content://
    }

    /** URI → 本地文件；路径必须落在下载根目录内（防目录穿越） */
    private File fileFor(Uri uri){
        if(uri == null) return null;
        String path = uri.getPath();   // getPath 返回解码后的路径
        if(path == null) return null;
        String prefix = "/media/";
        if(!path.startsWith(prefix)) return null;
        String rel = path.substring(prefix.length());
        if(rel.length() == 0) return null;
        File root = dlRoot(getContext());
        File f = new File(root, rel);
        try{
            String cRoot = root.getCanonicalPath();
            String cF = f.getCanonicalPath();
            if(!cF.startsWith(cRoot + "/") && !cF.equals(cRoot)){
                return null;
            }
        }catch(Throwable t){ return null; }
        return f;
    }

    /** 按扩展名给 MIME */
    public static String mimeOf(String name){
        if(name == null) return "application/octet-stream";
        String n = name.toLowerCase();
        if(n.endsWith(".mp3")) return "audio/mpeg";
        if(n.endsWith(".m4a")) return "audio/mp4";
        if(n.endsWith(".aac")) return "audio/aac";
        if(n.endsWith(".flac")) return "audio/flac";
        if(n.endsWith(".wav")) return "audio/x-wav";
        if(n.endsWith(".ogg")) return "audio/ogg";
        if(n.endsWith(".jpg") || n.endsWith(".jpeg")) return "image/jpeg";
        if(n.endsWith(".png")) return "image/png";
        if(n.endsWith(".gif")) return "image/gif";
        if(n.endsWith(".mp4") || n.endsWith(".m4v")) return "video/mp4";
        if(n.endsWith(".webm")) return "video/webm";
        return "application/octet-stream";
    }

    @Override public boolean onCreate(){ return true; }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File f = fileFor(uri);
        if(f == null || !f.exists() || f.length() == 0){
            throw new FileNotFoundException("media not found: " + uri);
        }
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Cursor query(Uri uri, String[] projection, String sel, String[] selArgs, String sort){
        File f = fileFor(uri);
        String[] cols = (projection != null && projection.length > 0)
                ? projection
                : new String[]{ OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE };
        MatrixCursor c = new MatrixCursor(cols, 1);
        Object[] row = new Object[cols.length];
        for(int i = 0; i < cols.length; i++){
            if(OpenableColumns.DISPLAY_NAME.equals(cols[i])) row[i] = (f != null) ? f.getName() : "";
            else if(OpenableColumns.SIZE.equals(cols[i])) row[i] = (f != null && f.exists()) ? f.length() : 0L;
            else row[i] = null;
        }
        c.addRow(row);
        return c;
    }

    @Override public String getType(Uri uri){
        File f = fileFor(uri);
        return mimeOf(f != null ? f.getName() : "");
    }
    @Override public Uri insert(Uri uri, ContentValues v){ return null; }
    @Override public int delete(Uri uri, String s, String[] a){ return 0; }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a){ return 0; }
}
