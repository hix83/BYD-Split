package ru.logunov.bydsplit;

import android.content.*;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.util.DisplayMetrics;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.text.SimpleDateFormat;
import java.util.*;

/** Manual diagnostics and explicit erase, with optional delivery of completed reports. */
final class DtcScanView extends LinearLayout {
    private final DtcScanController controller;
    private final TextView status;
    private final Button scan,cancel,copy,send,configure,inventory,firmwareTab,errorsTab,checkFirmware,eraseAll;
    private final TextView eraseHint;
    private final TextView inventoryStatus;
    private final TextView telegramStatus;
    private final TelegramBotController telegram;
    private final Runnable telegramChanged=this::update;
    private Dialog popup;
    private final ProgressBar progress;
    private final ScrollView scroll;
    private final LinearLayout results;
    private boolean showFirmware;
    private final Runnable changed=this::update;
    private JSONObject renderedReport;
    private int[] renderedEligible;
    private boolean renderedFirmware, renderedRunning;

    static Dialog show(Activity activity) {
        Dialog dialog = new Dialog(activity, ThemePalette.dialogTheme(activity));
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCanceledOnTouchOutside(false);
        dialog.setContentView(new DtcScanView(activity, dialog::dismiss));
        Window window = dialog.getWindow();
        window.setBackgroundDrawableResource(android.R.color.transparent);
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        window.setDimAmount(.55f);
        window.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION);
        dialog.show();
        int width, height;
        if (Build.VERSION.SDK_INT >= 30) {
            android.graphics.Rect bounds = activity.getWindowManager().getCurrentWindowMetrics().getBounds();
            width = bounds.width();
            height = bounds.height();
        } else {
            DisplayMetrics metrics = new DisplayMetrics();
            activity.getWindowManager().getDefaultDisplay().getRealMetrics(metrics);
            width = metrics.widthPixels;
            height = metrics.heightPixels;
        }
        window.setGravity(Gravity.CENTER);
        double scale = Math.sqrt(0.95);
        window.setLayout((int) Math.round(width * scale), (int) Math.round(height * scale));
        window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        return dialog;
    }

    private DtcScanView(Context context, Runnable dismiss) {
        super(context);
        controller = DtcScanController.get(context);
        telegram = TelegramBotController.get(context);
        setOrientation(VERTICAL);
        setPadding(dp(20), dp(14), dp(20), dp(14));
        setBackground(shape(context, ThemePalette.color(context, 0xff191f27, 0xfff4f6f8), 20));
        setClipToOutline(true);

        LinearLayout header = buttonRow();
        TextView title = heading("Диагностика", 24);
        header.addView(title, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));
        Button close = button(context, "Закрыть", false);
        close.setOnClickListener(v -> dismiss.run());
        header.addView(close, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        addView(header);

        LinearLayout tabs = buttonRow();
        errorsTab = action(tabs, "Ошибки", true, () -> selectTab(false), 1);
        firmwareTab = action(tabs, "Прошивки блоков", false, () -> selectTab(true), 1);
        addWithGap(this, tabs, 12);

        scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        LayoutParams scroller = new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1);
        scroller.topMargin = dp(14);
        addView(scroll, scroller);
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(VERTICAL);
        scroll.addView(content);

        LinearLayout tools = panel();
        content.addView(tools);
        boolean demo = AppPreferences.isDemoModeEnabled(context);
        LinearLayout reading = buttonRow();
        scan = action(reading, demo ? "Показать пример" : "Сканировать ошибки", true, controller::start, 1);
        checkFirmware = action(reading, demo ? "Показать пример" : "Читать версии", true, controller::scanFirmware, 1);
        ((LayoutParams) checkFirmware.getLayoutParams()).setMarginStart(0);
        inventory = action(reading, "Проверить все " + DtcProtocol.READ_ADDRESSES.length + " адресов списка",
                false, controller::scanAllAddresses, 1);
        cancel = action(reading, "Остановить", false, controller::cancel, 1);
        tools.addView(reading);
        inventoryStatus = secondary("", 13);
        addWithGap(tools, inventoryStatus, 8);
        status = text("", 14);
        addWithGap(tools, status, 8);
        progress = new ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal);
        LayoutParams progressLayout = new LayoutParams(LayoutParams.MATCH_PARENT, dp(5));
        progressLayout.topMargin = dp(8);
        tools.addView(progress, progressLayout);

        LinearLayout sharing = buttonRow();
        copy = action(sharing, "Копировать отчёт", false, () -> copyReport("Диагностика BYD Split",
                DtcReport.text(selectedReport())), 1);
        send = action(sharing, "Отправить в Telegram", false, () -> {
            if (telegram.store.connected()) telegram.send(this, selectedReport());
            else popup = IntegrationsSettingsView.show(context);
        }, 1);
        configure = action(sharing, "Интеграции", false, () -> popup = IntegrationsSettingsView.show(context), 1);
        eraseAll = action(sharing, "Стереть ошибки…", false, () -> {
            int[] targets = controller.eligible();
            if (targets.length == 0) update();
            else confirmErase(targets);
        }, 1);
        addWithGap(tools, sharing, 12);
        eraseHint = secondary("Для стирания нужна свежая проверка с прочитанными кодами.", 13);
        addWithGap(tools, eraseHint, 8);
        telegramStatus = secondary("", 13);
        addWithGap(tools, telegramStatus, 8);

        results = new LinearLayout(context);
        results.setOrientation(VERTICAL);
        addWithGap(content, results, 12);
    }

    private void selectTab(boolean firmware) {
        showFirmware = firmware;
        update();
        scroll.scrollTo(0, 0);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        controller.addListener(changed);
        telegram.addListener(telegramChanged);
    }

    @Override protected void onDetachedFromWindow() {
        controller.removeListener(changed);
        telegram.removeListener(telegramChanged);
        telegram.cancel(this);
        if (popup != null) popup.dismiss();
        popup = null;
        super.onDetachedFromWindow();
    }
    private void update() {
        boolean real = !AppPreferences.isDemoModeEnabled(getContext());
        errorsTab.setEnabled(!controller.running);
        firmwareTab.setEnabled(!controller.running);
        scan.setVisibility(showFirmware ? GONE : VISIBLE);
        checkFirmware.setVisibility(showFirmware ? VISIBLE : GONE);
        inventory.setVisibility(!showFirmware && real ? VISIBLE : GONE);
        inventoryStatus.setVisibility(real ? VISIBLE : GONE);
        int known = controller.confirmedAddressCount();
        inventoryStatus.setText(showFirmware ? "Чтение версий по " + DtcProtocol.READ_ADDRESSES.length + " адресам списка · до 3 минут" : known == 0
                ? "Первое чтение использует список BYDMate. Ответившие адреса сохранятся для следующих проверок."
                : "Обычная проверка · " + known + " ранее ответивших адресов. Охват ограничен списком BYDMate.");
        scan.setEnabled(!controller.running);
        checkFirmware.setEnabled(!controller.running);
        inventory.setEnabled(!controller.running);
        cancel.setVisibility(controller.running ? VISIBLE : GONE);
        progress.setVisibility(controller.running ? VISIBLE : GONE);
        progress.setMax(controller.total);
        progress.setProgress(controller.done);
        status.setText(controller.message.isEmpty()
                ? (real ? "Чтение в P · READY или зарядка при подтверждённой нулевой скорости" : "Демонстрационный режим")
                : controller.message);

        JSONObject report = selectedReport();
        copy.setEnabled(report != null);
        send.setEnabled(report != null && !controller.running && !telegram.busy);
        configure.setEnabled(!controller.running);
        telegramStatus.setText((real ? telegram.store.destination() : "Telegram · демонстрационный режим")
                + (telegram.status.isEmpty() ? "" : "\n" + telegram.status));

        int[] eligible = showFirmware ? new int[0] : controller.eligible();
        eraseAll.setVisibility(showFirmware ? GONE : VISIBLE);
        eraseAll.setEnabled(!controller.running && eligible.length > 0);
        eraseHint.setVisibility(!showFirmware && !controller.running && eligible.length == 0 ? VISIBLE : GONE);
        if (renderedReport == report && renderedFirmware == showFirmware && renderedRunning == controller.running
                && Arrays.equals(renderedEligible, eligible)) return;
        renderedReport = report;
        renderedFirmware = showFirmware;
        renderedRunning = controller.running;
        renderedEligible = eligible;
        errorsTab.setSelected(!showFirmware);
        firmwareTab.setSelected(showFirmware);
        style(errorsTab, !showFirmware);
        style(firmwareTab, showFirmware);
        results.removeAllViews();
        if (report == null) {
            LinearLayout empty = panel();
            empty.addView(secondary(showFirmware ? "Проверки прошивок пока нет." : "Отчётов об ошибках пока нет.", 15));
            results.addView(empty);
        } else if (showFirmware) {
            showFirmwareReport(report);
        } else {
            try {
                showErrorReport(report, eligible);
            } catch (JSONException error) {
                results.addView(text("Отчёт не удалось отобразить.", 14));
            }
        }
    }

    private void showErrorReport(JSONObject report, int[] eligible) throws JSONException {
        JSONArray blocks = report.getJSONArray("results");
        int answered = 0, now = 0, old = 0, pending = 0, unread = 0;
        for (int i = 0; i < blocks.length(); i++) {
            JSONObject block = blocks.getJSONObject(i);
            String outcome = block.optString("outcome");
            if (Arrays.asList("ok", "nrc", "truncated", "multiframe").contains(outcome)) answered++;
            byte[] list = DtcProtocol.unhex(block.optString("list"));
            if (DtcProtocol.count(DtcProtocol.unhex(block.optString("count"))) > 0
                    && (!"ok".equals(outcome) || list.length <= 3 || (list.length - 3) % 4 != 0)) unread++;
            for (DtcProtocol.Row row : DtcProtocol.rows(list)) {
                if ("NOW".equals(row.kind)) now++;
                else if ("OLD".equals(row.kind)) old++;
                else pending++;
            }
        }
        LinearLayout summary = reportSummary(report, "Ответили " + answered + " из " + blocks.length()
                + "  ·  Текущие " + now + "  ·  Ожидающие " + pending + "  ·  Сохранённые " + old);
        if (now + old + pending == 0) addWithGap(summary,
                secondary("В полученных списках отображаемых кодов не найдено. Это не проверка исправности всех систем.", 14), 6);
        if (unread > 0) addWithGap(summary,
                secondary("У " + unread + " блоков есть коды, но список прочитать полностью не удалось.", 14), 6);
        JSONObject erase = report.optJSONObject("lastErase");
        if (erase != null) addEraseResult(erase, report.optBoolean("demo"));
        addBlockSection(blocks, "Блоки с кодами", 0, eligible);
        addBlockSection(blocks, "Ответили без кодов", 1, eligible);
        addBlockSection(blocks, "Нет полного ответа", 2, eligible);
    }

    private void addEraseResult(JSONObject erase, boolean demo) throws JSONException {
        LinearLayout card = panel();
        card.addView(heading("Результат стирания · " + erase.optString("state"), 16));
        JSONArray items = erase.optJSONArray("erase");
        if (items != null) {
            for (int i = 0; i < items.length(); i++) {
                JSONObject row = items.getJSONObject(i);
                addWithGap(card, text(address(row.optInt("address")) + " · "
                        + row.optString("verdict", "Результат неизвестен"), 14), 6);
            }
        }
        String archived = demo ? "" : getContext().getSharedPreferences("dtc", 0).getString("before_clear_text", "");
        if (!archived.isEmpty()) {
            Button archive = button(getContext(), "Копировать отчёт до стирания", false);
            archive.setOnClickListener(v -> copyReport("До стирания · BYD Split", archived));
            addWithGap(card, archive, 10, LayoutParams.WRAP_CONTENT);
        }
        addWithGap(results, card, 12);
    }

    private void addBlockSection(JSONArray blocks, String label, int group, int[] eligible) throws JSONException {
        boolean started = false;
        for (int i = 0; i < blocks.length(); i++) {
            JSONObject block = blocks.getJSONObject(i);
            int count = DtcProtocol.count(DtcProtocol.unhex(block.optString("count")));
            int category = count > 0 ? 0 : count == 0 && "ok".equals(block.optString("outcome")) ? 1 : 2;
            if (category != group) continue;
            if (!started) {
                addSection(label);
                started = true;
            }
            addBlock(block, eligible);
        }
    }

    private void showFirmwareReport(JSONObject report) {
        JSONArray rows = report.optJSONArray("results");
        if (rows == null) return;
        int read = 0, changed = 0;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null) continue;
            DtcFirmware parsed = DtcFirmwareReport.firmware(row);
            if (parsed != null && !parsed.version.isEmpty()) read++;
            if ("changed".equals(row.optString("comparison"))) changed++;
        }
        reportSummary(report, "Версий прочитано " + read + " из " + rows.length() + "  ·  Изменились " + changed);
        addFirmwareSection(rows, "Изменились", "changed");
        addFirmwareSection(rows, "Прочитаны", "read");
        addFirmwareSection(rows, "Без версии", "unread");
    }

    private void addFirmwareSection(JSONArray rows, String title, String group) {
        boolean started = false;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null) continue;
            DtcFirmware version = DtcFirmwareReport.firmware(row);
            String category = "changed".equals(row.optString("comparison")) ? "changed"
                    : version != null && !version.version.isEmpty() ? "read" : "unread";
            if (!group.equals(category)) continue;
            if (!started) {
                addSection(title);
                started = true;
            }
            LinearLayout card = blockCard(row.optInt("address"), DtcReport.blockName(row), DtcFirmwareReport.label(row));
            addWithGap(results, card, 10);
        }
    }

    private void addSection(String label) {
        TextView title = heading(label, 18);
        title.setTextColor(ThemePalette.color(getContext(), 0xffa7d5fe, 0xff1d5790));
        addWithGap(results, title, 16);
    }

    private void addBlock(JSONObject block, int[] eligible) throws JSONException {
        int address = block.getInt("address");
        String outcome = block.optString("outcome");
        int count = DtcProtocol.count(DtcProtocol.unhex(block.optString("count")));
        String state;
        switch (outcome) {
            case "ok": state = count == 0 ? "Кодов нет" : count > 0 ? "Кодов по ответу: " + count : "Неполные данные"; break;
            case "skipped": state = "Не проверен"; break;
            case "no_answer":
            case "gw_timeout": state = "Нет ответа"; break;
            case "nrc": state = "Чтение отклонено блоком"; break;
            default: state = "Неполный ответ";
        }
        LinearLayout card = blockCard(address, DtcReport.blockName(block), state);
        if (block.optBoolean("staleAfterErase")) addWithGap(card,
                secondary("Показания до стирания: повторное чтение не подтверждено. Выполните новую проверку.", 13), 6);
        JSONObject descriptions = block.optJSONObject("descriptions");
        for (DtcProtocol.Row row : DtcProtocol.rows(DtcProtocol.unhex(block.optString("list")))) {
            View divider = new View(getContext());
            divider.setBackgroundColor(borderColor());
            LayoutParams dividerLayout = new LayoutParams(LayoutParams.MATCH_PARENT, dp(1));
            dividerLayout.topMargin = dp(10);
            card.addView(divider, dividerLayout);
            boolean current = "NOW".equals(row.kind);
            boolean pending = "PENDING".equals(row.kind);
            TextView code = heading(row.code + " · " + (current ? "Есть сейчас" : pending ? "Ожидающая" : "Сохранённая"), 17);
            code.setTextColor(current ? ThemePalette.color(getContext(), 0xffff9d94, 0xffae2929)
                    : pending ? ThemePalette.color(getContext(), 0xffffc779, 0xff8d5100) : mutedColor());
            addWithGap(card, code, 10);
            String occurrence = DtcReport.occurrence(block, row.code);
            if (!occurrence.isEmpty()) addWithGap(card, secondary(occurrence, 13), 4);
            JSONObject description = descriptions == null ? null : descriptions.optJSONObject(row.code);
            addWithGap(card, text(description == null ? "Расшифровка для этого блока не найдена."
                    : description.optString("text") + "\n" + description.optString("source",
                            description.optBoolean("exact") ? "Справочник модели BYD · EN" : "Справочник похожих моделей BYD · EN"), 14), 4);
        }
        for (int target : eligible) {
            if (target != address) continue;
            Button erase = button(getContext(), "Стереть ошибки этого блока…", false);
            erase.setContentDescription("Стереть ошибки блока " + address(address));
            erase.setEnabled(!controller.running);
            erase.setOnClickListener(v -> confirmErase(new int[]{address}));
            addWithGap(card, erase, 10, LayoutParams.WRAP_CONTENT);
            break;
        }
        addWithGap(results, card, 10);
    }

    private void confirmErase(int[] targets){
        if(targets.length==0)return;
        AlertDialog.Builder dialog=new AlertDialog.Builder(getContext(),ThemePalette.dark(getContext())?android.R.style.Theme_Material_Dialog_Alert:android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle(targets.length==1?String.format(Locale.ROOT,"Стереть ошибки блока 0x%03X?",targets[0]):"Стереть коды в "+targets.length+" блоках?")
            .setMessage("Для стирания нужен режим READY, селектор в P и нулевая скорость. В выбранных блоках будут удалены коды и стоп-кадры. При активной неисправности код может вернуться сразу. Перед стиранием сохранится исходный отчёт. После команды блоки будут перечитаны. Если планируете сервис, сначала отправьте отчёт себе.")
            .setNegativeButton("Отмена",null).setPositiveButton("Стереть и перепроверить",(d,w)->controller.erase(targets));
        if(telegram.store.connected())dialog.setNeutralButton("Сначала отправить отчёт",(d,w)->telegram.send(this,controller.displayedReport()));
        popup=dialog.show();
        GradientDrawable shape=new GradientDrawable();shape.setColor(ThemePalette.color(getContext(),0xff222b35,0xffe8eef5));shape.setCornerRadius(dp(18));
        popup.getWindow().setBackgroundDrawable(shape);
        popup.getWindow().getDecorView().setSystemUiVisibility(android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY|android.view.View.SYSTEM_UI_FLAG_FULLSCREEN|android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION);
        popup.getWindow().setLayout(Math.min(dp(760),getResources().getDisplayMetrics().widthPixels-dp(32)),android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
    }
    private JSONObject selectedReport() {
        return showFirmware ? controller.displayedFirmware() : controller.displayedReport();
    }
    private LinearLayout reportSummary(JSONObject report, String detail) {
        LinearLayout card = panel();
        String at = new SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(new Date(report.optLong("at")));
        card.addView(heading("Последний отчёт", 17));
        addWithGap(card, secondary((report.optBoolean("demo") ? "Демонстрация · " : "") + at, 13), 3);
        addWithGap(card, text(detail, 15), 6);
        results.addView(card);
        return card;
    }

    private LinearLayout blockCard(int address, DtcEcuNames.Name name, String detail) {
        LinearLayout card = panel();
        card.setTag(address);
        card.addView(heading(name.label + " · " + address(address), 17));
        addWithGap(card, text(detail, 15), 4);
        addWithGap(card, secondary(name.source, 12), 3);
        return card;
    }

    private static String address(int value) {
        return String.format(Locale.ROOT, "0x%03X", value);
    }

    private void copyReport(String label, String value) {
        ClipboardManager clipboard = getContext().getSystemService(ClipboardManager.class);
        if (clipboard != null) clipboard.setPrimaryClip(ClipData.newPlainText(label, value));
    }

    private LinearLayout panel() {
        Context context = getContext();
        GradientDrawable bg = shape(context, ThemePalette.color(context, 0xff252f3a, 0xffffffff), 14);
        bg.setStroke(dp(1), borderColor());
        LinearLayout panel = new LinearLayout(context);
        panel.setOrientation(VERTICAL);
        panel.setPadding(dp(14), dp(12), dp(14), dp(12));
        panel.setBackground(bg);
        return panel;
    }

    private LinearLayout buttonRow() {
        LinearLayout row = new LinearLayout(getContext());
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private Button action(LinearLayout row, String label, boolean primary, Runnable click, float weight) {
        Button button = button(getContext(), label, primary);
        button.setOnClickListener(v -> click.run());
        LayoutParams layout = new LayoutParams(0, LayoutParams.WRAP_CONTENT, weight);
        if (row.getChildCount() > 0) layout.setMarginStart(dp(10));
        row.addView(button, layout);
        return button;
    }

    private void addWithGap(LinearLayout target, View child, int gap) {
        addWithGap(target, child, gap, LayoutParams.MATCH_PARENT);
    }

    private void addWithGap(LinearLayout target, View child, int gap, int width) {
        LayoutParams layout = new LayoutParams(width, LayoutParams.WRAP_CONTENT);
        layout.topMargin = dp(gap);
        target.addView(child, layout);
    }

    private TextView heading(String value, int size) {
        TextView title = text(value, size);
        title.setTypeface(null, Typeface.BOLD);
        return title;
    }

    private TextView secondary(String value, int size) {
        TextView line = text(value, size);
        line.setTextColor(mutedColor());
        return line;
    }

    private TextView text(String value, int size) {
        TextView line = new TextView(getContext());
        line.setText(value);
        line.setTextSize(size);
        line.setTextColor(ThemePalette.color(getContext(), 0xffe4edf7, 0xff1d2c3e));
        return line;
    }

    private int borderColor() {
        return ThemePalette.color(getContext(), 0xff384759, 0xffd6e0ea);
    }

    private int mutedColor() {
        return ThemePalette.color(getContext(), 0xffaebed1, 0xff51647a);
    }

    static Button button(Context context, String label, boolean primary) {
        Button button = new Button(context);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(15);
        button.setMinHeight(dp(context, 48));
        button.setMinimumHeight(dp(context, 48));
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setPadding(dp(context, 12), dp(context, 7), dp(context, 12), dp(context, 7));
        button.setStateListAnimator(null);
        style(button, primary);
        return button;
    }

    private static void style(Button button, boolean primary) {
        Context context = button.getContext();
        int[][] states = {new int[]{-android.R.attr.state_enabled}, new int[0]};
        int fill = primary ? ThemePalette.color(context, 0xff225778, 0xff17629e)
                : ThemePalette.color(context, 0xff354456, 0xffe0e9f3);
        int disabled = ThemePalette.color(context, 0xff2a3441, 0xffe9edf2);
        GradientDrawable bg = shape(context, fill, 10);
        bg.setColor(new ColorStateList(states, new int[]{disabled, fill}));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x307699ba), bg, null));
        int foreground = primary ? 0xfff2f8ff : ThemePalette.color(context, 0xffdbeaff, 0xff164775);
        button.setTextColor(new ColorStateList(states, new int[]{
                ThemePalette.color(context, 0xffa1afbd, 0xff677788), foreground}));
    }

    private static GradientDrawable shape(Context context, int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(context, radius));
        return shape;
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private int dp(int value) {
        return dp(getContext(), value);
    }
}
