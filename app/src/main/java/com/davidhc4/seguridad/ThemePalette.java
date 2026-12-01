package com.davidhc4.seguridad;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.os.Build;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.ContextThemeWrapper;

/** Shared colors and persistent appearance preference for app-built views. */
public final class ThemePalette {
    private static final String PREFS = "appearance";
    private static final String DARK_KEY = "dark_mode";

    public final boolean dark;
    public final int bg, surface, raised, border, text, muted, accent, accentSoft, onAccent, danger;
    private final Context appContext;

    private ThemePalette(Context context, boolean dark) {
        this.appContext = context.getApplicationContext();
        this.dark = dark;
        if (dark) {
            bg = Color.rgb(11, 11, 13);
            surface = Color.rgb(28, 28, 30);
            raised = Color.rgb(44, 44, 46);
            border = Color.rgb(56, 56, 58);
            text = Color.rgb(245, 245, 247);
            muted = Color.rgb(174, 174, 180);
            accent = Color.rgb(79, 155, 255);
            accentSoft = Color.rgb(27, 49, 74);
            onAccent = Color.WHITE;
            danger = Color.rgb(255, 105, 97);
        } else {
            bg = Color.rgb(242, 242, 247);
            surface = Color.WHITE;
            raised = Color.rgb(229, 229, 234);
            border = Color.rgb(220, 220, 225);
            text = Color.rgb(28, 28, 30);
            muted = Color.rgb(99, 99, 104);
            accent = Color.rgb(10, 132, 255);
            accentSoft = Color.rgb(222, 239, 255);
            onAccent = Color.WHITE;
            danger = Color.rgb(205, 38, 47);
        }
    }

    /** First launch follows the system; once selected, the user's preference is persistent. */
    public static ThemePalette load(Context context) {
        Context app = context.getApplicationContext();
        SharedPreferences preferences = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        boolean dark;
        if (preferences.contains(DARK_KEY)) dark = preferences.getBoolean(DARK_KEY, false);
        else dark = (app.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        return new ThemePalette(app, dark);
    }

    public boolean isDark() { return dark; }

    public void setDark(boolean useDark) {
        appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(DARK_KEY, useDark).apply();
    }

    /** Set before Activity.onCreate's super call to theme framework widgets and dialogs. */
    public void applyTheme(Activity activity) {
        activity.setTheme(dark ? R.style.SeguridadDarkTheme : R.style.SeguridadLightTheme);
    }

    /** Coordinates status/navigation bars with the selected palette. */
    public void applyWindow(Activity activity) {
        Window window = activity.getWindow();
        window.setStatusBarColor(bg);
        window.setNavigationBarColor(bg);
        int flags = window.getDecorView().getSystemUiVisibility();
        int lightFlags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        if (!dark) flags |= lightFlags;
        else flags &= ~lightFlags;
        window.getDecorView().setSystemUiVisibility(flags);
        if (Build.VERSION.SDK_INT >= 29) {
            window.setStatusBarContrastEnforced(false);
            window.setNavigationBarContrastEnforced(false);
        }
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    }

    /** Use for AlertDialog.Builder so its native surfaces match the chosen appearance. */
    public Context dialogContext(Context base) {
        return new ContextThemeWrapper(base, dark ? R.style.SeguridadDarkTheme : R.style.SeguridadLightTheme);
    }
}
