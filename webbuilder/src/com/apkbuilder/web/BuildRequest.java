package com.apkbuilder.web;

/** Build করা হবে এমন app-এর কনফিগ (website → APK request)। */
public class BuildRequest {
    public String buildId;
    public String mode = "website"; // website | source | code
    public String websiteUrl;

    public String codeContent;   // mode "code": paste করা HTML/JS কোড (assets/index.html হবে)

    public String appName;
    public String packageName;
    public String versionName = "1.0";
    public boolean ads;
    public String admobAppId;
    public String admobBannerId;
    public boolean adsInter;              // interstitial ad (app খুললে full-screen)
    public int interIntervalMin = 0;      // প্রতি N মিনিটে আবার দেখাবে; 0 = শুধু launch-এ
    public String admobInterId;
    public boolean push;
    public String googleServicesJson;
    public byte[] sourceZip; // mode=source হলে user-এর ZIP-এর bytes

    // ধাপ ৩: icon, splash, release signing
    public byte[] iconBytes;          // নিজের app icon (PNG/JPG)
    public boolean splash;            // splash screen চালু
    public byte[] splashBytes;        // splash ছবি (ঐচ্ছিক; না দিলে icon)
    public String splashColor = "#FFFFFF"; // splash background
    public boolean signing;           // release signing চালু
    public byte[] keystoreBytes;      // user-এর .jks/.keystore
    public String keystorePassword;
    public String keyAlias;
    public String keyPassword;

    public boolean createKeystore;     // signMode "create": workflow keytool দিয়ে keystore বানাবে
    public String dname;               // নতুন keystore-এর শনাক্ততা (CN=...)

    // ধাপ ৫: advanced WebView options (website mode)
    public String orientation = "auto";   // auto | portrait | landscape
    public boolean fullscreen;            // immersive full screen
    public boolean showTitleBar;          // ActionBar দেখাবে (default: hidden)
    public boolean allowZoom = true;
    public boolean allowLongPress = true;
    public boolean showLoading = true;    // উপরে progress bar
    public boolean mediaAutoplay = true;
    public boolean pcMode;                // desktop user-agent
    public boolean pullRefresh;           // swipe-to-refresh
    public boolean permCamera;
    public boolean permMic;
    public boolean permLocation;
    public boolean permStorage;           // ফাইল read/write permission
    public String statusBarColor = "#B71C1C";
    public String bgColor = "#FFFFFF";

    // ধাপ ৫b: আরো advanced options (website mode)
    public boolean keepAwake;           // স্ক্রিন সবসময় জ্বলে থাকবে
    public boolean clearCacheExit;      // exit-এ cache/history/cookie clear
    public boolean jsDialogs = true;    // JS alert()/confirm() dialog সাপোর্ট
    public boolean extLinksBrowser;     // অন্য domain-এর লিংক ব্রাউজারে খুলবে
    public String customUA = "";        // নিজের user agent (খালি হলে default/PC mode)
    public int textZoom = 100;          // ফন্ট স্কেল % (50–200)
    public int splashSeconds = 2;       // splash সময়কাল (0–10 সেকেন্ড)
}
