package ru.logunov.bydsplit;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.widget.TextView;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Exercises the DiLink window and focus lifecycle with simulated recognition of harmless phrases. */
public final class SongListeningSmokeInstrumentation extends Instrumentation {
    private static final String TITLE = "BYD Split · Голосовой помощник";
    private static final String IDLE = "Слушаю обращение «Сон»";

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            Intent launch = new Intent(getTargetContext(), MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivitySync(launch);
            Field current = field(SongVoiceService.class, "current");
            SongVoiceService service = null;
            long initDeadline = SystemClock.elapsedRealtime() + 12000;
            while (SystemClock.elapsedRealtime() < initDeadline) {
                service = (SongVoiceService) current.get(null);
                if (service != null && SongVoiceService.status.equals(IDLE)) break;
                SystemClock.sleep(100);
            }
            check(service != null && SongVoiceService.status.equals(IDLE), "Capture not ready");
            Method heard = SongVoiceService.class.getDeclaredMethod("heard", String.class);
            heard.setAccessible(true);
            Field microphoneGeneration = field(SongVoiceService.class, "microphoneGeneration");
            Field focus = field(SongVoiceService.class, "focus");
            Field indicator = field(SongVoiceService.class, "listeningBubble");
            Field label = field(SongListeningBubble.class, "label");
            SongVoiceService listeningService = service;
            AudioManager audio = getTargetContext().getSystemService(AudioManager.class);
            int originalVolume = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
            boolean checkVolume = audio.isMusicActive() && originalVolume > 1;
            runOnMainSync(() -> {
                try {
                    // Ignore cabin sounds so they cannot race the assertions.
                    microphoneGeneration.setLong(listeningService, microphoneGeneration.getLong(listeningService) + 1);
                    heard.invoke(listeningService, "Сунь");
                } catch (ReflectiveOperationException error) {
                    throw new IllegalStateException(error);
                }
            });
            Object bubble = indicator.get(service);
            check(windowVisible(), "Window missing after wake");
            check("Слушаю команду".contentEquals(((TextView) label.get(bubble)).getText()), "Listening text missing");
            check(focus.get(service) != null, "Ducking not requested during listening");
            SystemClock.sleep(350);
            int listeningVolume = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
            if (checkVolume) check(listeningVolume < originalVolume, "Music volume did not drop while listening");
            SystemClock.sleep(5100);
            check(!windowVisible() && focus.get(service) == null, "Bubble or audio focus stuck after timeout");
            check(SongVoiceService.status.equals(IDLE), "Unexpected status after timeout");
            if (checkVolume) check(audio.getStreamVolume(AudioManager.STREAM_MUSIC) == originalVolume, "Music volume stuck after timeout");

            runOnMainSync(() -> {
                try {
                    heard.invoke(listeningService, "Song");
                    Object request = focus.get(listeningService);
                    TextView listeningLabel = (TextView) label.get(bubble);
                    heard.invoke(listeningService, "отмена");
                    check(request != null && request == focus.get(listeningService), "Audio focus reset during command");
                    check(listeningLabel == label.get(bubble), "Processing replaced the indicator window");
                    check("Выполняю…".contentEquals(listeningLabel.getText()), "Processing text missing");
                } catch (ReflectiveOperationException error) {
                    throw new IllegalStateException(error);
                }
            });
            TextView sharedLabel = (TextView) label.get(bubble);
            long answerDeadline = SystemClock.elapsedRealtime() + 3500;
            while (SystemClock.elapsedRealtime() < answerDeadline && !"Отменено".contentEquals(sharedLabel.getText())) {
                SystemClock.sleep(60);
            }
            check("Отменено".contentEquals(sharedLabel.getText()) && sharedLabel == label.get(bubble), "Result not shown in the same bubble");
            check(windowVisible(), "Result window missing");
            long idleDeadline = SystemClock.elapsedRealtime() + 12000;
            while (SystemClock.elapsedRealtime() < idleDeadline && !SongVoiceService.status.equals(IDLE)) {
                SystemClock.sleep(100);
            }
            check(SongVoiceService.status.equals(IDLE) && focus.get(service) == null, "Command still holds audio focus");
            if (checkVolume) check(audio.getStreamVolume(AudioManager.STREAM_MUSIC) == originalVolume, "Music volume stuck after command");
            SystemClock.sleep(5400);
            check(!windowVisible(), "Result window stuck");
            check(SongOfflineSpeaker.ready(getTargetContext()), "Offline speaker not ready after test");
            result.putString("result", "PASS: same DiLink bubble for listening, execution and result; timeout; ducking acquired and released");
            result.putString("music_volume", checkVolume
                    ? originalVolume + " → " + listeningVolume + " → " + audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                    : "No active music above the minimum during test");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable failure) {
            result.putString("error", failure.toString());
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private boolean windowVisible() throws Exception {
        try (ParcelFileDescriptor.AutoCloseInputStream input = new ParcelFileDescriptor.AutoCloseInputStream(
                getUiAutomation().executeShellCommand("dumpsys window windows"))) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) != -1) output.write(buffer, 0, read);
            return output.toString("UTF-8").contains(TITLE);
        }
    }

    private static Field field(Class<?> type, String name) throws ReflectiveOperationException {
        Field value = type.getDeclaredField(name);
        value.setAccessible(true);
        return value;
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
