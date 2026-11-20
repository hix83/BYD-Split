package ru.logunov.bydsplit;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;
import android.view.MotionEvent;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.regex.Pattern;

final class ShellBridgeClient {
    private static final String TAG = "BYD_SPLIT_BRIDGE";
    private static final int FAST_INPUT_PORT = 37528;
    private static final String TOKEN = "d5c7a1429b68460e";
    private static final Pattern PACKAGE_NAME =
            Pattern.compile("[A-Za-z0-9._]+");
    private static final Pattern COMPONENT_NAME =
            Pattern.compile("[A-Za-z0-9._$/]+");

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final AtomicReference<String> latestMove = new AtomicReference<>();
    private final AtomicBoolean moveDrainScheduled = new AtomicBoolean();
    private final LocalAdbManager localAdb;
    private volatile boolean hostActive = true;
    private volatile int hostGeneration;
    interface LaunchAction { boolean launch(String component,String pkg,int display,java.util.function.BooleanSupplier allowed,Object owner); }
    private final LaunchAction launchAction;

    void setHostActive(boolean active) {
        if(hostActive!=active)hostGeneration++;
        hostActive = active;
        if (!active) localAdb.cancelEmbeddedLaunch(this);
    }

    ShellBridgeClient(Context context) { this(context,null); }
    ShellBridgeClient(Context context,LaunchAction action) {
        localAdb = LocalAdbManager.get(context);
        launchAction=action==null?localAdb::launchOnDisplay:action;
    }

    void bootstrap(boolean includeSteering, Consumer<Boolean> callback) {
        executor.execute(() -> callback.accept(
                localAdb.startHelpers(includeSteering)));
    }

    void restartHelpers(Consumer<Boolean> callback) {
        executor.execute(() -> callback.accept(
                localAdb.startHelpers(true)));
    }

    void restartInput(Consumer<Boolean> callback) {
        executor.execute(() -> callback.accept(
                localAdb.startHelpers(false)));
    }

    void captureNextSteeringKey(Consumer<Boolean> callback) {
        executor.execute(() -> callback.accept(sendCommand(
                "BYD_STEERING_CAPTURE_V1 " + TOKEN, 37530)));
    }

    void cancelSteeringKeyCapture(Consumer<Boolean> callback) {
        executor.execute(() -> callback.accept(sendCommand(
                "BYD_STEERING_CAPTURE_CANCEL_V1 " + TOKEN, 37530)));
    }

    void close() {
        setHostActive(false);
        executor.shutdownNow();
    }

    void launchOnDisplay(String componentName, int displayId,
                         Consumer<Boolean> callback) {
        if (!COMPONENT_NAME.matcher(componentName).matches()
                || componentName.indexOf('/') <= 0
                || displayId < 1 || displayId > 999) {
            callback.accept(false);
            return;
        }
        final int requestedGeneration=hostGeneration;
        java.util.function.BooleanSupplier allowed=()->hostActive&&hostGeneration==requestedGeneration;
        executor.execute(() -> {
            if (!allowed.getAsBoolean()) { callback.accept(false); return; }
            int separator = componentName.indexOf('/');
            String packageName = componentName.substring(0, separator);
            boolean success = launchAction.launch(
                    componentName, packageName, displayId, allowed, this);
            if (!success && allowed.getAsBoolean()) {
                SystemClock.sleep(250);
                if(allowed.getAsBoolean())success = launchAction.launch(
                        componentName, packageName, displayId, allowed, this);
            }
            callback.accept(success && allowed.getAsBoolean());
        });
    }

    void restoreOnDisplay(String component,int displayId,Consumer<Boolean> callback){
        // Use the same restore-first path and bounded reconnect retry as a dock tap.
        launchOnDisplay(component,displayId,callback);
    }

    void handoffDisplay(int displayId,java.util.function.BooleanSupplier needed,Consumer<Boolean> callback){
        executor.execute(()->{if(needed.getAsBoolean())callback.accept(localAdb.handoffDisplay(displayId));});
    }

    void closeApp(String packageName, int displayId,
                  Consumer<Boolean> callback) {
        if (!PACKAGE_NAME.matcher(packageName).matches()
                || displayId < 1 || displayId > 999) {
            callback.accept(false);
            return;
        }
        executor.execute(() -> callback.accept(
                localAdb.closeApp(packageName, displayId)));
    }

    void injectBack(int displayId) {
        if (displayId < 1 || displayId > 999) {
            return;
        }
        executor.execute(() -> localAdb.injectBack(displayId));
    }

    void injectSingleFingerMotion(int displayId, int action, int x, int y) {
        if (displayId < 1 || displayId > 999
                || (action != MotionEvent.ACTION_DOWN
                && action != MotionEvent.ACTION_MOVE
                && action != MotionEvent.ACTION_UP
                && action != MotionEvent.ACTION_CANCEL)) {
            return;
        }
        String command = "BYD_FAST_MULTI_V1 " + TOKEN + " " + displayId
                + " " + action + " 0 1 0 "
                + Math.max(0, x) + " " + Math.max(0, y);
        executor.execute(() -> sendCommand(command, FAST_INPUT_PORT));
    }

    void injectMotionEvent(int displayId, MotionEvent event) {
        if (displayId < 1 || displayId > 999
                || event.getPointerCount() < 1 || event.getPointerCount() > 10) {
            return;
        }
        StringBuilder command = new StringBuilder("BYD_FAST_MULTI_V1 ")
                .append(TOKEN).append(' ')
                .append(displayId).append(' ')
                .append(event.getActionMasked()).append(' ')
                .append(event.getActionIndex()).append(' ')
                .append(event.getPointerCount());
        for (int index = 0; index < event.getPointerCount(); index++) {
            command.append(' ').append(event.getPointerId(index))
                    .append(' ').append(Math.max(0, Math.round(event.getX(index))))
                    .append(' ').append(Math.max(0, Math.round(event.getY(index))));
        }
        String encoded = command.toString();
        if (event.getActionMasked() != MotionEvent.ACTION_MOVE) {
            executor.execute(() -> sendCommand(encoded, FAST_INPUT_PORT));
            return;
        }
        latestMove.set(encoded);
        if (moveDrainScheduled.compareAndSet(false, true)) {
            executor.execute(this::drainLatestMoves);
        }
    }

    private void drainLatestMoves() {
        try {
            String command;
            while ((command = latestMove.getAndSet(null)) != null) {
                sendCommand(command, FAST_INPUT_PORT);
            }
        } finally {
            moveDrainScheduled.set(false);
            if (latestMove.get() != null
                    && moveDrainScheduled.compareAndSet(false, true)) {
                executor.execute(this::drainLatestMoves);
            }
        }
    }

    private boolean sendCommand(String command, int port) {
        if(!hostActive)return false;
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(
                    InetAddress.getByName("127.0.0.1"), port), 800);
            socket.setSoTimeout(3000);

            BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(
                    socket.getOutputStream(), StandardCharsets.UTF_8));
            writer.write(command);
            writer.newLine();
            writer.flush();

            BufferedReader reader = new BufferedReader(new InputStreamReader(
                    socket.getInputStream(), StandardCharsets.UTF_8));
            String response = reader.readLine();
            boolean success = "OK".equals(response);
            if (!success) {
                Log.e(TAG, "Bridge response: " + response);
            }
            return success;
        } catch (Exception error) {
            Log.e(TAG, "Bridge unavailable", error);
            return false;
        }
    }
}
