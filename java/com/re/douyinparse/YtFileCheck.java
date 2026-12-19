package com.re.douyinparse;

import android.media.MediaExtractor;
import android.media.MediaFormat;
import java.io.File;
import java.nio.ByteBuffer;

/** Verify actual local samples before publishing the completed file. */
final class YtFileCheck {
    private YtFileCheck(){}

    static boolean hasAudioVideo(File file){ return inspect(file,true); }
    static boolean hasAudio(File file){ return inspect(file,false); }
    private static boolean inspect(File file, boolean requireVideo){
        if(file == null || !file.isFile() || file.length() < 1024) return false;
        MediaExtractor ex = new MediaExtractor();
        try{
            ex.setDataSource(file.getAbsolutePath());
            boolean audio = false, video = false;
            long durationUs = 0;
            ByteBuffer buffer = ByteBuffer.allocateDirect(1024 * 1024);
            for(int i=0; i<ex.getTrackCount(); ++i){
                MediaFormat format = ex.getTrackFormat(i);
                String mime = format.getString(MediaFormat.KEY_MIME);
                if(mime == null) continue;
                boolean v = mime.startsWith("video/"), a = mime.startsWith("audio/");
                if(!v && !a) continue;
                if(format.containsKey(MediaFormat.KEY_DURATION)) durationUs = Math.max(durationUs,format.getLong(MediaFormat.KEY_DURATION));
                ex.selectTrack(i);
                try{
                    ex.seekTo(0,MediaExtractor.SEEK_TO_CLOSEST_SYNC);
                    if(ex.getSampleTrackIndex() != i) continue;
                    if(format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)){
                        int n = format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE);
                        if(n > buffer.capacity() && n <= 16 * 1024 * 1024) buffer = ByteBuffer.allocateDirect(n);
                    }
                    buffer.clear();
                    if(ex.readSampleData(buffer,0) > 0){ audio |= a; video |= v; }
                }finally{ ex.unselectTrack(i); }
                if(audio && video) break;
            }
            DypLog.i("YT_FILE_CHECK bytes=" + file.length() + " video=" + video + " audio=" + audio + " durationMs=" + durationUs/1000L);
            return audio && (!requireVideo || video);
        }catch(Exception e){
            DypLog.i("YT_FILE_CHECK failed=" + e.getClass().getSimpleName());
            return false;
        }finally{ ex.release(); }
    }
}
