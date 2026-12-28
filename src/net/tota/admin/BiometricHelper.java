package net.tota.admin;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Build;
import android.os.CancellationSignal;

import java.util.concurrent.Executor;

/**
 * Fingerprint unlock via the platform BiometricPrompt (API 28+).
 * PIN remains the fallback; this only gates the UI like the PIN does.
 */
final class BiometricHelper {
    interface Callback {
        void onSuccess();
        void onError(String message);
    }

    private BiometricHelper() {}

    /** True when the device has biometric hardware with something enrolled. */
    static boolean isAvailable(Context c) {
        if (Build.VERSION.SDK_INT < 28) return false;
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                BiometricManager bm = c.getSystemService(BiometricManager.class);
                if (bm != null) {
                    int result = Build.VERSION.SDK_INT >= 30
                            ? bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK)
                            : bm.canAuthenticate();
                    return result == BiometricManager.BIOMETRIC_SUCCESS;
                }
            }
            PackageManager pm = c.getPackageManager();
            boolean hw = pm.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT)
                    || pm.hasSystemFeature("android.hardware.biometrics.face")
                    || pm.hasSystemFeature("android.hardware.biometrics.iris");
            KeyguardManager km = (KeyguardManager) c.getSystemService(Context.KEYGUARD_SERVICE);
            return hw && km != null && km.isDeviceSecure();
        } catch (Exception e) {
            return false;
        }
    }

    static void authenticate(Activity activity, Callback callback) {
        if (Build.VERSION.SDK_INT < 28) {
            callback.onError("البصمة غير مدعومة على إصدار أندرويد هذا");
            return;
        }
        try {
            Executor executor = activity.getMainExecutor();
            BiometricPrompt prompt = new BiometricPrompt.Builder(activity)
                    .setTitle("فتح إدارة توتانت")
                    .setSubtitle("استخدم بصمتك لفتح التطبيق")
                    .setNegativeButton("استخدام PIN", executor,
                            (dialog, which) -> callback.onError("تم اختيار PIN"))
                    .build();
            prompt.authenticate(new CancellationSignal(), executor,
                    new BiometricPrompt.AuthenticationCallback() {
                        @Override
                        public void onAuthenticationSucceeded(
                                BiometricPrompt.AuthenticationResult result) {
                            callback.onSuccess();
                        }

                        @Override
                        public void onAuthenticationError(int errorCode, CharSequence errString) {
                            callback.onError(errString == null ? "تعذر التحقق بالبصمة"
                                    : errString.toString());
                        }

                        @Override
                        public void onAuthenticationFailed() {
                            // Keep the prompt open; Android counts attempts itself.
                        }
                    });
        } catch (Exception e) {
            callback.onError("تعذر تشغيل البصمة: " + e.getMessage());
        }
    }
}
