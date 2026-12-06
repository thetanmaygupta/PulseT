package com.pulset.app;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

/** Builds the liquid-glass bottom sheets (speed, sleep timer, equalizer, more, about). */
final class DialogFactory {

    private DialogFactory() {}

    private static int dp(Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    /** Glass-styled dialog base. */
    static AlertDialog glassDialog(Context ctx, View content) {
        AlertDialog.Builder b = new AlertDialog.Builder(ctx);
        ScrollView scroll = new ScrollView(ctx);
        scroll.setFillViewport(true);
        scroll.addView(content, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        b.setView(scroll);
        AlertDialog d = b.create();
        if (d.getWindow() != null) {
            d.getWindow().setBackgroundDrawable(glassBackground(ctx, 26));
            d.getWindow().setGravity(Gravity.BOTTOM);
            d.getWindow().setDimAmount(0.55f);
            d.getWindow().getAttributes().windowAnimations = android.R.style.Animation_Dialog;
        }
        return d;
    }

    static GradientDrawable glassBackground(Context ctx, float radiusDp) {
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0xE6212C44, 0xE6121A2E, 0xE60B1120});
        g.setCornerRadii(new float[]{
                dp(ctx, radiusDp), dp(ctx, radiusDp), dp(ctx, radiusDp), dp(ctx, radiusDp),
                dp(ctx, 6), dp(ctx, 6), dp(ctx, 6), dp(ctx, 6)});
        g.setStroke(dp(ctx, 1), 0x4DFFFFFF);
        return g;
    }

    static TextView header(Context ctx, String text) {
        TextView t = new TextView(ctx);
        t.setText(text);
        t.setTextColor(0xFFF4F7FF);
        t.setTextSize(17);
        t.setTypeface(Utils.font(ctx, Utils.JOST_MEDIUM));
        t.setGravity(Gravity.CENTER_HORIZONTAL);
        t.setPadding(0, dp(ctx, 20), 0, dp(ctx, 8));
        return t;
    }

    static TextView option(Context ctx, String text, boolean active, Runnable onClick) {
        TextView t = new TextView(ctx);
        t.setText(text);
        t.setTextSize(14.5f);
        t.setTextColor(active ? 0xFF6FE6FF : 0xFFF4F7FF);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(ctx, 18), dp(ctx, 12), dp(ctx, 18), dp(ctx, 12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(ctx, 14), dp(ctx, 3), dp(ctx, 14), dp(ctx, 3));
        t.setLayoutParams(lp);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(ctx, 16));
        if (active) {
            g.setColors(new int[]{0x4D7C6CFF, 0x4D35E0FF});
            g.setOrientation(GradientDrawable.Orientation.LEFT_RIGHT);
            g.setStroke(dp(ctx, 1), 0x9935E0FF);
        } else {
            g.setColor(0x14FFFFFF);
            g.setStroke(dp(ctx, 1), 0x2EFFFFFF);
        }
        t.setBackground(g);
        t.setOnClickListener(v -> onClick.run());
        return t;
    }

    static LinearLayout column(Context ctx) {
        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(ctx, 4), 0, dp(ctx, 4), dp(ctx, 16));
        return col;
    }

    static void addSeek(Context ctx, LinearLayout col, int max, int value,
                        String label, SeekBar.OnSeekBarChangeListener l) {
        TextView caption = new TextView(ctx);
        caption.setText(label);
        caption.setTextColor(0xFF9AA4B8);
        caption.setTextSize(12);
        caption.setGravity(Gravity.CENTER);
        caption.setPadding(0, dp(ctx, 10), 0, 0);
        col.addView(caption);
        SeekBar sb = new SeekBar(ctx);
        sb.setMax(max);
        sb.setProgress(value);
        sb.setOnSeekBarChangeListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(ctx, 16), 0, dp(ctx, 16), 0);
        col.addView(sb, lp);
    }

    static void addText(Context ctx, LinearLayout col, String text, float size, int color) {
        TextView t = new TextView(ctx);
        t.setText(text);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(ctx, 18), dp(ctx, 4), dp(ctx, 18), dp(ctx, 4));
        col.addView(t);
    }

    static View divider(Context ctx) {
        View v = new View(ctx);
        v.setBackgroundColor(0x1FFFFFFF);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 1));
        lp.setMargins(dp(ctx, 20), dp(ctx, 8), dp(ctx, 20), dp(ctx, 8));
        v.setLayoutParams(lp);
        return v;
    }
}
