package com.davidhc4.seguridad;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.view.View;
import android.view.WindowManager;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.function.Consumer;

/** Local, offline picker for the bundled service catalog. */
public final class CatalogPicker {
    private CatalogPicker() {}

    public static AlertDialog show(Context context, Consumer<BrandCatalog.Item> onSelected) {
        if (context == null || onSelected == null) throw new IllegalArgumentException("context and callback are required");
        ThemePalette palette = ThemePalette.load(context);
        BaseAdapter adapter = new BaseAdapter() {
            @Override public int getCount() { return BrandCatalog.all().size(); }
            @Override public BrandCatalog.Item getItem(int position) { return BrandCatalog.all().get(position); }
            @Override public long getItemId(int position) { return position; }

            @Override public View getView(int position, View convertView, ViewGroup parent) {
                BrandCatalog.Item item = getItem(position);
                LinearLayout row = new LinearLayout(context);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(android.view.Gravity.CENTER_VERTICAL);
                int horizontal = dp(context, 18), vertical = dp(context, 10);
                row.setPadding(horizontal, vertical, horizontal, vertical);

                ImageView icon = new ImageView(context);
                icon.setImageDrawable(item.drawable(context, palette.accent));
                icon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
                row.addView(icon, new LinearLayout.LayoutParams(dp(context, 34), dp(context, 34)));

                LinearLayout labels = new LinearLayout(context);
                labels.setOrientation(LinearLayout.VERTICAL);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
                lp.leftMargin = dp(context, 14);
                row.addView(labels, lp);
                TextView name = new TextView(context);
                name.setText(item.name);
                name.setTextColor(palette.text);
                name.setTextSize(16);
                name.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
                labels.addView(name);
                TextView category = new TextView(context);
                category.setText(categoryLabel(item.category));
                category.setTextColor(palette.muted);
                category.setTextSize(12);
                labels.addView(category);
                row.setContentDescription(item.name + ", " + categoryLabel(item.category));
                return row;
            }
        };
        AlertDialog dialog = new AlertDialog.Builder(palette.dialogContext(context))
                .setTitle("Elige un servicio")
                .setAdapter(adapter, (d, which) -> onSelected.accept(BrandCatalog.all().get(which)))
                .setNegativeButton("Cancelar", null)
                .create();
        dialog.setOnShowListener(v -> {
            if (dialog.getWindow() != null) dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        });
        dialog.show();
        return dialog;
    }

    private static String categoryLabel(String category) {
        if (BrandCatalog.CATEGORY_EMAIL.equals(category)) return "Correo";
        if (BrandCatalog.CATEGORY_SOCIAL.equals(category)) return "Redes y mensajería";
        return "Cuenta y servicios";
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
