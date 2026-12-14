package com.bambu.x1cmonitor;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;

public final class UiStyle {
    private static float density = 1.0f;

    public static void init(Context ctx) {
        density = ctx.getResources().getDisplayMetrics().density;
    }

    public static int dp(int v) {
        return Math.round(v * density);
    }

    public static GradientDrawable box(int fillColor, int strokeColor, int strokeDp, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(fillColor);
        if (strokeDp > 0) {
            d.setStroke(dp(strokeDp), strokeColor);
        }
        if (radiusDp > 0) {
            d.setCornerRadius(dp(radiusDp));
        }
        return d;
    }

    public static GradientDrawable dot(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        return d;
    }

    public static Drawable tabBg(boolean active) {
        GradientDrawable underline = new GradientDrawable();
        underline.setColor(active ? 0xFF00E676 : 0x00000000);
        GradientDrawable body = new GradientDrawable();
        body.setColor(active ? 0xFF102418 : 0xFF0D0D0D);
        LayerDrawable ld = new LayerDrawable(new Drawable[]{underline, body});
        ld.setLayerInset(1, 0, 0, 0, dp(3));
        return ld;
    }
}
