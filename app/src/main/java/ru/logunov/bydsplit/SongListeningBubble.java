package ru.logunov.bydsplit;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.hardware.input.InputManager;
import android.os.Build;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;

/** A non-interactive indicator for a voice turn. Main thread only. */
final class SongListeningBubble {
    private final Context context;
    private final WindowManager manager;
    private View overlay;
    private PopupWindow popup;
    private TextView label;
    private String message;

    SongListeningBubble(Context context) {
        this.context = context;
        manager = context.getSystemService(WindowManager.class);
    }

    void show(String text) {
        message = text;
        if (label != null) label.setText(text);
        showIfNeeded();
    }

    void showIfNeeded() {
        if (message == null) return;
        if (overlay != null || (popup != null && popup.isShowing())) return;

        if (manager != null && Settings.canDrawOverlays(context)) {
            View bubble = createView(context);
            WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    PixelFormat.TRANSLUCENT);
            params.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            params.y = dp(context, 16);
            params.setTitle("BYD Split · Голосовой помощник");
            // Android 12+ uses window opacity to decide whether touches may pass through it.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                InputManager input = context.getSystemService(InputManager.class);
                if (input != null) params.alpha = Math.min(0.8f, input.getMaximumObscuringOpacityForTouch());
            }
            try {
                manager.addView(bubble, params);
                overlay = bubble;
                return;
            } catch (WindowManager.BadTokenException | SecurityException ignored) {
                // The permission can be revoked while the voice service is active.
            }
        }

        Activity activity = MainActivity.songBubbleHost();
        if (activity == null) return;
        View decor = activity.getWindow().getDecorView();
        if (!decor.isAttachedToWindow()) return;
        PopupWindow window = new PopupWindow(createView(activity), WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT, false);
        window.setTouchable(false);
        try {
            window.showAtLocation(decor, Gravity.TOP | Gravity.CENTER_HORIZONTAL, 0, dp(activity, 16));
            popup = window;
        } catch (WindowManager.BadTokenException ignored) {
            // The launcher window can disappear as the activity pauses.
        }
    }

    void hide() {
        message = null;
        label = null;
        if (overlay != null) {
            try {
                manager.removeViewImmediate(overlay);
            } catch (IllegalArgumentException ignored) {
                // The window manager already detached the indicator.
            }
            overlay = null;
        }
        hideLauncherPopup();
    }

    void hideLauncherPopup() {
        if (popup == null) return;
        popup.dismiss();
        popup = null;
        label = null;
    }

    private View createView(Context context) {
        LinearLayout bubble = new LinearLayout(context);
        bubble.setGravity(Gravity.CENTER_VERTICAL);
        bubble.setPadding(dp(context, 10), dp(context, 9), dp(context, 19), dp(context, 9));
        bubble.setBackground(rounded(context, 0xff172332, 32, 0xff539ee9));

        ImageView icon = new ImageView(context);
        icon.setImageResource(R.drawable.ic_song_panda);
        icon.setBackground(rounded(context, 0xff204b70, 23, 0));
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        bubble.addView(icon, new LinearLayout.LayoutParams(dp(context, 45), dp(context, 45)));

        label = new TextView(context);
        label.setText(message);
        label.setMaxLines(5);
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setMaxWidth(Math.min(dp(context, 450), Math.max(dp(context, 100), context.getResources().getDisplayMetrics().widthPixels - dp(context, 125))));
        label.setTextColor(Color.WHITE);
        label.setTextSize(21.25f);
        label.setTypeface(context.getResources().getFont(R.font.ui7_regular));
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        labelParams.setMarginStart(dp(context, 13));
        bubble.addView(label, labelParams);
        return bubble;
    }

    private static GradientDrawable rounded(Context context, int color, int radius, int stroke) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(context, radius));
        if (stroke != 0) background.setStroke(dp(context, 1), stroke);
        return background;
    }

    private static int dp(Context context, int size) {
        return Math.round(size * context.getResources().getDisplayMetrics().density);
    }
}
