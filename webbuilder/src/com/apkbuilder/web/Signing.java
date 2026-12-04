package com.apkbuilder.web;

import java.nio.charset.StandardCharsets;

/**
 * Release signing সহায়তা — Gradle signingConfig block, properties ফাইল, keystore।
 * user keystore দিলে workflow `assembleRelease` চালায়, নাহলে `assembleDebug`।
 */
public final class Signing {
    private Signing() { }

    /** module build.gradle-এ plugins block-এর পরে বসে। */
    public static final String DEFS =
            "def signProps = new java.util.Properties()\n"
          + "def signFile = file('release-sign.properties')\n"
          + "def hasSigning = signFile.exists()\n"
          + "if (hasSigning) {\n"
          + "    signFile.withReader('UTF-8') { signProps.load(it) }\n"
          + "}\n"
          + "\n";

    /** android{} block-এর ভেতরে buildTypes-এর আগে বসে। */
    public static final String SIGNING_CONFIGS =
            "    signingConfigs {\n"
          + "        if (hasSigning) {\n"
          + "            release {\n"
          + "                storeFile file(signProps['storeFile'])\n"
          + "                storePassword signProps['storePassword']\n"
          + "                keyAlias signProps['keyAlias']\n"
          + "                keyPassword signProps['keyPassword']\n"
          + "            }\n"
          + "        }\n"
          + "    }\n"
          + "\n";

    /** buildTypes.release block-এর ভেতরে minifyEnabled-এর পরে বসে। */
    public static final String RELEASE_SIGN_LINE =
            "            if (hasSigning) { signingConfig signingConfigs.release }\n";

    /** app/release-sign.properties ফাইলের কনটেন্ট। */
    public static byte[] propertiesFile(BuildRequest r) {
        String keyPassword = (r.keyPassword != null && !r.keyPassword.isBlank())
                ? r.keyPassword : r.keystorePassword;
        String s = "storeFile=release.keystore\n"
                + "storePassword=" + esc(r.keystorePassword) + "\n"
                + "keyAlias=" + esc(r.keyAlias) + "\n"
                + "keyPassword=" + esc(keyPassword) + "\n";
        return s.getBytes(StandardCharsets.UTF_8);
    }

    /**
     * নতুন keystore তৈরির তথ্য — workflow-এ keytool এটা পড়ে app/release.keystore বানায়।
     * (keystore ফাইল নেই শুধু তথ্য দেওয়া হলে ব্যবহার হয়)
     */
    public static byte[] createPropertiesFile(BuildRequest r) {
        String keyPassword = (r.keyPassword != null && !r.keyPassword.isBlank())
                ? r.keyPassword : r.keystorePassword;
        String dname = (r.dname != null && !r.dname.isBlank()) ? r.dname : "CN=App, O=Bongo Builder, C=BD";
        String s = "storePassword=" + esc(r.keystorePassword) + "\n"
                + "keyAlias=" + esc(r.keyAlias) + "\n"
                + "keyPassword=" + esc(keyPassword) + "\n"
                + "dname=" + esc(dname) + "\n";
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static String esc(String v) {
        if (v == null) return "";
        return v.replace("\\", "\\\\")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");
    }
}
