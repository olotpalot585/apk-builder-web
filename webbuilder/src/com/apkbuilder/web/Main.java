package com.apkbuilder.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.concurrent.Executors;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

/**
 * APK Builder Web — ওয়েবসাইট লিংক বা নিজের Java কোড থেকে native APK বানানোর server।
 * ধাপ ৪: user login, HTTPS, email notification, AAB, statistics, persistence।
 * নির্ভরতাহীন: শুধু JDK 17+ লাগে।
 */
public class Main {

    private static final Path PUBLIC_DIR = Path.of("public");
    private static final Pattern PKG_PATTERN =
            Pattern.compile("^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+$");
    private static final int MAX_ZIP_BYTES = 40 * 1024 * 1024; // ৪০ MB
    private static final int MAX_CODE_BYTES = 1024 * 1024;    // ১ MB — paste কোডের সীমা
    private static final String COOKIE = "APKSESS";

    private static Auth auth;
    private static BuildJobManager jobs;
    private static GitHubConnect ghConnect;

    public static void main(String[] args) throws Exception {
        Config cfg = new Config();
        auth = new Auth(cfg);
        ghConnect = new GitHubConnect(cfg, auth);
        GitHubService gh = new GitHubService(cfg);
        Mailer mailer = new Mailer(cfg.mailUser, cfg.mailPassword, cfg.mailUser);
        jobs = new BuildJobManager(gh, cfg, mailer);

        gh.ensureWorkflowFile();

        InetSocketAddress addr = new InetSocketAddress("0.0.0.0", cfg.port);
        HttpServer server;
        if (!cfg.sslKeystore.isBlank()) {
            HttpsServer https = HttpsServer.create(addr, 0);
            char[] pw = cfg.sslPassword.toCharArray();
            KeyStore ks = KeyStore.getInstance("PKCS12");
            try (InputStream in = Files.newInputStream(Path.of(cfg.sslKeystore))) {
                ks.load(in, pw);
            }
            KeyManagerFactory kmf = KeyManagerFactory.getInstance("SunX509");
            kmf.init(ks, pw);
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(kmf.getKeyManagers(), null, null);
            https.setHttpsConfigurator(new HttpsConfigurator(ctx));
            server = https;
            System.out.println("🔒 HTTPS চালু (keystore: " + cfg.sslKeystore + ")");
        } else {
            server = HttpServer.create(addr, 0);
            System.out.println("ℹ️ HTTP মোড (HTTPS-এর জন্য config-এ ssl.keystore দিন)");
        }

        server.createContext("/", ex -> route(ex, cfg, gh));
        server.setExecutor(Executors.newFixedThreadPool(16));
        server.start();
        System.out.println();
        System.out.println("========================================");
        System.out.println("🚀 Bongo APK Builder চালু!");
        System.out.println("   ওয়েবসাইট: " + cfg.publicBaseUrl);
        System.out.println("   Local:    http://localhost:" + cfg.port);
        System.out.println("========================================");
        System.out.println();
    }

    // ------------------------------------------------------------------ routing

    private static void route(HttpExchange ex, Config cfg, GitHubService gh) {
        String path = ex.getRequestURI().getPath();
        String method = ex.getRequestMethod();
        try {
            if (path.startsWith("/api/")) {
                api(ex, path, method, cfg, gh);
            } else if ("GET".equals(method) || "HEAD".equals(method)) {
                staticFile(ex, path);
            } else {
                send(ex, 405, "text/plain", "Method not allowed");
            }
        } catch (Exception e) {
            System.err.println("❌ " + path + " → " + e);
            try {
                send(ex, 500, "application/json; charset=utf-8",
                        BuildJobManager.jsonError(e.getMessage() == null ? "Server error" : e.getMessage()));
            } catch (IOException ignore) { }
        } finally {
            ex.close();
        }
    }

    // --------------------------------------------------------------------- api

    private static void api(HttpExchange ex, String path, String method, Config cfg, GitHubService gh)
            throws IOException, InterruptedException {

        // ---------------- সাইক্রিটি/অ্যাকাউন্ট ----------------
        if ("/api/auth/register".equals(path) && "POST".equals(method)) {
            Map<String, Object> req = parseBody(ex);
            try {
                auth.register(JsonUtil.str(req.get("email")), JsonUtil.str(req.get("password")));
                String token = auth.login(JsonUtil.str(req.get("email")), JsonUtil.str(req.get("password")));
                setSession(ex, token);
                send(ex, 200, "application/json; charset=utf-8",
                        "{\"email\":\"" + JsonUtil.esc(auth.emailOf(token)) + "\"}");
            } catch (IllegalArgumentException e) {
                send(ex, 400, "application/json; charset=utf-8", BuildJobManager.jsonError(e.getMessage()));
            }
            return;
        }
        if ("/api/auth/login".equals(path) && "POST".equals(method)) {
            Map<String, Object> req = parseBody(ex);
            try {
                String token = auth.login(JsonUtil.str(req.get("email")), JsonUtil.str(req.get("password")));
                setSession(ex, token);
                send(ex, 200, "application/json; charset=utf-8",
                        "{\"email\":\"" + JsonUtil.esc(auth.emailOf(token)) + "\"}");
            } catch (IllegalArgumentException e) {
                send(ex, 400, "application/json; charset=utf-8", BuildJobManager.jsonError(e.getMessage()));
            }
            return;
        }
        if ("/api/auth/logout".equals(path) && "POST".equals(method)) {
            auth.logout(cookieToken(ex));
            ex.getResponseHeaders().set("Set-Cookie", COOKIE + "=; Path=/; HttpOnly; Max-Age=0");
            send(ex, 200, "application/json; charset=utf-8", "{\"ok\":true}");
            return;
        }
        if ("/api/health".equals(path) && "GET".equals(method)) {
            boolean mail = cfg.mailUser != null && !cfg.mailUser.isBlank()
                    && cfg.mailPassword != null && !cfg.mailPassword.isBlank();
            boolean url = cfg.publicBaseUrl != null && !cfg.publicBaseUrl.isBlank()
                    && !cfg.publicBaseUrl.startsWith("http://localhost");
            send(ex, 200, "application/json; charset=utf-8",
                    "{\"ok\":true,\"mail\":" + mail + ",\"publicUrl\":" + url + "}");
            return;
        }
        if ("/api/auth/me".equals(path) && "GET".equals(method)) {
            String email = sessionEmail(ex);
            if (email == null) {
                send(ex, 401, "application/json; charset=utf-8", BuildJobManager.jsonError("Not logged in"));
            } else {
                send(ex, 200, "application/json; charset=utf-8", "{\"email\":\"" + JsonUtil.esc(email) + "\"}");
            }
            return;
        }

        // ---------------- GitHub Repo connect / browse ----------------
        if ("/api/github/status".equals(path) && "GET".equals(method)) {
            String email = sessionEmail(ex);
            boolean connected = email != null && auth.hasGitHub(email);
            send(ex, 200, "application/json; charset=utf-8",
                    "{\"connected\":" + connected + ",\"configured\":" + ghConnect.oauthConfigured()
                    + ",\"login\":\"" + JsonUtil.esc(connected ? auth.gitHubLogin(email) : "") + "\"}");
            return;
        }
        if ("/api/github/connect".equals(path) && "GET".equals(method)) {
            String email = requireLogin(ex);
            if (email == null) return;
            if (!ghConnect.oauthConfigured()) {
                send(ex, 400, "application/json; charset=utf-8",
                        BuildJobManager.jsonError("GitHub OAuth is not configured — add github.client.id and github.client.secret to config.properties"));
                return;
            }
            byte[] b = new byte[24]; new java.security.SecureRandom().nextBytes(b);
            String state = Base64.getUrlEncoder().withoutPadding().encodeToString(b);
            ex.getResponseHeaders().set("Set-Cookie", "GHSTATE=" + state + "; Path=/; HttpOnly; Max-Age=600; SameSite=Lax");
            redirect(ex, ghConnect.authorizeUrl(state));
            return;
        }
        if ("/api/github/callback".equals(path) && "GET".equals(method)) {
            String email = sessionEmail(ex);
            if (email == null) { redirect(ex, "/"); return; }
            String state = queryParam(ex, "state");
            String saved = cookieValue(ex, "GHSTATE");
            if (state == null || saved == null || !state.equals(saved)) {
                send(ex, 400, "application/json; charset=utf-8", BuildJobManager.jsonError("GitHub OAuth state mismatch — please try again"));
                return;
            }
            String code = queryParam(ex, "code");
            if (code == null) { send(ex, 400, "application/json; charset=utf-8", BuildJobManager.jsonError("GitHub authorization was cancelled")); return; }
            try {
                String[] tok = ghConnect.exchangeCode(code);
                auth.setGitHubToken(email, tok[0], tok[1]); // token শুধু encrypted
                ex.getResponseHeaders().set("Set-Cookie", "GHSTATE=; Path=/; HttpOnly; Max-Age=0");
                redirect(ex, "/?github=connected");
            } catch (Exception e) {
                send(ex, 400, "application/json; charset=utf-8", BuildJobManager.jsonError(e.getMessage()));
            }
            return;
        }
        if ("/api/github/disconnect".equals(path) && "POST".equals(method)) {
            String email = requireLogin(ex);
            if (email == null) return;
            auth.clearGitHubToken(email);
            send(ex, 200, "application/json; charset=utf-8", "{\"ok\":true}");
            return;
        }
        if ("/api/github/repos".equals(path) && "GET".equals(method)) {
            String email = requireLogin(ex);
            if (email == null) return;
            if (!auth.hasGitHub(email)) {
                send(ex, 400, "application/json; charset=utf-8", BuildJobManager.jsonError("Connect GitHub first to list your repositories"));
                return;
            }
            send(ex, 200, "application/json; charset=utf-8", ghConnect.reposJson(email));
            return;
        }
        if ("/api/github/branches".equals(path) && "GET".equals(method)) {
            String email = requireLogin(ex);
            if (email == null) return;
            String repo = queryParam(ex, "repo");
            if (repo == null || !repo.matches("[\\w.\\-]+/[\\w.\\-]+")) {
                send(ex, 400, "application/json; charset=utf-8", BuildJobManager.jsonError("Invalid repo (owner/name)")); return;
            }
            send(ex, 200, "application/json; charset=utf-8", ghConnect.branchesJson(repo, email));
            return;
        }
        if ("/api/github/folders".equals(path) && "GET".equals(method)) {
            String email = requireLogin(ex);
            if (email == null) return;
            String repo = queryParam(ex, "repo"), branch = queryParam(ex, "branch");
            if (repo == null || branch == null) {
                send(ex, 400, "application/json; charset=utf-8", BuildJobManager.jsonError("repo and branch are required")); return;
            }
            send(ex, 200, "application/json; charset=utf-8", ghConnect.foldersJson(repo, branch, email));
            return;
        }
        if ("/api/github/detect".equals(path) && "GET".equals(method)) {
            String email = requireLogin(ex);
            if (email == null) return;
            try {
                String repo = queryParam(ex, "repo"), branch = queryParam(ex, "branch"), folder = queryParam(ex, "path");
                byte[] zip = ghConnect.downloadRepo(repo, branch, email);
                Map<String, byte[]> files = RepoProject.extract(zip, folder);
                String type = RepoProject.detect(files);
                send(ex, 200, "application/json; charset=utf-8",
                        "{\"type\":\"" + type + "\",\"files\":" + files.size()
                        + ",\"message\":\"" + JsonUtil.esc(RepoProject.supportMessage(type)) + "\"}");
            } catch (Exception e) {
                send(ex, 400, "application/json; charset=utf-8", BuildJobManager.jsonError(e.getMessage()));
            }
            return;
        }

        // ---------------- build (login লাগবে) ----------------
        if ("/api/build/website".equals(path) && "POST".equals(method)) {
            String email = requireLogin(ex);
            if (email == null) return;
            handleWebsiteBuild(ex, gh, email);
            return;
        }
        if ("/api/build/source".equals(path) && "POST".equals(method)) {
            String email = requireLogin(ex);
            if (email == null) return;
            handleSourceBuild(ex, gh, email);
            return;
        }
        if ("/api/build/code".equals(path) && "POST".equals(method)) {
            String email = requireLogin(ex);
            if (email == null) return;
            handleCodeBuild(ex, gh, email);
            return;
        }
        if ("/api/build/github".equals(path) && "POST".equals(method)) {
            String email = requireLogin(ex);
            if (email == null) return;
            handleGitHubBuild(ex, gh, email);
            return;
        }

        // ---------------- build status/download (owner বা token) ----------------
        if (path.startsWith("/api/build/") && path.endsWith("/status") && "GET".equals(method)) {
            String id = mid(path, "/status");
            BuildJobManager.Job job = jobs.get(id);
            if (job == null) {
                send(ex, 404, "application/json; charset=utf-8", BuildJobManager.jsonError("Build not found"));
                return;
            }
            if (!canAccess(ex, job)) {
                send(ex, 403, "application/json; charset=utf-8", BuildJobManager.jsonError("Access denied"));
                return;
            }
            jobs.refresh(job);
            send(ex, 200, "application/json; charset=utf-8", jobs.statusJson(job));
            return;
        }
        if (path.startsWith("/api/build/") && (path.endsWith("/apk") || path.endsWith("/aab")) && "GET".equals(method)) {
            boolean wantAab = path.endsWith("/aab");
            String id = mid(path, wantAab ? "/aab" : "/apk");
            BuildJobManager.Job job = jobs.get(id);
            if (job == null) {
                send(ex, 404, "application/json; charset=utf-8", BuildJobManager.jsonError("Build not found"));
                return;
            }
            if (!canAccess(ex, job)) {
                send(ex, 403, "application/json; charset=utf-8", BuildJobManager.jsonError("Access denied"));
                return;
            }
            jobs.refresh(job);
            if (!"SUCCESS".equals(job.status)) {
                send(ex, 409, "application/json; charset=utf-8", BuildJobManager.jsonError("APK is not ready yet"));
                return;
            }
            byte[] data;
            try {
                data = wantAab ? jobs.aab(job) : jobs.apk(job);
            } catch (Exception e) {
                send(ex, 500, "application/json; charset=utf-8", BuildJobManager.jsonError(e.getMessage()));
                return;
            }
            String safeName = job.appName.replaceAll("[^A-Za-z0-9_-]+", "_");
            ex.getResponseHeaders().set("Content-Type",
                    wantAab ? "application/octet-stream" : "application/vnd.android.package-archive");
            ex.getResponseHeaders().set("Content-Disposition",
                    "attachment; filename=\"" + safeName + (wantAab ? ".aab" : ".apk") + "\"");
            ex.sendResponseHeaders(200, data.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(data);
            }
            return;
        }

        // ---------------- আমার builds + statistics ----------------
        if ("/api/my/builds".equals(path) && "GET".equals(method)) {
            String email = requireLogin(ex);
            if (email == null) return;
            send(ex, 200, "application/json; charset=utf-8", jobs.buildsJson(email));
            return;
        }
        if ("/api/my/stats".equals(path) && "GET".equals(method)) {
            String email = requireLogin(ex);
            if (email == null) return;
            send(ex, 200, "application/json; charset=utf-8", jobs.statsJson(email));
            return;
        }
        if ("/api/admin/stats".equals(path) && "GET".equals(method)) {
            if (cfg.adminPassword.isBlank()) {
                send(ex, 404, "application/json; charset=utf-8", BuildJobManager.jsonError("Admin API is disabled"));
                return;
            }
            String key = queryParam(ex, "key");
            if (!cfg.adminPassword.equals(key)) {
                send(ex, 403, "application/json; charset=utf-8", BuildJobManager.jsonError("Wrong admin password"));
                return;
            }
            send(ex, 200, "application/json; charset=utf-8", jobs.adminStatsJson(auth.userCount()));
            return;
        }

        send(ex, 404, "application/json; charset=utf-8", BuildJobManager.jsonError("Unknown API"));
    }

    // ------------------------------------------------------------------ auth utils

    private static String requireLogin(HttpExchange ex) throws IOException {
        String email = sessionEmail(ex);
        if (email == null) {
            send(ex, 401, "application/json; charset=utf-8", BuildJobManager.jsonError("Please log in first"));
            return null;
        }
        return email;
    }

    private static String sessionEmail(HttpExchange ex) {
        return auth.emailOf(cookieToken(ex));
    }

    private static String cookieToken(HttpExchange ex) {
        return cookieValue(ex, COOKIE);
    }

    private static String cookieValue(HttpExchange ex, String name) {
        String cookie = ex.getRequestHeaders().getFirst("Cookie");
        if (cookie == null) return null;
        for (String part : cookie.split(";")) {
            String p = part.trim();
            if (p.startsWith(name + "=")) return p.substring(name.length() + 1);
        }
        return null;
    }

    private static void setSession(HttpExchange ex, String token) {
        ex.getResponseHeaders().set("Set-Cookie",
                COOKIE + "=" + token + "; Path=/; HttpOnly; Max-Age=604800; SameSite=Lax");
    }

    /** owner-এর session অথবা email লিংকের token দিয়ে access। */
    private static boolean canAccess(HttpExchange ex, BuildJobManager.Job job) {
        String email = sessionEmail(ex);
        if (email != null && email.equals(job.owner)) return true;
        String token = queryParam(ex, "token");
        return token != null && token.equals(job.downloadToken);
    }

    private static String mid(String path, String suffix) {
        return path.substring("/api/build/".length(), path.length() - suffix.length());
    }

    private static String queryParam(HttpExchange ex, String name) {
        String q = ex.getRequestURI().getRawQuery();
        if (q == null) return null;
        for (String pair : q.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && pair.substring(0, eq).equals(name)) {
                return java.net.URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    // --------------------------------------------------------- common parsing

    /** দুই মোডের শেয়ার্ড ফিল্ড (appName, package, version, ads, push, icon, splash, signing)। */
    private static BuildRequest common(Map<String, Object> req) {
        BuildRequest br = new BuildRequest();

        String appName = str(req.get("appName"));
        if (appName == null || appName.isBlank()) throw new IllegalArgumentException("Please enter the app name");
        br.appName = appName.trim();

        String packageName = str(req.get("packageName"));
        if (packageName == null || !PKG_PATTERN.matcher(packageName.trim()).matches()) {
            throw new IllegalArgumentException("Invalid package name. Format: com.example.myapp (lowercase letters, 2+ parts)");
        }
        br.packageName = packageName.trim();

        String versionName = str(req.get("versionName"));
        if (versionName == null || versionName.isBlank()) versionName = "1.0";
        versionName = versionName.trim();
        if (!versionName.matches("[0-9A-Za-z._-]{1,20}")) {
            throw new IllegalArgumentException("Invalid version name (e.g. 1.0)");
        }
        br.versionName = versionName;

        br.ads = JsonUtil.bool(req.get("adsEnabled"));
        br.admobAppId = str(req.get("admobAppId"));
        br.admobBannerId = str(req.get("admobBannerId"));
        br.adsInter = JsonUtil.bool(req.get("adsInter"));
        br.admobInterId = str(req.get("admobInterId"));
        String interval = str(req.get("interInterval"));
        if (interval == null || interval.isBlank()) interval = "0";
        try {
            br.interIntervalMin = Integer.parseInt(interval.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid interstitial interval (minutes)");
        }
        if (br.interIntervalMin < 0 || br.interIntervalMin > 120) {
            throw new IllegalArgumentException("Interstitial interval must be 0–120 minutes");
        }
        br.push = JsonUtil.bool(req.get("pushEnabled"));
        br.googleServicesJson = str(req.get("googleServicesJson"));

        if (br.push && (br.googleServicesJson == null || br.googleServicesJson.isBlank())) {
            throw new IllegalArgumentException("Upload google-services.json to enable push notifications");
        }
        // Firebase console-এর package আলাদা হলে Gradle build ব্যর্থ হয় — আগেই ধরি
        if (br.push && br.googleServicesJson != null) {
            if (!br.googleServicesJson.contains("\"package_name\"")) {
                throw new IllegalArgumentException("google-services.json is not valid — download it again from Firebase console (Project settings → Your apps)");
            }
            if (!br.googleServicesJson.contains("\"" + packageName.trim() + "\"")) {
                throw new IllegalArgumentException("google-services.json is for a different package name. In Firebase console add an Android app with package " + packageName.trim() + " (Project settings → Your apps), then download the file again");
            }
        }

        // ---- App icon (আবশ্যক) --------------------------------------------------
        String iconB64 = str(req.get("appIcon"));
        if (iconB64 == null || iconB64.isBlank()) {
            throw new IllegalArgumentException("Please upload an app icon — it is required");
        }
        byte[] iconImgBytes = decodeB64(iconB64, 2 * 1024 * 1024);
        IconScaler.read(iconImgBytes); // ভ্যালিডেশন
        br.iconBytes = iconImgBytes;

        // ---- Splash duration (0 = splash বাদ) -----------------------------------
        String ss = str(req.get("splashSeconds"));
        if (ss == null || ss.isBlank()) ss = "2";
        try {
            br.splashSeconds = Integer.parseInt(ss.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid splash duration");
        }
        if (br.splashSeconds < 0 || br.splashSeconds > 10) {
            throw new IllegalArgumentException("Splash duration must be 0–10 seconds");
        }
        br.splash = br.splashSeconds > 0;
        if (br.splash) {
            String b64 = str(req.get("splashImg"));
            if (b64 != null && !b64.isBlank()) {
                byte[] img = decodeB64(b64, 3 * 1024 * 1024);
                IconScaler.read(img);
                br.splashBytes = img;
            }
            String color = str(req.get("splashColor"));
            if (color != null && !color.isBlank()) {
                if (!color.trim().matches("(?i)^#[0-9a-f]{6}$")) {
                    throw new IllegalArgumentException("Invalid background color — e.g. #FFFFFF");
                }
                br.splashColor = color.trim().toUpperCase();
            }
        }

        // ---- Advanced options (step 5) -----------------------------------------
        String orient = str(req.get("orientation"));
        if (orient == null || orient.isBlank()) orient = "auto";
        orient = orient.trim().toLowerCase();
        if (!orient.matches("auto|portrait|landscape")) {
            throw new IllegalArgumentException("Invalid screen rotation option");
        }
        br.orientation = orient;
        br.fullscreen = JsonUtil.bool(req.get("fullscreen"));
        br.showTitleBar = JsonUtil.bool(req.get("showTitleBar"));
        // client থেকে না আসলে default ON
        br.allowZoom = !req.containsKey("allowZoom") || JsonUtil.bool(req.get("allowZoom"));
        br.allowLongPress = !req.containsKey("allowLongPress") || JsonUtil.bool(req.get("allowLongPress"));
        br.showLoading = !req.containsKey("showLoading") || JsonUtil.bool(req.get("showLoading"));
        br.mediaAutoplay = !req.containsKey("mediaAutoplay") || JsonUtil.bool(req.get("mediaAutoplay"));
        br.pcMode = JsonUtil.bool(req.get("pcMode"));
        br.pullRefresh = JsonUtil.bool(req.get("pullRefresh"));
        br.permCamera = JsonUtil.bool(req.get("permCamera"));
        br.permMic = JsonUtil.bool(req.get("permMic"));
        br.permLocation = JsonUtil.bool(req.get("permLocation"));
        br.permStorage = JsonUtil.bool(req.get("permStorage"));
        br.statusBarColor = parseColor(req.get("statusBarColor"), "#B71C1C");
        br.bgColor = parseColor(req.get("bgColor"), "#FFFFFF");

        // ---- Advanced options v2 ----------------------------------------------
        br.keepAwake = JsonUtil.bool(req.get("keepAwake"));
        br.clearCacheExit = JsonUtil.bool(req.get("clearCacheExit"));
        br.jsDialogs = !req.containsKey("jsDialogs") || JsonUtil.bool(req.get("jsDialogs"));
        br.extLinksBrowser = JsonUtil.bool(req.get("extLinksBrowser"));
        String ua = str(req.get("customUA"));
        if (ua != null && !ua.isBlank()) {
            ua = ua.trim();
            if (ua.length() > 300) throw new IllegalArgumentException("User agent too long (max 300 characters)");
        } else {
            ua = "";
        }
        br.customUA = ua;
        String tz = str(req.get("textZoom"));
        if (tz == null || tz.isBlank()) tz = "100";
        try {
            br.textZoom = Integer.parseInt(tz.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid font scale value");
        }
        if (br.textZoom < 50 || br.textZoom > 200) {
            throw new IllegalArgumentException("Font scale must be 50–200%");
        }
        // (splashSeconds উপরেই parse হয়ে গেছে)

        // ---- Release signing ----------------------------------------------------
        br.signing = JsonUtil.bool(req.get("signingEnabled"));
        if (br.signing) {
            String signMode = str(req.get("signMode"));
            br.createKeystore = "create".equalsIgnoreCase(signMode);
            br.keystorePassword = str(req.get("keystorePassword"));
            if (br.keystorePassword == null || br.keystorePassword.isBlank()) {
                throw new IllegalArgumentException("Enter the keystore password (min 6 characters)");
            }
            if (br.keystorePassword.length() < 6) {
                throw new IllegalArgumentException("Keystore password must be at least 6 characters");
            }
            br.keyAlias = str(req.get("keyAlias"));
            if (br.keyAlias == null || br.keyAlias.isBlank()) {
                throw new IllegalArgumentException("Enter the key alias");
            }
            br.keyAlias = br.keyAlias.trim();
            if (!br.keyAlias.matches("[A-Za-z0-9_.-]{1,40}")) {
                throw new IllegalArgumentException("Key alias can only contain letters, numbers, dot, dash, underscore");
            }
            br.keyPassword = str(req.get("keyPassword"));
            if (br.keyPassword == null || br.keyPassword.isBlank()) br.keyPassword = br.keystorePassword;
            // workflow-এ shell দিয়ে keytool চলে — বিপজ্জনক অক্ষর আটকাই
            if (br.keystorePassword.matches(".*[\\s\"'$`\\\\;|&<>].*")
                    || br.keyPassword.matches(".*[\\s\"'$`\\\\;|&<>].*")) {
                throw new IllegalArgumentException("Password cannot contain spaces or these characters: \" ' $ ` \\ ; | & < >");
            }
            if (br.createKeystore) {
                // keystore ফাইল নেই — workflow keytool দিয়ে নতুন তৈরি করবে
                String dnApp = br.appName.replaceAll("[^A-Za-z0-9 ._-]", "").trim();
                if (dnApp.isEmpty()) dnApp = "App";
                br.dname = "CN=" + dnApp + ", O=Bongo Builder, C=BD";
            } else {
                String ksB64 = str(req.get("keystore"));
                if (ksB64 == null || ksB64.isBlank()) {
                    throw new IllegalArgumentException("Please upload your keystore file, or choose \"Create a new keystore\"");
                }
                br.keystoreBytes = decodeB64(ksB64, 1024 * 1024);
            }
        }
        return br;
    }

    /** "#RRGGBB" ভ্যালিডেট করে বড় হাতের রূপে ফেরত দেয়; blank হলে default। */
    private static String parseColor(Object o, String def) {
        String c = str(o);
        if (c == null || c.isBlank()) return def;
        c = c.trim().toUpperCase();
        if (!c.matches("^#[0-9A-F]{6}$")) {
            throw new IllegalArgumentException("Invalid color value — e.g. #FFFFFF");
        }
        return c;
    }

    private static byte[] decodeB64(String b64, int maxBytes) {
        byte[] data;
        try {
            data = Base64.getMimeDecoder().decode(b64);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Could not read file (invalid base64)");
        }
        if (data.length > maxBytes) {
            throw new IllegalArgumentException("File too large (max " + (maxBytes / (1024 * 1024)) + " MB)");
        }
        return data;
    }

    private static Map<String, Object> parseBody(HttpExchange ex) throws IOException {
        String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        try {
            return JsonUtil.parseObject(body);
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid JSON: " + e.getMessage());
        }
    }

    // -------------------------------------------------------- website → APK

    private static void handleWebsiteBuild(HttpExchange ex, GitHubService gh, String owner)
            throws IOException, InterruptedException {
        try {
            Map<String, Object> req = parseBody(ex);
            BuildRequest br = common(req);

            String url = str(req.get("websiteUrl"));
            if (url == null || url.isBlank()) throw new IllegalArgumentException("Please enter the website URL");
            url = url.trim();
            if (!url.matches("(?i)^https?://.*")) url = "https://" + url;
            br.websiteUrl = url;

            br.mode = "website";
            br.buildId = UUID.randomUUID().toString().substring(0, 8);
            System.out.println("🔨 Build [" + br.buildId + "] " + br.appName + " (" + br.packageName
                    + ") ← " + url + (br.ads ? " [ads]" : "") + (br.push ? " [push]" : "")
                    + (br.iconBytes != null ? " [icon]" : "") + (br.splash ? " [splash]" : "")
                    + (br.signing ? " [sign]" : "") + " by " + owner);

            Map<String, byte[]> files = WebViewTemplate.generate(br);
            String dir = "projects/" + br.buildId + "/";
            for (Map.Entry<String, byte[]> f : files.entrySet()) {
                gh.putFile(dir + f.getKey(), f.getValue(), "APK build " + br.buildId + ": " + f.getKey());
            }
            gh.dispatch(br.buildId);
            send(ex, 200, "application/json; charset=utf-8", jobs.statusJson(jobs.create(br, owner)));
        } catch (IllegalArgumentException e) {
            send(ex, 400, "application/json; charset=utf-8", BuildJobManager.jsonError(e.getMessage()));
        }
    }

    // ----------------------------------------------------------- source → APK

    private static void handleSourceBuild(HttpExchange ex, GitHubService gh, String owner)
            throws IOException, InterruptedException {
        try {
            Map<String, Object> req = parseBody(ex);
            BuildRequest br = common(req);

            String zipB64 = str(req.get("sourceZip"));
            if (zipB64 == null || zipB64.isBlank()) throw new IllegalArgumentException("Please upload your code ZIP file");
            byte[] zip;
            try {
                zip = Base64.getMimeDecoder().decode(zipB64);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("ZIP Could not read file (invalid base64)");
            }
            if (zip.length < 40) throw new IllegalArgumentException("ZIP file too small or corrupted");
            if (zip.length > MAX_ZIP_BYTES) throw new IllegalArgumentException("ZIP File too large (max 40 MB)");

            br.mode = "source";
            br.buildId = UUID.randomUUID().toString().substring(0, 8);
            System.out.println("🔨 Build [" + br.buildId + "] " + br.appName + " (" + br.packageName
                    + ") ← code ZIP (" + (zip.length / 1024) + " KB)"
                    + (br.ads ? " [ads]" : "") + (br.push ? " [push]" : "")
                    + (br.iconBytes != null ? " [icon]" : "") + (br.splash ? " [splash]" : "")
                    + (br.signing ? " [sign]" : "") + " by " + owner);

            String dir = "projects/" + br.buildId + "/";
            Map<String, byte[]> flat = RepoProject.extractFlat(zip);
            String type = RepoProject.detect(flat);
            boolean hasGradle = false;
            for (String p : flat.keySet()) {
                String l = p.toLowerCase(Locale.ROOT);
                if (l.endsWith("settings.gradle") || l.endsWith("settings.gradle.kts")
                        || l.endsWith("build.gradle") || l.endsWith("build.gradle.kts")) {
                    hasGradle = true; break;
                }
            }
            // Gradle-হীন সাধারণ Java/Kotlin source ZIP — SourceTemplate নিজেই Gradle বানাবে
            if (RepoProject.UNKNOWN.equals(type)) {
                for (String p : flat.keySet()) {
                    if (p.endsWith(".java") || p.endsWith(".kt")) { type = RepoProject.ANDROID; break; }
                }
            }
            if (RepoProject.WEB.equals(type)) {
                // Flutter web / Ionic / Capacitor / React static build — WebView app
                Map<String, byte[]> files = RepoProject.generate(br, flat, RepoProject.WEB);
                for (Map.Entry<String, byte[]> f : files.entrySet()) {
                    gh.putFile(dir + f.getKey(), f.getValue(), "APK build " + br.buildId + ": " + f.getKey());
                }
            } else if (hasGradle) {
                // পুরো Android Studio project — নিজের Gradle/version catalog অক্ষত রেখে patch করি
                Map<String, byte[]> files = RepoProject.generate(br, flat, RepoProject.ANDROID);
                for (Map.Entry<String, byte[]> f : files.entrySet()) {
                    gh.putFile(dir + f.getKey(), f.getValue(), "APK build " + br.buildId + ": " + f.getKey());
                }
            } else if (RepoProject.ANDROID.equals(type)) {
                br.sourceZip = zip;
                Map<String, byte[]> project = SourceTemplate.generate(br);
                byte[] projectZip = SourceTemplate.zipProject(project);
                System.out.println("   → " + project.size() + " ফাইল জেনারেট হয়েছে, "
                        + (projectZip.length / 1024) + " KB ZIP");
                gh.putFile(dir + "source.zip", projectZip, "APK build " + br.buildId + ": source.zip");
            } else {
                // Flutter / React Native / Capacitor / Ionic — native toolchain workflow
                Map<String, byte[]> files = RepoProject.generate(br, flat, type);
                for (Map.Entry<String, byte[]> f : files.entrySet()) {
                    gh.putFile(dir + f.getKey(), f.getValue(), "APK build " + br.buildId + ": " + f.getKey());
                }
            }
            gh.dispatch(br.buildId);
            send(ex, 200, "application/json; charset=utf-8", jobs.statusJson(jobs.create(br, owner)));
        } catch (IllegalArgumentException e) {
            send(ex, 400, "application/json; charset=utf-8", BuildJobManager.jsonError(e.getMessage()));
        }
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }

    // -------------------------------------------------------- paste code → APK

    private static void handleCodeBuild(HttpExchange ex, GitHubService gh, String owner)
            throws IOException, InterruptedException {
        try {
            Map<String, Object> req = parseBody(ex);
            BuildRequest br = common(req);

            String code = str(req.get("codeContent"));
            if (code == null || code.isBlank()) throw new IllegalArgumentException("Please paste your code");
            if (code.length() > MAX_CODE_BYTES) throw new IllegalArgumentException("Code too large (max 1 MB)");

            // পেস্ট করা কোড app-এর ভেতরের পেজ — WebView সেটাই খুলবে
            br.mode = "code";
            br.codeContent = code;
            br.websiteUrl = "file:///android_asset/index.html";
            br.buildId = UUID.randomUUID().toString().substring(0, 8);
            System.out.println("🔨 Build [" + br.buildId + "] " + br.appName + " (" + br.packageName
                    + ") ← pasted code (" + (code.length() / 1024) + " KB)"
                    + (br.ads ? " [ads]" : "") + (br.push ? " [push]" : "")
                    + (br.iconBytes != null ? " [icon]" : "") + (br.splash ? " [splash]" : "")
                    + (br.signing ? " [sign]" : "") + " by " + owner);

            Map<String, byte[]> files = WebViewTemplate.generate(br);
            files.put("app/src/main/assets/index.html",
                    wrapCode(code).getBytes(StandardCharsets.UTF_8));
            System.out.println("   → কোড app asset হিসেবে যোগ হয়েছে (index.html)");

            String dir = "projects/" + br.buildId + "/";
            for (Map.Entry<String, byte[]> f : files.entrySet()) {
                gh.putFile(dir + f.getKey(), f.getValue(), "APK build " + br.buildId + ": " + f.getKey());
            }
            gh.dispatch(br.buildId);
            send(ex, 200, "application/json; charset=utf-8", jobs.statusJson(jobs.create(br, owner)));
        } catch (IllegalArgumentException e) {
            send(ex, 400, "application/json; charset=utf-8", BuildJobManager.jsonError(e.getMessage()));
        }
    }

    private static void handleGitHubBuild(HttpExchange ex, GitHubService gh, String owner)
            throws IOException, InterruptedException {
        try {
            Map<String, Object> req = parseBody(ex);
            BuildRequest br = common(req);
            String repo = str(req.get("repo"));
            String branch = str(req.get("branch"));
            String folder = str(req.get("path"));
            if (repo == null || !repo.matches("[\\w.\\-]+/[\\w.\\-]+")) {
                throw new IllegalArgumentException("Please select a GitHub repository (owner/name)");
            }
            if (branch == null || branch.isBlank()) throw new IllegalArgumentException("Please select a branch");

            br.mode = "github";
            br.buildId = UUID.randomUUID().toString().substring(0, 8);
            System.out.println("🔨 Build [" + br.buildId + "] " + br.appName + " (" + br.packageName
                    + ") ← GitHub " + repo + "@" + branch + (folder == null ? "" : " [" + folder + "]")
                    + " by " + owner);

            byte[] zip = ghConnect.downloadRepo(repo, branch, owner);
            Map<String, byte[]> repoFiles = RepoProject.extract(zip, folder);
            String type = RepoProject.detect(repoFiles);
            Map<String, byte[]> files = RepoProject.generate(br, repoFiles, type);
            String dir = "projects/" + br.buildId + "/";
            for (Map.Entry<String, byte[]> f : files.entrySet()) {
                gh.putFile(dir + f.getKey(), f.getValue(), "APK build " + br.buildId + ": " + f.getKey());
            }
            gh.dispatch(br.buildId);
            send(ex, 200, "application/json; charset=utf-8", jobs.statusJson(jobs.create(br, owner)));
        } catch (IllegalArgumentException e) {
            send(ex, 400, "application/json; charset=utf-8", BuildJobManager.jsonError(e.getMessage()));
        } catch (Exception e) {
            send(ex, 500, "application/json; charset=utf-8", BuildJobManager.jsonError(e.getMessage()));
        }
    }

    /**
     * পেস্ট করা কোডকে একটা পূর্ণ HTML পেজে প্যাঁচানো:
     * - HTML হলে সরাসরি (viewport meta না থাকলে যোগ করা)
     * - JavaScript জাতীয় হলে <script> এর ভেতরে
     * - অন্য কিছু হলে escape করে <pre> এ দেখানো
     */
    static String wrapCode(String code) {
        String trimmed = code.strip();
        String lower = trimmed.toLowerCase();
        if (lower.startsWith("<!doctype") || lower.startsWith("<html") || lower.startsWith("<body")
                || lower.startsWith("<div") || lower.startsWith("<h1") || lower.startsWith("<h2")
                || lower.startsWith("<p>") || lower.startsWith("<section") || lower.startsWith("<style")
                || lower.startsWith("<table") || lower.startsWith("<form")) {
            if (!lower.contains("<meta") && !lower.contains("viewport")) {
                // মোবাইল স্ক্রিনে ঠিকভাবে দেখাতে viewport meta যোগ
                int insertAt = lower.startsWith("<!doctype") ? trimmed.indexOf('>') + 1
                        : lower.startsWith("<html") ? trimmed.indexOf('>') + 1 : 0;
                return trimmed.substring(0, insertAt)
                        + "\n<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n"
                        + trimmed.substring(insertAt);
            }
            return trimmed;
        }
        // JavaScript শনাক্ত করার সহজ নিয়ম
        if (lower.contains("function") || lower.contains("const ") || lower.contains("let ")
                || lower.contains("var ") || lower.contains("document.") || lower.contains("window.")
                || lower.contains("addeventlistener") || trimmed.contains("=>")) {
            return "<!DOCTYPE html>\n<html><head><meta charset=\"utf-8\">"
                    + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
                    + "</head><body>\n<script>\n" + trimmed + "\n</script>\n</body></html>";
        }
        // অন্য কোনো ভাষার কোড — escape করে সুন্দরভাবে দেখাই
        String esc = trimmed.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        return "<!DOCTYPE html>\n<html><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
                + "<style>body{font-family:monospace;padding:16px;white-space:pre-wrap;word-break:break-word}"
                + "</style></head><body><pre>" + esc + "</pre></body></html>";
    }

    // ------------------------------------------------------------- static files

    private static void staticFile(HttpExchange ex, String path) throws IOException {
        if ("/".equals(path)) path = "/index.html";
        Path file = PUBLIC_DIR.resolve(path.substring(1)).normalize();
        if (!file.startsWith(PUBLIC_DIR) || !Files.isRegularFile(file)) {
            send(ex, 404, "text/plain; charset=utf-8", "404 — Not found");
            return;
        }
        byte[] data = Files.readAllBytes(file);
        String name = file.getFileName().toString();
        String type = "application/octet-stream";
        if (name.endsWith(".html")) type = "text/html; charset=utf-8";
        else if (name.endsWith(".css")) type = "text/css; charset=utf-8";
        else if (name.endsWith(".js")) type = "text/javascript; charset=utf-8";
        else if (name.endsWith(".png")) type = "image/png";
        else if (name.endsWith(".svg")) type = "image/svg+xml";
        else if (name.endsWith(".ico")) type = "image/x-icon";
        send(ex, 200, type, data);
    }

    // -------------------------------------------------------------------- send

    private static void send(HttpExchange ex, int status, String type, String body) throws IOException {
        send(ex, status, type, body.getBytes(StandardCharsets.UTF_8));
    }

    private static void send(HttpExchange ex, int status, String type, byte[] data) throws IOException {
        ex.getResponseHeaders().set("Content-Type", type);
        // HEAD: headers only — no body, no content length from sendResponseHeaders.
        if ("HEAD".equals(ex.getRequestMethod())) {
            ex.getResponseHeaders().set("Content-Length", String.valueOf(data.length));
            ex.sendResponseHeaders(status, -1);
            return;
        }
        ex.sendResponseHeaders(status, data.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(data);
        }
    }

    private static void redirect(HttpExchange ex, String url) throws IOException {
        ex.getResponseHeaders().set("Location", url);
        ex.sendResponseHeaders(302, -1);
        ex.close();
    }
}
