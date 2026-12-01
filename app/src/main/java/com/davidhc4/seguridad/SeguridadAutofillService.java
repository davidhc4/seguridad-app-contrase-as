package com.davidhc4.seguridad;

import android.app.PendingIntent;
import android.app.assist.AssistStructure;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.CancellationSignal;
import android.service.autofill.*;
import android.view.View;
import android.text.InputType;
import android.view.autofill.AutofillId;
import android.view.autofill.AutofillValue;
import android.widget.RemoteViews;

import java.net.IDN;
import java.security.MessageDigest;
import android.content.pm.Signature;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Android's official Autofill integration. Unsupported or ambiguous structures fail closed. */
public final class SeguridadAutofillService extends AutofillService {
    private static final int MAX_NODES = 1200;

    @Override public void onFillRequest(FillRequest request, CancellationSignal cancellation,
                                        FillCallback callback) {
        try {
            if (!hasSecureDeviceLock()) { callback.onSuccess(null); return; }
            if (cancellation.isCanceled()) { callback.onSuccess(null); return; }
            AssistStructure structure = latestStructure(request);
            if (structure == null) { callback.onSuccess(null); return; }
            Source source = inspectSource(structure);
            if (source == null) { callback.onSuccess(null); return; }
            Fields fields = inspectFields(structure, source);
            if (fields == null || (fields.username == null && fields.password == null)) {
                callback.onSuccess(null); return;
            }

            List<Vault.Entry> entries = fields.newPassword && fields.currentPassword == null
                    ? java.util.Collections.emptyList() : new Vault(this).list();
            List<Dataset> datasets = new ArrayList<>();
            for (Vault.Entry entry : entries) {
                if (!source.origin.equals(entry.origin) || entry.password == null || entry.password.isEmpty()) continue;
                // Never guess a username for password-only or mismatched forms.
                if (fields.username != null && (entry.username == null || entry.username.isEmpty())) continue;
                Intent auth = new Intent(this, FillAuthActivity.class)
                        .putExtra(FillAuthActivity.EXTRA_ID, entry.id)
                        .putExtra(FillAuthActivity.EXTRA_ORIGIN, source.origin)
                        .putExtra(FillAuthActivity.EXTRA_USERNAME_FIELD, fields.username)
                        .putExtra(FillAuthActivity.EXTRA_PASSWORD_FIELD, fields.currentPassword == null ? fields.password : fields.currentPassword);
                auth.setData(android.net.Uri.parse("seguridad://autofill/" + UUID.randomUUID()));
                PendingIntent pending = PendingIntent.getActivity(this, 0, auth,
                        PendingIntent.FLAG_ONE_SHOT | PendingIntent.FLAG_IMMUTABLE);
                RemoteViews presentation = presentation(entry.label, entry.username);
                Dataset.Builder builder = new Dataset.Builder(presentation).setAuthentication(pending.getIntentSender());
                // Do not attach even the username until Android device authentication succeeds.
                if (fields.username != null) builder.setValue(fields.username, null, presentation);
                AutofillId fillPassword = fields.currentPassword != null ? fields.currentPassword
                        : (fields.newPassword ? null : fields.password);
                if (fillPassword != null) builder.setValue(fillPassword, null, presentation);
                datasets.add(builder.build());
            }
            AutofillId[] required = fields.confirmation == null ? new AutofillId[]{fields.password}
                    : new AutofillId[]{fields.password, fields.confirmation};
            if (fields.password == null) { callback.onSuccess(null); return; }
            SaveInfo.Builder save = new SaveInfo.Builder(SaveInfo.SAVE_DATA_TYPE_PASSWORD, required);
            if (fields.username != null) save.setOptionalIds(new AutofillId[]{fields.username});
            FillResponse.Builder response = new FillResponse.Builder().setSaveInfo(save.build());
            for (Dataset dataset : datasets) response.addDataset(dataset);
            callback.onSuccess(response.build());
        } catch (Exception e) {
            callback.onFailure(getString(R.string.autofill_fill_error));
        }
    }

    @Override public void onSaveRequest(SaveRequest request, SaveCallback callback) {
        try {
            if (!hasSecureDeviceLock()) { callback.onSuccess(); return; }
            AssistStructure structure = latestStructure(request);
            if (structure == null) { callback.onSuccess(); return; }
            Source source = inspectSource(structure);
            Fields fields = source == null ? null : inspectFields(structure, source);
        if (fields == null || fields.password == null) { callback.onSuccess(); return; }
            String password = fields.passwordValue;
            String username = fields.usernameValue;
            if (password == null || password.isEmpty()) { callback.onSuccess(); return; }
            if (fields.confirmation != null && (fields.confirmationValue == null || fields.confirmationValue.isEmpty()
                    || !password.equals(fields.confirmationValue))) { callback.onSuccess(); return; }
            // Never update or create a password-only record when a username field exists but is blank.
            if (fields.username != null && (username == null || username.trim().isEmpty())) {
                callback.onSuccess(); return;
            }
            if (fields.username == null) username = "";
            String exactUsername = username == null ? "" : username;
            new Vault(this).upsertFromAutofill(source.label, source.origin, exactUsername, password);
            callback.onSuccess();
        } catch (Exception e) { callback.onFailure(getString(R.string.autofill_save_error)); }
    }

    private boolean hasSecureDeviceLock() {
        android.app.KeyguardManager km = (android.app.KeyguardManager) getSystemService(KEYGUARD_SERVICE);
        return km != null && km.isDeviceSecure();
    }

    private static AssistStructure latestStructure(FillRequest r) {
        List<FillContext> c = r.getFillContexts(); return c.isEmpty() ? null : c.get(c.size()-1).getStructure();
    }
    private static AssistStructure latestStructure(SaveRequest r) {
        List<FillContext> c = r.getFillContexts(); return c.isEmpty() ? null : c.get(c.size()-1).getStructure();
    }

    private Source inspectSource(AssistStructure s) {
        ComponentName activity = s.getActivityComponent();
        if (activity == null) return null;
        String pkg = activity.getPackageName();
        if ("com.android.chrome".equals(pkg) && !isTrustedPreinstalledChrome(pkg)) return null;
        if (!"com.android.chrome".equals(pkg)) {
            String signer = packageSigner(pkg);
            if (signer == null) return null;
            String label;
            try { label = getPackageManager().getApplicationInfo(pkg, 0).loadLabel(getPackageManager()).toString(); }
            catch (Exception e) { return null; }
            return new Source("androidapp://" + pkg + "@" + signer, false, label);
        }
        if (Build.VERSION.SDK_INT < 28) return null; // web scheme isn't exposed before API 28
        return new Source("web://", true, ""); // replaced after validating each web field's exact host
    }

    private String packageSigner(String pkg) {
        try {
            int flags = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
            PackageInfo pi = getPackageManager().getPackageInfo(pkg, flags);
            Signature[] sigs = Build.VERSION.SDK_INT >= 28 && pi.signingInfo != null
                    ? pi.signingInfo.getApkContentsSigners() : pi.signatures;
            if (sigs == null || sigs.length != 1) return null;
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(sigs[0].toByteArray());
            StringBuilder out = new StringBuilder(); for (byte b : digest) out.append(String.format(Locale.ROOT, "%02x", b & 255));
            return out.toString();
        } catch (Exception e) { return null; }
    }

    private boolean isTrustedPreinstalledChrome(String pkg) {
        try {
            ApplicationInfo ai = getPackageManager().getApplicationInfo(pkg, 0);
            if ((ai.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) == 0) return false;
            // A preinstalled package must still expose a consistent, non-empty signing identity.
            PackageInfo pi = getPackageManager().getPackageInfo(pkg,
                    Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES);
            if (Build.VERSION.SDK_INT >= 28) return pi.signingInfo != null && pi.signingInfo.getApkContentsSigners().length > 0;
            return pi.signatures != null && pi.signatures.length > 0;
        } catch (Exception e) { return false; }
    }

    private Fields inspectFields(AssistStructure s, Source source) {
        ArrayList<NodeField> user = new ArrayList<>(), pass = new ArrayList<>();
        String[] webHost = {null}, webScheme = {null}; int[] count = {0};
        ArrayList<NodeField> newPass = new ArrayList<>(), confirmations = new ArrayList<>();
        if (s.getWindowNodeCount() != 1 || !walk(s.getWindowNodeAt(0).getRootViewNode(), user, pass, newPass, confirmations, source, webHost, webScheme, count, null, null)) return null;
        if (count[0] > MAX_NODES || user.size() > 1 || pass.size() > 1 || newPass.size() > 2 || confirmations.size() > 1) return null;
        if (newPass.size() == 2 && !confirmations.isEmpty()) return null;
        if (newPass.size() == 1 && !confirmations.isEmpty()) newPass.add(confirmations.get(0));
        if (newPass.isEmpty() && !confirmations.isEmpty()) return null;
        boolean isNew = !newPass.isEmpty();
        if (source.web) {
            if (webHost[0] == null || !"https".equalsIgnoreCase(webScheme[0])) return null;
            source.origin = "https://" + webHost[0];
            source.label = webHost[0];
        }
        NodeField u = user.isEmpty() ? null : user.get(0);
        NodeField current = pass.isEmpty() ? null : pass.get(0);
        NodeField p = newPass.isEmpty() ? current : newPass.get(0);
        NodeField confirm = newPass.size() < 2 ? null : newPass.get(1);
        if (u != null && p != null && !u.sameWebOrigin(p)) return null;
        if (confirm != null && !confirm.sameWebOrigin(p)) return null;
        return new Fields(u == null ? null : u.id, p == null ? null : p.id,
                current == null ? null : current.id, confirm == null ? null : confirm.id,
                u == null ? null : u.value, p == null ? null : p.value,
                confirm == null ? null : confirm.value, isNew);
    }

    private boolean walk(AssistStructure.ViewNode n, ArrayList<NodeField> users, ArrayList<NodeField> passwords,
                         ArrayList<NodeField> newPasswords, ArrayList<NodeField> confirmations,
                         Source source, String[] host, String[] scheme, int[] count,
                         String inheritedHost, String inheritedScheme) {
        if (++count[0] > MAX_NODES) return false;
        String webDomain = n.getWebDomain();
        String effectiveHost = inheritedHost, effectiveScheme = inheritedScheme;
        if (source.web) {
            if (webDomain != null && !webDomain.isEmpty()) {
                String canonical = canonicalHost(webDomain);
                if (canonical == null) return false;
                if (host[0] != null && !host[0].equals(canonical)) return false;
                host[0] = canonical;
                effectiveHost = canonical;
                String nodeScheme = Build.VERSION.SDK_INT >= 28 ? n.getWebScheme() : null;
                if (nodeScheme == null && canonical.equals(inheritedHost)) nodeScheme = inheritedScheme;
                if (nodeScheme == null || !"https".equalsIgnoreCase(nodeScheme)) return false;
                if (scheme[0] != null && !scheme[0].equalsIgnoreCase(nodeScheme)) return false;
                scheme[0] = nodeScheme.toLowerCase(Locale.ROOT);
                effectiveScheme = nodeScheme.toLowerCase(Locale.ROOT);
            }
        } else if (webDomain != null && !webDomain.isEmpty()) return false;

        AutofillId id = n.getAutofillId();
        String[] hints = n.getAutofillHints();
        boolean user = hasHint(hints, View.AUTOFILL_HINT_USERNAME) || hasHint(hints, View.AUTOFILL_HINT_EMAIL_ADDRESS);
        boolean newPassword = hasHint(hints, "newPassword") || hasHint(hints, "new-password");
        boolean confirmation = hasHint(hints, "passwordConfirmation") || hasHint(hints, "newPasswordConfirmation")
                || hasHint(hints, "new-password-confirmation");
        boolean password = hasHint(hints, View.AUTOFILL_HINT_PASSWORD) || isPasswordInput(n.getInputType());
        AutofillValue value = n.getAutofillValue();
        String text = value != null && value.isText() ? value.getTextValue().toString() : null;
        if ((user || password || newPassword || confirmation) && id != null) {
            if (source.web && effectiveHost == null) return false;
            NodeField f = new NodeField(id, text, effectiveHost);
            if (user) users.add(f);
            if (confirmation) confirmations.add(f);
            else if (newPassword) newPasswords.add(f);
            else if (password) passwords.add(f);
        }
        for (int i=0; i<n.getChildCount(); i++) if (!walk(n.getChildAt(i), users, passwords, newPasswords, confirmations, source, host, scheme, count, effectiveHost, effectiveScheme)) return false;
        return true;
    }

    private static boolean isPasswordInput(int type) {
        int variation = type & (InputType.TYPE_MASK_CLASS | InputType.TYPE_MASK_VARIATION);
        return variation == (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD)
                || variation == (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)
                || variation == (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
                || variation == (InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
    }

    private static boolean hasHint(String[] hints, String target) {
        if (hints == null) return false;
        for (String h : hints) if (target.equals(h)) return true;
        return false;
    }
    private static String canonicalHost(String raw) {
        try {
            String h = IDN.toASCII(raw.trim().toLowerCase(Locale.ROOT), IDN.USE_STD3_ASCII_RULES);
            if (h.isEmpty() || h.length() > 253 || h.contains(":") || h.endsWith(".")) return null;
            for (String part : h.split("\\.")) if (part.isEmpty() || part.length() > 63) return null;
            return h;
        } catch (Exception e) { return null; }
    }
    private static RemoteViews presentation(String label, String username) {
        RemoteViews rv = new RemoteViews("com.davidhc4.seguridad", R.layout.autofill_dataset);
        rv.setTextViewText(R.id.autofill_label, label == null ? "Saved sign-in" : label);
        rv.setTextViewText(R.id.autofill_username, username == null ? "" : username);
        return rv;
    }

    static final class NodeField {
        final AutofillId id; final String value, domain;
        NodeField(AutofillId id, String value, String domain) { this.id=id; this.value=value; this.domain=domain; }
        boolean sameWebOrigin(NodeField other) { return java.util.Objects.equals(domain, other.domain); }
    }
    static final class Fields {
        final AutofillId username, password, currentPassword, confirmation;
        final String usernameValue, passwordValue, confirmationValue; final boolean newPassword;
        Fields(AutofillId u, AutofillId p, AutofillId cp, AutofillId cf, String uv, String pv, String cv, boolean np) {
            username=u; password=p; currentPassword=cp; confirmation=cf;
            usernameValue=uv; passwordValue=pv; confirmationValue=cv; newPassword=np;
        }
    }
    static final class Source { String origin, label; final boolean web; Source(String o, boolean w, String l) { origin=o; web=w; label=l; } }
}
