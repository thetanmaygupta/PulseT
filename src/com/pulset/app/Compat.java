package com.pulset.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
import android.os.Build;

/**
 * Version-gated platform shims.
 *
 * Android 14 (API 34) throws SecurityException when an app registers a receiver
 * dynamically without saying whether it is exported:
 *
 *   "One of RECEIVER_EXPORTED or RECEIVER_NOT_EXPORTED should be specified when
 *    a receiver isn't being registered exclusively for system broadcasts"
 *
 * Every dynamic registration in PulseT goes through this class, so the flag can
 * never be forgotten at a call site.
 */
final class Compat {

    private Compat() { }

    /** For system broadcasts (headset unplugged, Bluetooth, media buttons). */
    static void registerExported(Context ctx, BroadcastReceiver r, IntentFilter filter) {
        if (Build.VERSION.SDK_INT >= 33) {
            ctx.registerReceiver(r, filter, Context.RECEIVER_EXPORTED);
        } else {
            ctx.registerReceiver(r, filter);
        }
    }

    /** For broadcasts the app sends to itself. Never visible to other apps. */
    static void registerNotExported(Context ctx, BroadcastReceiver r, IntentFilter filter) {
        if (Build.VERSION.SDK_INT >= 33) {
            ctx.registerReceiver(r, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            ctx.registerReceiver(r, filter);
        }
    }

    /**
     * Sends an app-internal broadcast. The explicit package keeps the intent
     * from being treated as implicit, which Android 14 also scrutinises.
     */
    static void sendToSelf(Context ctx, String action) {
        android.content.Intent i = new android.content.Intent(action);
        i.setPackage(ctx.getPackageName());
        ctx.sendBroadcast(i);
    }
}
