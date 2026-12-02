package com.davidhc4.seguridad;

import android.app.Activity;
import android.content.Context;
import android.view.WindowManager;

/** User opt-in for screenshots, constrained to the unlocked foreground activity. */
public final class ScreenshotPolicy {
    private static final String PREFS = "appearance";
    private static final String KEY_ALLOW_SCREENSHOTS = "allow_screenshots";

    private ScreenshotPolicy() {}

    /** Screenshots are disabled unless the user explicitly allows them. */
    public static boolean isAllowed(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_ALLOW_SCREENSHOTS, false);
    }

    public static void setAllowed(Context context, boolean allowed) {
        context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_ALLOW_SCREENSHOTS, allowed)
                .apply();
    }

    /** Keep FLAG_SECURE on whenever the vault is locked or the app is backgrounded. */
    public static void apply(Activity activity, boolean vaultUnlocked) {
        if (vaultUnlocked && isAllowed(activity)) {
            activity.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        } else {
            activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
    }
}
