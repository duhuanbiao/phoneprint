package com.phoneprint.app.util;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Toast;

import com.phoneprint.app.R;

public final class Ui {

    private Ui() {
    }

    public static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    public static GradientDrawable round(Context context, int color, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(color);
        d.setCornerRadius(dp(context, radiusDp));
        return d;
    }

    public static GradientDrawable roundStroke(Context context, int color, float radiusDp,
                                               int strokeColor, float strokeDp) {
        GradientDrawable d = round(context, color, radiusDp);
        d.setStroke(Math.max(1, dp(context, strokeDp)), strokeColor);
        return d;
    }

    public static void toast(Context context, String message) {
        if (context == null || message == null) return;
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show();
    }

    public static Dialog dialog(Context context, int layoutRes) {
        Dialog dialog = new Dialog(context, R.style.DialogTheme);
        dialog.setContentView(layoutRes);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams lp = window.getAttributes();
            lp.dimAmount = 0.45f;
            lp.width = (int) (screenWidth(context) * 0.94f);
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            window.setAttributes(lp);
            window.setLayout(lp.width, WindowManager.LayoutParams.WRAP_CONTENT);
        }
        return dialog;
    }

    public static int screenWidth(Context context) {
        DisplayMetrics dm = context.getResources().getDisplayMetrics();
        return dm.widthPixels;
    }

    public static int screenHeight(Context context) {
        DisplayMetrics dm = context.getResources().getDisplayMetrics();
        return dm.heightPixels;
    }

    public static void lightStatusBar(Activity activity) {
        if (Build.VERSION.SDK_INT >= 23) {
            View decor = activity.getWindow().getDecorView();
            int flags = decor.getSystemUiVisibility();
            flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= 26) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
            decor.setSystemUiVisibility(flags);
        }
        activity.getWindow().setStatusBarColor(activity.getResources().getColor(R.color.paper));
        activity.getWindow().setNavigationBarColor(activity.getResources().getColor(R.color.paper));
    }

    public static void setSelectedSegment(android.widget.TextView view, boolean selected, Context context) {
        if (view == null) return;
        view.setBackgroundResource(selected ? R.drawable.bg_segment_on : R.drawable.bg_segment);
        view.setTextColor(selected ? context.getResources().getColor(R.color.accent)
                : context.getResources().getColor(R.color.ink2));
    }

    public static void setDot(android.view.View dot, boolean online) {
        if (dot == null) return;
        dot.setBackgroundResource(R.drawable.bg_dot);
        if (Build.VERSION.SDK_INT >= 21) {
            dot.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                    online ? Color.parseColor("#3E7A5C") : Color.parseColor("#B3AEA5")));
        }
    }
}
