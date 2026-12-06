package com.pulset.app;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/**
 * Manages Sleep Timer presets, live countdown badge formatting, and the Dark
 * OLED (#141419) bottom sheet opened from Now Playing.
 */
final class SleepTimerManager {

    static final long FADE_WINDOW_MS = 5000L;
    static final int SHEET_BG = 0xFF141419;
    static final int[] PRESET_MINUTES = {15, 30, 45, 60};

    private SleepTimerManager() { }

    static String formatCountdown(long endAt) {
        if (endAt == -1L) return "End of current track";
        if (endAt <= 0L) return "Off";
        long remMs = Math.max(0L, endAt - System.currentTimeMillis());
        long totalSec = (remMs + 999L) / 1000L;
        long hrs = totalSec / 3600L;
        long mins = (totalSec % 3600L) / 60L;
        long secs = totalSec % 60L;
        if (hrs > 0L) {
            return String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs);
        }
        return String.format(Locale.US, "%02d:%02d", mins, secs);
    }

    static boolean isActive(long endAt) {
        return endAt == -1L || endAt > System.currentTimeMillis();
    }

    static LinearLayout buildSheetContent(final Activity host,
                                            final PlayerService service,
                                            final int accent,
                                            final Runnable onChanged,
                                            final Runnable onDismiss) {
        final float d = host.getResources().getDisplayMetrics().density;
        LinearLayout panel = SheetKit.panel(host);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadii(new float[]{
                24 * d, 24 * d, 24 * d, 24 * d, 0, 0, 0, 0});
        bg.setColor(SHEET_BG);
        panel.setBackground(bg);
        panel.setPadding(Math.round(16 * d), 0, Math.round(16 * d), Math.round(14 * d));

        // Title + live countdown badge row
        LinearLayout titleRow = new LinearLayout(host);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams trLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        trLp.topMargin = Math.round(4 * d);
        trLp.bottomMargin = Math.round(14 * d);
        titleRow.setLayoutParams(trLp);

        TextView title = new TextView(host);
        title.setText("Sleep timer");
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(18f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        titleRow.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView badge = new TextView(host);
        badge.setTextSize(11.5f);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setPadding(Math.round(10 * d), Math.round(4 * d),
                Math.round(10 * d), Math.round(4 * d));
        titleRow.addView(badge);
        panel.addView(titleRow);

        final Handler ticker = new Handler(Looper.getMainLooper());
        final Runnable updateBadge = new Runnable() {
            @Override public void run() {
                if (badge.getWindowToken() == null && badge.getParent() == null) return;
                long endAt = service != null ? service.sleepEndAt() : 0L;
                boolean on = isActive(endAt);
                badge.setText(on ? formatCountdown(endAt) : "Off");
                badge.setTextColor(on ? accent : 0xFF8E8E98);
                GradientDrawable bb = new GradientDrawable();
                bb.setCornerRadius(999 * d);
                bb.setColor(on ? ((accent & 0x00FFFFFF) | 0x26000000) : 0xFF1F1F26);
                badge.setBackground(bb);
                if (on && endAt > 0L) {
                    ticker.postDelayed(this, 1000L);
                }
            }
        };

        // 4 preset chips: 15 min, 30 min, 45 min, 60 min
        LinearLayout grid = new LinearLayout(host);
        grid.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        glp.bottomMargin = Math.round(10 * d);
        grid.setLayoutParams(glp);

        long currentEnd = service != null ? service.sleepEndAt() : 0L;
        for (final int m : PRESET_MINUTES) {
            TextView chip = new TextView(host);
            chip.setText(m + " min");
            chip.setTextSize(13f);
            chip.setTypeface(Typeface.DEFAULT_BOLD);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(0, Math.round(12 * d), 0, Math.round(12 * d));
            chip.setTextColor(0xFFFFFFFF);
            GradientDrawable cb = new GradientDrawable();
            cb.setCornerRadius(14 * d);
            cb.setColor(0xFF1E1E26);
            cb.setStroke(Math.max(1, Math.round(d)), 0x1EFFFFFF);
            chip.setBackground(cb);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            clp.setMargins(Math.round(3 * d), 0, Math.round(3 * d), 0);
            chip.setOnClickListener(v -> {
                if (service != null) service.setSleepTimer(m);
                if (onChanged != null) onChanged.run();
                if (onDismiss != null) onDismiss.run();
            });
            grid.addView(chip, clp);
        }
        panel.addView(grid);

        // End of current track
        boolean endTrackActive = currentEnd == -1L;
        panel.addView(optionRow(host, "End of current track", endTrackActive, accent, () -> {
            if (service != null) service.setSleepAfterTrack(true);
            if (onChanged != null) onChanged.run();
            if (onDismiss != null) onDismiss.run();
        }));

        // Off
        boolean offActive = !isActive(currentEnd);
        panel.addView(optionRow(host, "Off", offActive, accent, () -> {
            if (service != null) {
                service.setSleepTimer(0);
                service.setSleepAfterTrack(false);
            }
            if (onChanged != null) onChanged.run();
            if (onDismiss != null) onDismiss.run();
        }));

        updateBadge.run();
        panel.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) {
                ticker.removeCallbacks(updateBadge);
                ticker.post(updateBadge);
            }

            @Override public void onViewDetachedFromWindow(View v) {
                ticker.removeCallbacks(updateBadge);
            }
        });
        return panel;
    }

    private static TextView optionRow(Activity host, String label, boolean active,
                                      int accent, Runnable onClick) {
        float d = host.getResources().getDisplayMetrics().density;
        TextView row = new TextView(host);
        row.setText(label);
        row.setTextSize(14.5f);
        row.setTypeface(Typeface.DEFAULT_BOLD);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Math.round(16 * d), Math.round(14 * d),
                Math.round(16 * d), Math.round(14 * d));
        row.setTextColor(active ? accent : 0xFFFFFFFF);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(14 * d);
        bg.setColor(active ? ((accent & 0x00FFFFFF) | 0x22000000) : 0xFF1E1E26);
        bg.setStroke(Math.max(1, Math.round(d)),
                active ? ((accent & 0x00FFFFFF) | 0x66000000) : 0x1AFFFFFF);
        row.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Math.round(8 * d);
        row.setLayoutParams(lp);
        row.setOnClickListener(v -> onClick.run());
        return row;
    }

    static void tintButtonIcon(ImageView icon, boolean active, int accent, int inactiveColor) {
        if (icon == null) return;
        icon.setColorFilter(active ? accent : inactiveColor);
    }
}
