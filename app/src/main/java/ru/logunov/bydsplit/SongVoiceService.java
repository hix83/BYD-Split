package ru.logunov.bydsplit;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.media.*;
import android.os.*;
import android.speech.tts.*;
import android.util.Log;
import java.util.Locale;
import java.util.concurrent.*;

/** Opt-in «Сон» listener. No wake lock; vehicle sleep, manual speech, MAX and calls release the mic. */
public final class SongVoiceService extends Service {
    static final String ENABLED="song_voice_wake_enabled";
    static volatile String status="Ожидание «Сон» выключено";
    private static volatile SongVoiceService current;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService captureWorker=Executors.newSingleThreadExecutor(),commandWorker=Executors.newSingleThreadExecutor();
    private VehicleSleepController sleep;private VoiceModel model;private VoiceAgent agent;private SongVoiceCapture capture;
    private SongListeningBubble listeningBubble;
    private SongMediaDuck mediaDuck;
    private SongOfflineSpeaker offlineSpeaker;private TextToSpeech tts;private boolean ttsReady,manual,failed;private volatile boolean busy,destroyed;
    private volatile long generation;private long microphoneGeneration;private final SongWakeSession wake=new SongWakeSession();private AudioManager audio;private AudioFocusRequest focus;private Object modeListener;
    private final Runnable wakeTimeout = () -> {
        clearWake();
        hideBubble();
        releaseFocus();
        if (!busy && wanted()) caption("Слушаю обращение «Сон»");
    };
    private final Runnable resultTimeout = this::hideBubble;
    private boolean showingResult;
    private long focusGeneration;

    static void sync(Activity activity){
        if (current == null) new SongMediaDuck(activity, activity.getSystemService(AudioManager.class)).restore();
        if(!AppPreferences.get(activity).getBoolean(ENABLED,false)||!AppPreferences.get(activity).getBoolean(VoiceAssistant.ENABLED,false)||AppPreferences.isDemoModeEnabled(activity)){
            activity.stopService(new Intent(activity,SongVoiceService.class));return;
        }
        if(activity.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){status="Для «Сон» разрешите микрофон";return;}
        if(!new VoiceModel(activity).ready()){status="Для «Сон» скачайте модель распознавания";return;}
        try{activity.startForegroundService(new Intent(activity,SongVoiceService.class));}
        catch(RuntimeException e){status="Откройте лаунчер для запуска «Сон»";}
    }
    static void pauseForManual(boolean pause){SongVoiceService s=current;if(s!=null)s.main.post(()->{s.manual=pause;s.syncMicrophone();});}
    static void maxVoiceChanged(){SongVoiceService s=current;if(s!=null)s.main.post(s::syncMicrophone);}
    static void onLauncherResumed() {
        SongVoiceService service = current;
        if (service != null) service.listeningBubble.showIfNeeded();
    }
    static void onLauncherPaused() {
        SongVoiceService service = current;
        if (service != null) service.listeningBubble.hideLauncherPopup();
    }
    @Override public void onCreate(){
        super.onCreate();listeningBubble=new SongListeningBubble(this);current=this;offlineSpeaker=new SongOfflineSpeaker(this);audio=getSystemService(AudioManager.class);mediaDuck=new SongMediaDuck(this,audio);model=new VoiceModel(this);agent=new VoiceAgent(new VoiceAgentConfig(this));sleep=VehicleSleepController.get(this);
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel("song_voice","Голосовое ожидание «Сон»",NotificationManager.IMPORTANCE_LOW));
        tts=new TextToSpeech(this, result -> main.post(() -> {
            if (!destroyed && result == TextToSpeech.SUCCESS) {
                ttsReady = tts.setLanguage(new Locale("ru", "RU")) >= 0;
            }
        }));
        tts.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener(){public void onStart(String id){}public void onDone(String id){main.postDelayed(()->{if(id.equals(Long.toString(generation)))endTurn();},450);}public void onError(String id){onDone(id);}});
        if(Build.VERSION.SDK_INT>=31)watchAudioMode();
    }
    private Notification notification(String text){
        PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class).putExtra("open_settings",true),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop=PendingIntent.getService(this,1,new Intent(this,SongVoiceService.class).setAction("STOP"),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this,"song_voice").setSmallIcon(R.drawable.ui7_steering_heat).setContentTitle("BYD Split · «Сон»").setContentText(text).setContentIntent(open).setOngoing(true).addAction(new Notification.Action.Builder(null,"Выключить",stop).build()).build();
    }
    @Override public int onStartCommand(Intent intent,int flags,int id){
        if(intent!=null&&"STOP".equals(intent.getAction())){AppPreferences.get(this).edit().putBoolean(ENABLED,false).apply();stopSelf();return START_NOT_STICKY;}
        try{
            if(checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)throw new SecurityException();
            if(Build.VERSION.SDK_INT>=30)startForeground(44,notification("Подготовка локального распознавания"),ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            else startForeground(44,notification("Подготовка локального распознавания"));
        }catch(SecurityException e){status="Для «Сон» разрешите микрофон и откройте лаунчер";stopSelf();return START_NOT_STICKY;}
        if(!model.ready()||(capture==null&&model.file("wake-loading").exists())){status="Распознавание не готово. Откройте настройки помощника";stopSelf();return START_NOT_STICKY;}
        manual=MainActivity.isManualVoiceVisible();sleep.addListener(this,this::syncMicrophone);return START_NOT_STICKY;
    }
    private boolean wanted(){return !destroyed&&!manual&&!MainActivity.isMaxVoiceRecording()&&audio.getMode()==AudioManager.MODE_NORMAL&&sleep.automationAllowed()&&AppPreferences.get(this).getBoolean(ENABLED,false)&&AppPreferences.get(this).getBoolean(VoiceAssistant.ENABLED,false);}
    private boolean acceptFrames(){return wanted()&&!busy;}
    private void caption(String text){status=text;if(!destroyed)getSystemService(NotificationManager.class).notify(44,notification(text));}
    private void syncMicrophone(){
        if(!wanted()){
            stopMicrophone();
            cancelTurn();
            caption(manual||MainActivity.isMaxVoiceRecording()?"Пауза: используется микрофон":audio.getMode()!=AudioManager.MODE_NORMAL?"Пауза на время звонка":"Ожидание включения автомобиля");return;
        }
        if(capture!=null||failed)return;
        final long token=++microphoneGeneration;SongVoiceCapture session=new SongVoiceCapture();capture=session;
        caption("Загружаю локальное распознавание…");
        captureWorker.execute(()->{
            try{
                if(!model.file("wake-loading").createNewFile())throw new IllegalStateException("Recognizer load interrupted");
                session.listen(this,model,this::acceptFrames,text->main.post(()->{if(token==microphoneGeneration)heard(text);}),()->main.post(()->{if(token==microphoneGeneration)caption("Слушаю обращение «Сон»");}));
            }catch(Exception|LinkageError e){main.post(()->{if(token==microphoneGeneration&&!destroyed){failed=true;stopMicrophone();cancelTurn();caption("Микрофон или модель недоступны. Выключите и включите «Сон» в настройках");}});}
        });
    }
    private void stopMicrophone(){clearWake();hideBubble();releaseFocus();microphoneGeneration++;if(capture!=null){capture.cancel();capture=null;}}
    private void clearWake() {
        wake.clear();
        main.removeCallbacks(wakeTimeout);
    }
    private void hideBubble() {
        main.removeCallbacks(resultTimeout);
        showingResult = false;
        listeningBubble.hide();
    }
    private void showBubble(String text) {
        main.removeCallbacks(resultTimeout);
        showingResult = false;
        listeningBubble.show(text);
    }
    private void heard(String utterance) {
        if (!acceptFrames()) return;
        boolean wasWaiting = wake.expires() != 0;
        String text = wake.route(utterance, SystemClock.elapsedRealtime());
        if (text == null) {
            if (wasWaiting) wakeTimeout.run();
            return;
        }
        if (text.isEmpty()) {
            caption("Слушаю команду после «Сон»…");
            showBubble(getString(R.string.song_listening));
            if (requestDucking()) mediaDuck.lower();
            main.removeCallbacks(wakeTimeout);
            main.postDelayed(wakeTimeout, Math.max(0, wake.expires() - SystemClock.elapsedRealtime()));
            return;
        }
        clearWake();
        mediaDuck.restore();
        final String commandText=text;
        long token=++generation;busy=true;
        showBubble(getString(R.string.song_executing));
        if (!requestDucking()) {
            showResult("Звук сейчас занят. Повторите команду");
            endTurn();
            return;
        }
        caption("Выполняю голосовой запрос…");
        commandWorker.execute(() -> {
            String answer;
            try {
                VoiceCommands.Command command = VoiceCommands.parse(commandText);
                answer = command == null
                        ? agent.ask(commandText, c -> execute(c, token), () -> active(token))
                        : execute(command, token);
            } catch (RuntimeException | LinkageError error) {
                Log.w("SongVoice", "Voice command failed: " + error.getClass().getSimpleName());
                answer = "Не удалось выполнить команду";
            }
            String result = answer;
            main.post(() -> {
                if (active(token)) reply(token, result);
            });
        });
    }
    private boolean active(long token){return !destroyed&&busy&&generation==token&&wanted();}
    private String execute(VoiceCommands.Command c,long token){
        if(!active(token))return "Отменено";
        if(VoiceVehicleActions.handles(c))return VoiceVehicleActions.execute(this,c,()->active(token));
        if(c.action==VoiceCommands.Action.CANCEL)return "Отменено";
        if(c.action==VoiceCommands.Action.CONFIRM)return "Подтверждение не требуется. Скажите «Сон» и команду";
        CompletableFuture<String> result = new CompletableFuture<>();
        main.post(() -> {
            try {
                result.complete(active(token) ? MainActivity.executeVoiceFromService(c) : "Отменено");
            } catch (RuntimeException error) {
                result.completeExceptionally(error);
            }
        });
        try{return result.get(5,TimeUnit.SECONDS);}catch(Exception e){return "Не удалось открыть экран приложения";}
    }
    private void reply(long token,String answer){
        if (!active(token)) return;
        showResult(answer);
        if(AppPreferences.get(this).getBoolean("voice_spoken_answers",true)&&SongOfflineSpeaker.ready(this)){
            offlineSpeaker.speak(answer,()->active(token),()->main.postDelayed(()->{if(generation==token)endTurn();},450));return;
        }
        if(!ttsReady||!AppPreferences.get(this).getBoolean("voice_spoken_answers",true)||tts.speak(answer,TextToSpeech.QUEUE_FLUSH,null,Long.toString(token))!=TextToSpeech.SUCCESS)main.postDelayed(()->{if(generation==token)endTurn();},450);
    }
    private void showResult(String answer) {
        caption(answer);
        showBubble(answer);
        showingResult = true;
        main.postDelayed(resultTimeout, Math.min(12000L, 5000L + 30L * answer.length()));
    }
    private void endTurn() {
        if (!showingResult) hideBubble();
        busy = false;
        releaseFocus();
        if (wanted() && capture != null) caption("Слушаю обращение «Сон»");
    }
    private void cancelTurn() {
        if (!busy) return;
        generation++;
        busy = false;
        agent.cancel();
        tts.stop();
        offlineSpeaker.cancel();
    }
    private boolean requestDucking() {
        if (focus != null) return true;
        long requestId = ++focusGeneration;
        AudioFocusRequest request = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setOnAudioFocusChangeListener(change -> onFocusChange(requestId, change), main)
                .build();
        if (audio.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false;
        focus = request;
        return true;
    }
    private void onFocusChange(long requestId, int change) {
        if (focus == null || requestId != focusGeneration) return;
        if (change != AudioManager.AUDIOFOCUS_LOSS && change != AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                && change != AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) return;
        if (busy) {
            cancelTurn();
            endTurn();
        } else {
            wakeTimeout.run();
        }
    }
    private void releaseFocus() {
        mediaDuck.restore();
        AudioFocusRequest request = focus;
        if (request == null) return;
        focus = null;
        focusGeneration++;
        audio.abandonAudioFocusRequest(request);
    }
    @android.annotation.TargetApi(31) private void watchAudioMode(){AudioManager.OnModeChangedListener listener=mode->syncMicrophone();modeListener=listener;audio.addOnModeChangedListener(getMainExecutor(),listener);}
    @android.annotation.TargetApi(31) private void unwatchAudioMode(){if(modeListener!=null)audio.removeOnModeChangedListener((AudioManager.OnModeChangedListener)modeListener);}
    @Override public void onDestroy(){
        destroyed=true;current=null;generation++;stopMicrophone();sleep.removeListener(this);agent.cancel();main.removeCallbacksAndMessages(null);releaseFocus();offlineSpeaker.close();tts.stop();tts.shutdown();if(Build.VERSION.SDK_INT>=31)unwatchAudioMode();captureWorker.shutdownNow();commandWorker.shutdownNow();status="Ожидание «Сон» выключено";super.onDestroy();
    }
    @Override protected void dump(java.io.FileDescriptor fd,java.io.PrintWriter out,String[] args){out.println("Song voice: status="+status+" microphone="+(capture!=null)+" busy="+busy+" offlineSpeech="+SongOfflineSpeaker.ready(this)+" ttsReady="+ttsReady+" ducking="+(focus!=null)+" mode="+audio.getMode());if(sleep!=null)out.println(sleep.describe());}
    @Override public IBinder onBind(Intent intent){return null;}
}
