package ru.logunov.bydsplit;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

final class DtcFirmwareReport {
    static DtcFirmware firmware(JSONObject row) {
        return DtcFirmware.parse(DtcProtocol.unhex(row.optString("software")));
    }

    static void compareAndRemember(JSONObject report, JSONObject baseline) throws JSONException {
        JSONArray rows = report.getJSONArray("results");
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            DtcFirmware current = firmware(row);
            if (current == null || current.version.isEmpty()) continue;
            String key = Integer.toString(row.getInt("address"));
            String software = row.getString("software");
            String old = baseline.optString(key);
            DtcFirmware previous = DtcFirmware.parse(DtcProtocol.unhex(old));
            String comparison = previous == null ? "first" : current.changedSince(previous) ? "changed" : "same";
            row.put("comparison", comparison);
            if ("changed".equals(comparison)) row.put("previousSoftware", old);
            if (previous == null || !current.version.equals(previous.version) || !current.date.isEmpty())
                baseline.put(key, software);
        }
    }

    static void useReportedNames(JSONObject firmware, JSONObject diagnostics) throws JSONException {
        JSONArray known = diagnostics.optJSONArray("results");
        if (known == null) return;
        JSONArray rows = firmware.getJSONArray("results");
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            if (!row.optBoolean("identified")) continue;
            for (int k = 0; k < known.length(); k++) {
                JSONObject candidate = known.getJSONObject(k);
                if (candidate.optInt("address") != row.optInt("address")) continue;
                String name = candidate.optString("name");
                if (!DtcEcuNames.ownName(DtcProtocol.unhex(name)).isEmpty()) row.put("name", name);
                break;
            }
        }
    }

    static String label(JSONObject row) {
        if (!row.optBoolean("identified"))
            return "skipped".equals(row.optString("outcome")) ? "Не проверен" : "Блок не подтвердил ответ";
        DtcFirmware current = firmware(row);
        if (current == null) {
            return "nrc".equals(row.optString("outcome"))
                    ? "Блок отклонил чтение версии" : "Версия не прочитана";
        }
        if (current.version.isEmpty()) return "Ответ без распознанной версии · " + current.raw;
        String value = "Версия " + current.version;
        if (!current.date.isEmpty()) value += " · " + current.date;
        switch (row.optString("comparison")) {
            case "first": return value + " · первое чтение";
            case "same": return value + " · без изменений";
            case "changed":
                DtcFirmware previous = DtcFirmware.parse(DtcProtocol.unhex(row.optString("previousSoftware")));
                return previous == null ? value + " · изменилось" : value + " · было " + previous.version
                        + (previous.date.isEmpty() ? "" : " (" + previous.date + ")");
            default: return value;
        }
    }

    static String text(JSONObject report) {
        StringBuilder result = new StringBuilder("BYD Split · прошивки блоков\n");
        if (report.optBoolean("demo")) result.append("ДЕМОНСТРАЦИЯ\n");
        result.append(new SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())
                .format(new Date(report.optLong("at")))).append('\n');
        JSONArray rows = report.optJSONArray("results");
        if (rows == null) return result.toString();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null) continue;
            result.append(String.format(Locale.ROOT, "\n0x%03X · ", row.optInt("address")))
                    .append(DtcReport.blockName(row).label).append('\n').append(label(row)).append('\n');
        }
        return result.toString();
    }
}
