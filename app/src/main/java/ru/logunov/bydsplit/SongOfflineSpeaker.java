package ru.logunov.bydsplit;

import android.content.Context;
import android.media.*;
import android.os.SystemClock;
import com.k2fsa.sherpa.onnx.*;
import java.io.File;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;

/** Local Russian fallback for DiLink's Chinese-only Android TTS. Speech never goes to the cloud. */
final class SongOfflineSpeaker {
    private static final float VOICE_GAIN = 2.0f;
    private final File dir;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private OfflineTts tts;private volatile AudioTrack track;private volatile boolean closed;
    SongOfflineSpeaker(Context c){dir=new File(c.getFilesDir(),"voice-tts");}
    static boolean ready(Context c){File d=new File(c.getFilesDir(),"voice-tts");return new File(d,"model.onnx").isFile()&&new File(d,"tokens.txt").isFile()&&new File(d,"espeak-ng-data").isDirectory()&&!new File(d,"loading").exists();}
    void speak(String text,BooleanSupplier active,Runnable done){
        worker.execute(()->{try{
            if(closed||!active.getAsBoolean())return;
            if(tts==null){
                new File(dir,"loading").createNewFile();
                OfflineTtsVitsModelConfig vits=new OfflineTtsVitsModelConfig();vits.setModel(new File(dir,"model.onnx").getPath());vits.setTokens(new File(dir,"tokens.txt").getPath());vits.setDataDir(new File(dir,"espeak-ng-data").getPath());
                OfflineTtsModelConfig model=new OfflineTtsModelConfig();model.setVits(vits);model.setNumThreads(2);
                OfflineTtsConfig config=new OfflineTtsConfig();config.setModel(model);tts=new OfflineTts(null,config);new File(dir,"loading").delete();
            }
            String phrase=text.length()>400?text.substring(0,400):text;GeneratedAudio audio=tts.generate(phrase,0,1.0f);
            if(closed||!active.getAsBoolean())return;
            int rate=audio.getSampleRate();float[] samples=audio.getSamples();
            // Lift quiet speech by 6 dB and keep rare peaks inside the PCM range.
            for (int i = 0; i < samples.length; i++) {
                samples[i] = Math.max(-1.0f, Math.min(1.0f, samples[i] * VOICE_GAIN));
            }
            int min=AudioTrack.getMinBufferSize(rate,AudioFormat.CHANNEL_OUT_MONO,AudioFormat.ENCODING_PCM_FLOAT);if(min<=0)throw new IllegalStateException("Audio output unavailable");
            AudioTrack output=new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()).setAudioFormat(new AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()).setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(Math.max(min,8192)).build();
            track=output;output.play();int offset=0;
            while(offset<samples.length&&!closed&&active.getAsBoolean()){int n=output.write(samples,offset,Math.min(2048,samples.length-offset),AudioTrack.WRITE_BLOCKING);if(n<=0)break;offset+=n;}
            long end=SystemClock.elapsedRealtime()+Math.min(35000,samples.length*1000L/rate+2000);
            while(!closed&&active.getAsBoolean()&&Integer.toUnsignedLong(output.getPlaybackHeadPosition())<offset&&SystemClock.elapsedRealtime()<end)Thread.sleep(25);
        }catch(Exception|LinkageError ignored){new File(dir,"loading").delete();}
        finally{AudioTrack audio=track;track=null;if(audio!=null){try{audio.stop();}catch(IllegalStateException ignored){}audio.release();}done.run();}});
    }
    void cancel(){AudioTrack audio=track;if(audio!=null)try{audio.pause();audio.flush();}catch(IllegalStateException ignored){}}
    void close(){closed=true;cancel();worker.execute(()->{if(tts!=null){tts.release();tts=null;}});worker.shutdown();}
}
