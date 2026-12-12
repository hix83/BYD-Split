package ru.logunov.bydsplit;

import android.Manifest;
import android.app.*;
import android.content.pm.PackageManager;
import android.media.*;
import android.speech.tts.TextToSpeech;
import android.widget.*;
import java.util.Locale;
import java.util.concurrent.*;
import java.util.function.Function;

/** Activity-scoped assistant: no background microphone, no cloud, no wake lock. */
final class VoiceAssistant {
    static final int MICROPHONE_PERMISSION=708;
    static final String ENABLED="voice_assistant_enabled";
    private final Activity activity;
    private final Function<VoiceCommands.Command,String> ui;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final android.os.Handler main=new android.os.Handler(android.os.Looper.getMainLooper());
    private final VoiceModel model;
    private final VoiceAgent agent;
    private VoiceRecognizer recognizer;
    private TextToSpeech tts;
    private boolean ttsReady,busy;
    private volatile boolean closed;
    private volatile int generation;
    private AlertDialog dialog;
    private TextView status;
    private AudioFocusRequest focus;
    private final SongOfflineSpeaker offlineSpeaker;
    VoiceAssistant(Activity a,Function<VoiceCommands.Command,String> ui){
        activity=a;this.ui=ui;offlineSpeaker=new SongOfflineSpeaker(a);model=new VoiceModel(a);agent=new VoiceAgent(new VoiceAgentConfig(a));
        tts=new TextToSpeech(a,result->main.post(()->{if(!closed&&result==TextToSpeech.SUCCESS){int lang=tts.setLanguage(new Locale("ru","RU"));ttsReady=lang>=0;}}));
        tts.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
        tts.setOnUtteranceProgressListener(new android.speech.tts.UtteranceProgressListener(){
            public void onStart(String id){}
            public void onDone(String id){main.post(()->{if(id.equals(String.valueOf(generation)))releaseFocus();});}
            public void onError(String id){onDone(id);}
        });
    }
    boolean isVisible(){return dialog!=null;}
    void toggle(){if(dialog!=null){stop();return;}show();if(dialog!=null&&model.ready())start();}
    void show(){
        if(closed)return;
        if(!AppPreferences.get(activity).getBoolean(ENABLED,false)){Toast.makeText(activity,"Включите помощника в настройках",Toast.LENGTH_SHORT).show();return;}
        if(dialog!=null)return;
        SongVoiceService.pauseForManual(true);
        LinearLayout body=new LinearLayout(activity);body.setOrientation(LinearLayout.VERTICAL);body.setPadding(28,20,28,12);
        status=new TextView(activity);status.setTextSize(20);body.addView(status);
        Button listen=new Button(activity);listen.setText(model.ready()?"Говорить":"Скачать распознавание · 153 МБ");body.addView(listen);
        listen.setOnClickListener(v->{if(busy)return;if(!model.ready())download(listen);else start();});
        if(model.file("loading").exists()) {
            status.setText("Предыдущая загрузка распознавания была прервана. Нажмите «Повторить запуск», чтобы попробовать снова.");
            listen.setText("Повторить запуск распознавания");
            listen.setOnClickListener(v->{if(busy)return;model.file("loading").delete();start();});
        }
        if (!SongOfflineSpeaker.ready(activity)) {
            Button speech = new Button(activity);
            speech.setText("Скачать русский голос · 20 МБ");
            speech.setOnClickListener(v -> downloadSpeaker(speech));
            body.addView(speech);
        }
        dialog=new AlertDialog.Builder(activity).setTitle("Помощник BYD Split · бета").setView(body).setNegativeButton("Закрыть",(d,w)->{}).create();
        dialog.setOnDismissListener(d->{dialog=null;stop();});
        if(!model.file("loading").exists())status.setText(model.ready()?"Нажмите «Говорить». Например: «Включи климат», «Какой заряд батареи», «Открой музыку». Одна фраза за нажатие.":"Русская речь распознаётся в машине без интернета. Загрузите модель один раз; нужно 450 МБ свободного места.");dialog.show();
    }
    private void download(Button button){
        busy=true;int token=++generation;button.setEnabled(false);
        worker.execute(()->{String error=null;try{model.download(s->main.post(()->{if(valid(token))status.setText(s);}));}catch(Exception e){error=e.getMessage();}
            final String result=error;main.post(()->{if(model.ready()&&!closed&&MainActivity.songBubbleHost()==activity)SongVoiceService.sync(activity);if(!valid(token))return;busy=false;button.setEnabled(true);button.setText(model.ready()?"Говорить":"Повторить загрузку");status.setText(result==null?"Модель готова. Нажмите «Говорить».":"Не удалось загрузить: "+result);});});
    }
    private void downloadSpeaker(Button button) {
        if (busy) return;
        busy = true;
        int token = ++generation;
        button.setEnabled(false);
        worker.execute(() -> {
            String problem = null;
            try {
                model.downloadSpeaker(text -> main.post(() -> { if (valid(token)) status.setText(text); }));
            } catch (Exception error) {
                problem = error.getMessage();
            }
            String result = problem;
            main.post(() -> {
                if (!valid(token)) return;
                busy = false;
                button.setEnabled(!SongOfflineSpeaker.ready(activity));
                if (SongOfflineSpeaker.ready(activity)) button.setText("Русский голос установлен");
                status.setText(result == null ? "Русский голос готов" : "Не удалось скачать голос: " + result);
            });
        });
    }
    private boolean valid(int token){return !closed&&dialog!=null&&token==generation;}
    private void start(){
        if(busy||closed)return;
        if(model.file("loading").exists()){status.setText("Загрузка распознавания была прервана. Закройте помощника и откройте снова для повторной попытки.");return;}
        if(activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){activity.requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},MICROPHONE_PERMISSION);status.setText("Разрешите микрофон, затем нажмите «Говорить».");return;}
        busy=true;tts.stop();offlineSpeaker.cancel();releaseFocus();int token=++generation;recognizer=new VoiceRecognizer();VoiceRecognizer session=recognizer;
        status.setText("Готовлю распознавание…");
        AudioManager audio=(AudioManager)activity.getSystemService(Activity.AUDIO_SERVICE);
        focus=new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setOnAudioFocusChangeListener(change->{if(change==AudioManager.AUDIOFOCUS_LOSS||change==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)stop();},main).build();
        if(audio.requestAudioFocus(focus)!=AudioManager.AUDIOFOCUS_REQUEST_GRANTED){busy=false;status.setText("Звуковой канал занят");releaseFocus();return;}
        worker.execute(()->{
            String heard="",error=null;
            try{if(!model.file("loading").createNewFile())throw new IllegalStateException("Модель уже загружается");heard=session.listen(model,activity,()->main.post(()->{if(valid(token))status.setText("Слушаю…");}));}
            catch(Exception|LinkageError e){error="Распознавание недоступно: "+e.getClass().getSimpleName();}
            finally{model.file("loading").delete();}
            if(error==null&&!heard.isEmpty()&&VoiceCommands.parse(heard)==null&&token==generation&&!closed){
                main.post(()->{if(valid(token))status.setText("Обращаюсь к ИИ…");});
                String answer=agent.ask(heard,c->executeAgentCommand(c,token),()->!closed&&token==generation);
                main.post(()->{if(valid(token))finish(token,answer);});return;
            }
            final String text=heard,problem=error;
            main.post(()->{
                if(!valid(token))return;
                if(problem!=null){finish(token,problem);return;}
                VoiceCommands.Command command=VoiceCommands.parse(text);
                if(command==null){finish(token,text.isEmpty()?"Не услышал фразу":"Не понял: «"+text+"». Попробуйте команду из списка.");return;}
                status.setText("Вы: "+text+"\nВыполняю…");
                if(command.action==VoiceCommands.Action.CONFIRM){finish(token,"Скажите команду дворникам: подтверждение не требуется");return;}
                if(VoiceVehicleActions.handles(command)){
                    worker.execute(()->{String answer=vehicle(command,token);main.post(()->{if(valid(token))finish(token,answer);});});
                }else{finish(token,ui.apply(command));}
            });
        });
    }
    private String executeAgentCommand(VoiceCommands.Command c,int token){
        if(closed||token!=generation)return "Отменено";
        if(VoiceVehicleActions.handles(c))return vehicle(c,token);
        CompletableFuture<String> result=new CompletableFuture<>();
        main.post(()->{if(!valid(token))result.complete("Отменено");else try{result.complete(ui.apply(c));}catch(Exception e){result.complete("Не удалось открыть экран");}});
        try{return result.get(5,TimeUnit.SECONDS);}catch(Exception e){return "Не удалось выполнить команду интерфейса";}
    }
    private String vehicle(VoiceCommands.Command c,int token){return VoiceVehicleActions.execute(activity,c,()->!closed&&token==generation);}
    private void finish(int token,String answer){
        if(!valid(token))return;busy=false;status.setText(answer);
        boolean speak = AppPreferences.get(activity).getBoolean("voice_spoken_answers", true);
        if (speak && SongOfflineSpeaker.ready(activity)) {
            offlineSpeaker.speak(answer, () -> !closed && token == generation,
                    () -> main.post(() -> { if (valid(token)) releaseFocus(); }));
        } else if (!speak || !ttsReady
                || tts.speak(answer, TextToSpeech.QUEUE_FLUSH, null, String.valueOf(token)) != TextToSpeech.SUCCESS) {
            releaseFocus();
        }
    }
    private void releaseFocus(){if(focus!=null){((AudioManager)activity.getSystemService(Activity.AUDIO_SERVICE)).abandonAudioFocusRequest(focus);focus=null;}}
    void stop(){generation++;busy=false;agent.cancel();if(recognizer!=null)recognizer.cancel();tts.stop();offlineSpeaker.cancel();releaseFocus();SongVoiceService.pauseForManual(false);if(dialog!=null){AlertDialog d=dialog;dialog=null;d.dismiss();}}
    void close(){closed=true;stop();worker.shutdownNow();offlineSpeaker.close();tts.shutdown();}
}
