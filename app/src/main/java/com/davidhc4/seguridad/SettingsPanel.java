package com.davidhc4.seguridad;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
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
        void onBack();
        void onThemeChanged();
        void onEnableAutofill();
        void onCheckUpdates();
    }

    private final Context context;
    private final ThemePalette palette;
    private final Listener listener;
    private int density;

    public SettingsPanel(Context context, ThemePalette palette, Listener listener) {
        this.context = context;
        this.palette = palette;
        this.listener = listener;
        this.density = context.getResources().getDisplayMetrics().densityDpi;
    }

    public View create() {
        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(palette.bg);
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(12), dp(20), dp(28));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));

        LinearLayout top = new LinearLayout(context);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = text("‹", 32, palette.text, true);
        back.setGravity(Gravity.CENTER);
        back.setContentDescription("Volver");
        back.setBackground(drawable(palette.raised, palette.border, 16));
        top.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
        back.setOnClickListener(v -> listener.onBack());
        TextView title = text("Ajustes", 25, palette.text, true);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(-2, -2);
        titleParams.leftMargin = dp(14);
        top.addView(title, titleParams);
        content.addView(top);
        addSpace(content, 24);

        addSectionTitle(content, "Apariencia", "");
        LinearLayout options = new LinearLayout(context);
        options.setOrientation(LinearLayout.HORIZONTAL);
        options.addView(themeOption("☀︎", "Claro", false), new LinearLayout.LayoutParams(0, dp(96), 1));
        View gap = new View(context);
        options.addView(gap, new LinearLayout.LayoutParams(dp(10), 1));
        options.addView(themeOption("◐︎", "Oscuro", true), new LinearLayout.LayoutParams(0, dp(96), 1));
        content.addView(options);
        addSpace(content, 24);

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

        addSectionTitle(content, "Acerca de", "");
        LinearLayout about = new LinearLayout(context);
        about.setOrientation(LinearLayout.VERTICAL);
        about.setGravity(Gravity.CENTER_HORIZONTAL);
        about.setPadding(dp(18), dp(20), dp(18), dp(20));
        about.setBackground(drawable(palette.surface, palette.border, 20));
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

    private View themeOption(String symbol, String label, boolean dark) {
        boolean selected = palette.isDark() == dark;
        LinearLayout option = new LinearLayout(context);
        option.setGravity(Gravity.CENTER);
        option.setOrientation(LinearLayout.VERTICAL);
        option.setBackground(drawable(selected ? palette.accentSoft : palette.surface,
                selected ? palette.accent : palette.border, 18));
        option.setClickable(true);
        option.setFocusable(true);
        option.setSelected(selected);
        option.setContentDescription("Modo " + label + (selected ? ", seleccionado" : ""));
        TextView icon = text(symbol, 23, selected ? palette.accent : palette.muted, true);
        option.addView(icon);
        TextView title = text(label, 15, selected ? palette.text : palette.muted, true);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.topMargin = dp(5);
        option.addView(title, p);
        option.setOnClickListener(v -> {
            boolean changed = palette.isDark() != dark;
            palette.setDark(dark);
            if (!changed) return;
            listener.onThemeChanged();
        });
        return option;
    }

    private LinearLayout actionCard(String title, String subtitle, String trailing) {
        LinearLayout card = new LinearLayout(context);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(16), dp(14), dp(14), dp(14));
        card.setBackground(drawable(palette.surface, palette.border, 18));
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
