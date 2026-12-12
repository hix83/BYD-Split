package ru.logunov.bydsplit;

import android.content.Context;
import android.content.pm.PackageManager;
import android.media.*;
import com.k2fsa.sherpa.onnx.*;
import java.util.function.*;

/** Cached on-device ASR, continuous VAD. Reply/call/manual-recording frames never enter ASR. */
final class SongVoiceCapture {
    private volatile boolean cancelled;
    private volatile AudioRecord recording;
    void cancel(){cancelled=true;AudioRecord audio=recording;if(audio!=null)try{audio.stop();}catch(IllegalStateException ignored){}}
    void listen(Context context,VoiceModel model,BooleanSupplier accept,Consumer<String> utterance,Runnable ready)throws Exception{
        OfflineRecognizer recognizer=null;Vad vad=null;AudioRecord audio=null;
        try{
            if(cancelled)return;
            OfflineModelConfig mc=new OfflineModelConfig();mc.setNemo(new OfflineNemoEncDecCtcModelConfig(model.file("model.int8.onnx").getPath()));mc.setTokens(model.file("tokens.txt").getPath());mc.setNumThreads(3);
            OfflineRecognizerConfig rc=new OfflineRecognizerConfig();rc.setModelConfig(mc);rc.setFeatConfig(new FeatureConfig(16000,80,0));
            recognizer=new OfflineRecognizer(null,rc);
            SileroVadModelConfig sc=new SileroVadModelConfig();sc.setModel(model.file("silero_vad.onnx").getPath());sc.setThreshold(.40f);sc.setMinSilenceDuration(.7f);sc.setMinSpeechDuration(.16f);sc.setMaxSpeechDuration(10f);
            VadModelConfig vc=new VadModelConfig();vc.setSileroVadModelConfig(sc);vc.setSampleRate(16000);vad=new Vad(null,vc);
            model.file("wake-loading").delete();
            if(cancelled)return;
            if(context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)throw new SecurityException("Microphone permission");
            int min=AudioRecord.getMinBufferSize(16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT);if(min<=0)throw new IllegalStateException("16 kHz microphone unavailable");
            audio=new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,Math.max(min,8192));
            if(audio.getState()!=AudioRecord.STATE_INITIALIZED)throw new IllegalStateException("Microphone unavailable");
            recording=audio;if(cancelled)return;audio.startRecording();if(audio.getRecordingState()!=AudioRecord.RECORDSTATE_RECORDING)throw new IllegalStateException("Microphone busy");ready.run();
            short[] pcm=new short[512];boolean gated=false;
            while(!cancelled){
                int n=audio.read(pcm,0,pcm.length);if(cancelled)break;if(n<=0)throw new IllegalStateException("Microphone read failed");
                if(!accept.getAsBoolean()){if(!gated){vad.reset();vad.clear();gated=true;}continue;}
                if(gated){vad.reset();vad.clear();gated=false;}
                float[] frame=new float[n];for(int i=0;i<n;i++)frame[i]=pcm[i]/32768f;vad.acceptWaveform(frame);
                while(!vad.empty()){
                    float[] speech=vad.front().getSamples();vad.pop();if(cancelled||!accept.getAsBoolean())continue;
                    OfflineStream stream=recognizer.createStream();
                    try{stream.acceptWaveform(speech,16000);recognizer.decode(stream);String text=recognizer.getResult(stream).getText();if(!cancelled&&accept.getAsBoolean()&&!text.isEmpty())utterance.accept(text);}
                    finally{stream.release();}
                }
            }
        }finally{
            recording=null;if(audio!=null){try{audio.stop();}catch(IllegalStateException ignored){}audio.release();}
            if(vad!=null)vad.release();if(recognizer!=null)recognizer.release();model.file("wake-loading").delete();
        }
    }
}
