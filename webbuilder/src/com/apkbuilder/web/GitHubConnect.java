package com.apkbuilder.web;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * GitHub OAuth + user-এর repo/branch/folder API।
 * access token কখনো frontend-এ দেওয়া হয় না — শুধু encrypted অবস্থায় Auth-এ রাখা হয়।
 */
public class GitHubConnect {
    private static final String API = "https://api.github.com";
    private static final String COALESCE = "application/vnd.github+json";

    private final Config cfg;
    private final Auth auth;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(20))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    public GitHubConnect(Config cfg, Auth auth) {
        this.cfg = cfg;
        this.auth = auth;
    }

    public boolean oauthConfigured() {
        return !cfg.githubClientId.isBlank() && !cfg.githubClientSecret.isBlank();
    }

    public String authorizeUrl(String state) {
        String redirect = callbackUrl();
        return "https://github.com/login/oauth/authorize?client_id=" + enc(cfg.githubClientId)
                + "&redirect_uri=" + enc(redirect)
                + "&scope=" + enc("repo read:user")
                + "&state=" + enc(state);
    }

    /** OAuth callback — PUBLIC_BASE_URL/config value; no hardcoded host. */
    private String callbackUrl() {
        if (!cfg.oauthRedirectUri.isBlank()) return cfg.oauthRedirectUri;
        String base = cfg.publicBaseUrl.replaceAll("/+$", "");
        return base + "/api/github/callback";
    }

    /** code → access token + GitHub login। Token frontend-এ ফেরত দেওয়া হয় না। */
    public String[] exchangeCode(String code) throws IOException, InterruptedException {
        if (!oauthConfigured()) throw new IOException("GitHub OAuth is not configured on the server");
        String body = "client_id=" + enc(cfg.githubClientId)
                + "&client_secret=" + enc(cfg.githubClientSecret)
                + "&code=" + enc(code)
                + "&redirect_uri=" + enc(callbackUrl());
        HttpRequest req = HttpRequest.newBuilder(URI.create("https://github.com/login/oauth/access_token"))
                .header("Accept", "application/json")
                .header("Content-Type", "application/x-www-form-urlencoded")
                .timeout(Duration.ofMinutes(1))
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        String json = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)).body();
        Map<String, Object> m = JsonUtil.parseObject(json);
        String token = JsonUtil.str(m.get("access_token"));
        if (token == null || token.isBlank()) {
            String err = JsonUtil.str(m.get("error_description"));
            throw new IOException("GitHub OAuth failed: " + (err == null ? "no access token returned" : err));
        }
        String login = JsonUtil.str(JsonUtil.parseObject(get("/user", token)).get("login"));
        return new String[]{token, login == null ? "" : login};
    }

    /** user-এর repo list — শুধু নিরাপদ field, কখনো token নয়। */
    @SuppressWarnings("unchecked")
    public String reposJson(String email) throws IOException, InterruptedException {
        String token = auth.gitHubToken(email);
        String json = get("/user/repos?per_page=100&sort=updated&affiliation=owner,collaborator,organization_member", token);
        Object raw = JsonUtil.parseObject("{\"a\":" + json + "}").get("a");
        List<Object> arr = raw instanceof List ? (List<Object>) raw : List.of();
        StringBuilder out = new StringBuilder("[");
        boolean first = true;
        for (Object o : arr) {
            if (!(o instanceof Map)) continue;
            Map<String, Object> r = (Map<String, Object>) o;
            String full = JsonUtil.str(r.get("full_name"));
            if (full == null) continue;
            if (!first) out.append(",");
            first = false;
            out.append("{\"fullName\":\"").append(JsonUtil.esc(full))
                    .append("\",\"name\":\"").append(JsonUtil.esc(JsonUtil.str(r.get("name"))))
                    .append("\",\"private\":").append(JsonUtil.bool(r.get("private")))
                    .append(",\"defaultBranch\":\"").append(JsonUtil.esc(JsonUtil.str(r.get("default_branch"))))
                    .append("\",\"description\":\"").append(JsonUtil.esc(JsonUtil.str(r.get("description"))))
                    .append("\"}");
        }
        return out.append("]").toString();
    }

    @SuppressWarnings("unchecked")
    public String branchesJson(String repo, String email) throws IOException, InterruptedException {
        String token = auth.gitHubToken(email);
        String json = get("/repos/" + encPath(repo) + "/branches?per_page=100", token);
        Object raw = JsonUtil.parseObject("{\"a\":" + json + "}").get("a");
        List<Object> arr = raw instanceof List ? (List<Object>) raw : List.of();
        StringBuilder out = new StringBuilder("[");
        boolean first = true;
        for (Object o : arr) {
            if (!(o instanceof Map)) continue;
            String name = JsonUtil.str(((Map<String, Object>) o).get("name"));
            if (name == null) continue;
            if (!first) out.append(",");
            first = false;
            out.append("{\"name\":\"").append(JsonUtil.esc(name)).append("\"}");
        }
        return out.append("]").toString();
    }

    /** repo-র folder list — subfolder বেছে নিতে দেওয়ার জন্য। */
    @SuppressWarnings("unchecked")
    public String foldersJson(String repo, String branch, String email) throws IOException, InterruptedException {
        String token = auth.gitHubToken(email);
        String json = get("/repos/" + encPath(repo) + "/git/trees/" + encPath(branch) + "?recursive=1", token);
        Map<String, Object> treeResp = JsonUtil.parseObject(json);
        Object raw = treeResp.get("tree");
        List<Object> arr = raw instanceof List ? (List<Object>) raw : List.of();
        java.util.TreeSet<String> dirs = new java.util.TreeSet<>();
        dirs.add(".");
        for (Object o : arr) {
            if (!(o instanceof Map)) continue;
            Map<String, Object> e = (Map<String, Object>) o;
            if (!"tree".equals(JsonUtil.str(e.get("type")))) continue;
            String p = JsonUtil.str(e.get("path"));
            if (p == null || skipFolder(p)) continue;
            dirs.add(p);
            if (dirs.size() >= 120) break;
        }
        StringBuilder out = new StringBuilder("[");
        boolean first = true;
        for (String d : dirs) {
            if (!first) out.append(",");
            first = false;
            out.append("{\"path\":\"").append(JsonUtil.esc(d)).append("\"}");
        }
        return out.append("]").toString();
    }

    public byte[] downloadRepo(String repo, String branch, String email) throws IOException, InterruptedException {
        String token = auth.gitHubToken(email);
        byte[] zip = download(repo, branch, token);
        if (zip == null && token == null && !cfg.token.isBlank()) zip = download(repo, branch, cfg.token);
        if (zip == null) throw new IOException("Could not download repository — check the repo, branch and access permission");
        return zip;
    }

    private byte[] download(String repo, String branch, String token) throws IOException, InterruptedException {
        String url = "https://codeload.github.com/" + encPath(repo) + "/zip/" + encPath(branch);
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url))
                .header("User-Agent", "bongo-apk-builder")
                .timeout(Duration.ofMinutes(3));
        if (token != null) b.header("Authorization", "Bearer " + token);
        HttpResponse<byte[]> r = http.send(b.GET().build(), HttpResponse.BodyHandlers.ofByteArray());
        if (r.statusCode() != 200) return null;
        if (r.body().length > 40 * 1024 * 1024) throw new IOException("Repository ZIP is larger than 40 MB");
        return r.body();
    }

    private String get(String path, String token) throws IOException, InterruptedException {
        String json = call(path, token);
        if (json == null && (token == null || token.isBlank()) && !cfg.token.isBlank()) {
            json = call(path, cfg.token); // public repo: anonymous rate-limit হলে server token
        }
        if (json == null) throw new IOException("GitHub API rate limit reached — connect GitHub or try again later");
        return json;
    }

    private String call(String path, String token) throws IOException, InterruptedException {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(API + path))
                .header("Accept", COALESCE)
                .header("User-Agent", "bongo-apk-builder")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .timeout(Duration.ofMinutes(2));
        if (token != null && !token.isBlank()) b.header("Authorization", "Bearer " + token);
        HttpResponse<String> r = http.send(b.GET().build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (r.statusCode() == 403 && (token == null || token.isBlank())) return null;
        if (r.statusCode() < 200 || r.statusCode() >= 300) {
            String msg = r.statusCode() == 401
                    ? "GitHub token expired or invalid — reconnect GitHub"
                    : r.statusCode() == 404
                        ? "Repository not found (or no access to it)"
                        : "GitHub API " + r.statusCode();
            throw new IOException(msg);
        }
        return r.body();
    }

    private static boolean skipFolder(String p) {
        String s = "/" + p + "/";
        return s.contains("/node_modules/") || s.contains("/.git/") || s.contains("/build/")
                || s.contains("/.gradle/") || s.contains("/Pods/") || s.contains("/DerivedData/");
    }

    private static String enc(String s) {
        return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8);
    }

    /** repo/branch-এ '/' থাকলে path segment-এ encode না করেそのまま রাখি (GitHub API এটা গ্রহণ করে)। */
    private static String encPath(String s) {
        return s == null ? "" : s.replace(" ", "%20");
    }
}
