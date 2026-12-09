package com.apkbuilder.web;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * User-এর Java source ZIP থেকে সম্পূর্ণ Android project তৈরি করে।
 * - .java ফাইল package declaration অনুযায়ী সাজানো হয়
 * - res/ ও assets/ প্রজেক্টে বসে, libs/ এর jar/aar dependency হয়
 * - android.support.* import গুলো androidx-এ convert হয়
 * - AndroidManifest.xml ও Gradle ফাইল স্বয়ংক্রিয়ভাবে তৈরি হয়
 * - ঐচ্ছিক: AdMob বিজ্ঞাপন, Firebase Push Notification
 */
public final class SourceTemplate {

    /** User-এর কোডে যে সমস্যা পাওয়া গেছে — 400 হিসেবে দেখানো হবে। */
    public static class SourceBuildException extends IllegalArgumentException {
        public SourceBuildException(String msg) { super(msg); }
    }

    private SourceTemplate() { }

    // --------------------------------------------------- support → androidx map

    /** নির্দিষ্ট ম্যাপিং আগে, catch-all পরে — ক্রম গুরুত্বপূর্ণ। */
    private static final String[][] IMPORT_MAP = {
        {"android.support.v4.app.ActivityCompat", "androidx.core.app.ActivityCompat"},
        {"android.support.v4.app.NotificationCompat", "androidx.core.app.NotificationCompat"},
        {"android.support.v4.app.FragmentActivity", "androidx.fragment.app.FragmentActivity"},
        {"android.support.v4.app.FragmentManager", "androidx.fragment.app.FragmentManager"},
        {"android.support.v4.app.Fragment", "androidx.fragment.app.Fragment"},
        {"android.support.v4.content.ContextCompat", "androidx.core.content.ContextCompat"},
        {"android.support.v4.content.LocalBroadcastManager", "androidx.core.content.LocalBroadcastManager"},
        {"android.support.v4.view.PagerAdapter", "androidx.viewpager.widget.PagerAdapter"},
        {"android.support.v4.view.ViewPager", "androidx.viewpager.widget.ViewPager"},
        {"android.support.v4.widget.SwipeRefreshLayout", "androidx.swiperefreshlayout.widget.SwipeRefreshLayout"},
        {"android.support.design.widget.TabLayout", "com.google.android.material.tabs.TabLayout"},
        {"android.support.design.widget.Snackbar", "com.google.android.material.snackbar.Snackbar"},
        {"android.support.design.widget.FloatingActionButton", "com.google.android.material.floatingactionbutton.FloatingActionButton"},
        {"android.support.design.widget.NavigationView", "com.google.android.material.navigation.NavigationView"},
        {"android.support.design.widget.BottomNavigationView", "com.google.android.material.bottomnavigation.BottomNavigationView"},
        {"android.support.design.widget.TextInputLayout", "com.google.android.material.textfield.TextInputLayout"},
        {"android.support.design.widget.AppBarLayout", "com.google.android.material.appbar.AppBarLayout"},
        {"android.support.design.widget.CollapsingToolbarLayout", "com.google.android.material.appbar.CollapsingToolbarLayout"},
        {"android.support.design.", "com.google.android.material."},
        {"android.support.v7.", "androidx.appcompat."},
        {"android.support.v4.", "androidx.core."},
        {"android.support.annotation.", "androidx.annotation."},
        {"android.support.multidex.", "androidx.multidex."},
        {"android.support.v13.", "androidx.legacy."},
    };

    private static final Pattern PKG_PATTERN_SRC =
            Pattern.compile("^\\s*package\\s+([A-Za-z_][A-Za-z0-9_.]*)\\s*;", Pattern.MULTILINE);
    private static final Pattern PKG_PATTERN_KT =
            Pattern.compile("^\\s*package\\s+([A-Za-z_][A-Za-z0-9_.]*)\\s*$", Pattern.MULTILINE);
    private static final Pattern CLASS_EXTENDS =
            Pattern.compile("\\bclass\\s+([A-Za-z_][A-Za-z0-9_]*)\\s+extends\\s+([A-Za-z_][A-Za-z0-9_.]*)");
    // Kotlin: class Foo : AppCompatActivity(), ... — superclass ধরা
    private static final Pattern KOTLIN_ACTIVITY =
            Pattern.compile("\\bclass\\s+([A-Za-z_][A-Za-z0-9_]*)\\s*(\\([^)]*\\))?\\s*:\\s*([A-Za-z_][A-Za-z0-9_.]*)");
    private static final int MAX_ZIP_BYTES = 40 * 1024 * 1024;

    // ================================================================== generate

    public static Map<String, byte[]> generate(BuildRequest r) {
        String pkg = r.packageName;
        boolean ads = r.ads;
        boolean push = r.push;

        // ---------------- ZIP পড়া ও শ্রেণিবিভাগ ------------------------------
        Map<String, byte[]> resFiles = new TreeMap<>();
        Map<String, byte[]> assetFiles = new TreeMap<>();
        Map<String, byte[]> libFiles = new TreeMap<>();
        Map<String, byte[]> jniFiles = new TreeMap<>();          // jniLibs (native .so)
        Map<String, String> javaPackages = new TreeMap<>();     // className → package
        Map<String, String> javaContents = new TreeMap<>();     // className → rewritten code
        Map<String, String> ktPackages = new TreeMap<>();       // Kotlin className → package
        Map<String, String> ktContents = new TreeMap<>();       // Kotlin className → code
        TreeSet<String> activities = new TreeSet<>();
        boolean userHasIcons = false;

        try (ZipInputStream zin = new ZipInputStream(new ByteArrayInputStream(r.sourceZip))) {
            ZipEntry e;
            while ((e = zin.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                String name = normalize(e.getName());
                if (name == null || skip(name)) continue;
                byte[] data = readAll(zin);

                if (name.endsWith(".kt")) {
                    String code = new String(data, StandardCharsets.UTF_8);
                    String cls = classNameOf(name);
                    String declaredPkg = packageOfKt(code);
                    if (declaredPkg == null) declaredPkg = pkg;
                    ktPackages.put(cls, declaredPkg);
                    ktContents.put(cls, patchMissingElse(rewriteImports(code)));
                    Matcher m = KOTLIN_ACTIVITY.matcher(code);
                    while (m.find()) {
                        String superCls = m.group(3);
                        if (superCls.endsWith("Activity") || superCls.endsWith("AppCompatActivity")) {
                            activities.add(declaredPkg + "." + m.group(1));
                            break;
                        }
                    }
                    continue;
                }
                if (name.endsWith(".java")) {
                    String code = new String(data, StandardCharsets.UTF_8);
                    String cls = classNameOf(name);
                    String declaredPkg = packageOf(code);
                    if (declaredPkg == null) declaredPkg = pkg; // package না থাকলে root package
                    javaPackages.put(cls, declaredPkg);
                    javaContents.put(cls, rewriteImports(code));
                    Matcher m = CLASS_EXTENDS.matcher(code);
                    while (m.find()) {
                        String superCls = m.group(2);
                        if (superCls.endsWith("Activity") || superCls.endsWith("AppCompatActivity")) {
                            activities.add(declaredPkg + "." + cls);
                            break;
                        }
                    }
                    continue;
                }
                if (name.endsWith(".jar") || name.endsWith(".aar")) {
                    libFiles.put(baseName(name), data);
                    continue;
                }
                int resIdx = resFolderIndex(name);
                if (resIdx >= 0) {
                    String rest = name.substring(resIdx + 4);
                    if (!rest.isEmpty()) {
                        resFiles.put(rest, data);
                        if (rest.matches("(?i)mipmap.*/ic_launcher\\.(png|xml|webp|jpg)")) userHasIcons = true;
                    }
                    continue;
                }
                int assetIdx = assetFolderIndex(name);
                if (assetIdx >= 0) {
                    String rest = name.substring(assetIdx + 7);
                    if (!rest.isEmpty()) assetFiles.put(rest, data);
                    continue;
                }
                int jniIdx = jniFolderIndex(name);
                if (jniIdx >= 0) {
                    String rest = name.substring(jniIdx + 8);
                    if (!rest.isEmpty()) jniFiles.put(rest, data);
                    continue;
                }
                // বাকি ফাইল (README ইত্যাদি) — উপেক্ষা
            }
        } catch (IOException ioe) {
            throw new SourceBuildException("Could not read ZIP: " + ioe.getMessage());
        }

        if (r.sourceZip.length > MAX_ZIP_BYTES) {
            throw new SourceBuildException("ZIP file too large (max 40 MB)");
        }
        if (javaContents.isEmpty() && ktContents.isEmpty()) {
            throw new SourceBuildException("No Java (.java) or Kotlin (.kt) file found in the ZIP");
        }
        if (activities.isEmpty()) {
            throw new SourceBuildException("No Activity class found — at least one class must "
                    + "extend Activity/AppCompatActivity");
        }

        // Launcher: নামে "main" আছে এমন activity, নাহলে প্রথমটা
        String launcher = null;
        for (String a : activities) {
            if (a.toLowerCase().contains("main")) { launcher = a; break; }
        }
        if (launcher == null) launcher = activities.first();

        // ---------------- সোর্স বসানো (Java + Kotlin) ---------------------------
        Map<String, byte[]> files = new TreeMap<>();
        for (Map.Entry<String, String> j : javaContents.entrySet()) {
            String pkgPath = javaPackages.get(j.getKey()).replace('.', '/');
            files.put("app/src/main/java/" + pkgPath + "/" + j.getKey() + ".java",
                    t(rewriteR(j.getValue(), javaPackages.get(j.getKey()), pkg)));
        }
        for (Map.Entry<String, String> k : ktContents.entrySet()) {
            String pkgPath = ktPackages.get(k.getKey()).replace('.', '/');
            files.put("app/src/main/java/" + pkgPath + "/" + k.getKey() + ".kt",
                    t(rewriteR(k.getValue(), ktPackages.get(k.getKey()), pkg)));
        }
        boolean kotlinUsed = !ktContents.isEmpty();

        // ---------------- Import scan — কোন লাইব্রেরি লাগবে তা শনাক্ত --------------
        Set<String> imports = new TreeSet<>();
        for (String code : javaContents.values()) collectImports(code, imports);
        for (String code : ktContents.values()) collectImports(code, imports);

        boolean materialUsed = false, viewpagerUsed = false, swipeUsed = false;
        boolean compose = false, room = false, navCompose = false, navOther = false,
                recyclerview = false, constraintUsed = false, fragmentUsed = false,
                viewpager2Used = false, kaptRoom = false, litert = false;
        StringBuilder extraDeps = new StringBuilder();   // scan থেকে পাওয়া dependency লাইন
        Set<String> declared = new HashSet<>(javaPackages.values());
        declared.addAll(ktPackages.values());
        declared.add(pkg);
        TreeSet<String> unsupported = new TreeSet<>();
        for (String imp : imports) {
            String dep = depForImport(imp, declared);
            if (dep == null) continue;                  // পরিচিত/নিজের প্যাকেজ
            if (dep.startsWith("!")) {                  // বিশেষ চিহ্ন — flag টগল
                String flag = dep.substring(1);
                switch (flag) {
                    case "compose": compose = true; break;
                    case "room": room = true; kaptRoom = kotlinUsed; break;
                    case "material": materialUsed = true; break;
                    case "viewpager": viewpagerUsed = true; break;
                    case "swipe": swipeUsed = true; break;
                    case "recyclerview": recyclerview = true; break;
                    case "constraint": constraintUsed = true; break;
                    case "fragment": fragmentUsed = true; break;
                    case "viewpager2": viewpager2Used = true; break;
                    case "navcompose": navCompose = true; compose = true; break;
                    case "navother": navOther = true; break;
                    case "litert": litert = true; break;
                }
                continue;
            }
            if (dep.startsWith("?")) {
                unsupported.add(dep.substring(1));
                continue;
            }
            if (!extraDeps.toString().contains(dep)) extraDeps.append("    implementation '").append(dep).append("'\n");
        }
        if (!unsupported.isEmpty() && libFiles.isEmpty()) {
            throw new SourceBuildException("Your project uses libraries that cannot be added automatically: "
                    + String.join(", ", unsupported)
                    + ". Put the library .jar/.aar file in a libs/ folder inside your ZIP and rebuild.");
        }

        // ---------------- res / assets / libs ---------------------------------
        for (Map.Entry<String, byte[]> f : resFiles.entrySet()) {
            files.put("app/src/main/res/" + f.getKey(), f.getValue());
        }
        for (Map.Entry<String, byte[]> f : assetFiles.entrySet()) {
            files.put("app/src/main/assets/" + f.getKey(), f.getValue());
        }
        for (Map.Entry<String, byte[]> f : jniFiles.entrySet()) {
            files.put("app/src/main/jniLibs/" + f.getKey(), f.getValue());
        }
        for (Map.Entry<String, byte[]> f : libFiles.entrySet()) {
            files.put("app/libs/" + f.getKey(), f.getValue());
        }

        // ---------------- strings / colors / theme ----------------------------
        ensureValues(files, "values/strings.xml",
                new String[][]{
                        {"app_name", escapeXml(r.appName)},
                        ads ? new String[]{"admob_app_id", admobAppId(r)} : null,
                        ads ? new String[]{"admob_banner_id", admobBannerId(r)} : null,
                        (ads && r.adsInter) ? new String[]{"admob_inter_id", admobInterId(r)} : null,
                        (ads && r.adsInter) ? new String[]{"inter_interval", String.valueOf(r.interIntervalMin)} : null,
                }, "string");
        boolean needsWebClientId = false;
        for (String c : javaContents.values()) if (c.contains("default_web_client_id")) needsWebClientId = true;
        for (String c : ktContents.values()) if (c.contains("default_web_client_id")) needsWebClientId = true;
        if (needsWebClientId) {
            ensureValues(files, "values/strings.xml",
                    new String[][]{{"default_web_client_id", "YOUR_WEB_CLIENT_ID"}, null}, "string");
        }
        ensureValues(files, "values/colors.xml",
                new String[][]{
                        {"primary", "#E53935"},
                        {"primaryDark", "#B71C1C"},
                        r.splash ? new String[]{"splash_bg", splashColor(r)} : null,
                }, "color");

        // user-এর themes.xml ওভাররাইট না করতে আলাদা নামে থিম
        files.put("app/src/main/res/values/generated_theme.xml", t(
                "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n"
              + "<resources>\n"
              + "    <style name=\"GeneratedTheme\" parent=\"Theme.AppCompat.Light.NoActionBar\">\n"
              + "        <item name=\"colorPrimary\">@color/primary</item>\n"
              + "        <item name=\"colorPrimaryDark\">@color/primaryDark</item>\n"
              + "        <item name=\"colorAccent\">@color/primary</item>\n"
              + "        <item name=\"android:statusBarColor\">@color/primaryDark</item>\n"
              + "    </style>\n"
              + "</resources>\n"));

        // ---------------- Launcher icons ---------------------------------------
        // অগ্রাধিকার: form-এ দেওয়া icon > user res-এর icon > অটো জেনারেট
        java.awt.image.BufferedImage formIcon = r.iconBytes != null ? IconScaler.read(r.iconBytes) : null;
        if (formIcon != null) {
            int[] sizes = {48, 72, 96, 144, 192};
            String[] dirs = {"mipmap-mdpi", "mipmap-hdpi", "mipmap-xhdpi", "mipmap-xxhdpi", "mipmap-xxxhdpi"};
            for (int i = 0; i < sizes.length; i++) {
                files.put("app/src/main/res/" + dirs[i] + "/ic_launcher.png", IconScaler.scalePng(formIcon, sizes[i]));
            }
        } else if (!userHasIcons) {
            int[] sizes = {48, 72, 96, 144, 192};
            String[] dirs = {"mipmap-mdpi", "mipmap-hdpi", "mipmap-xhdpi", "mipmap-xxhdpi", "mipmap-xxxhdpi"};
            for (int i = 0; i < sizes.length; i++) {
                files.put("app/src/main/res/" + dirs[i] + "/ic_launcher.png", WebViewTemplate.iconPng(sizes[i]));
            }
        }

        // ---------------- Splash screen ---------------------------------------
        if (r.splash) {
            java.awt.image.BufferedImage splashSrc = r.splashBytes != null
                    ? IconScaler.read(r.splashBytes)
                    : (formIcon != null ? formIcon : null);
            byte[] splashImg = splashSrc != null ? IconScaler.scaleMax(splashSrc, 480) : WebViewTemplate.iconPng(192);
            files.put("app/src/main/res/drawable/splash.png", splashImg);

            files.put("app/src/main/res/layout/activity_splash.xml", t(
                    "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n"
                  + "<FrameLayout xmlns:android=\"http://schemas.android.com/apk/res/android\"\n"
                  + "    android:layout_width=\"match_parent\"\n"
                  + "    android:layout_height=\"match_parent\"\n"
                  + "    android:background=\"@color/splash_bg\">\n"
                  + "\n"
                  + "    <ImageView\n"
                  + "        android:layout_width=\"wrap_content\"\n"
                  + "        android:layout_height=\"wrap_content\"\n"
                  + "        android:layout_gravity=\"center\"\n"
                  + "        android:contentDescription=\"@string/app_name\"\n"
                  + "        android:src=\"@drawable/splash\" />\n"
                  + "\n"
                  + "</FrameLayout>\n"));

            files.put("app/src/main/java/" + pkg.replace('.', '/') + "/SplashActivity.java", t(
                    "package " + pkg + ";\n"
                  + "\n"
                  + "import android.content.Intent;\n"
                  + "import android.os.Bundle;\n"
                  + "import android.os.Handler;\n"
                  + "import android.os.Looper;\n"
                  + "import androidx.appcompat.app.AppCompatActivity;\n"
                  + "\n"
                  + "public class SplashActivity extends AppCompatActivity {\n"
                  + "\n"
                  + "    @Override\n"
                  + "    protected void onCreate(Bundle savedInstanceState) {\n"
                  + "        super.onCreate(savedInstanceState);\n"
                  + "        setContentView(R.layout.activity_splash);\n"
                  + "        new Handler(Looper.getMainLooper()).postDelayed(() -> {\n"
                  + "            startActivity(new Intent(SplashActivity.this, " + launcher + ".class));\n"
                  + "            finish();\n"
                  + "        }, " + (r.splashSeconds * 1000L) + "L);\n"
                  + "    }\n"
                  + "}\n"));
        }

        // ---------------- Release signing ---------------------------------------
        if (r.signing) {
            if (r.keystoreBytes != null) {
                files.put("app/release.keystore", r.keystoreBytes);
            } else if (r.createKeystore) {
                files.put("app/release-keystore-create.properties", Signing.createPropertiesFile(r));
            }
            files.put("app/release-sign.properties", Signing.propertiesFile(r));
        }

        // ---------------- Gradle ----------------------------------------------
        files.put("settings.gradle", t(
                "pluginManagement {\n"
              + "    repositories {\n"
              + "        google()\n"
              + "        mavenCentral()\n"
              + "        gradlePluginPortal()\n"
              + "    }\n"
              + "}\n"
              + "dependencyResolutionManagement {\n"
              + "    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)\n"
              + "    repositories {\n"
              + "        google()\n"
              + "        mavenCentral()\n"
              + "    }\n"
              + "}\n"
              + "rootProject.name = \"" + r.appName + "\"\n"
              + "include ':app'\n"));

        files.put("build.gradle", t(
                "plugins {\n"
              + "    id 'com.android.application' version '8.5.2' apply false\n"
              + (kotlinUsed ? "    id 'org.jetbrains.kotlin.android' version '" + (litert ? "2.3.0" : "1.9.24") + "' apply false\n" : "")
              + (kotlinUsed && compose && litert ? "    id 'org.jetbrains.kotlin.plugin.compose' version '2.3.0' apply false\n" : "")
              + (kotlinUsed && room ? "    id 'org.jetbrains.kotlin.kapt' version '1.9.24' apply false\n" : "")
              + (push ? "    id 'com.google.gms.google-services' version '4.4.2' apply false\n" : "")
              + "}\n"));

        files.put("gradle.properties", t(
                "org.gradle.jvmargs=-Xmx2048m -Dfile.encoding=UTF-8\n"
              + "android.useAndroidX=true\n"
              + "android.nonTransitiveRClass=false\n"));

        files.put("app/build.gradle", t(
                "plugins {\n"
              + "    id 'com.android.application'\n"
              + (kotlinUsed ? "    id 'org.jetbrains.kotlin.android'\n" : "")
              + (kotlinUsed && compose && litert ? "    id 'org.jetbrains.kotlin.plugin.compose'\n" : "")
              + (kotlinUsed && room ? "    id 'org.jetbrains.kotlin.kapt'\n" : "")
              + (push ? "    id 'com.google.gms.google-services'\n" : "")
              + "}\n"
              + "\n"
              + Signing.DEFS
              + "android {\n"
              + "    namespace '" + pkg + "'\n"
              + "    compileSdk 34\n"
              + "\n"
              + "    defaultConfig {\n"
              + "        applicationId \"" + pkg + "\"\n"
              + "        minSdk " + (litert ? 23 : 21) + "\n"
              + "        targetSdk 34\n"
              + "        versionCode 1\n"
              + "        versionName \"" + r.versionName + "\"\n"
              + "    }\n"
              + "\n"
              + Signing.SIGNING_CONFIGS
              + "    buildTypes {\n"
              + "        release {\n"
              + "            minifyEnabled false\n"
              + Signing.RELEASE_SIGN_LINE
              + "        }\n"
              + "    }\n"
              + "\n"
              + (compose
                  ? "    buildFeatures {\n"
                    + "        compose true\n"
                    + "    }\n"
                    + "\n"
                    + (litert ? "" : "    composeOptions {\n"
                    + "        kotlinCompilerExtensionVersion '1.5.14'\n"
                    + "    }\n"
                    + "\n") : "")
              + "    compileOptions {\n"
              + "        sourceCompatibility JavaVersion.VERSION_1_8\n"
              + "        targetCompatibility JavaVersion.VERSION_1_8\n"
              + "    }\n"
              + (kotlinUsed ? "    kotlinOptions {\n        jvmTarget = '1.8'\n    }\n" : "")
              + "}\n"
              + "\n"
              // kotlin-stdlib duplicate class conflict এড়াতে
              + "configurations.all {\n"
              + "    resolutionStrategy {\n"
              + (kotlinUsed
                  ? "        force 'org.jetbrains.kotlin:kotlin-stdlib:" + (litert ? "2.3.0" : "1.9.24") + "'\n"
                    + "        force 'org.jetbrains.kotlin:kotlin-stdlib-jdk7:1.9.24'\n"
                    + "        force 'org.jetbrains.kotlin:kotlin-stdlib-jdk8:1.9.24'\n"
                  : "        force 'org.jetbrains.kotlin:kotlin-stdlib-jdk7:1.8.22'\n"
                    + "        force 'org.jetbrains.kotlin:kotlin-stdlib-jdk8:1.8.22'\n")
              + "    }\n"
              + "}\n"
              + "\n"
              + "dependencies {\n"
              + (libFiles.isEmpty() ? "" : "    implementation fileTree(dir: 'libs', include: ['*.jar', '*.aar'])\n")
              + "    implementation 'androidx.appcompat:appcompat:1.7.0'\n"
              + "    implementation 'androidx.core:core-ktx:1.13.1'\n"
              + "    implementation 'androidx.activity:activity-ktx:1.9.1'\n"
              + (materialUsed ? "    implementation 'com.google.android.material:material:1.12.0'\n" : "")
              + (viewpagerUsed ? "    implementation 'androidx.viewpager:viewpager:1.0.0'\n" : "")
              + (viewpager2Used ? "    implementation 'androidx.viewpager2:viewpager2:1.1.0'\n" : "")
              + (swipeUsed ? "    implementation 'androidx.swiperefreshlayout:swiperefreshlayout:1.1.0'\n" : "")
              + (recyclerview ? "    implementation 'androidx.recyclerview:recyclerview:1.3.2'\n" : "")
              + (constraintUsed ? "    implementation 'androidx.constraintlayout:constraintlayout:2.1.4'\n" : "")
              + (fragmentUsed ? "    implementation 'androidx.fragment:fragment-ktx:1.8.2'\n" : "")
              + (room
                  ? "    implementation 'androidx.room:room-runtime:2.6.1'\n"
                    + "    implementation 'androidx.room:room-ktx:2.6.1'\n"
                    + (kaptRoom ? "    kapt 'androidx.room:room-compiler:2.6.1'\n"
                                : "    annotationProcessor 'androidx.room:room-compiler:2.6.1'\n") : "")
              + (navOther ? "    implementation 'androidx.navigation:navigation-fragment-ktx:2.7.7'\n"
                          + "    implementation 'androidx.navigation:navigation-ui-ktx:2.7.7'\n" : "")
              + (compose
                  ? "    implementation platform('androidx.compose:compose-bom:2024.06.00')\n"
                    + "    implementation 'androidx.compose.ui:ui'\n"
                    + "    implementation 'androidx.compose.ui:ui-tooling-preview'\n"
                    + "    implementation 'androidx.compose.foundation:foundation'\n"
                    + "    implementation 'androidx.compose.material3:material3'\n"
                    + "    implementation 'androidx.compose.material:material-icons-extended'\n"
                    + "    implementation 'androidx.activity:activity-compose:1.9.1'\n"
                    + (navCompose ? "    implementation 'androidx.navigation:navigation-compose:2.7.7'\n" : "")
                    + "    debugImplementation 'androidx.compose.ui:ui-tooling'\n" : "")
              + (ads ? "    implementation 'com.google.android.gms:play-services-ads:23.3.0'\n" : "")
              + (push ? "    implementation platform('com.google.firebase:firebase-bom:33.7.0')\n"
                       + "    implementation 'com.google.firebase:firebase-messaging'\n" : "")
              + (litert ? "    implementation 'com.google.ai.edge.litert:litert:2.1.4'\n" : "")
              + extraDeps
              + "}\n"));

        // ---------------- Manifest --------------------------------------------
        StringBuilder acts = new StringBuilder();
        if (r.splash) {
            // splash launcher হবে; user-এর সব activity সাধারণভাবে নিবন্ধিত হবে
            for (String a : activities) {
                acts.append("\n        <activity android:name=\"").append(a)
                    .append("\" android:exported=\"false\" />\n");
            }
        } else {
            for (String a : activities) {
                if (a.equals(launcher)) continue;
                acts.append("\n        <activity android:name=\"").append(a)
                    .append("\" android:exported=\"false\" />\n");
            }
        }
        files.put("app/src/main/AndroidManifest.xml", t(
                "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n"
              + "<manifest xmlns:android=\"http://schemas.android.com/apk/res/android\">\n"
              + "\n"
              + "    <uses-permission android:name=\"android.permission.INTERNET\" />\n"
              + "    <uses-permission android:name=\"android.permission.ACCESS_NETWORK_STATE\" />\n"
              + (push ? "    <uses-permission android:name=\"android.permission.POST_NOTIFICATIONS\" />\n" : "")
              + "\n"
              + "    <application\n"
              + "        android:allowBackup=\"true\"\n"
              + "        android:icon=\"@mipmap/ic_launcher\"\n"
              + "        android:label=\"@string/app_name\"\n"
              + "        android:supportsRtl=\"true\"\n"
              + "        android:usesCleartextTraffic=\"true\"\n"
              + (ads ? "        android:name=\"" + pkg + ".GeneratedApp\"\n" : "")
              + "        android:theme=\"@style/GeneratedTheme\">\n"
              + (ads ? "\n"
                      + "        <meta-data\n"
                      + "            android:name=\"com.google.android.gms.ads.APPLICATION_ID\"\n"
                      + "            android:value=\"@string/admob_app_id\" />\n" : "")
              + "\n"
              + (r.splash
                ? "        <activity\n"
                + "            android:name=\"" + pkg + ".SplashActivity\"\n"
                + "            android:exported=\"true\">\n"
                + "            <intent-filter>\n"
                + "                <action android:name=\"android.intent.action.MAIN\" />\n"
                + "                <category android:name=\"android.intent.category.LAUNCHER\" />\n"
                + "            </intent-filter>\n"
                + "        </activity>\n"
                : "        <activity\n"
                + "            android:name=\"" + launcher + "\"\n"
                + "            android:configChanges=\"orientation|screenSize|keyboardHidden\"\n"
                + "            android:exported=\"true\">\n"
                + "            <intent-filter>\n"
                + "                <action android:name=\"android.intent.action.MAIN\" />\n"
                + "                <category android:name=\"android.intent.category.LAUNCHER\" />\n"
                + "            </intent-filter>\n"
                + "        </activity>\n")
              + acts
              + (push ? "\n"
                      + "        <service\n"
                      + "            android:name=\".MyFirebaseMessagingService\"\n"
                      + "            android:exported=\"false\">\n"
                      + "            <intent-filter>\n"
                      + "                <action android:name=\"com.google.firebase.MESSAGING_EVENT\" />\n"
                      + "            </intent-filter>\n"
                      + "        </service>\n" : "")
              + "    </application>\n"
              + "\n"
              + "</manifest>\n"));

        // ---------------- FCM service (push) ----------------------------------
        if (push) {
            files.put("app/src/main/java/" + pkg.replace('.', '/') + "/MyFirebaseMessagingService.java", t(
                    "package " + pkg + ";\n"
                  + "\n"
                  + "import android.app.NotificationChannel;\n"
                  + "import android.app.NotificationManager;\n"
                  + "import android.app.PendingIntent;\n"
                  + "import android.content.Intent;\n"
                  + "import android.os.Build;\n"
                  + "import androidx.core.app.NotificationCompat;\n"
                  + "import com.google.firebase.messaging.FirebaseMessagingService;\n"
                  + "import com.google.firebase.messaging.RemoteMessage;\n"
                  + "\n"
                  + "public class MyFirebaseMessagingService extends FirebaseMessagingService {\n"
                  + "\n"
                  + "    @Override\n"
                  + "    public void onMessageReceived(RemoteMessage message) {\n"
                  + "        RemoteMessage.Notification n = message.getNotification();\n"
                  + "        if (n == null) return;\n"
                  + "        showNotification(n.getTitle() != null ? n.getTitle() : \"" + escapeJava(r.appName) + "\",\n"
                  + "                n.getBody() != null ? n.getBody() : \"\");\n"
                  + "    }\n"
                  + "\n"
                  + "    private void showNotification(String title, String body) {\n"
                  + "        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);\n"
                  + "        String chId = \"general\";\n"
                  + "        if (Build.VERSION.SDK_INT >= 26) {\n"
                  + "            NotificationChannel ch = new NotificationChannel(chId, \"General\", NotificationManager.IMPORTANCE_DEFAULT);\n"
                  + "            nm.createNotificationChannel(ch);\n"
                  + "        }\n"
                  + "        Intent intent = getPackageManager().getLaunchIntentForPackage(getPackageName());\n"
                  + "        PendingIntent pi = PendingIntent.getActivity(this, 0, intent,\n"
                  + "                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);\n"
                  + "        NotificationCompat.Builder b = new NotificationCompat.Builder(this, chId)\n"
                  + "                .setSmallIcon(android.R.drawable.ic_dialog_info)\n"
                  + "                .setContentTitle(title)\n"
                  + "                .setContentText(body)\n"
                  + "                .setAutoCancel(true)\n"
                  + "                .setContentIntent(pi);\n"
                  + "        nm.notify((int) System.currentTimeMillis(), b.build());\n"
                  + "    }\n"
                  + "}\n"));
        }

        // ---------------- Ads helper (ZIP project-এ নিজের কোডে হাত না দিয়ে) ------
        // একটা Application class সব activity-র উপর banner বসায় এবং interstitial দেখায়
        if (ads) {
            files.put("app/src/main/java/" + pkg.replace('.', '/') + "/GeneratedApp.java", generatedApp(r, pkg));
        }

        // ---------------- Push (google-services.json) ----------------------------
        if (push && r.googleServicesJson != null && !r.googleServicesJson.isBlank()) {
            files.put("app/google-services.json", r.googleServicesJson.getBytes(StandardCharsets.UTF_8));
        }

        return files;
    }

    // ------------------------------------------------------------ ZIP তৈরি

    /** জেনারেট করা ফাইলগুলো একটা ZIP-এ প্যাক করে (GitHub-এ এক ফাইল হিসেবে যায়)। */
    public static byte[] zipProject(Map<String, byte[]> files) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
            for (Map.Entry<String, byte[]> f : files.entrySet()) {
                zos.putNextEntry(new ZipEntry(f.getKey()));
                zos.write(f.getValue());
                zos.closeEntry();
            }
        }
        return out.toByteArray();
    }

    // ---------------------------------------------------------------- helpers

    private static String admobAppId(BuildRequest r) {
        return (r.admobAppId != null && !r.admobAppId.isBlank()) ? r.admobAppId.trim()
                : WebViewTemplate.TEST_ADMOB_APP_ID;
    }

    private static String admobBannerId(BuildRequest r) {
        return (r.admobBannerId != null && !r.admobBannerId.isBlank()) ? r.admobBannerId.trim()
                : WebViewTemplate.TEST_ADMOB_BANNER_ID;
    }

    private static String admobInterId(BuildRequest r) {
        return (r.admobInterId != null && !r.admobInterId.isBlank()) ? r.admobInterId.trim()
                : WebViewTemplate.TEST_ADMOB_INTERSTITIAL_ID;
    }

    private static String splashColor(BuildRequest r) {
        return (r.splashColor != null && r.splashColor.matches("(?i)^#[0-9a-f]{6}$"))
                ? r.splashColor : "#FFFFFF";
    }

    /** values XML-এ এন্ট্রি না থাকলে যোগ করে; ফাইল না থাকলে নতুন বানায়। */
    private static void ensureValues(Map<String, byte[]> files, String path, String[][] entries, String tag) {
        String current = null;
        byte[] existing = files.get("app/src/main/res/" + path);
        if (existing != null) current = new String(existing, StandardCharsets.UTF_8);
        if (current == null || !current.contains("</resources>")) {
            StringBuilder b = new StringBuilder();
            b.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n");
            for (String[] e : entries) {
                if (e == null) continue;
                b.append("    <").append(tag).append(" name=\"").append(e[0]).append("\">")
                 .append(e[1]).append("</").append(tag).append(">\n");
            }
            b.append("</resources>\n");
            files.put("app/src/main/res/" + path, t(b.toString()));
            return;
        }
        StringBuilder add = new StringBuilder();
        for (String[] e : entries) {
            if (e == null) continue;
            if (!current.contains("name=\"" + e[0] + "\"")) {
                add.append("    <").append(tag).append(" name=\"").append(e[0]).append("\">")
                   .append(e[1]).append("</").append(tag).append(">\n");
            }
        }
        if (add.length() > 0) {
            current = current.replace("</resources>", add + "</resources>");
            files.put("app/src/main/res/" + path, t(current));
        }
    }

    /** source ZIP-এর প্যাকেজ ও form-এ দেওয়া package আলাদা হলে R reference নতুন namespace-এ বদলাই। */
    private static String rewriteR(String code, String declared, String generated) {
        if (declared == null) declared = "";
        if (generated == null || generated.isEmpty()) return code;
        if (!declared.equals(generated)) {
            if (!declared.isEmpty()) code = code.replace(declared + ".R", generated + ".R");
            code = code.replaceAll("(?<![\\w.])\\bR\\.(string|layout|id|mipmap|drawable|color|style|xml|raw|menu|anim|integer|bool|dimen)\\b",
                    java.util.regex.Matcher.quoteReplacement(generated + ".R.$1"));
        }
        return code;
    }

    /** পুরনো android.support.* import গুলো androidx-এ রূপান্তর। */
    private static String rewriteImports(String code) {
        for (String[] m : IMPORT_MAP) {
            code = code.replace(m[0], m[1]);
        }
        return code;
    }

    private static String classNameOf(String path) {
        String n = baseName(path);
        int dot = n.lastIndexOf('.');
        return dot > 0 ? n.substring(0, dot) : n;
    }

    private static String packageOf(String code) {
        Matcher m = PKG_PATTERN_SRC.matcher(code);
        return m.find() ? m.group(1) : null;
    }

    /** Kotlin-এ package ঘোষণা সেমিকোলন ছাড়া হয়। */
    private static String packageOfKt(String code) {
        Matcher m = PKG_PATTERN_KT.matcher(code);
        return m.find() ? m.group(1) : null;
    }

    // ------------------------------------------------------------ import scan

    /** java/kotlin কোডের সব import স্টেটমেন্ট সংগ্রহ করে। */
    private static void collectImports(String code, Set<String> out) {
        Matcher m = IMPORT_PATTERN.matcher(code);
        while (m.find()) out.add(m.group(1).trim());
    }

    /**
     * import → gradle dependency।
     * null  = পরিচিত লাইব্রেরি যা ইতিমধ্যে আছে বা সিস্টেম প্যাকেজ,
     * "!x"  = flag টগল (compose/room ইত্যাদি),
     * "?x"  = অজানা লাইব্রেরি — user-কে জানাতে হবে,
     * অন্য   = gradle dependency স্ট্রিং।
     */
    private static String depForImport(String imp, Set<String> declared) {
        for (String[] e : DEP_MAP) {
            if (imp.startsWith(e[0])) {
                if (e[1] == null) return null;
                return e[1];
            }
        }
        // প্রজেক্টের নিজের প্যাকেজ — দূরে সরানোর দরকার নেই
        for (String d : declared) {
            if (imp.startsWith(d + ".")) return null;
        }
        // অজানা — পুরো import দেখাই যাতে user ঠিক কোন library বুঝতে পারে
        return "?" + imp;
    }

    private static final Pattern IMPORT_PATTERN =
            Pattern.compile("(?m)^\\s*import\\s+(?:static\\s+)?([A-Za-z_][A-Za-z0-9_.]*)");

    /** ক্রম গুরুত্বপূর্ণ — বিশেষ (লম্বা) prefix আগে থাকতে হবে। */
    private static final String[][] DEP_MAP = {
            // ---- বিশেষ ব্যবস্থা দরকার এমন লাইব্রেরি ----
            {"androidx.compose.", "!compose"},
            {"androidx.room.", "!room"},
            {"androidx.navigation.compose.", "!navcompose"},
            {"androidx.navigation.", "!navother"},
            // ---- ইতিমধ্যে আছে বা সিস্টেম প্যাকেজ ----
            {"android.", null},
            {"androidx.appcompat.", null},
            {"androidx.core.", null},
            {"androidx.annotation.", null},
            {"androidx.collection.", null},
            {"androidx.arch.", null},
            {"androidx.savedstate.", null},
            {"androidx.startup.", null},
            {"androidx.interpolator.", null},
            {"androidx.legacy.", null},
            {"androidx.customview.", null},
            {"androidx.asynclayoutinflater.", null},
            {"androidx.documentfile.", null},
            {"androidx.localbroadcastmanager.", null},
            {"androidx.contentpager.", null},
            {"androidx.loader.", null},
            {"androidx.print.", null},
            {"androidx.cursoradapter.", null},
            {"androidx.versionedparcelable.", null},
            {"androidx.databinding.", null},
            {"androidx.tracing.", null},
            {"com.google.android.gms.auth.", "com.google.android.gms:play-services-auth:21.2.0"},
            {"com.google.android.gms.common.api.", "com.google.android.gms:play-services-auth:21.2.0"},
            {"com.google.android.gms.", null},          // ads-এর সময় যোগ হয়
            {"com.google.android.material.", "!material"},
            {"com.google.firebase.", null},             // push-এর সময় যোগ হয়
            {"com.google.android.play.", null},
            {"com.google.android.datatransport.", null},
            {"com.google.android.libraries.", null},
            {"com.google.android.ump.", null},
            {"com.example.", null},                      // template প্যাকেজ
            {"com.k2fsa.", null},                        // sherpa-onnx — workflow থেকে AAR download হয়
            {"java.", null},
            {"javax.", null},
            {"kotlin.", null},
            {"org.jetbrains.", null},
            {"org.json.", null},
            {"org.w3c.", null},
            {"org.xml.", null},
            {"org.xmlpull.", null},
            {"dalvik.", null},
            {"sun.", null},
            {"androidx.viewpager.", "!viewpager"},
            {"androidx.swiperefreshlayout.", "!swipe"},
            {"androidx.viewpager2.", "!viewpager2"},
            {"androidx.fragment.", "!fragment"},
            {"androidx.constraintlayout.", "!constraint"},
            {"androidx.recyclerview.", "!recyclerview"},
            // ---- সাধারণ লাইব্রেরি → gradle dependency ----
            {"androidx.activity.", "androidx.activity:activity-ktx:1.9.1"},
            {"androidx.lifecycle.compose.", "androidx.lifecycle:lifecycle-runtime-compose:2.8.4"},
            {"androidx.lifecycle.", "androidx.lifecycle:lifecycle-runtime-ktx:2.8.4"},
            {"androidx.cardview.", "androidx.cardview:cardview:1.0.0"},
            {"androidx.coordinatorlayout.", "androidx.coordinatorlayout:coordinatorlayout:1.2.0"},
            {"androidx.drawerlayout.", "androidx.drawerlayout:drawerlayout:1.2.0"},
            {"androidx.preference.", "androidx.preference:preference-ktx:1.2.1"},
            {"androidx.webkit.", "androidx.webkit:webkit:1.11.0"},
            {"androidx.browser.", "androidx.browser:browser:1.8.0"},
            {"androidx.biometric.", "androidx.biometric:biometric:1.1.0"},
            {"androidx.security.", "androidx.security:security-crypto:1.1.0-alpha06"},
            {"androidx.media.", "androidx.media:media:1.7.0"},
            {"androidx.media3.", "androidx.media3:media3-exoplayer:1.4.0"},
            {"androidx.exifinterface.", "androidx.exifinterface:exifinterface:1.3.7"},
            {"androidx.paging.", "androidx.paging:paging-runtime-ktx:3.3.2"},
            {"androidx.camera.", "androidx.camera:camera-camera2:1.3.4"},
            {"androidx.work.", "androidx.work:work-runtime-ktx:2.9.1"},
            {"androidx.gridlayout.", "androidx.gridlayout:gridlayout:1.0.0"},
            {"androidx.emoji2.", null},
            {"androidx.datastore.", "androidx.datastore:datastore-preferences:1.1.1"},
            {"androidx.sqlite.ktx.", "androidx.sqlite:sqlite-ktx:2.4.0"},
            {"androidx.sqlite.", "androidx.sqlite:sqlite:2.4.0"},
            {"com.google.ai.edge.litert.support.", "com.google.ai.edge.litert:litert-support:latest.release"},
            {"com.google.ai.edge.litertlm.", "com.google.ai.edge.litertlm:litertlm-android:latest.release"},
            {"com.google.ai.edge.litert.", "!litert"},
            {"com.google.common.", "com.google.guava:guava:33.2.1-android"},
            {"com.google.crypto.tink.", "com.google.crypto.tink:tink-android:1.13.0"},
            {"com.google.zxing.", "com.google.zxing:core:3.5.3"},
            {"okhttp3.", "com.squareup.okhttp3:okhttp:4.12.0"},
            {"retrofit2.", "com.squareup.retrofit2:retrofit:2.11.0"},
            {"com.google.gson.", "com.google.code.gson:gson:2.10.1"},
            {"kotlinx.coroutines.", "org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1"},
            {"kotlinx.serialization.", "org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.3"},
            {"com.squareup.picasso.", "com.squareup.picasso:picasso:2.71828"},
            {"com.bumptech.glide.", "com.github.bumptech.glide:glide:4.16.0"},
            {"io.reactivex.rxjava3.", "io.reactivex.rxjava3:rxjava:3.1.8"},
            {"io.reactivex.", "io.reactivex:rxjava:1.3.8"},
    };

    /**
     * Kotlin-এ "if" কে expression হিসেবে ব্যবহার করলে else বাধ্যতামূলক।
     * ZIP-এ এমন ভুল থাকলে builder-এই নিরাপদ else যোগ করে দেয় (error() = Nothing,
     * যেকোনো expected type-এর সাথে compile হয়) — আগে যেটা কখনোই compile হতো না।
     */
    static String patchMissingElse(String code) {
        String[] lines = code.split("\n", -1);
        boolean changed = false;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            int at = line.indexOf("if (");
            if (at < 0 || line.contains("else")) continue;
            String before = line.substring(0, at).trim();
            boolean expression = before.endsWith("=") || before.endsWith(",")
                    || before.endsWith("return") || before.endsWith("->")
                    || before.matches(".*\\breturn$");
            boolean statement = before.isEmpty() && line.trim().startsWith("if (");
            if (!expression && !statement) continue; // "else if" etc. — leave untouched

            // Find the opening brace ON THIS LINE ONLY. Never grab a brace from a later statement.
            int brace = -1;
            for (int k = at + 3; k < line.length(); k++) {
                char c = line.charAt(k);
                if (c == '/' && k + 1 < line.length() && line.charAt(k + 1) == '/') break;
                if (c == '{') { brace = k; break; }
            }

            int endLine = i;
            if (brace >= 0) {
                int depth = 0;
                outer:
                for (int j = i; j < lines.length; j++) {
                    String l = lines[j];
                    String t = l.trim();
                    if (j > i && (t.startsWith("catch") || t.startsWith("finally"))) break;
                    for (int k = (j == i ? brace : 0); k < l.length(); k++) {
                        char c = l.charAt(k);
                        if (c == '{') depth++;
                        else if (c == '}') {
                            depth--;
                            if (depth == 0) { endLine = j; break outer; }
                        }
                    }
                }
                if (depth != 0) continue; // unbalanced — safer to leave the source alone
            }

            // If any `else` exists anywhere in this if-expression, it is valid Kotlin — leave it.
            StringBuilder span = new StringBuilder();
            for (int j = i; j <= endLine; j++) span.append(lines[j]).append('\n');
            if (java.util.regex.Pattern.compile("\\belse\\b").matcher(span).find()) continue;

            if (brace >= 0) {
                String l = lines[endLine];
                int idx = l.lastIndexOf('}');
                if (idx < 0) continue;
                String fix = expression
                        ? " else error(\"Bongo Builder: add an else branch\")"
                        : " else {}";
                lines[endLine] = l.substring(0, idx + 1) + fix + l.substring(idx + 1);
            } else {
                // Single-line if: rewrite as a block so no later line can be damaged.
                int pDepth = 0, parenEnd = -1;
                for (int k = at + 3; k < line.length(); k++) {
                    char c = line.charAt(k);
                    if (c == '(') pDepth++;
                    else if (c == ')') {
                        pDepth--;
                        if (pDepth == 0) { parenEnd = k; break; }
                    }
                }
                if (parenEnd < 0) continue;
                int cut = line.length();
                int comment = line.indexOf("//", parenEnd);
                if (comment >= 0) cut = comment;
                int bodyEnd = cut;
                while (bodyEnd > parenEnd + 1 && Character.isWhitespace(line.charAt(bodyEnd - 1))) bodyEnd--;
                if (bodyEnd > parenEnd + 1 && line.charAt(bodyEnd - 1) == ',') bodyEnd--;
                String body = line.substring(parenEnd + 1, bodyEnd).trim();
                if (body.isEmpty()) continue;
                String fix = expression
                        ? " else error(\"Bongo Builder: add an else branch\")"
                        : " else {}";
                lines[i] = line.substring(0, parenEnd + 1) + " { " + body + " }" + fix
                        + line.substring(bodyEnd);
            }
            changed = true;
        }
        return changed ? String.join("\n", lines) : code;
    }

    private static String baseName(String path) {
        int i = path.lastIndexOf('/');
        return i >= 0 ? path.substring(i + 1) : path;
    }

    /** "res/" ফোল্ডারের শুরুর index (বাউন্ডারি খেয়াল করে); না পেলে -1। */
    private static int resFolderIndex(String path) {
        int i = path.lastIndexOf("res/");
        if (i < 0) return -1;
        if (i > 0 && path.charAt(i - 1) != '/') return -1;
        return i;
    }

    private static int assetFolderIndex(String path) {
        int i = path.lastIndexOf("assets/");
        if (i < 0) return -1;
        if (i > 0 && path.charAt(i - 1) != '/') return -1;
        return i;
    }

    private static int jniFolderIndex(String path) {
        int i = path.lastIndexOf("jniLibs/");
        if (i < 0) return -1;
        if (i > 0 && path.charAt(i - 1) != '/') return -1;
        return i;
    }

    /** পথ ঠিক করে; খারাপ পথ (.., খালি) হলে null। */
    private static String normalize(String name) {
        String n = name.replace('\\', '/').replace("./", "/");
        while (n.contains("//")) n = n.replace("//", "/");
        if (n.startsWith("/")) n = n.substring(1);
        if (n.isEmpty()) return null;
        for (String part : n.split("/")) {
            if (part.equals("..") || part.equals(".")) return null;
        }
        return n;
    }

    /** যেসব ফাইল আমরা নিজেরাই তৈরি করি — user-এর ZIP-এ থাকলে বাদ। */
    private static boolean skip(String name) {
        String low = name.toLowerCase();
        // test ফাইল main sourceSet-এ কাজ করে না (junit/androidTest dependency লাগে)
        // সতর্কতা: "/test/" যেকোনো package নামে মিলতে পারে (যেমন src/com/test/) — তাই শুধু standard লেআউট
        if (low.contains("/test/java/") || low.contains("/androidtest/") || low.startsWith("test/java/")) return true;
        if (name.matches(".+Test\\.(kt|java)$")) return true;   // *Test.kt / *Test.java template ফাইল
        return low.endsWith(".gradle")
                || low.endsWith("gradlew")
                || low.endsWith("gradlew.bat")
                || low.endsWith(".pro")
                || low.endsWith(".iml")
                || low.endsWith(".ds_store")
                || low.endsWith("androidmanifest.xml")
                || low.equals("local.properties")
                || low.startsWith("gradle/")
                || low.contains(".git/")
                || low.contains(".idea/")
                || low.startsWith("__macosx/")
                || low.startsWith(".git/");
    }

    private static byte[] readAll(ZipInputStream zin) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = zin.read(buf)) > 0) out.write(buf, 0, n);
        return out.toByteArray();
    }

    private static byte[] t(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static String escapeXml(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static String escapeJava(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    // -----------------------------------------------------------------------
    // Public helpers — GitHub repo mode-এর মতো অন্য generator-ও এগুলো ব্যবহার করে।

    /** AdMob Application class — নিজের activity/layout না বদলে banner + interstitial বসায়। */
    public static byte[] generatedApp(BuildRequest r, String pkg) {
        boolean banner = true;
        boolean inter = r.adsInter;
        return t(
                "package " + pkg + ";\n"
              + "\n"
              + "import android.app.Activity;\n"
              + "import android.app.Application;\n"
              + "import android.os.Bundle;\n"
              + "import android.view.Gravity;\n"
              + "import android.view.ViewGroup;\n"
              + "import android.widget.FrameLayout;\n"
              + "import com.google.android.gms.ads.AdRequest;\n"
              + "import com.google.android.gms.ads.AdSize;\n"
              + "import com.google.android.gms.ads.AdView;\n"
              + "import com.google.android.gms.ads.LoadAdError;\n"
              + "import com.google.android.gms.ads.MobileAds;\n"
              + (inter ? "import com.google.android.gms.ads.interstitial.InterstitialAd;\n"
                        + "import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback;\n" : "")
              + "\n"
              + "/** Auto-generated by Bongo APK Builder — ads without touching your own code. */\n"
              + "public class GeneratedApp extends Application implements Application.ActivityLifecycleCallbacks {\n"
              + "\n"
              + (banner ? "    private static final String BANNER_TAG = \"bongo_banner\";\n" : "")
              + "    private Activity currentActivity;\n"
              + (inter ? "    private long lastInterstitial = 0;\n" : "")
              + "\n"
              + "    @Override public void onCreate() {\n"
              + "        super.onCreate();\n"
              + "        registerActivityLifecycleCallbacks(this);\n"
              + "        MobileAds.initialize(this, status -> { });\n"
              + "    }\n"
              + "    @Override public void onActivityCreated(Activity a, Bundle b) { currentActivity = a; }\n"
              + "    @Override public void onActivityResumed(Activity a) {\n"
              + "        currentActivity = a;\n"
              + (banner ? "        attachBanner(a);\n" : "")
              + (inter ? "        maybeShowInterstitial();\n" : "")
              + "    }\n"
              + "    @Override public void onActivityStarted(Activity a) { }\n"
              + "    @Override public void onActivityPaused(Activity a) { }\n"
              + "    @Override public void onActivityStopped(Activity a) { }\n"
              + "    @Override public void onActivitySaveInstanceState(Activity a, Bundle b) { }\n"
              + "    @Override public void onActivityDestroyed(Activity a) { }\n"
              + (banner
                  ? "    private void attachBanner(Activity a) {\n"
                  + "        try {\n"
                  + "            ViewGroup content = a.findViewById(android.R.id.content);\n"
                  + "            if (content == null || content.findViewWithTag(BANNER_TAG) != null) return;\n"
                  + "            AdView ad = new AdView(this);\n"
                  + "            ad.setTag(BANNER_TAG);\n"
                  + "            ad.setAdUnitId(getString(R.string.admob_banner_id));\n"
                  + "            ad.setAdSize(AdSize.BANNER);\n"
                  + "            content.addView(ad, new FrameLayout.LayoutParams(\n"
                  + "                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,\n"
                  + "                    Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));\n"
                  + "            ad.loadAd(new AdRequest.Builder().build());\n"
                  + "        } catch (Exception ignored) { }\n"
                  + "    }\n" : "")
              + (inter
                  ? "    private void maybeShowInterstitial() {\n"
                  + "        try {\n"
                  + "            int intervalMin = Integer.parseInt(getString(R.string.inter_interval));\n"
                  + "            long now = System.currentTimeMillis();\n"
                  + "            if (intervalMin > 0 && lastInterstitial != 0\n"
                  + "                    && now - lastInterstitial < intervalMin * 60000L) return;\n"
                  + "            InterstitialAd.load(this, getString(R.string.admob_inter_id),\n"
                  + "                    new AdRequest.Builder().build(),\n"
                  + "                    new InterstitialAdLoadCallback() {\n"
                  + "                        @Override public void onAdLoaded(InterstitialAd ad) {\n"
                  + "                            Activity a = currentActivity;\n"
                  + "                            if (a == null || a.isFinishing()) return;\n"
                  + "                            ad.show(a);\n"
                  + "                            lastInterstitial = System.currentTimeMillis();\n"
                  + "                        }\n"
                  + "                        @Override public void onAdFailedToLoad(LoadAdError error) { }\n"
                  + "                    });\n"
                  + "        } catch (Exception ignored) { }\n"
                  + "    }\n" : "")
              + "}\n");
    }
}
