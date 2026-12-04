package com.apkbuilder.web;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.Locale;
import java.util.Properties;

/** config.properties পড়ে সেটিং দেয়; না পেলে environment variable থেকে নেয় (Render/Docker)। */
public class Config {
    public final int port;
    public final String token;
    public final String repo;
    public final String branch;

    // ধাপ ৪: hosting, mail, admin
    public final String publicBaseUrl;
    public final String mailUser;
    public final String mailPassword;
    public final String adminPassword;
    public final String sslKeystore;
    public final String sslPassword;

    // GitHub OAuth (client secret কখনো log বা frontend-এ যাবে না)
    public final String githubClientId;
    public final String githubClientSecret;
    public final String oauthRedirectUri;

    public Config() {
        Properties p = new Properties();
        File f = new File("config.properties");
        if (f.exists()) {
            try (FileInputStream in = new FileInputStream(f)) {
                p.load(in);
            } catch (IOException e) {
                throw new RuntimeException("Could not read config.properties: " + e.getMessage(), e);
            }
        } else {
            System.out.println("ℹ️ config.properties পাওয়া যায়নি — environment variable ব্যবহার করা হচ্ছে");
        }

        // Render সবসময় PORT দেয় — সেটাই সবচেয়ে বেশি অগ্রাধিকার পাবে।
        String portRaw = env("PORT");
        if (portRaw.isEmpty()) portRaw = get(p, "server.port", "4567");
        try {
            port = Integer.parseInt(portRaw.trim());
        } catch (NumberFormatException e) {
            throw new IllegalStateException("Invalid port: " + portRaw);
        }

        token = get(p, "github.token", "");
        repo = get(p, "github.repo", "");
        branch = get(p, "github.branch", "main");
        if (token.isEmpty() || token.contains("EKHANE") || repo.isEmpty() || repo.contains("USERNAME")) {
            System.err.println("❌ github.token ও github.repo সঠিকভাবে বসান (config.properties বা GITHUB_TOKEN/GITHUB_REPO)");
            System.exit(1);
        }
        if (!repo.contains("/")) {
            System.err.println("❌ github.repo অবশ্যই 'USERNAME/REPO' ফরম্যাটে হবে (যেমন: rahim/apk-builds)");
            System.exit(1);
        }

        publicBaseUrl = get(p, "public.base.url", "http://localhost:" + port);
        mailUser = get(p, "mail.user", "");
        mailPassword = get(p, "mail.password", "");
        adminPassword = get(p, "admin.password", "");
        sslKeystore = get(p, "ssl.keystore", "");
        sslPassword = get(p, "ssl.password", "");

        githubClientId = get(p, "github.client.id", "");
        githubClientSecret = get(p, "github.client.secret", "");
        oauthRedirectUri = get(p, "github.oauth.redirect", "");

        if (mailUser.isEmpty()) {
            System.out.println("ℹ️ mail.user খালি — email notification বন্ধ থাকবে");
        } else {
            System.out.println("✓ Email notification চালু: " + mailUser);
        }
    }

    /** config properties-এ মান না থাকলে env (prb: github.token → GITHUB_TOKEN) থেকে নেয়। */
    private static String get(Properties p, String key, String def) {
        String v = p.getProperty(key);
        if (v == null || v.isBlank()) v = env(key);
        if (v == null || v.isBlank()) return def;
        return v.trim();
    }

    /** exact env key আগে, তারপর uppercase/underscore রূপ (SERVER_PORT, GITHUB_REPO …)। */
    private static String env(String key) {
        String v = System.getenv(key);
        if (v == null || v.isBlank()) {
            String upper = key.toUpperCase(Locale.ROOT)
                    .replace('.', '_')
                    .replace('-', '_');
            v = System.getenv(upper);
        }
        return v == null ? "" : v.trim();
    }
}
