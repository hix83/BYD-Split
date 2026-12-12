package ru.logunov.bydsplit;

import android.content.Context;
import java.io.*;
import java.security.MessageDigest;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import okhttp3.*;
import org.apache.commons.compress.archivers.tar.*;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream;

/** Publishes a verified model only after complete extraction; never loads a partial download. */
final class VoiceModel {
    private static final String URL="https://github.com/AndyShaman/BYDMate/releases/download/asr-gigaam-v4/sherpa-onnx-nemo-ctc-gigaam-v4-ru-en-int8.tar.bz2";
    private static final String SHA="6191bd6a3f666b4cdeb449d7629b08875de0aaf40afd512426fc27a31b3d064e";
    private static final String SPEAKER_ROOT = "vits-piper-ru_RU-irina-medium-int8";
    private static final String SPEAKER_URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/"
            + SPEAKER_ROOT + ".tar.bz2";
    private static final String SPEAKER_SHA = "b0000a509f7551a80742eed5c43b8eb03f469cb9f0a42f6feee96ce0da0ebab8";
    final File dir;
    private final Context context;
    VoiceModel(Context c) { context=c.getApplicationContext(); dir=new File(context.getFilesDir(),"voice-gigaam-v4"); }
    File file(String name){return new File(dir,name);}
    boolean ready(){return file("ready").isFile()&&file("model.int8.onnx").length()>0&&file("tokens.txt").length()>0&&file("silero_vad.onnx").length()>0;}
    void download(Consumer<String> progress) throws Exception {
        if(ready())return;
        File archive=new File(context.getCacheDir(),"voice-model.tar.bz2");
        File staging=new File(context.getFilesDir(),"voice-staging");
        archive.delete(); clean(staging); staging.mkdirs();
        if(context.getFilesDir().getUsableSpace()<450L*1024*1024)throw new IOException("Нужно 450 МБ свободного места");
        try {
            fetch(URL,archive,progress);
            progress.accept("Проверяю модель…");
            verify(archive, SHA);
            progress.accept("Распаковываю модель…");
            try(TarArchiveInputStream in=new TarArchiveInputStream(new BZip2CompressorInputStream(new BufferedInputStream(new FileInputStream(archive))))){
                TarArchiveEntry e;long total=0;
                while((e=in.getNextEntry())!=null){
                    String name=new File(e.getName()).getName();
                    if(!e.isFile()||(!name.equals("model.int8.onnx")&&!name.equals("tokens.txt")))continue;
                    if(new File(staging,name).exists())throw new IOException("Повторный файл модели");
                    try(OutputStream out=new FileOutputStream(new File(staging,name))){byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1){total+=n;if(total>400L*1024*1024)throw new IOException("Модель слишком большая");out.write(b,0,n);}}
                }
            }
            fetch("https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx",new File(staging,"silero_vad.onnx"),progress);
            for(String n:new String[]{"model.int8.onnx","tokens.txt","silero_vad.onnx"})if(new File(staging,n).length()==0)throw new IOException("Модель неполная");
            new File(staging,"ready").createNewFile();
            clean(dir);
            if(!staging.renameTo(dir))throw new IOException("Не удалось сохранить модель");
        } finally { archive.delete(); clean(staging); }
    }
    void downloadSpeaker(Consumer<String> progress) throws Exception {
        if (SongOfflineSpeaker.ready(context)) return;
        File destination = new File(context.getFilesDir(), "voice-tts");
        File staging = new File(context.getFilesDir(), "voice-tts-download");
        File archive = new File(context.getCacheDir(), "irina.tar.bz2");
        if (context.getFilesDir().getUsableSpace() < 80L * 1024 * 1024) {
            throw new IOException("Нужно 80 МБ свободного места");
        }
        clean(staging);
        if (!staging.mkdirs()) throw new IOException("Не удалось подготовить каталог голоса");
        try {
            fetch(SPEAKER_URL, archive, progress);
            verify(archive, SPEAKER_SHA);
            progress.accept("Устанавливаю русский голос…");
            String prefix = SPEAKER_ROOT + "/";
            long total = 0;
            try (TarArchiveInputStream in = new TarArchiveInputStream(
                    new BZip2CompressorInputStream(new BufferedInputStream(new FileInputStream(archive))))) {
                TarArchiveEntry entry;
                byte[] buffer = new byte[65536];
                while ((entry = in.getNextEntry()) != null) {
                    if (!entry.isFile() || entry.isSymbolicLink() || entry.isLink() || !entry.getName().startsWith(prefix)) continue;
                    String name = entry.getName().substring(prefix.length());
                    if (name.equals("ru_RU-irina-medium.onnx")) name = "model.onnx";
                    if (!name.equals("model.onnx") && !name.equals("tokens.txt")
                            && !name.equals("MODEL_CARD") && !name.startsWith("espeak-ng-data/")) continue;
                    File target = new File(staging, name);
                    if (!target.getCanonicalPath().startsWith(staging.getCanonicalPath() + File.separator)
                            || target.exists()) throw new IOException("Некорректный архив голоса");
                    File parent = target.getParentFile();
                    if (!parent.isDirectory() && !parent.mkdirs()) throw new IOException("Не удалось распаковать голос");
                    try (OutputStream out = new FileOutputStream(target)) {
                        int n;
                        while ((n = in.read(buffer)) != -1) {
                            if (Thread.currentThread().isInterrupted()) throw new IOException("Загрузка отменена");
                            total += n;
                            if (total > 60L * 1024 * 1024) throw new IOException("Архив голоса слишком большой");
                            out.write(buffer, 0, n);
                        }
                    }
                }
            }
            if (new File(staging, "model.onnx").length() == 0 || new File(staging, "tokens.txt").length() == 0
                    || !new File(staging, "espeak-ng-data").isDirectory()) throw new IOException("Архив голоса неполный");
            clean(destination);
            if (!staging.renameTo(destination)) throw new IOException("Не удалось сохранить голос");
        } finally {
            archive.delete();
            clean(staging);
        }
    }

    private static void verify(File archive, String expected) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream input = new FileInputStream(archive)) {
            byte[] buffer = new byte[65536];
            int n;
            while ((n = input.read(buffer)) != -1) digest.update(buffer, 0, n);
        }
        StringBuilder actual = new StringBuilder();
        for (byte value : digest.digest()) actual.append(String.format(java.util.Locale.ROOT, "%02x", value & 255));
        if (!expected.contentEquals(actual)) throw new IOException("Контрольная сумма модели не совпала");
    }

    private void fetch(String url,File target,Consumer<String> progress)throws IOException {
        OkHttpClient client=new OkHttpClient.Builder().connectTimeout(30,TimeUnit.SECONDS).readTimeout(60,TimeUnit.SECONDS).build();
        try(Response r=client.newCall(new Request.Builder().url(url).build()).execute()){
            if(!r.isSuccessful()||r.body()==null)throw new IOException("Загрузка: HTTP "+r.code());
            long size=r.body().contentLength(),count=0;int last=-1;
            try(InputStream in=r.body().byteStream();OutputStream out=new FileOutputStream(target)){
                byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1){
                    if(Thread.currentThread().isInterrupted())throw new IOException("Загрузка отменена");
                    count+=n;if(count>200L*1024*1024)throw new IOException("Файл слишком большой");out.write(b,0,n);
                    int pct=size>0?(int)(100*count/size):0;if(pct!=last){last=pct;progress.accept("Скачиваю "+target.getName()+": "+pct+"%");}
                }
            }
        }
    }
    private static void clean(File f){File[] children=f.listFiles();if(children!=null)for(File c:children)clean(c);f.delete();}
}
