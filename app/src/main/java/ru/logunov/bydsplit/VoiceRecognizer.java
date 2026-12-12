package ru.logunov.bydsplit;

import android.media.*;
import com.k2fsa.sherpa.onnx.*;
import java.util.Arrays;

/** One phrase per press. Native objects live on one worker; cancellation invalidates its result. */
final class VoiceRecognizer {
    private volatile boolean cancelled;
    private volatile AudioRecord recording;
    void cancel(){cancelled=true;AudioRecord a=recording;if(a!=null)try{a.stop();}catch(IllegalStateException ignored){}}
    String listen(VoiceModel model,android.content.Context context,Runnable ready)throws Exception {
        if(cancelled)return "";
        OfflineModelConfig mc=new OfflineModelConfig();
        mc.setNemo(new OfflineNemoEncDecCtcModelConfig(model.file("model.int8.onnx").getPath()));
        mc.setTokens(model.file("tokens.txt").getPath()); mc.setNumThreads(4);
        OfflineRecognizerConfig rc=new OfflineRecognizerConfig();rc.setModelConfig(mc);
        rc.setFeatConfig(new FeatureConfig(16000,80,0));
        OfflineRecognizer recognizer=null;Vad vad=null;AudioRecord audio=null;
        try {
            recognizer=new OfflineRecognizer(null,rc);
            SileroVadModelConfig sc=new SileroVadModelConfig();sc.setModel(model.file("silero_vad.onnx").getPath());
            sc.setMinSilenceDuration(0.8f);sc.setMinSpeechDuration(0.25f);sc.setMaxSpeechDuration(12f);
            VadModelConfig vc=new VadModelConfig();vc.setSileroVadModelConfig(sc);vc.setSampleRate(16000);
            vad=new Vad(null,vc);
            model.file("loading").delete();
            int min=AudioRecord.getMinBufferSize(16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT);
            if(min<=0)throw new IllegalStateException("Микрофон не поддерживает 16 кГц");
            if(context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=android.content.pm.PackageManager.PERMISSION_GRANTED)
                throw new SecurityException("Нет разрешения на микрофон");
            audio=new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,Math.max(min,8192));
            if(audio.getState()!=AudioRecord.STATE_INITIALIZED)throw new IllegalStateException("Микрофон недоступен");
            if(cancelled)return "";
            audio.startRecording();
            recording=audio;
            if(audio.getRecordingState()!=AudioRecord.RECORDSTATE_RECORDING)throw new IllegalStateException("Микрофон занят");
            ready.run();short[] pcm=new short[512];long end=android.os.SystemClock.elapsedRealtime()+15000;
            while(!cancelled&&android.os.SystemClock.elapsedRealtime()<end){
                int n=audio.read(pcm,0,pcm.length);if(n<=0)throw new IllegalStateException("Ошибка чтения микрофона");
                float[] frame=new float[n];for(int i=0;i<n;i++)frame[i]=pcm[i]/32768f;
                vad.acceptWaveform(frame);if(!vad.empty())break;
            }
            audio.stop();
            if(cancelled)return "";
            vad.flush();if(vad.empty())return "";
            float[] phrase=vad.front().getSamples();
            if(phrase.length>16000*12)phrase=Arrays.copyOf(phrase,16000*12);
            OfflineStream stream=recognizer.createStream();
            try{stream.acceptWaveform(phrase,16000);recognizer.decode(stream);return cancelled?"":recognizer.getResult(stream).getText();}
            finally{stream.release();}
        } finally {
            recording=null;
            if(audio!=null){try{audio.stop();}catch(IllegalStateException ignored){}audio.release();}
            if(vad!=null)vad.release();if(recognizer!=null)recognizer.release();
        }
    }
}
