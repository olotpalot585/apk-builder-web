package com.apkbuilder.web;

import java.util.LinkedHashMap;
import java.util.Map;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * ওয়েবসাইট → WebView native app-এর সম্পূর্ণ Android project তৈরি করে।
 * ঐচ্ছিক: AdMob বিজ্ঞাপন, Firebase Push Notification।
 */
public final class WebViewTemplate {
    private WebViewTemplate() { }

    public static final String TEST_ADMOB_APP_ID = "ca-app-pub-3940256099942544~3347511713";
    public static final String TEST_ADMOB_BANNER_ID = "ca-app-pub-3940256099942544/6300978111";
    public static final String TEST_ADMOB_INTERSTITIAL_ID = "ca-app-pub-3940256099942544/1033173712";

    /** project root-relative path → ফাইল কনটেন্ট (bytes)। */
    public static Map<String, byte[]> generate(BuildRequest r) {
        Map<String, byte[]> files = new LinkedHashMap<>();
        String pkg = r.packageName;
        String pkgPath = pkg.replace('.', '/');
        boolean banner = r.ads;        // banner ad
        boolean inter = r.adsInter;    // interstitial ad
        boolean ads = banner || inter; // যেকোনো AdMob
        boolean push = r.push;

        // --- Gradle files -------------------------------------------------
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
              + (push ? "    id 'com.google.gms.google-services' version '4.4.2' apply false\n" : "")
              + "}\n"));

        files.put("gradle.properties", t(
                "org.gradle.jvmargs=-Xmx2048m -Dfile.encoding=UTF-8\n"
              + "android.useAndroidX=true\n"
              + "android.nonTransitiveRClass=false\n"));

        files.put("app/build.gradle", t(
                "plugins {\n"
              + "    id 'com.android.application'\n"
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
              + "        minSdk 21\n"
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
              + "    compileOptions {\n"
              + "        sourceCompatibility JavaVersion.VERSION_17\n"
              + "        targetCompatibility JavaVersion.VERSION_17\n"
              + "    }\n"
              + "}\n"
              + "\n"
              // kotlin-stdlib 1.8+ নিজের ভেতরে jdk7/jdk8 classes রাখে — পুরনো
              // kotlin-stdlib-jdk7/jdk8 artifact-এর সাথে duplicate class conflict হয়
              + "configurations.all {\n"
              + "    resolutionStrategy {\n"
              + "        force 'org.jetbrains.kotlin:kotlin-stdlib-jdk7:1.8.22'\n"
              + "        force 'org.jetbrains.kotlin:kotlin-stdlib-jdk8:1.8.22'\n"
              + "    }\n"
              + "}\n"
              + "\n"
              + "dependencies {\n"
              + "    implementation 'androidx.appcompat:appcompat:1.7.0'\n"
              + (r.pullRefresh ? "    implementation 'androidx.swiperefreshlayout:swiperefreshlayout:1.1.0'\n" : "")
              + (ads ? "    implementation 'com.google.android.gms:play-services-ads:23.3.0'\n" : "")
              + (push ? "    implementation platform('com.google.firebase:firebase-bom:33.7.0')\n"
                       + "    implementation 'com.google.firebase:firebase-messaging'\n" : "")
              + "}\n"));

        // --- Manifest -------------------------------------------------------
        String orientAttr = "auto".equals(r.orientation)
                ? ""
                : "            android:screenOrientation=\"" + r.orientation + "\"\n";
        StringBuilder perms = new StringBuilder();
        perms.append("    <uses-permission android:name=\"android.permission.INTERNET\" />\n");
        perms.append("    <uses-permission android:name=\"android.permission.ACCESS_NETWORK_STATE\" />\n");
        if (r.permCamera) perms.append("    <uses-permission android:name=\"android.permission.CAMERA\" />\n");
        if (r.permMic) perms.append("    <uses-permission android:name=\"android.permission.RECORD_AUDIO\" />\n");
        if (r.permLocation) {
            perms.append("    <uses-permission android:name=\"android.permission.ACCESS_FINE_LOCATION\" />\n");
            perms.append("    <uses-permission android:name=\"android.permission.ACCESS_COARSE_LOCATION\" />\n");
        }
        if (r.permStorage) {
            perms.append("    <uses-permission android:name=\"android.permission.READ_EXTERNAL_STORAGE\" android:maxSdkVersion=\"32\" />\n");
            perms.append("    <uses-permission android:name=\"android.permission.WRITE_EXTERNAL_STORAGE\" android:maxSdkVersion=\"29\" />\n");
            perms.append("    <uses-permission android:name=\"android.permission.READ_MEDIA_IMAGES\" />\n");
            perms.append("    <uses-permission android:name=\"android.permission.READ_MEDIA_VIDEO\" />\n");
            perms.append("    <uses-permission android:name=\"android.permission.READ_MEDIA_AUDIO\" />\n");
        }
        if (push) perms.append("    <uses-permission android:name=\"android.permission.POST_NOTIFICATIONS\" />\n");

        String manifest = ""
                + "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n"
              + "<manifest xmlns:android=\"http://schemas.android.com/apk/res/android\">\n"
              + "\n"
              + perms
              + "\n"
              + "    <application\n"
              + "        android:allowBackup=\"true\"\n"
              + "        android:icon=\"@mipmap/ic_launcher\"\n"
              + "        android:label=\"@string/app_name\"\n"
              + "        android:supportsRtl=\"true\"\n"
              + "        android:usesCleartextTraffic=\"true\"\n"
              + (ads ? "        android:theme=\"@style/AppTheme\">\n"
                      + "\n"
                      + "        <meta-data\n"
                      + "            android:name=\"com.google.android.gms.ads.APPLICATION_ID\"\n"
                      + "            android:value=\"@string/admob_app_id\" />\n"
                : "        android:theme=\"@style/AppTheme\">\n")
              + "\n"
              + (r.splash
                ? "        <activity\n"
                + "            android:name=\".SplashActivity\"\n"
                + orientAttr
                + "            android:exported=\"true\">\n"
                + "            <intent-filter>\n"
                + "                <action android:name=\"android.intent.action.MAIN\" />\n"
                + "                <category android:name=\"android.intent.category.LAUNCHER\" />\n"
                + "            </intent-filter>\n"
                + "        </activity>\n"
                + "\n"
                + "        <activity\n"
                + "            android:name=\".MainActivity\"\n"
                + "            android:configChanges=\"orientation|screenSize|keyboardHidden\"\n"
                + "            android:exported=\"false\" />\n"
                : "        <activity\n"
                + "            android:name=\".MainActivity\"\n"
                + orientAttr
                + "            android:configChanges=\"orientation|screenSize|keyboardHidden\"\n"
                + "            android:exported=\"true\">\n"
                + "            <intent-filter>\n"
                + "                <action android:name=\"android.intent.action.MAIN\" />\n"
                + "                <category android:name=\"android.intent.category.LAUNCHER\" />\n"
                + "            </intent-filter>\n"
                + "        </activity>\n")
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
              + "</manifest>\n";
        files.put("app/src/main/AndroidManifest.xml", t(manifest));

        // --- MainActivity ---------------------------------------------------
        String interstitialId = inter && r.admobInterId != null && !r.admobInterId.isBlank()
                ? r.admobInterId.trim() : TEST_ADMOB_INTERSTITIAL_ID;
        String adsImports = ads
                ? "\nimport com.google.android.gms.ads.AdRequest;\n"
                + (banner ? "import com.google.android.gms.ads.AdView;\n" : "")
                + (inter ? "import com.google.android.gms.ads.interstitial.InterstitialAd;\n"
                          + "import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback;\n"
                          + "import com.google.android.gms.ads.LoadAdError;\n" : "")
                + "import com.google.android.gms.ads.MobileAds;\n"
                + (inter ? "import androidx.annotation.NonNull;\n" : "")
                : "";
        if (inter && r.interIntervalMin > 0) adsImports += "import android.os.Handler;\nimport android.os.Looper;\n";

        StringBuilder adsInit = new StringBuilder();
        if (ads) adsInit.append("\n        MobileAds.initialize(this);\n");
        if (banner) adsInit.append("        AdView adView = findViewById(R.id.adView);\n")
                           .append("        adView.loadAd(new AdRequest.Builder().build());\n");
        if (inter) {
            adsInit.append("        loadInterstitial();\n");
            if (r.interIntervalMin > 0) adsInit.append("        startAdTimer();\n");
        }
        String adsInitStr = adsInit.toString();

        StringBuilder interMethods = new StringBuilder();
        if (inter) {
            interMethods.append("\n    private void loadInterstitial() {\n")
              .append("        InterstitialAd.load(this, INTERSTITIAL_ID, new AdRequest.Builder().build(), new InterstitialAdLoadCallback() {\n")
              .append("            @Override\n")
              .append("            public void onAdLoaded(@NonNull InterstitialAd ad) {\n")
              .append("                interstitial = ad;\n")
              .append("                showInterstitial();\n")
              .append("            }\n")
              .append("\n            @Override\n")
              .append("            public void onAdFailedToLoad(@NonNull LoadAdError error) {\n")
              .append("                interstitial = null;\n")
              .append("            }\n")
              .append("        });\n")
              .append("    }\n")
              .append("\n    private void showInterstitial() {\n")
              .append("        InterstitialAd ad = interstitial;\n")
              .append("        if (ad == null) return;\n")
              .append("        interstitial = null;\n")
              .append("        ad.show(this);\n")
              .append("    }\n");
            if (r.interIntervalMin > 0) {
                interMethods.append("\n    private void startAdTimer() {\n")
                  .append("        if (adHandler == null) adHandler = new Handler(Looper.getMainLooper());\n")
                  .append("        adHandler.postDelayed(new Runnable() {\n")
                  .append("            @Override\n")
                  .append("            public void run() {\n")
                  .append("                if (isFinishing() || isDestroyed()) return;\n")
                  .append("                loadInterstitial();\n")
                  .append("                adHandler.postDelayed(this, INTER_INTERVAL_MS);\n")
                  .append("            }\n")
                  .append("        }, INTER_INTERVAL_MS);\n")
                  .append("    }\n");
            }
        }
        String interMethodsStr = interMethods.toString();

        boolean zoom = r.allowZoom;
        boolean longPress = r.allowLongPress;
        boolean loading = r.showLoading;
        boolean autoplay = r.mediaAutoplay;
        boolean pc = r.pcMode;
        boolean pull = r.pullRefresh;
        boolean fs = r.fullscreen;
        boolean cam = r.permCamera;
        boolean mic = r.permMic;
        boolean loc = r.permLocation;
        boolean anyPerm = cam || mic || loc;

        StringBuilder ma = new StringBuilder();
        ma.append("package ").append(pkg).append(";\n\n")
          .append("import android.annotation.SuppressLint;\n");
        boolean permImports = anyPerm || push;
        if (permImports) ma.append("import android.Manifest;\n");
        if (push) ma.append("import android.os.Build;\n");
        // file upload (chooser) + download manager সবসময়
        ma.append("import android.app.DownloadManager;\n")
          .append("import android.content.Intent;\n")
          .append("import android.net.Uri;\n")
          .append("import android.os.Bundle;\n");
        ma.append("import android.view.View;\n");
        if (r.keepAwake) ma.append("import android.view.WindowManager;\n");
        if (r.jsDialogs) ma.append("import android.app.AlertDialog;\n");
        if (loc) ma.append("import android.webkit.GeolocationPermissions;\n");
        if (cam || mic) ma.append("import android.webkit.PermissionRequest;\n");
        if (r.jsDialogs) ma.append("import android.webkit.JsResult;\n");
        ma.append("import android.webkit.URLUtil;\n")
          .append("import android.webkit.WebChromeClient;\n")
          .append("import android.webkit.WebResourceError;\n")
          .append("import android.webkit.WebResourceRequest;\n")
          .append("import android.webkit.WebSettings;\n")
          .append("import android.webkit.WebView;\n")
          .append("import android.webkit.WebViewClient;\n")
          .append("import android.webkit.ValueCallback;\n");
        if (r.clearCacheExit) ma.append("import android.webkit.CookieManager;\n");
        if (loading) ma.append("import android.widget.ProgressBar;\n");
        ma.append("import android.widget.Toast;\n")
          .append("import androidx.appcompat.app.AppCompatActivity;\n")
          .append("import androidx.core.app.ActivityCompat;\n");
        if (pull) ma.append("import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;\n");
        if (permImports) ma.append("import android.content.pm.PackageManager;\n");
        if (anyPerm) ma.append("import java.util.ArrayList;\n")
                       .append("import java.util.List;\n");
        ma.append(adsImports)
          .append("\n")
          .append("public class MainActivity extends AppCompatActivity")
          .append(pull ? " implements SwipeRefreshLayout.OnRefreshListener" : "")
          .append(" {\n\n")
          .append("    private static final String START_URL = \"").append(escapeJava(r.websiteUrl)).append("\";\n");
        if (r.extLinksBrowser) {
            String startHost = "";
            try {
                startHost = java.net.URI.create(r.websiteUrl).getHost();
            } catch (Exception ignored) { }
            if (startHost == null || startHost.isBlank()) startHost = "";
            ma.append("    private static final String START_HOST = \"").append(escapeJava(startHost)).append("\";\n");
        }
        if (pc && r.customUA.isBlank()) {
            ma.append("\n    private static final String DESKTOP_UA = \"Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36\";\n");
        }
        if (!r.customUA.isBlank()) {
            ma.append("\n    private static final String CUSTOM_UA = \"").append(escapeJava(r.customUA.replace("\"", ""))).append("\";\n");
        }
        ma.append("    private static final int FILE_CHOOSER_CODE = 101;\n");
        if (inter) {
            ma.append("    private static final String INTERSTITIAL_ID = \"").append(escapeJava(interstitialId)).append("\";\n");
            if (r.interIntervalMin > 0) {
                ma.append("    private static final long INTER_INTERVAL_MS = ").append(r.interIntervalMin * 60000L).append("L;\n");
            }
        }
        ma.append("\n")
          .append("    private WebView webView;\n");
        if (loading) ma.append("    private ProgressBar progressBar;\n");
        if (pull) ma.append("    private SwipeRefreshLayout swipe;\n");
        if (inter) ma.append("    private InterstitialAd interstitial;\n")
                     .append(r.interIntervalMin > 0 ? "    private Handler adHandler;\n" : "");
        ma.append("    private ValueCallback<Uri[]> fileCallback;\n\n");

        // ---- onCreate ----
        ma.append("    @SuppressLint(\"SetJavaScriptEnabled\")\n")
          .append("    @Override\n")
          .append("    protected void onCreate(Bundle savedInstanceState) {\n")
          .append("        super.onCreate(savedInstanceState);\n")
          .append("        setContentView(R.layout.activity_main);\n");
        if (r.keepAwake) ma.append("        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);\n");
        if (fs) ma.append("        hideSystemBars();\n");
        ma.append("\n")
          .append("        webView = findViewById(R.id.webView);\n");
        if (loading) ma.append("        progressBar = findViewById(R.id.progressBar);\n");
        if (pull) ma.append("        swipe = findViewById(R.id.swipe);\n")
                    .append("        swipe.setOnRefreshListener(this);\n");
        ma.append("\n")
          .append("        WebSettings settings = webView.getSettings();\n")
          .append("        settings.setJavaScriptEnabled(true);\n")
          .append("        settings.setDomStorageEnabled(true);\n")
          .append("        settings.setLoadWithOverviewMode(true);\n")
          .append("        settings.setUseWideViewPort(true);\n");
        if (zoom) {
            ma.append("        settings.setSupportZoom(true);\n")
              .append("        settings.setBuiltInZoomControls(true);\n")
              .append("        settings.setDisplayZoomControls(false);\n");
        } else {
            ma.append("        settings.setSupportZoom(false);\n");
        }
        if (!autoplay) ma.append("        settings.setMediaPlaybackRequiresUserGesture(true);\n");
        else ma.append("        settings.setMediaPlaybackRequiresUserGesture(false);\n");
        if (!r.customUA.isBlank()) {
            ma.append("        settings.setUserAgentString(CUSTOM_UA);\n");
        } else if (pc) {
            ma.append("        settings.setUserAgentString(DESKTOP_UA);\n");
        }
        if (r.textZoom != 100) ma.append("        settings.setTextZoom(").append(r.textZoom).append(");\n");
        if (!longPress) {
            ma.append("        webView.setOnLongClickListener(v -> true);\n")
              .append("        webView.setLongClickable(false);\n");
        }
        ma.append("\n")
          .append("        webView.setWebViewClient(new WebViewClient() {\n")
          .append("            @Override\n")
          .append("            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {\n")
          .append("                Uri url = request.getUrl();\n")
          .append("                String scheme = url.getScheme() == null ? \"\" : url.getScheme();\n")
          .append("                if (\"http\".equals(scheme) || \"https\".equals(scheme)) {\n");
        if (r.extLinksBrowser) {
            ma.append("                String host = url.getHost() == null ? \"\" : url.getHost();\n")
              .append("                if (host.equals(START_HOST)) {\n")
              .append("                    view.loadUrl(String.valueOf(url));\n")
              .append("                } else {\n")
              .append("                    // অন্য website — ব্রাউজারে খুলবে\n")
              .append("                    try {\n")
              .append("                        startActivity(new Intent(Intent.ACTION_VIEW, url));\n")
              .append("                    } catch (Exception ignored) { }\n")
              .append("                }\n")
              .append("                return true;\n");
        } else {
            ma.append("                    view.loadUrl(String.valueOf(url));\n")
              .append("                    return true;\n");
        }
        ma.append("                }\n")
          .append("                // tel:, mailto:, sms:, whatsapp:, intent:, market: — external app-এ খোলে\n")
          .append("                try {\n")
          .append("                    startActivity(new Intent(Intent.ACTION_VIEW, url));\n")
          .append("                } catch (Exception ignored) { }\n")
          .append("                return true;\n")
          .append("            }\n");
        if (pull) {
            ma.append("\n            @Override\n")
              .append("            public void onPageFinished(WebView view, String url) {\n")
              .append("                swipe.setRefreshing(false);\n")
              .append("            }\n");
        }
        ma.append("\n            @Override\n")
          .append("            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {\n")
          .append("                if (request.isForMainFrame()) {\n")
          .append("                    view.loadData(OFFLINE_HTML, \"text/html\", \"utf-8\");\n")
          .append("                }\n")
          .append("            }\n")
          .append("        });\n\n")
          .append("        webView.setWebChromeClient(new WebChromeClient() {\n");
        if (loading) {
            ma.append("            @Override\n")
              .append("            public void onProgressChanged(WebView view, int newProgress) {\n")
              .append("                progressBar.setProgress(newProgress);\n")
              .append("                progressBar.setVisibility(newProgress >= 100 ? View.GONE : View.VISIBLE);\n")
              .append("            }\n");
        }
        if (cam || mic) {
            if (loading) ma.append("\n");
            ma.append("            @Override\n")
              .append("            public void onPermissionRequest(final PermissionRequest request) {\n")
              .append("                runOnUiThread(() -> request.grant(request.getResources()));\n")
              .append("            }\n");
        }
        if (r.jsDialogs) {
            if (loading || cam || mic || loc) ma.append("\n");
            ma.append("            @Override\n")
              .append("            public boolean onJsAlert(WebView view, String url, String message, JsResult result) {\n")
              .append("                new AlertDialog.Builder(MainActivity.this)\n")
              .append("                        .setMessage(message)\n")
              .append("                        .setPositiveButton(\"OK\", (d, w) -> result.confirm())\n")
              .append("                        .setOnCancelListener(d -> result.cancel())\n")
              .append("                        .show();\n")
              .append("                return true;\n")
              .append("            }\n")
              .append("\n            @Override\n")
              .append("            public boolean onJsConfirm(WebView view, String url, String message, JsResult result) {\n")
              .append("                new AlertDialog.Builder(MainActivity.this)\n")
              .append("                        .setMessage(message)\n")
              .append("                        .setPositiveButton(\"OK\", (d, w) -> result.confirm())\n")
              .append("                        .setNegativeButton(\"Cancel\", (d, w) -> result.cancel())\n")
              .append("                        .show();\n")
              .append("                return true;\n")
              .append("            }\n");
        }
        if (loc) {
            ma.append("\n            @Override\n")
              .append("            public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback callback) {\n")
              .append("                callback.invoke(origin, true, false);\n")
              .append("            }\n");
        }
        ma.append("\n            @Override\n")
          .append("            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {\n")
          .append("                if (fileCallback != null) fileCallback.onReceiveValue(null);\n")
          .append("                fileCallback = callback;\n")
          .append("                try {\n")
          .append("                    startActivityForResult(params.createIntent(), FILE_CHOOSER_CODE);\n")
          .append("                } catch (Exception e) {\n")
          .append("                    fileCallback = null;\n")
          .append("                    return false;\n")
          .append("                }\n")
          .append("                return true;\n")
          .append("            }\n")
          .append("        });\n\n")
          .append("        webView.setDownloadListener((url, userAgent, contentDisposition, mimeType, contentLength) -> {\n")
          .append("            try {\n")
          .append("                DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));\n")
          .append("                String name = URLUtil.guessFileName(url, contentDisposition, mimeType);\n")
          .append("                req.setTitle(name);\n")
          .append("                req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);\n")
          .append("                DownloadManager dm = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);\n")
          .append("                if (dm != null) {\n")
          .append("                    dm.enqueue(req);\n")
          .append("                    Toast.makeText(MainActivity.this, \"Downloading: \" + name, Toast.LENGTH_SHORT).show();\n")
          .append("                }\n")
          .append("            } catch (Exception ignored) { }\n")
          .append("        });\n")
          .append("\n        webView.loadUrl(START_URL);")
          .append(adsInitStr);
        ma.append("    }\n\n");

        // ---- onActivityResult (file upload) ----
        ma.append("    @Override\n")
          .append("    protected void onActivityResult(int requestCode, int resultCode, Intent data) {\n")
          .append("        if (requestCode == FILE_CHOOSER_CODE && fileCallback != null) {\n")
          .append("            Uri[] results = null;\n")
          .append("            if (resultCode == RESULT_OK && data != null && data.getData() != null) {\n")
          .append("                results = new Uri[]{ data.getData() };\n")
          .append("            }\n")
          .append("            fileCallback.onReceiveValue(results);\n")
          .append("            fileCallback = null;\n")
          .append("            return;\n")
          .append("        }\n")
          .append("        super.onActivityResult(requestCode, resultCode, data);\n")
          .append("    }\n\n");

        // ---- pull to refresh ----
        if (pull) {
            ma.append("    @Override\n")
              .append("    public void onRefresh() {\n")
              .append("        webView.reload();\n")
              .append("    }\n\n");
        }

        // ---- runtime permissions ----
        if (anyPerm) {
            ma.append("    private void requestNeededPermissions() {\n")
              .append("        List<String> needed = new ArrayList<>();\n");
            if (cam) {
                ma.append("        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.CAMERA);\n");
            }
            if (mic) {
                ma.append("        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.RECORD_AUDIO);\n");
            }
            if (loc) {
                ma.append("        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.ACCESS_FINE_LOCATION);\n");
            }
            ma.append("        if (!needed.isEmpty()) ActivityCompat.requestPermissions(this, needed.toArray(new String[0]), 100);\n")
              .append("    }\n\n");
        }

        // ---- fullscreen ----
        if (fs) {
            ma.append("    private void hideSystemBars() {\n")
              .append("        getWindow().getDecorView().setSystemUiVisibility(\n")
              .append("                View.SYSTEM_UI_FLAG_LAYOUT_STABLE\n")
              .append("                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION\n")
              .append("                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN\n")
              .append("                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION\n")
              .append("                | View.SYSTEM_UI_FLAG_FULLSCREEN\n")
              .append("                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);\n")
              .append("    }\n\n")
              .append("    @Override\n")
              .append("    public void onWindowFocusChanged(boolean hasFocus) {\n")
              .append("        super.onWindowFocusChanged(hasFocus);\n")
              .append("        if (hasFocus) hideSystemBars();\n")
              .append("    }\n\n");
        }

        // ---- interstitial + push notification permission ----
        ma.append(interMethodsStr);
        if (push) {
            ma.append("    private void requestNotificationPermission() {\n")
              .append("        if (Build.VERSION.SDK_INT >= 33\n")
              .append("                && ActivityCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {\n")
              .append("            ActivityCompat.requestPermissions(this, new String[]{ Manifest.permission.POST_NOTIFICATIONS }, 200);\n")
              .append("        }\n")
              .append("    }\n\n");
        }

        // ---- clear cache on exit ----
        if (r.clearCacheExit) {
            ma.append("    @Override\n")
              .append("    protected void onDestroy() {\n")
              .append("        if (webView != null) {\n")
              .append("            webView.clearCache(true);\n")
              .append("            webView.clearHistory();\n")
              .append("            CookieManager.getInstance().removeAllCookies(null);\n")
              .append("        }\n")
              .append("        super.onDestroy();\n")
              .append("    }\n\n");
        }

        // ---- back button ----
        ma.append("    @Override\n")
          .append("    public void onBackPressed() {\n")
          .append("        if (webView != null && webView.canGoBack()) {\n")
          .append("            webView.goBack();\n")
          .append("        } else {\n")
          .append("            super.onBackPressed();\n")
          .append("        }\n")
          .append("    }\n\n")
          .append("    private static final String OFFLINE_HTML = \"<html><body style='font-family:sans-serif;text-align:center;padding-top:20%'><h2>⚠️ No Internet Connection</h2><p>Please enable your internet connection and try again.</p><button onclick=\\\"location.reload()\\\" style='padding:10px 24px;font-size:16px'>Retry</button></body></html>\";\n")
          .append("}\n");

        String mainActivity = ma.toString();
        // onCreate-এর শুরুতে permission request call
        if (anyPerm || push) {
            String anchor = "        setContentView(R.layout.activity_main);\n";
            StringBuilder calls = new StringBuilder();
            if (anyPerm) calls.append("        requestNeededPermissions();\n");
            if (push) calls.append("        requestNotificationPermission();\n");
            mainActivity = mainActivity.replace(anchor, anchor + calls);
        }
        files.put("app/src/main/java/" + pkgPath + "/MainActivity.java", t(mainActivity));

        // --- FCM service (push) ---------------------------------------------
        if (push) {
            files.put("app/src/main/java/" + pkgPath + "/MyFirebaseMessagingService.java", t(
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
                  + "        Intent intent = new Intent(this, MainActivity.class);\n"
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

        // --- Resources ------------------------------------------------------
        String adsNs = banner ? "    xmlns:ads=\"http://schemas.android.com/apk/res-auto\"\n" : "";
        String adViewXml = banner
                ? "\n    <com.google.android.gms.ads.AdView\n"
                + "        android:id=\"@+id/adView\"\n"
                + "        android:layout_width=\"match_parent\"\n"
                + "        android:layout_height=\"wrap_content\"\n"
                + "        ads:adSize=\"BANNER\"\n"
                + "        ads:adUnitId=\"@string/admob_banner_id\" />\n"
                : "";

        String progressBarXml = r.showLoading
                ? "    <ProgressBar\n"
                + "        android:id=\"@+id/progressBar\"\n"
                + "        style=\"?android:attr/progressBarStyleHorizontal\"\n"
                + "        android:layout_width=\"match_parent\"\n"
                + "        android:layout_height=\"4dp\"\n"
                + "        android:max=\"100\" />\n"
                : "";
        String webViewXml = "    <WebView\n"
                + "        android:id=\"@+id/webView\"\n"
                + "        android:layout_width=\"match_parent\"\n"
                + "        android:layout_height=\"0dp\"\n"
                + "        android:layout_weight=\"1\" />\n";
        if (r.pullRefresh) {
            webViewXml = "    <androidx.swiperefreshlayout.widget.SwipeRefreshLayout\n"
                    + "        android:id=\"@+id/swipe\"\n"
                    + "        android:layout_width=\"match_parent\"\n"
                    + "        android:layout_height=\"0dp\"\n"
                    + "        android:layout_weight=\"1\">\n\n"
                    + webViewXml
                    + "    </androidx.swiperefreshlayout.widget.SwipeRefreshLayout>\n";
        }

        files.put("app/src/main/res/layout/activity_main.xml", t(
                "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n"
              + "<LinearLayout xmlns:android=\"http://schemas.android.com/apk/res/android\"\n"
              + adsNs
              + "    android:layout_width=\"match_parent\"\n"
              + "    android:layout_height=\"match_parent\"\n"
              + "    android:background=\"@color/bg\"\n"
              + "    android:orientation=\"vertical\">\n"
              + "\n"
              + progressBarXml
              + "\n"
              + webViewXml
              + adViewXml
              + "</LinearLayout>\n"));

        String admobAppId = ads && r.admobAppId != null && !r.admobAppId.isBlank()
                ? r.admobAppId.trim() : TEST_ADMOB_APP_ID;
        String admobBannerId = banner && r.admobBannerId != null && !r.admobBannerId.isBlank()
                ? r.admobBannerId.trim() : TEST_ADMOB_BANNER_ID;

        files.put("app/src/main/res/values/strings.xml", t(
                "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n"
              + "<resources>\n"
              + "    <string name=\"app_name\">" + escapeXml(r.appName) + "</string>\n"
              + (ads ? "    <string name=\"admob_app_id\">" + escapeXml(admobAppId) + "</string>\n" : "")
              + (banner ? "    <string name=\"admob_banner_id\">" + escapeXml(admobBannerId) + "</string>\n" : "")
              + (inter ? "    <string name=\"admob_inter_id\">" + escapeXml(interstitialId) + "</string>\n" : "")
              + "</resources>\n"));

        files.put("app/src/main/res/values/colors.xml", t(
                "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n"
              + "<resources>\n"
              + "    <color name=\"primary\">" + escapeXml(r.statusBarColor) + "</color>\n"
              + "    <color name=\"primaryDark\">" + escapeXml(r.statusBarColor) + "</color>\n"
              + "    <color name=\"bg\">" + escapeXml(r.bgColor) + "</color>\n"
              + (r.splash ? "    <color name=\"splash_bg\">" + escapeXml(splashColor(r)) + "</color>\n" : "")
              + "</resources>\n"));

        files.put("app/src/main/res/values/themes.xml", t(
                "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n"
              + "<resources>\n"
              + "    <style name=\"AppTheme\" parent=\"Theme.AppCompat.Light."
              + (r.showTitleBar ? "DarkActionBar" : "NoActionBar") + "\">\n"
              + "        <item name=\"colorPrimary\">@color/primary</item>\n"
              + "        <item name=\"colorPrimaryDark\">@color/primaryDark</item>\n"
              + "        <item name=\"colorAccent\">@color/primary</item>\n"
              + "        <item name=\"android:statusBarColor\">@color/primaryDark</item>\n"
              + "    </style>\n"
              + "</resources>\n"));

        // --- Launcher icons (নিজের icon থাকলে সেটা, নাহলে অটো জেনারেট) -----------
        int[] sizes = {48, 72, 96, 144, 192};
        String[] dirs = {"mipmap-mdpi", "mipmap-hdpi", "mipmap-xhdpi", "mipmap-xxhdpi", "mipmap-xxxhdpi"};
        java.awt.image.BufferedImage iconImg = r.iconBytes != null ? IconScaler.read(r.iconBytes) : null;
        for (int i = 0; i < sizes.length; i++) {
            byte[] icon = iconImg != null ? IconScaler.scalePng(iconImg, sizes[i]) : iconPng(sizes[i]);
            files.put("app/src/main/res/" + dirs[i] + "/ic_launcher.png", icon);
        }

        // --- Splash screen -----------------------------------------------------
        if (r.splash) {
            java.awt.image.BufferedImage splashSrc = r.splashBytes != null
                    ? IconScaler.read(r.splashBytes)
                    : (iconImg != null ? iconImg : null);
            byte[] splashImg = splashSrc != null ? IconScaler.scaleMax(splashSrc, 480) : iconPng(192);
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

            files.put("app/src/main/java/" + pkgPath + "/SplashActivity.java", t(
                    "package " + pkg + ";\n"
                  + "\n"
                  + "import android.content.Intent;\n"
                  + "import android.os.Bundle;\n"
                  + (r.splashSeconds > 0
                     ? "import android.os.Handler;\n"
                       + "import android.os.Looper;\n"
                     : "")
                  + "import androidx.appcompat.app.AppCompatActivity;\n"
                  + "\n"
                  + "public class SplashActivity extends AppCompatActivity {\n"
                  + "\n"
                  + "    @Override\n"
                  + "    protected void onCreate(Bundle savedInstanceState) {\n"
                  + "        super.onCreate(savedInstanceState);\n"
                  + "        setContentView(R.layout.activity_splash);\n"
                  + (r.splashSeconds > 0
                     ? "        new Handler(Looper.getMainLooper()).postDelayed(() -> {\n"
                       + "            startActivity(new Intent(SplashActivity.this, MainActivity.class));\n"
                       + "            finish();\n"
                       + "        }, " + (r.splashSeconds * 1000L) + "L);\n"
                     : "        startActivity(new Intent(SplashActivity.this, MainActivity.class));\n"
                       + "        finish();\n")
                  + "    }\n"
                  + "}\n"));
        }

        // --- Release signing ---------------------------------------------------
        if (r.signing) {
            if (r.keystoreBytes != null) {
                files.put("app/release.keystore", r.keystoreBytes);
            } else if (r.createKeystore) {
                files.put("app/release-keystore-create.properties", Signing.createPropertiesFile(r));
            }
            files.put("app/release-sign.properties", Signing.propertiesFile(r));
        }

        // --- google-services.json (push) -------------------------------------
        if (push && r.googleServicesJson != null && !r.googleServicesJson.isBlank()) {
            files.put("app/google-services.json", r.googleServicesJson.getBytes(StandardCharsets.UTF_8));
        }

        return files;
    }

    // ------------------------------------------------------------------ utils

    private static String splashColor(BuildRequest r) {
        return (r.splashColor != null && r.splashColor.matches("(?i)^#[0-9a-f]{6}$"))
                ? r.splashColor : "#FFFFFF";
    }

    /** লাল gradient + সাদা বৃত্ত launcher icon। */
    static byte[] iconPng(int size) {
        int[] px = new int[size * size];
        float radius = size * 0.22f;
        float cx = size / 2f;
        float cy = size / 2f;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int c = 0x00000000; // transparent
                if (insideRoundedRect(x, y, size, radius)) {
                    float t = y / (float) size;
                    int top = 0xFFE53935, bottom = 0xFFB71C1C;
                    int red = lerp((top >> 16) & 0xFF, (bottom >> 16) & 0xFF, t);
                    int green = lerp((top >> 8) & 0xFF, (bottom >> 8) & 0xFF, t);
                    int blue = lerp(top & 0xFF, bottom & 0xFF, t);
                    c = 0xFF000000 | (red << 16) | (green << 8) | blue;
                    double d = Math.hypot(x - cx, y - cy);
                    if (d < size * 0.26) c = 0xFFFFFFFF;
                    else if (d < size * 0.32) {
                        int alpha = (int) (255 * (1 - (d - size * 0.26) / (size * 0.06)));
                        c = (alpha << 24) | 0xFFFFFF;
                    }
                }
                px[y * size + x] = c;
            }
        }
        return PngUtil.encode(size, size, px);
    }

    private static boolean insideRoundedRect(int x, int y, int size, float radius) {
        float min = 0, max = size - 1;
        if (x < min || x > max || y < min || y > max) return false;
        float fx = Math.min(x - min, max - x);
        float fy = Math.min(y - min, max - y);
        if (fx < radius && fy < radius) {
            float dx = radius - fx, dy = radius - fy;
            return dx * dx + dy * dy <= radius * radius;
        }
        return true;
    }

    private static int lerp(int a, int b, float t) {
        return Math.round(a + (b - a) * t);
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
}
