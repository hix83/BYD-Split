package ru.logunov.bydsplit;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class SongBodyControlTest {
    private static final int LF = 947912728;
    private static final int RF = 1267728400;
    private static final int LR = 947912736;
    private static final int RR = 947912752;

    private static final class FakeCar implements SongBodyControl.Port {
        final Map<Integer,Integer> readings = new HashMap<>(Map.ofEntries(
                Map.entry(LF, 0), Map.entry(RF, 0), Map.entry(LR, 0), Map.entry(RR, 0),
                Map.entry(1222639667, 4), Map.entry(555745336, 1), Map.entry(315621408, 2),
                Map.entry(1074790427, 1), Map.entry(1074790428, 1), Map.entry(1074790416, 1),
                Map.entry(1101004844, 1), Map.entry(1101004824, 1), Map.entry(1101004848, 2)));
        final List<String> writes = new ArrayList<>();
        float speed;
        boolean updatePosition = true;
        public int read(int device, int feature) { return readings.getOrDefault(feature, -10011); }
        public int write(int device, int feature, int value) {
            writes.add(device + ":" + feature + ":" + value);
            if (updatePosition) {
                if (feature == 1125122104) readings.put(LF, value == 1 ? 100 : 0);
                if (feature == 1125122107) readings.put(RF, value == 1 ? 100 : 0);
                if (feature == 1125122080) readings.put(1074790416, value == 1 ? 1 : 2);
                if (feature == 1125122056) readings.put(1101004848, value);
            }
            return 0;
        }
        public float speed() { return speed; }
        public void pause() { }
    }

    public static void main(String[] args) {
        FakeCar car = new FakeCar();
        check(SongBodyControl.run(car, SongBodyControl.Target.WINDOWS, false) == SongBodyControl.Result.CONFIRMED);
        check(car.writes.isEmpty());
        car.speed = .1f;
        check(SongBodyControl.run(car, SongBodyControl.Target.DRIVER, true) == SongBodyControl.Result.PARK_REQUIRED);
        check(car.writes.isEmpty());
        car.speed = 0;
        car.readings.remove(RR);
        check(SongBodyControl.run(car, SongBodyControl.Target.WINDOWS, true) == SongBodyControl.Result.UNAVAILABLE);
        check(car.writes.isEmpty());
        check(SongBodyControl.run(car, SongBodyControl.Target.FRONT, true) == SongBodyControl.Result.CONFIRMED);
        check(car.writes.equals(List.of("1001:1125122104:1", "1001:1125122107:1")));
        car.writes.clear();
        check(SongBodyControl.run(car, SongBodyControl.Target.TAILGATE, false) == SongBodyControl.Result.CONFIRMED);
        check(car.writes.equals(List.of("1023:1125122080:3")));
        car.writes.clear();
        car.updatePosition = false;
        check(SongBodyControl.run(car, SongBodyControl.Target.ROOF, true) == SongBodyControl.Result.UNCONFIRMED);
        check(car.writes.equals(List.of("1001:1125122056:1")));
        System.out.println("SongBodyControlTest PASS: known state, park gate, preflight, exact channels, readback and no retry");
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }
}
