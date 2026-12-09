package com.apkbuilder.web;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * GitHub repo → build project.
 * Web repo: Paste-code/WebView template-এ বসানো হয়।
 * Android repo: user-এর নিজের Gradle project অক্ষত রেখে শুধু প্রয়োজনীয় অংশ patch করা হয়
 * (app name/package, icon, splash, ads, push, signing) — কোড/ডিপেন্ডেন্সি নষ্ট করা হয় না।
 */
public final class RepoProject {
    private RepoProject() { }

    public static final String WEB = "web";
    public static final String ANDROID = "android";
    public static final String FLUTTER = "flutter";
    public static final String REACT_NATIVE = "reactnative";
    public static final String CAPACITOR = "capacitor";
    public static final String IONIC = "ionic";
    public static final String UNKNOWN = "unknown";

    /** repo zip → folder-এর ভেতরের ফাইল (repo-relative path → bytes)। */
    public static Map<String, byte[]> extract(byte[] zip, String folder) throws IOException {
        Map<String, byte[]> all = new TreeMap<>();
        try (ZipInputStream zin = new ZipInputStream(new ByteArrayInputStream(zip))) {
            ZipEntry e;
            while ((e = zin.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                String name = e.getName().replace('\\', '/');
                int slash = name.indexOf('/');
                if (slash < 0) continue;                       // codeload root folder
                name = name.substring(slash + 1);              // root/{owner-repo-branch}/...
                if (skip(name)) continue;
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = zin.read(buf)) > 0) bos.write(buf, 0, n);
                all.put(name, bos.toByteArray());
            }
        }
        String root = folder == null ? "" : folder.trim().replace('\\', '/');
        while (root.startsWith("/")) root = root.substring(1);
        while (root.endsWith("/")) root = root.substring(0, root.length() - 1);
        if (root.isEmpty() || ".".equals(root)) return all;
        Map<String, byte[]> out = new TreeMap<>();
        String prefix = root + "/";
        for (Map.Entry<String, byte[]> f : all.entrySet()) {
            if (f.getKey().startsWith(prefix)) out.put(f.getKey().substring(prefix.length()), f.getValue());
        }
        return out;
    }

    private static boolean skip(String p) {
        String s = "/" + p.toLowerCase(Locale.ROOT) + "/";
        boolean webBuild = s.contains("/build/web/") || s.contains("/dist/") || s.contains("/www/");
        return s.contains("/.git/") || (s.contains("/build/") && !webBuild)
                || s.contains("/.gradle/") || s.contains("/node_modules/")
                || s.contains("/test/") || s.contains("/androidtest/")
                || p.endsWith(".iml") || p.equals("local.properties") || p.contains("/.");
    }

    /** user-এরUpload করা ZIP — codeload root নেই, পথ যেমন আছে তেমনি রাখি। */
    public static Map<String, byte[]> extractFlat(byte[] zip) throws IOException {
        Map<String, byte[]> out = new TreeMap<>();
        try (ZipInputStream zin = new ZipInputStream(new ByteArrayInputStream(zip))) {
            ZipEntry e;
            while ((e = zin.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                String name = e.getName().replace('\\', '/');
                while (name.startsWith("./")) name = name.substring(2);
                if (name.isEmpty() || name.startsWith("/") || name.contains("..") || skip(name)) continue;
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = zin.read(buf)) > 0) bos.write(buf, 0, n);
                out.put(name, bos.toByteArray());
            }
        }
        return out;
    }

    /** index.html কোন folder-এ আছে (Flutter/Ionic/Capacitor/React web build-ও চিনে)। */
    public static String webRoot(Map<String, byte[]> files) {
        ArrayList<String> roots = new ArrayList<>();
        for (String p : files.keySet()) {
            String low = p.toLowerCase(Locale.ROOT);
            if (!low.endsWith("index.html")) continue;
            String root = p.substring(0, p.length() - "index.html".length());
            while (root.endsWith("/")) root = root.substring(0, root.length() - 1);
            if (!roots.contains(root)) roots.add(root);
        }
        for (String known : new String[]{"build/web", "www", "dist", "build", "public", "out"}) {
            for (String r : roots) if (r.equalsIgnoreCase(known)) return r;
        }
        String best = null;
        for (String r : roots) if (best == null || r.length() < best.length()) best = r;
        return best;
    }

    /** project type detect — support না করা framework-কে পরিষ্কারভাবে বলা যাবে। */
    public static String detect(Map<String, byte[]> files) {
        String web = webRoot(files);
        boolean knownWebBuild = web != null && java.util.Arrays.asList(
                "build/web", "www", "dist", "build", "public", "out").contains(web.toLowerCase(Locale.ROOT));
        if (knownWebBuild) return WEB;

        for (String p : files.keySet()) {
            String l = p.toLowerCase(Locale.ROOT);
            if (l.equals("settings.gradle") || l.equals("settings.gradle.kts")
                    || l.endsWith("/settings.gradle") || l.endsWith("/build.gradle")
                    || l.endsWith("/build.gradle.kts")) return ANDROID;
        }
        if (web != null) return WEB;

        for (String p : files.keySet()) {
            String l = p.toLowerCase(Locale.ROOT);
            if (l.endsWith("/pubspec.yaml") || l.equals("pubspec.yaml")) return FLUTTER;
            if (l.endsWith("capacitor.config.json") || l.endsWith("capacitor.config.ts")) return CAPACITOR;
            if (l.endsWith("ionic.config.json")) return IONIC;
        }
        byte[] pkg = files.get("package.json");
        if (pkg != null && new String(pkg, StandardCharsets.UTF_8).contains("react-native")) return REACT_NATIVE;
        return UNKNOWN;
    }

    /** UI-তে দেখানোর জন্য support ম্যাসেজ। */
    public static String supportMessage(String type) {
        switch (type) {
            case FLUTTER: return "Flutter project — native APK/AAB build support করা হয়েছে (flutter build)।";
            case REACT_NATIVE: return "React Native project — native APK/AAB build support করা হয়েছে (Gradle)।";
            case CAPACITOR: return "Capacitor project — native APK/AAB build support করা হয়েছে (Capacitor + Gradle)।";
            case IONIC: return "Ionic project — native APK/AAB build support করা হয়েছে (Capacitor + Gradle)।";
            case UNKNOWN: return "Project type শনাক্ত করা যায়নি — index.html (web) বা Gradle (Android) file রাখো। Backend কোড (Python/PHP/Node) APK হয় না; Website link mode ব্যবহার করো।";
            default: return "";
        }
    }

    /** repo files → GitHub Actions-এ push করার মতো project map। */
    public static Map<String, byte[]> generate(BuildRequest r, Map<String, byte[]> repo, String type)
            throws IOException {
        if (WEB.equals(type)) {
            r.websiteUrl = "file:///android_asset/index.html";
            Map<String, byte[]> files = WebViewTemplate.generate(r);
            String web = webRoot(repo);
            String prefix = (web == null || web.isEmpty() || web.equals(".")) ? "" : web + "/";
            for (Map.Entry<String, byte[]> f : repo.entrySet()) {
                String key = f.getKey();
                if (!prefix.isEmpty()) {
                    if (!key.startsWith(prefix)) continue;
                    key = key.substring(prefix.length());
                }
                if (key.isEmpty()) continue;
                files.put("app/src/main/assets/" + key, f.getValue());
            }
            return files;
        }
        boolean nativeBuild = FLUTTER.equals(type) || REACT_NATIVE.equals(type)
                || CAPACITOR.equals(type) || IONIC.equals(type);
        if (!ANDROID.equals(type) && !nativeBuild) {
            throw new IllegalArgumentException(supportMessage(type));
        }

        Map<String, byte[]> files = new TreeMap<>(repo);
        if (nativeBuild) files.put("bongo-native", type.getBytes(StandardCharsets.UTF_8));
        String module = findModule(repo);
        String base = module.isEmpty() ? "" : module + "/";
        String src = base + "src/main/";
        String ns = projectNamespace(repo, r);
        String javaDir = src + "java/" + ns.replace('.', '/') + "/";
        String res = src + "res/";
        String appGradle = module.isEmpty() ? "build.gradle" : module + "/build.gradle";
        if (!files.containsKey(appGradle)) {
            appGradle = module.isEmpty() ? "build.gradle.kts" : module + "/build.gradle.kts";
        }
        String manifest = src + "AndroidManifest.xml";

        // app name override — আগের strings.xml-এই বদলাই (duplicate resource এড়াতে)
        setStringResource(files, res, "app_name", r.appName);
        for (Map.Entry<String, byte[]> f : repo.entrySet()) {
            if (!(f.getKey().endsWith(".java") || f.getKey().endsWith(".kt"))) continue;
            if (new String(f.getValue(), StandardCharsets.UTF_8).contains("default_web_client_id")) {
                setStringResource(files, res, "default_web_client_id", "YOUR_WEB_CLIENT_ID");
                break;
            }
        }
        byte[] ag = files.get(appGradle);
        if (ag != null) {
            String g = patchGradle(new String(ag, StandardCharsets.UTF_8), r);
            files.put(appGradle, g.getBytes(StandardCharsets.UTF_8));
        }
        for (String rootPath : new String[]{"build.gradle", "android/build.gradle", "android/build.gradle.kts"}) {
            byte[] rootGradle = files.get(rootPath);
            if (rootGradle == null) continue;
            String g = new String(rootGradle, StandardCharsets.UTF_8);
            if (r.push && !g.contains("com.google.gms.google-services")) {
                g = insertAfterBlock(g, "plugins {", "    id 'com.google.gms.google-services' version '4.4.2' apply false\n");
            }
            files.put(rootPath, g.getBytes(StandardCharsets.UTF_8));
        }

        // manifest: permissions, ads app, FCM service, splash launcher
        byte[] mf = files.get(manifest);
        String launcher = mf == null ? null : findLauncher(new String(mf, StandardCharsets.UTF_8));
        if (mf != null) {
            String m = patchManifest(new String(mf, StandardCharsets.UTF_8), r, base, ns);
            files.put(manifest, m.getBytes(StandardCharsets.UTF_8));
        }

        // icon override (form icon → sve mipmap densities)
        if (r.iconBytes != null) {
            java.awt.image.BufferedImage img = IconScaler.read(r.iconBytes);
            if (img != null) {
                int[] sizes = {48, 72, 96, 144, 192};
                String[] dirs = {"mipmap-mdpi", "mipmap-hdpi", "mipmap-xhdpi", "mipmap-xxhdpi", "mipmap-xxxhdpi"};
                for (int i = 0; i < sizes.length; i++) {
                    files.put(res + dirs[i] + "/ic_launcher.png", IconScaler.scalePng(img, sizes[i]));
                }
            }
        }

        // ads: AdMob ids + Application class
        if (r.ads) {
            setStringResource(files, res, "admob_app_id", id(r.admobAppId, WebViewTemplate.TEST_ADMOB_APP_ID));
            setStringResource(files, res, "admob_banner_id", id(r.admobBannerId, WebViewTemplate.TEST_ADMOB_BANNER_ID));
            if (r.adsInter) {
                setStringResource(files, res, "admob_inter_id", id(r.admobInterId, WebViewTemplate.TEST_ADMOB_INTERSTITIAL_ID));
                setStringResource(files, res, "inter_interval", String.valueOf(r.interIntervalMin));
            }
            files.put(javaDir + "GeneratedApp.java", SourceTemplate.generatedApp(r, ns));
        }

        // push: service + google-services.json
        if (r.push) {
            files.put(javaDir + "MyFirebaseMessagingService.java", fcmService(r, ns));
            files.put(appGradle.substring(0, appGradle.lastIndexOf('/')) + "/google-services.json",
                    r.googleServicesJson.getBytes(StandardCharsets.UTF_8));
        }

        // splash: activity + layout + color (launcher change handled in patchManifest)
        if (r.splash) {
            files.put(res + "values/splash_color.xml",
                    ("<resources>\n    <color name=\"bongo_splash_bg\">" + esc(splashColor(r)) + "</color>\n</resources>\n")
                            .getBytes(StandardCharsets.UTF_8));
            files.put(res + "layout/activity_bongo_splash.xml",
                    ("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n"
                      + "<FrameLayout xmlns:android=\"http://schemas.android.com/apk/res/android\"\n"
                      + "    android:layout_width=\"match_parent\" android:layout_height=\"match_parent\"\n"
                      + "    android:background=\"@color/bongo_splash_bg\">\n"
                      + "    <ImageView android:layout_width=\"wrap_content\" android:layout_height=\"wrap_content\"\n"
                      + "        android:layout_gravity=\"center\" android:src=\"@mipmap/ic_launcher\" />\n"
                      + "</FrameLayout>\n").getBytes(StandardCharsets.UTF_8));
            files.put(javaDir + "BongoSplashActivity.java",
                    ("package " + ns + ";\n\n"
                      + "import android.app.Activity;\n"
                      + "import android.content.Intent;\nimport android.os.Bundle;\nimport android.os.Handler;\n"
                      + "import android.os.Looper;\n\n"
                      + "public class BongoSplashActivity extends Activity {\n"
                      + "    @Override protected void onCreate(Bundle b) {\n"
                      + "        super.onCreate(b);\n        setContentView(R.layout.activity_bongo_splash);\n"
                      + "        new Handler(Looper.getMainLooper()).postDelayed(() -> {\n"
                      + "            try {\n"
                      + "                Class<?> target = Class.forName(\"" + escJava(launcher == null ? ns + ".MainActivity" : launcher) + "\");\n"
                      + "                Intent i = new Intent(this, target);\n"
                      + "                i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);\n"
                      + "                startActivity(i);\n"
                      + "            } catch (Exception ignored) { }\n"
                      + "            finish();\n        }, " + (r.splashSeconds * 1000L) + "L);\n"
                      + "    }\n}\n").getBytes(StandardCharsets.UTF_8));
        }

        // signing: properties + workflow keytool step-এর জন্য তথ্য
        if (r.signing) {
            if (r.keystoreBytes != null) files.put(appGradle.substring(0, appGradle.lastIndexOf('/')) + "/release.keystore", r.keystoreBytes);
            else if (r.createKeystore) files.put(appGradle.substring(0, appGradle.lastIndexOf('/')) + "/release-keystore-create.properties", Signing.createPropertiesFile(r));
            files.put(appGradle.substring(0, appGradle.lastIndexOf('/')) + "/release-sign.properties", Signing.propertiesFile(r));
        }
        return files;
    }

    // ---------------------------------------------------------------- helpers

    /** project-এর আসল namespace (Gradle বা source path থেকে) — injected class-এর package এটাই হতে হবে। */
    private static String projectNamespace(Map<String, byte[]> files, BuildRequest r) {
        for (String p : new String[]{"app/build.gradle.kts", "app/build.gradle",
                "android/app/build.gradle.kts", "android/app/build.gradle",
                "build.gradle.kts", "build.gradle"}) {
            byte[] b = files.get(p);
            if (b == null) continue;
            String s = new String(b, StandardCharsets.UTF_8);
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("namespace\\s*=?\\s*['\"]([^'\"]+)['\"]").matcher(s);
            if (m.find()) return m.group(1);
        }
        for (String p : files.keySet()) {
            int at = p.indexOf("/src/main/java/");
            if (at < 0 || !(p.endsWith(".java") || p.endsWith(".kt"))) continue;
            String rest = p.substring(at + "/src/main/java/".length());
            int slash = rest.lastIndexOf('/');
            if (slash > 0) return rest.substring(0, slash).replace('/', '.');
        }
        return r.packageName;
    }

    private static String findLauncher(String manifest) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?s)<activity[^>]*android:name=\"([^\"]+)\"[^>]*>.*?</activity>").matcher(manifest);
        while (m.find()) {
            String blk = m.group();
            if (blk.contains("android.intent.action.MAIN") && blk.contains("android.intent.category.LAUNCHER")) {
                return m.group(1).startsWith(".") ? manifestPackage(manifest) + m.group(1) : m.group(1);
            }
        }
        return null;
    }

    private static String manifestPackage(String manifest) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("package=\"([^\"]+)\"").matcher(manifest);
        return m.find() ? m.group(1) : "";
    }

    private static String escJava(String s) {
        return s == null ? "" : s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String findModule(Map<String, byte[]> files) {
        for (String p : files.keySet()) {
            if (!p.endsWith("/build.gradle") && !p.endsWith("/build.gradle.kts")) continue;
            String s = new String(files.get(p), StandardCharsets.UTF_8);
            if (s.contains("com.android.application")) {
                String prefix = p.substring(0, p.lastIndexOf('/'));
                if (prefix.endsWith("/src")) prefix = prefix.substring(0, prefix.length() - 4);
                if (prefix.equals("app")) return "app";
                if (prefix.isEmpty() || !prefix.contains("/")) return "";
                return prefix;
            }
        }
        return "app";
    }

    private static String patchGradle(String g, BuildRequest r) {
        if (!g.contains("hasSigning") && r.signing) g = Signing.DEFS + g;
        if (r.push && !g.contains("com.google.gms.google-services")) {
            g = insertAfterBlock(g, "plugins {", "    id 'com.google.gms.google-services'\n");
        }
        StringBuilder deps = new StringBuilder();
        if (r.ads) deps.append("    implementation 'com.google.android.gms:play-services-ads:23.3.0'\n");
        if (r.push) deps.append("    implementation platform('com.google.firebase:firebase-bom:33.7.0')\n")
                          .append("    implementation 'com.google.firebase:firebase-messaging'\n");
        if (deps.length() > 0) g = insertBeforeClosing(g, "dependencies {", deps.toString());
        if (r.signing) {
            boolean hasSigningConfig = g.contains("signingConfigs {");
            boolean hasReleaseSigning = g.contains("signingConfig signingConfigs.release");
            if (!hasSigningConfig) g = insertAfterLine(g, "android {", Signing.SIGNING_CONFIGS);
            if (!hasReleaseSigning) {
                if (g.contains("buildTypes {")) {
                    int bt = g.indexOf("buildTypes {");
                    int rel = g.indexOf("release {", bt);
                    if (rel >= 0) g = insertAfterOccurrence(g, "release {", bt, Signing.RELEASE_SIGN_LINE);
                    else g = insertAfterLine(g, "buildTypes {", "    release {\n" + Signing.RELEASE_SIGN_LINE + "    }\n");
                } else {
                    g = insertAfterLine(g, "android {", "    buildTypes {\n        release {\n" + Signing.RELEASE_SIGN_LINE + "        }\n    }\n");
                }
            }
        }
        if (g.contains("defaultConfig {")) {
            g = g.replaceFirst("(?m)^(\\s*)applicationId\\s+[\"'].*?[\"']",
                    "$1applicationId \"" + r.packageName + "\"");
            if (!g.contains("applicationId")) {
                g = insertAfterLine(g, "defaultConfig {", "        applicationId \"" + r.packageName + "\"\n");
            }
        }
        return g;
    }

    private static String patchManifest(String m, BuildRequest r, String module, String ns) {
        if (r.push && !m.contains("POST_NOTIFICATIONS")) {
            m = m.replace("<application", "    <uses-permission android:name=\"android.permission.POST_NOTIFICATIONS\" />\n\n    <application");
        }
        if (r.ads) {
            int i = m.indexOf("<application");
            if (i >= 0) {
                int end = m.indexOf('>', i);
                String tag = m.substring(i, end);
                if (!tag.contains("android:name")) {
                    m = m.substring(0, end) + " android:name=\"" + ns + ".GeneratedApp\"" + m.substring(end);
                }
                m = m.replace("</application>", "        <meta-data\n"
                        + "            android:name=\"com.google.android.gms.ads.APPLICATION_ID\"\n"
                        + "            android:value=\"@string/admob_app_id\" />\n"
                        + "</application>");
            }
        }
        if (r.push) {
            m = m.replace("</application>", "        <service android:name=\".MyFirebaseMessagingService\" android:exported=\"false\">\n"
                    + "            <intent-filter><action android:name=\"com.google.firebase.MESSAGING_EVENT\" /></intent-filter>\n"
                    + "        </service>\n    </application>");
        }
        if (r.splash) {
            java.util.regex.Matcher am = java.util.regex.Pattern
                    .compile("(?s)<activity[^>]*>.*?</activity>").matcher(m);
            StringBuffer sb = new StringBuffer();
            boolean changed = false;
            while (am.find()) {
                String blk = am.group();
                if (blk.contains("android.intent.action.MAIN") && blk.contains("android.intent.category.LAUNCHER") && !changed) {
                    String splash = "<activity android:name=\"" + ns + ".BongoSplashActivity\" android:exported=\"true\">\n"
                            + "            <intent-filter><action android:name=\"android.intent.action.MAIN\" />"
                            + "<category android:name=\"android.intent.category.LAUNCHER\" /></intent-filter>\n"
                            + "        </activity>\n        ";
                    String launcher = blk.replace("<action android:name=\"android.intent.action.MAIN\" />", "")
                            .replace("<category android:name=\"android.intent.category.LAUNCHER\" />", "")
                            .replaceAll("(?s)<intent-filter>\\s*</intent-filter>", "")
                            .replace("android:exported=\"true\"", "android:exported=\"false\"");
                    am.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(splash + launcher));
                    changed = true;
                }
            }
            am.appendTail(sb);
            m = sb.toString();
        }
        return m;
    }

    private static byte[] fcmService(BuildRequest r, String ns) {
        return ("package " + ns + ";\n\n"
                + "import android.app.NotificationChannel;\nimport android.app.NotificationManager;\n"
                + "import android.app.PendingIntent;\nimport android.content.Intent;\nimport android.os.Build;\n"
                + "import androidx.core.app.NotificationCompat;\n"
                + "import com.google.firebase.messaging.FirebaseMessagingService;\n"
                + "import com.google.firebase.messaging.RemoteMessage;\n\n"
                + "public class MyFirebaseMessagingService extends FirebaseMessagingService {\n"
                + "    @Override public void onMessageReceived(RemoteMessage msg) {\n"
                + "        RemoteMessage.Notification n = msg.getNotification();\n        if (n == null) return;\n"
                + "        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);\n"
                + "        String ch = \"general\";\n"
                + "        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(\n"
                + "                new NotificationChannel(ch, \"General\", NotificationManager.IMPORTANCE_DEFAULT));\n"
                + "        Intent i = getPackageManager().getLaunchIntentForPackage(getPackageName());\n"
                + "        PendingIntent pi = PendingIntent.getActivity(this, 0, i,\n"
                + "                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);\n"
                + "        nm.notify((int) System.currentTimeMillis(), new NotificationCompat.Builder(this, ch)\n"
                + "                .setSmallIcon(android.R.drawable.ic_dialog_info)\n"
                + "                .setContentTitle(n.getTitle() == null ? \"" + esc(r.appName) + "\" : n.getTitle())\n"
                + "                .setContentText(n.getBody() == null ? \"\" : n.getBody())\n"
                + "                .setContentIntent(pi).setAutoCancel(true).build());\n"
                + "    }\n}\n").getBytes(StandardCharsets.UTF_8);
    }

    private static void setStringResource(Map<String, byte[]> files, String resDir, String name, String value) {
        String tag = "<string name=\"" + name + "\"";
        for (String path : files.keySet()) {
            if (!path.startsWith(resDir + "values/") || !path.endsWith(".xml")) continue;
            String s = new String(files.get(path), StandardCharsets.UTF_8);
            int i = s.indexOf(tag);
            if (i < 0) continue;
            int gt = s.indexOf('>', i);
            int close = s.indexOf("</string>", gt);
            if (gt < 0 || close < 0) continue;
            s = s.substring(0, i) + tag + ">" + esc(value) + s.substring(close);
            files.put(path, s.getBytes(StandardCharsets.UTF_8));
            return;
        }
        files.put(resDir + "values/bongo_" + name + ".xml",
                ("<resources>\n    " + tag + ">" + esc(value) + "</string>\n</resources>\n")
                        .getBytes(StandardCharsets.UTF_8));
    }

    private static void putXmlResource(Map<String, byte[]> files, String resDir, String name, String xml) {
        String path = resDir + name;
        byte[] old = files.get(path);
        if (old == null) { files.put(path, xml.getBytes(StandardCharsets.UTF_8)); return; }
        String s = new String(old, StandardCharsets.UTF_8);
        if (s.contains("</resources>")) {
            s = s.replace("</resources>", xml.substring(xml.indexOf('\n') + 1, xml.lastIndexOf("</resources>")) + "</resources>");
        }
        files.put(path, s.getBytes(StandardCharsets.UTF_8));
    }

    private static String insertAfterBlock(String s, String marker, String line) {
        int i = s.indexOf(marker);
        if (i < 0) return s;
        int end = s.indexOf('}', i);
        if (end < 0) return s;
        return s.substring(0, end) + line + s.substring(end);
    }

    private static String insertBeforeClosing(String s, String marker, String block) {
        int i = s.indexOf(marker);
        if (i < 0) return s + "\ndependencies {\n" + block + "}\n";
        int depth = 0, start = s.indexOf('{', i);
        for (int p = start; p < s.length(); p++) {
            if (s.charAt(p) == '{') depth++;
            else if (s.charAt(p) == '}') {
                depth--;
                if (depth == 0) return s.substring(0, p) + block + s.substring(p);
            }
        }
        return s;
    }

    private static String insertAfterLine(String s, String marker, String block) {
        return insertAfterOccurrence(s, marker, 0, block);
    }

    private static String insertAfterOccurrence(String s, String marker, int from, String block) {
        int i = s.indexOf(marker, from);
        if (i < 0) return s;
        int end = s.indexOf('\n', i);
        if (end < 0) end = s.length();
        return s.substring(0, end + 1) + block + s.substring(end + 1);
    }

    private static String id(String v, String fallback) {
        return v == null || v.isBlank() ? fallback : v.trim();
    }

    private static String splashColor(BuildRequest r) {
        String c = r.splashColor;
        return c == null || !c.matches("#[0-9a-fA-F]{6}") ? "#FFFFFF" : c;
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
