package com.davidhc4.seguridad;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Build;
import android.os.CancellationSignal;

/** Delegates authentication to Android. This object is owned by one Activity. */
public final class DeviceAuth {
    public interface Callback { void onResult(boolean authenticated); }
    public static final int REQUEST_DEVICE_CREDENTIAL = 7401;

    private final Activity activity;
    private Callback pendingCallback;

    public DeviceAuth(Activity activity) { this.activity = activity; }

    public static boolean hasSecureLock(Context context) {
        KeyguardManager km = (KeyguardManager) context.getSystemService(Context.KEYGUARD_SERVICE);
        return km != null && km.isDeviceSecure();
    }

    /** Shows a biometric prompt and offers system credential authentication where supported. */
    public void authenticate(Callback callback) {
        if (callback == null) return;
        if (!hasSecureLock(activity)) { callback.onResult(false); return; }
        if (Build.VERSION.SDK_INT >= 30) {
            BiometricPrompt prompt = new BiometricPrompt.Builder(activity)
                    .setTitle("Desbloquear Seguridad")
                    .setSubtitle("Confirma tu identidad para acceder a tus claves")
                    .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG |
                            BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                    .build();
            prompt.authenticate(new CancellationSignal(), activity.getMainExecutor(),
                    new BiometricPrompt.AuthenticationCallback() {
                        @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                            callback.onResult(true);
                        }
                        @Override public void onAuthenticationFailed() { }
                        @Override public void onAuthenticationError(int code, CharSequence message) {
                            callback.onResult(false);
                        }
                    });
            return;
        }
        if (Build.VERSION.SDK_INT >= 28 && hasEnrolledBiometric()) {
            final boolean[] credentialFallbackStarted = {false};
            BiometricPrompt prompt = new BiometricPrompt.Builder(activity)
                    .setTitle("Desbloquear Seguridad")
                    .setSubtitle("Confirma tu identidad con biometría")
                    .setNegativeButton("Usar PIN", activity.getMainExecutor(), (dialog, which) -> {
                        credentialFallbackStarted[0] = true;
                        requestDeviceCredential(callback);
                    })
                    .build();
            prompt.authenticate(new CancellationSignal(), activity.getMainExecutor(),
                    new BiometricPrompt.AuthenticationCallback() {
                        @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) { callback.onResult(true); }
                        @Override public void onAuthenticationFailed() { }
                        @Override public void onAuthenticationError(int code, CharSequence message) {
                            if (code == BiometricPrompt.BIOMETRIC_ERROR_NO_BIOMETRICS ||
                                    code == BiometricPrompt.BIOMETRIC_ERROR_HW_NOT_PRESENT) {
                                requestDeviceCredential(callback);
                            } else if (!credentialFallbackStarted[0]) {
                                callback.onResult(false);
                            }
                        }
                    });
        } else {
            requestDeviceCredential(callback);
        }
    }

    private boolean hasEnrolledBiometric() {
        if (Build.VERSION.SDK_INT >= 29) {
            BiometricManager manager = (BiometricManager) activity.getSystemService(Context.BIOMETRIC_SERVICE);
            return manager != null && manager.canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS;
        }
        // API 28's platform prompt supplies the final enrolled/not-enrolled check.
        return true;
    }

    public void requestDeviceCredential(Callback callback) {
        KeyguardManager km = (KeyguardManager) activity.getSystemService(Context.KEYGUARD_SERVICE);
        if (km == null || !km.isDeviceSecure()) { callback.onResult(false); return; }
        Intent intent = km.createConfirmDeviceCredentialIntent("Desbloquear Seguridad", "Confirma tu PIN, patrón o contraseña");
        if (intent == null) { callback.onResult(false); return; }
        pendingCallback = callback;
        activity.startActivityForResult(intent, REQUEST_DEVICE_CREDENTIAL);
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
