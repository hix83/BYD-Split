package ru.logunov.bydsplit;

import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Locale;

/** F195 format adapted from BYDMate 4.5.0, PolyForm Noncommercial. See NOTICE. */
final class DtcFirmware {
    final String version;
    final String date;
    final String raw;

    private DtcFirmware(String version, String date, String raw) {
        this.version = version;
        this.date = date;
        this.raw = raw;
    }

    static DtcFirmware parse(byte[] answer) {
        if (answer == null || answer.length <= 3 || answer.length > 258
                || (answer[0] & 0xff) != 0x62 || (answer[1] & 0xff) != 0xf1
                || (answer[2] & 0xff) != 0x95) return null;
        byte[] data = Arrays.copyOfRange(answer, 3, answer.length);
        String raw = DtcProtocol.hex(data);
        int start = 0, end = data.length;
        while (start < end && padding(data[start])) start++;
        while (end > start && padding(data[end - 1])) end--;
        boolean printable = start < end;
        for (int i = start; i < end && printable; i++) printable = data[i] >= 32 && data[i] <= 126;
        if (printable) return new DtcFirmware(
                new String(data, start, end - start, StandardCharsets.US_ASCII), "", raw);
        if (data.length != 6 || start == end || (data[2] & 0xff) > 99)
            return new DtcFirmware("", "", raw);
        int number = ((data[0] & 0xff) << 8) | (data[1] & 0xff);
        String date = "";
        try {
            date = LocalDate.of(2000 + (data[2] & 0xff), data[3] & 0xff, data[4] & 0xff).toString();
        } catch (DateTimeException ignored) {
            // Some modules return a software version without a valid date.
        }
        return new DtcFirmware(String.format(Locale.ROOT, "%d.%02d.%02d",
                number / 10000, (number / 100) % 100, number % 100), date, raw);
    }

    private static boolean padding(byte value) { return value == 0 || value == 32; }

    boolean changedSince(DtcFirmware previous) {
        return !version.equals(previous.version)
                || !date.isEmpty() && !previous.date.isEmpty() && !date.equals(previous.date);
    }
}
