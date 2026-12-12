package ru.logunov.bydsplit;

import android.os.IBinder;
import android.os.Parcel;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/** One owner-bound operation through this Song's stock vehicle controls. */
public final class SongBodyBridge {
    public static void main(String[] args) {
        try {
            HelperLifetime.limit(18000);
            Socket owner = HelperLifetime.attach(args);
            if (args.length != 5 || !("open".equals(args[1]) || "close".equals(args[1]))) {
                throw new IllegalArgumentException("Body command");
            }
            SongBodyControl.Target target = SongBodyControl.Target.valueOf(args[0]);
            SongBodyControl.Result result = SongBodyControl.Result.UNAVAILABLE;
            if (isSong()) {
                IBinder service = (IBinder) Class.forName("android.os.ServiceManager")
                        .getMethod("getService", String.class).invoke(null, "autoservice");
                if (service != null) {
                    result = SongBodyControl.run(new SongBodyControl.Port() {
                        public int read(int device, int feature) throws Exception {
                            return readValue(service, 5, device, feature);
                        }
                        public int write(int device, int feature, int value) throws Exception {
                            return ComfortCommandWriter.transact(service, 6, device, feature, value);
                        }
                        public float speed() throws Exception {
                            return Float.intBitsToFloat(readValue(service, 7, 1013, -1807745016));
                        }
                        public void pause() throws InterruptedException { Thread.sleep(340); }
                    }, target, "open".equals(args[1]));
                }
            }
            owner.getOutputStream().write((result.name() + "\n").getBytes(StandardCharsets.UTF_8));
            owner.getOutputStream().flush();
        } catch (Exception error) {
            android.util.Log.w("BYD_SONG_BODY", "Vehicle command unavailable: " + error.getClass().getSimpleName());
        } finally {
            HelperLifetime.exit();
        }
    }

    private static int readValue(IBinder service, int code, int device, int feature) throws Exception {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(service.getInterfaceDescriptor());
            data.writeInt(device);
            data.writeInt(feature);
            if (!service.transact(code, data, reply, 0) || reply.dataAvail() < 8 || reply.readInt() != 0) {
                throw new IllegalStateException("No valid position from autoservice");
            }
            return reply.readInt();
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private static boolean isSong() throws Exception {
        java.lang.reflect.Method get = Class.forName("android.os.SystemProperties").getMethod("get", String.class);
        return "161".equals(get.invoke(null, "persist.sys.AutoType"))
                && "DiLink5.0".equals(get.invoke(null, "ro.product.device"))
                && "CANFD".equals(get.invoke(null, "sys.car.protocol"));
    }
}
