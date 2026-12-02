package com.davidhc4.seguridad;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Settings screen content, built without an extra UI dependency. */
public final class SettingsPanel {
    public interface Listener {
        void onThemeChanged();
        void onEnableAutofill();
        void onCheckUpdates();
        void onScreenshotPreferenceRequested(boolean allow);
        void onCreateBackupRequested();
        void onRestoreBackupRequested();
    }

    private final Context context;
    private final ThemePalette palette;
    private final Listener listener;
    private int density;
    private boolean activeDark;
    private SolarLunarView activeGlyph;
    private View lightChoice;
    private View darkChoice;

    public SettingsPanel(Context context, ThemePalette palette, Listener listener) {
        this.context = context;
        this.palette = palette;
        this.listener = listener;
        this.density = context.getResources().getDisplayMetrics().densityDpi;
        this.activeDark = palette.isDark();
    }

    public View create() {
        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(palette.bg);
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(12), dp(20), dp(28));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));

        addSectionTitle(content, "Ajustes", "");
        addSpace(content, 18);
        addSectionTitle(content, "Apariencia", "");
        LinearLayout options = new LinearLayout(context);
        options.setOrientation(LinearLayout.HORIZONTAL);
        options.setGravity(Gravity.CENTER);
        options.setPadding(dp(4), dp(4), dp(4), dp(4));
        options.setBackground(drawable(palette.raised, palette.border, 28));
        options.setElevation(dp(2));
        lightChoice = themeOption("Claro", false);
        darkChoice = themeOption("Oscuro", true);
        options.addView(lightChoice, new LinearLayout.LayoutParams(dp(108), dp(44)));
        options.addView(darkChoice, new LinearLayout.LayoutParams(dp(108), dp(44)));
        LinearLayout optionsOuter = new LinearLayout(context);
        optionsOuter.setGravity(Gravity.CENTER);
        optionsOuter.addView(options, new LinearLayout.LayoutParams(-2, dp(52)));
        content.addView(optionsOuter);
        addSpace(content, 24);

        addSectionTitle(content, "Privacidad", "Controla si Android puede capturar la pantalla de Seguridad.");
        boolean screenshotsAllowed = ScreenshotPolicy.isAllowed(context);
        LinearLayout screenshots = actionCard("Capturas de pantalla",
                screenshotsAllowed
                        ? "Permitidas mientras la bóveda está desbloqueada."
                        : "Bloqueadas. Toca para revisar y permitir.",
                screenshotsAllowed ? "✓" : "›");
        screenshots.setOnClickListener(v -> listener.onScreenshotPreferenceRequested(!screenshotsAllowed));
        content.addView(screenshots);
        addSpace(content, 22);

        addSectionTitle(content, "Autorrelleno", "Guarda inicios de sesión desde las aplicaciones y sitios compatibles.");
        LinearLayout autofill = actionCard("Activar Autorrelleno", "Elige Seguridad en los ajustes de Android.", "›");
        autofill.setOnClickListener(v -> listener.onEnableAutofill());
        content.addView(autofill);
        addSpace(content, 22);

        addSectionTitle(content, "Actualizaciones", "Comprueba si hay una versión más reciente.");
        String versionName = installedVersion();
        LinearLayout updates = actionCard("Buscar actualizaciones", "Versión instalada · " + versionName, "↻");
        updates.setOnClickListener(v -> listener.onCheckUpdates());
        content.addView(updates);
        addSpace(content, 22);

        addSectionTitle(content, "Copias de seguridad",
                "Protege la copia con una contraseña de 12 a 128 caracteres. Al importar, revisa el resultado antes de combinar.");
        LinearLayout createBackup = actionCard("Crear copia cifrada", "Elige una contraseña que puedas recordar.", "⇧");
        createBackup.setContentDescription("Crear copia de seguridad cifrada");
        createBackup.setOnClickListener(v -> listener.onCreateBackupRequested());
        content.addView(createBackup);
        addSpace(content, 10);
        LinearLayout restoreBackup = actionCard("Importar copia", "Las claves duplicadas y conflictos se omiten.", "⇩");
        restoreBackup.setContentDescription("Importar copia de seguridad cifrada");
        restoreBackup.setOnClickListener(v -> listener.onRestoreBackupRequested());
        content.addView(restoreBackup);
        addSpace(content, 22);

        addSectionTitle(content, "Acerca de", "");
        LinearLayout about = new LinearLayout(context);
        about.setOrientation(LinearLayout.VERTICAL);
        about.setGravity(Gravity.CENTER_HORIZONTAL);
        about.setPadding(dp(18), dp(20), dp(18), dp(20));
        about.setBackground(drawable(palette.surface, palette.border, 22));
        ImageView mark = new ImageView(context);
        mark.setImageResource(R.drawable.distintivo);
        mark.setContentDescription("Distintivo de Seguridad");
        mark.setScaleType(ImageView.ScaleType.FIT_CENTER);
        about.addView(mark, new LinearLayout.LayoutParams(dp(76), dp(76)));
        addSpace(about, 10);
        TextView appName = text("Seguridad", 22, palette.text, true);
        about.addView(appName);
        addSpace(about, 4);
        TextView version = text("Versión " + versionName, 14, palette.muted, false);
        about.addView(version);
        content.addView(about);
        return scroll;
    }

    private View themeOption(String label, boolean dark) {
        boolean selected = activeDark == dark;
        LinearLayout option = new LinearLayout(context);
        option.setGravity(Gravity.CENTER);
        option.setOrientation(LinearLayout.HORIZONTAL);
        option.setBackground(drawable(selected ? palette.accentSoft : Color.TRANSPARENT,
                selected ? palette.accent : Color.TRANSPARENT, 22));
        option.setClickable(true);
        option.setFocusable(true);
        option.setSelected(selected);
        option.setContentDescription("Modo " + label + (selected ? ", seleccionado" : ""));
        SolarLunarView glyph = new SolarLunarView(context, palette.isDark(), palette.accent);
        option.addView(glyph, new LinearLayout.LayoutParams(dp(22), dp(22)));
        TextView title = text(label, 14, selected ? palette.text : palette.muted, true);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.leftMargin = dp(7);
        option.addView(title, p);
        option.setOnClickListener(v -> {
            boolean changed = activeDark != dark;
            palette.setDark(dark);
            if (!changed) return;
            if (activeGlyph != null && activeGlyph != glyph) {
                float progress = activeGlyph.visualProgress();
                int color = activeGlyph.visualColor();
                activeGlyph.cancelAnimation();
                glyph.setVisualState(progress, color);
            }
            activeDark = dark;
            activeGlyph = glyph;
            ThemePalette target = ThemePalette.load(context);
            updateChoice(lightChoice, false, target);
            updateChoice(darkChoice, true, target);
            glyph.animateTo(dark, target.accent, () -> {
                if (activeGlyph == glyph) activeGlyph = null;
                listener.onThemeChanged();
            });
        });
        return option;
    }

    private void updateChoice(View choice, boolean dark, ThemePalette current) {
        boolean selected = activeDark == dark;
        choice.setSelected(selected);
        choice.setContentDescription("Modo " + (dark ? "Oscuro" : "Claro") + (selected ? ", seleccionado" : ""));
        choice.setBackground(drawable(selected ? current.accentSoft : Color.TRANSPARENT,
                selected ? current.accent : Color.TRANSPARENT, 22));
        LinearLayout row = (LinearLayout) choice;
        ((TextView) row.getChildAt(1)).setTextColor(selected ? current.text : current.muted);
    }

    private LinearLayout actionCard(String title, String subtitle, String trailing) {
        LinearLayout card = new LinearLayout(context);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(16), dp(14), dp(14), dp(14));
        card.setBackground(drawable(palette.surface, palette.border, 22));
        card.setClickable(true);
        card.setFocusable(true);
        LinearLayout copy = new LinearLayout(context);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.addView(text(title, 16, palette.text, true));
        TextView secondary = text(subtitle, 13, palette.muted, false);
        LinearLayout.LayoutParams secondaryParams = new LinearLayout.LayoutParams(-1, -2);
        secondaryParams.topMargin = dp(4);
        copy.addView(secondary, secondaryParams);
        card.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
        TextView arrow = text(trailing, 23, palette.accent, true);
        arrow.setGravity(Gravity.CENTER);
        card.addView(arrow, new LinearLayout.LayoutParams(dp(30), dp(34)));
        return card;
    }

    private void addSectionTitle(LinearLayout parent, String title, String subtitle) {
        parent.addView(text(title, 18, palette.text, true));
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView description = text(subtitle, 13, palette.muted, false);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
            p.topMargin = dp(4);
            p.bottomMargin = dp(12);
            parent.addView(description, p);
        } else addSpace(parent, 12);
    }

    private String installedVersion() {
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            return info.versionName == null ? "—" : info.versionName;
        } catch (PackageManager.NameNotFoundException ignored) {
            return "—";
        }
    }

    private TextView text(String value, float size, int color, boolean bold) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    private void addSpace(LinearLayout parent, int height) {
        View space = new View(context);
        parent.addView(space, new LinearLayout.LayoutParams(1, dp(height)));
    }

    private GradientDrawable drawable(int color, int stroke, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        shape.setStroke(dp(1), stroke);
        return shape;
    }

    private int dp(int value) { return (int) (value * density / 160f + 0.5f); }
}
