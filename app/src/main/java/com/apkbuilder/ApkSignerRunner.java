package com.apkbuilder;

import com.android.apksig.ApkSigner;
import com.android.apksig.ApkVerifier;

import java.io.File;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.Collections;

/** Signs / verifies APKs with the real apksig library (v1 + v2 + v3), in-process. */
public final class ApkSignerRunner {
    private ApkSignerRunner() {}

    public static void sign(File inApk, File outApk, File keystore, String ksType, String storePass,
                            String alias, String keyPass, int minSdk, BuildLogger log) throws BuildException {
        try {
            PrivateKey key = KeystoreManager.loadKey(keystore, ksType, storePass, alias, keyPass);
            X509Certificate cert = KeystoreManager.loadCert(keystore, ksType, storePass, alias);
            if (key == null || cert == null) throw new BuildException("Signing", "Alias '" + alias + "' not found in keystore");
            ApkSigner.SignerConfig signerConfig = new ApkSigner.SignerConfig.Builder(
                    "builder-key", key, Collections.singletonList(cert)).build();
            // v1 MUST stay on for old phones (minSdk < 24 can't read v2/v3 at all).
            // v2 needs API 24+ (Android 7.0), v3 needs API 28+ (Android 9).
            // Enabling all three is how one APK installs on every version:
            // old phones verify v1, new phones verify v2/v3.
            ApkSigner.Builder b = new ApkSigner.Builder(Collections.singletonList(signerConfig))
                    .setInputApk(inApk)
                    .setOutputApk(outApk)
                    .setMinSdkVersion(Math.max(1, minSdk))
                    .setV1SigningEnabled(true)
                    .setV2SigningEnabled(minSdk < 24 ? false : true)
                    .setV3SigningEnabled(minSdk < 28 ? false : true)
                    .setCreatedBy("APK Builder");
            if (minSdk < 24) {
                // Old-phone APK: v1-only. Warn once so nobody is surprised that
                // Play-style v2/v3 checks don't apply to this APK.
                if (log != null) log.log("APK Signer", "minSdk " + minSdk + " < 24: signing v1-only (v2 needs 24+, v3 needs 28+)");
            }
            b.build().sign();
            String schemes = "v1" + (minSdk >= 24 ? "+v2" : "") + (minSdk >= 28 ? "+v3" : "");
            log.log("APK Signer", "Signed with " + schemes + ": " + outApk.getName());
        } catch (BuildException e) {
            throw e;
        } catch (Exception e) {
            throw new BuildException("Signing", "Signing failed: " + e);
        }
    }

    public static boolean verify(File apk, int minSdk, BuildLogger log) {
        try {
            ApkVerifier.Result result = new ApkVerifier.Builder(apk).setMinCheckedPlatformVersion(minSdk).build().verify();
            if (result.isVerified()) {
                log.log("APK Signer", "Verification OK (v1=" + result.isVerifiedUsingV1Scheme()
                        + " v2=" + result.isVerifiedUsingV2Scheme() + " v3=" + result.isVerifiedUsingV3Scheme() + ")");
                return true;
            }
            for (ApkVerifier.IssueWithParams e : result.getErrors()) log.log("APK Signer", "Verify error: " + e);
            return false;
        } catch (Exception e) {
            log.log("APK Signer", "Verification threw: " + e);
            return false;
        }
    }
}
