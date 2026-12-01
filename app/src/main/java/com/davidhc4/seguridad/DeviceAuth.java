package com.davidhc4.seguridad;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Build;
import android.os.CancellationSignal;

/** Delegates authentication to Android and remembers the user's explicit unlock choice. */
public final class DeviceAuth {
    public interface Callback { void onResult(boolean authenticated); }
    public enum Method { BIOMETRIC, CREDENTIAL }

    private static final String PREFS = "auth_preferences";
    private static final String METHOD_KEY = "auth_method";
    public static final int REQUEST_DEVICE_CREDENTIAL = 7401;

    private final Activity activity;
    private Callback pendingCallback;

    public DeviceAuth(Activity activity) { this.activity = activity; }

    public static boolean hasSecureLock(Context context) {
        KeyguardManager km = (KeyguardManager) context.getSystemService(Context.KEYGUARD_SERVICE);
        return km != null && km.isDeviceSecure();
    }

    /** Returns null until the user has completed the initial method choice. */
    public Method preferredMethod() {
        String value = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(METHOD_KEY, null);
        if ("biometric".equals(value)) return Method.BIOMETRIC;
        if ("credential".equals(value)) return Method.CREDENTIAL;
        return null;
    }

    /** Persist the method only after its initial authentication has succeeded. */
    public void remember(Method method) {
        if (method == null) throw new IllegalArgumentException("method is required");
        activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(METHOD_KEY, method == Method.BIOMETRIC ? "biometric" : "credential").apply();
    }

    /** Availability check for presenting biometric as an initial choice. */
    public boolean biometricAvailable() {
        if (Build.VERSION.SDK_INT < 28 || !hasSecureLock(activity)) return false;
        if (Build.VERSION.SDK_INT >= 29) {
            BiometricManager manager = (BiometricManager) activity.getSystemService(Context.BIOMETRIC_SERVICE);
            if (manager == null) return false;
            if (Build.VERSION.SDK_INT >= 30) {
                return manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                        == BiometricManager.BIOMETRIC_SUCCESS;
            }
            return manager.canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS;
        }
        // Android 9 has no BiometricManager API. Fingerprint is the only strong biometric
        // surfaced by the platform prompt on that release, so require an enrolled fingerprint.
        android.hardware.fingerprint.FingerprintManager manager =
                (android.hardware.fingerprint.FingerprintManager) activity.getSystemService(Context.FINGERPRINT_SERVICE);
        return manager != null && manager.isHardwareDetected() && manager.hasEnrolledFingerprints();
    }

    /** Authenticates with exactly the selected method. There is deliberately no silent fallback. */
    public void authenticate(Method method, Callback callback) {
        if (callback == null) return;
        if (method == null || !hasSecureLock(activity)) { callback.onResult(false); return; }
        if (method == Method.CREDENTIAL) {
            requestDeviceCredential(callback);
            return;
        }
        if (Build.VERSION.SDK_INT < 28) { callback.onResult(false); return; }
        if (!biometricAvailable()) { callback.onResult(false); return; }
        authenticateBiometric(callback);
    }

    @android.annotation.TargetApi(28)
    private void authenticateBiometric(Callback callback) {
        final boolean[] completed = {false};
        Callback once = success -> {
            if (!completed[0]) {
                completed[0] = true;
                callback.onResult(success);
            }
        };
        try {
            BiometricPrompt.Builder builder = new BiometricPrompt.Builder(activity)
                    .setTitle("Desbloquear Seguridad")
                    .setSubtitle("Confirma tu identidad con biometría")
                    .setNegativeButton("Cancelar", activity.getMainExecutor(), (dialog, which) -> once.onResult(false));
            if (Build.VERSION.SDK_INT >= 30) {
                builder.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG);
            }
            BiometricPrompt prompt = builder.build();
            prompt.authenticate(new CancellationSignal(), activity.getMainExecutor(),
                    new BiometricPrompt.AuthenticationCallback() {
                        @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                            once.onResult(true);
                        }
                        @Override public void onAuthenticationFailed() {
                            // A non-matching biometric is not a completed attempt; let Android
                            // continue offering its prompt without restarting it in the app.
                        }
                        @Override public void onAuthenticationError(int code, CharSequence message) {
                            once.onResult(false);
                        }
                    });
        } catch (RuntimeException unavailable) {
            once.onResult(false);
        }
    }

    /** Starts Android's device PIN, pattern, or password screen. */
    public void requestDeviceCredential(Callback callback) {
        if (callback == null) return;
        KeyguardManager km = (KeyguardManager) activity.getSystemService(Context.KEYGUARD_SERVICE);
        if (km == null || !km.isDeviceSecure()) { callback.onResult(false); return; }
        Intent intent = km.createConfirmDeviceCredentialIntent(
                "Desbloquear Seguridad", "Confirma tu PIN, patrón o contraseña");
        if (intent == null) { callback.onResult(false); return; }
        pendingCallback = callback;
        try {
            activity.startActivityForResult(intent, REQUEST_DEVICE_CREDENTIAL);
        } catch (RuntimeException unavailable) {
            pendingCallback = null;
            callback.onResult(false);
        }
    }

    /** Forward only this Activity's matching result here. The callback is instance scoped. */
    public boolean onActivityResult(int requestCode, int resultCode) {
        if (requestCode != REQUEST_DEVICE_CREDENTIAL) return false;
        Callback callback = pendingCallback;
        pendingCallback = null;
        if (callback != null) callback.onResult(resultCode == Activity.RESULT_OK);
        return true;
    }
}
