package ru.logunov.bydsplit;

/** Stock motor commands and independent position feedback verified on the Song L DiLink 5.0 SDK. */
final class SongBodyControl {
    private static final int BODY = 1001;
    private static final int SETTING = 1023;
    private static final int ALL_WINDOWS_ANTI_PINCH = 1222639667;
    private static final int ROOF_ONLINE = 1101004844;
    private static final int TAILGATE_EQUIPPED = 1074790427;

    enum Target {
        SHADE("Шторка открыта", "Шторка закрыта"), ROOF("Люк открыт", "Люк закрыт"),
        WINDOWS("Все окна открыты", "Все окна закрыты"), FRONT("Передние окна открыты", "Передние окна закрыты"),
        REAR("Задние окна открыты", "Задние окна закрыты"),
        DRIVER("Окно водителя открыто", "Окно водителя закрыто"),
        PASSENGER("Переднее пассажирское окно открыто", "Переднее пассажирское окно закрыто"),
        REAR_LEFT("Заднее левое окно открыто", "Заднее левое окно закрыто"),
        REAR_RIGHT("Заднее правое окно открыто", "Заднее правое окно закрыто"),
        TAILGATE("Багажник открыт", "Багажник закрыт");

        private final String opened;
        private final String closed;
        Target(String opened, String closed) { this.opened = opened; this.closed = closed; }
        String message(boolean open) { return open ? opened : closed; }
    }

    private enum Motor {
        DRIVER(BODY, 1125122104, 947912728, 100, 0), PASSENGER(BODY, 1125122107, 1267728400, 100, 0),
        REAR_LEFT(BODY, 1125122112, 947912736, 100, 0), REAR_RIGHT(BODY, 1125122115, 947912752, 100, 0),
        SHADE(BODY, 1125122060, 1101004816, 100, 0), ROOF(BODY, 1125122056, 1101004848, 1, 2),
        TAILGATE(SETTING, 1125122080, 1074790416, 1, 2);

        final int device, write, position, opened, closed;
        Motor(int device, int write, int position, int opened, int closed) {
            this.device = device;
            this.write = write;
            this.position = position;
            this.opened = opened;
            this.closed = closed;
        }
        boolean valid(int value) {
            return this == TAILGATE || this == ROOF ? value >= 1 && value <= 6 : value >= 0 && value <= 100;
        }
    }

    interface Port {
        int read(int device, int feature) throws Exception;
        int write(int device, int feature, int value) throws Exception;
        float speed() throws Exception;
        void pause() throws Exception;
    }

    enum Result { CONFIRMED, PARK_REQUIRED, UNAVAILABLE, REFUSED, UNCONFIRMED }

    static Result run(Port port, Target target, boolean open) {
        boolean sent = false;
        try {
            if (!supported(port, target)) return Result.UNAVAILABLE;
            Motor[] motors = motors(target);
            for (Motor motor : motors) {
                if (!motor.valid(port.read(BODY, motor.position))) return Result.UNAVAILABLE;
            }
            for (Motor motor : motors) {
                int current = port.read(BODY, motor.position);
                if (!motor.valid(current)) return sent ? Result.UNCONFIRMED : Result.UNAVAILABLE;
                if (current == (open ? motor.opened : motor.closed)) continue;
                if (!parked(port)) return sent ? Result.UNCONFIRMED : Result.PARK_REQUIRED;
                int command = open ? 1 : motor == Motor.TAILGATE ? 3 : 2;
                boolean priorWrite = sent;
                sent = true;
                if (port.write(motor.device, motor.write, command) < 0) {
                    return priorWrite ? Result.UNCONFIRMED : Result.REFUSED;
                }
            }
            for (int attempt = 0; attempt < 36; attempt++) {
                if (atTarget(port, motors, open)) {
                    if (!sent) return Result.CONFIRMED;
                    port.pause();
                    if (atTarget(port, motors, open)) return Result.CONFIRMED;
                }
                if (!sent) break;
                port.pause();
            }
            return Result.UNCONFIRMED;
        } catch (Exception error) {
            return sent ? Result.UNCONFIRMED : Result.UNAVAILABLE;
        }
    }

    private static boolean supported(Port port, Target target) throws Exception {
        switch (target) {
            case SHADE:
                return port.read(BODY, ROOF_ONLINE) == 1 && port.read(BODY, 1101004826) == 1;
            case ROOF:
                return port.read(BODY, ROOF_ONLINE) == 1 && port.read(BODY, 1101004824) == 1;
            case TAILGATE:
                return port.read(SETTING, TAILGATE_EQUIPPED) == 1 && port.read(BODY, 1074790428) == 1;
            default:
                return port.read(BODY, ALL_WINDOWS_ANTI_PINCH) == 4;
        }
    }

    private static boolean parked(Port port) throws Exception {
        return port.read(SETTING, 315621408) == 2 && port.speed() == 0.0f && port.read(1011, 555745336) == 1;
    }

    private static boolean atTarget(Port port, Motor[] motors, boolean open) throws Exception {
        for (Motor motor : motors) {
            if (port.read(BODY, motor.position) != (open ? motor.opened : motor.closed)) return false;
        }
        return true;
    }

    private static Motor[] motors(Target target) {
        switch (target) {
            case WINDOWS: return new Motor[]{Motor.DRIVER, Motor.PASSENGER, Motor.REAR_LEFT, Motor.REAR_RIGHT};
            case FRONT: return new Motor[]{Motor.DRIVER, Motor.PASSENGER};
            case REAR: return new Motor[]{Motor.REAR_LEFT, Motor.REAR_RIGHT};
            default: return new Motor[]{Motor.valueOf(target.name())};
        }
    }
}
