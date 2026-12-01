package com.davidhc4.seguridad;

import android.app.Activity;
import android.app.KeyguardManager;
import android.view.autofill.AutofillManager;
import android.content.Intent;
import android.os.Bundle;
import android.view.WindowManager;
import android.view.Gravity;
import android.widget.TextView;
import android.view.autofill.AutofillId;
import android.view.autofill.AutofillValue;
import android.service.autofill.Dataset;
import android.widget.RemoteViews;

/** System launched authorization step; only after device authentication are secrets returned. */
public final class FillAuthActivity extends Activity {
    static final String EXTRA_ID = "entry_id";
    static final String EXTRA_ORIGIN = "origin";
    static final String EXTRA_USERNAME_FIELD = "username_field";
    static final String EXTRA_PASSWORD_FIELD = "password_field";
    private static final int AUTH_REQUEST = 1;
    private boolean launched;

    @Override protected void onCreate(Bundle state) {
        ThemePalette palette = ThemePalette.load(this);
        palette.applyTheme(this);
        super.onCreate(state);
        palette.applyWindow(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        TextView message = new TextView(this);
        message.setText(R.string.autofill_unlock_message);
        message.setGravity(Gravity.CENTER);
        message.setTextColor(palette.text);
        message.setBackgroundColor(palette.bg);
        int padding = Math.round(32 * getResources().getDisplayMetrics().density);
        message.setPadding(padding, padding, padding, padding);
        setContentView(message);
        if (state != null && state.getBoolean("auth_launched", false)) { launched = true; return; }
        requestDeviceAuth();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out); out.putBoolean("auth_launched", launched);
    }

    private void requestDeviceAuth() {
        KeyguardManager km = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
        if (km == null || !km.isDeviceSecure()) { setResult(RESULT_CANCELED); finish(); return; }
        Intent confirm = km.createConfirmDeviceCredentialIntent(getString(R.string.autofill_auth_title), getString(R.string.autofill_auth_message));
        if (confirm == null) { setResult(RESULT_CANCELED); finish(); return; }
        launched = true;
        startActivityForResult(confirm, AUTH_REQUEST);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != AUTH_REQUEST || resultCode != RESULT_OK) { setResult(RESULT_CANCELED); finish(); return; }
        try {
            String id = getIntent().getStringExtra(EXTRA_ID);
            String origin = getIntent().getStringExtra(EXTRA_ORIGIN);
            Vault.Entry entry = new Vault(this).get(id);
            if (entry == null || !origin.equals(entry.origin) || entry.password == null) throw new SecurityException();
            AutofillId u = getIntent().getParcelableExtra(EXTRA_USERNAME_FIELD);
            AutofillId p = getIntent().getParcelableExtra(EXTRA_PASSWORD_FIELD);
            RemoteViews label = new RemoteViews(getPackageName(), R.layout.autofill_dataset);
            label.setTextViewText(R.id.autofill_label, entry.label == null ? getString(R.string.autofill_saved_signin) : entry.label);
            label.setTextViewText(R.id.autofill_username, entry.username == null ? "" : entry.username);
            Dataset.Builder b = new Dataset.Builder(label);
            if (u != null) b.setValue(u, AutofillValue.forText(entry.username == null ? "" : entry.username));
            if (p != null) b.setValue(p, AutofillValue.forText(entry.password));
            setResult(RESULT_OK, new Intent().putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, b.build()));
            finish();
        } catch (Exception e) { setResult(RESULT_CANCELED); finish(); }
    }
}
