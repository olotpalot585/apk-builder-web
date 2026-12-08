package com.apkbuilder.web;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** GitHub REST API — ফাইল push, workflow dispatch, run/artifact polling। */
public class GitHubService {
    private static final String API = "https://api.github.com";
    public static final String WORKFLOW_PATH = ".github/workflows/build-apk.yml";

    private final Config cfg;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(30))
            .build();

    public GitHubService(Config cfg) {
        this.cfg = cfg;
    }

    // ------------------------------------------------------------------ core

    private String call(String method, String path, String jsonBody) throws IOException, InterruptedException {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(API + path))
                .header("Authorization", "Bearer " + cfg.token)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "apkbuilder-web")
                .timeout(Duration.ofMinutes(5));
        if (jsonBody != null) {
            b.header("Content-Type", "application/json; charset=utf-8");
            b.method(method, HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8));
        } else {
            b.method(method, HttpRequest.BodyPublishers.noBody());
        }
        HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        return handle(r);
    }

    private byte[] callBytes(String path) throws IOException, InterruptedException {
        HttpRequest b = HttpRequest.newBuilder(URI.create(API + path))
                .header("Authorization", "Bearer " + cfg.token)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "apkbuilder-web")
                .timeout(Duration.ofMinutes(5))
                .GET()
                .build();
        HttpResponse<byte[]> r = http.send(b, HttpResponse.BodyHandlers.ofByteArray());
        // artifact download API 302 redirect দেয় (signed URL-এ) — manually follow করতে হয়
        if (r.statusCode() == 302 || r.statusCode() == 303) {
            String loc = r.headers().firstValue("Location").orElse(null);
            if (loc != null) {
                HttpRequest b2 = HttpRequest.newBuilder(URI.create(loc))
                        .header("User-Agent", "apkbuilder-web")
                        .timeout(Duration.ofMinutes(5))
                        .GET()
                        .build();
                r = http.send(b2, HttpResponse.BodyHandlers.ofByteArray());
            }
        }
        if (r.statusCode() < 200 || r.statusCode() >= 300) {
            throw new IOException("GitHub API " + r.statusCode() + ": " + snippet(r.body()));
        }
        return r.body();
    }

    private String handle(HttpResponse<String> r) throws IOException {
        if (r.statusCode() < 200 || r.statusCode() >= 300) {
            String msg = r.body() == null ? "" : r.body();
            String hint = "";
            if (r.statusCode() == 401) hint = " (GitHub token invalid or expired)";
            else if (r.statusCode() == 403) hint = " (token lacks required permissions — add repo + workflow scopes)";
            else if (r.statusCode() == 404) hint = " (repo/file not found — check the github.repo setting)";
            throw new IOException("GitHub API " + r.statusCode() + hint + ": " + trim(msg, 300));
        }
        return r.body();
    }

    private static String snippet(byte[] b) {
        return b == null ? "" : trim(new String(b, StandardCharsets.UTF_8), 300);
    }

    private static String trim(String s, int n) {
        return s.length() <= n ? s : s.substring(0, n) + "…";
    }

    // ------------------------------------------------------- workflow bootstrap

    /**
     * workflow ফাইল repo-তে থাকলে কনটেন্ট মিলিয়ে দেখে — বদলালে হালনাগাদ করে,
     * না থাকলে নতুন করে বসায়।
     */
    public void ensureWorkflowFile() {
        String newB64 = Base64.getEncoder().encodeToString(
                Workflow.YAML.getBytes(StandardCharsets.UTF_8));
        try {
            String resp = call("GET", repoPath("/contents/" + WORKFLOW_PATH + "?ref=" + cfg.branch), null);
            String oldB64 = jsonField(resp, "content");
            if (newB64.equals(oldB64)) {
                System.out.println("✓ GitHub Actions workflow হালনাগাদ আছে");
                return;
            }
            String sha = jsonField(resp, "sha");
            pushWorkflow(newB64, sha, "Update APK build workflow");
            System.out.println("✓ GitHub Actions workflow হালনাগাদ করা হয়েছে");
        } catch (Exception e) {
            try {
                pushWorkflow(newB64, null, "Add APK build workflow");
                System.out.println("✓ GitHub Actions workflow repo-তে বসানো হয়েছে");
            } catch (Exception e2) {
                System.err.println("⚠️ workflow ফাইল বসানো যায়নি: " + e2.getMessage());
                System.err.println("   নিজে repo-তে " + WORKFLOW_PATH + " বসাতে হতে পারে (Workflow.java-র কনটেন্ট)।");
            }
        }
    }

    /** JSON স্ট্রিং ফিল্ডের মান (escaped থাকলে খোলা) — regex ছাড়া, বড় input-এও নিরাপদ। */
    private static String jsonField(String json, String field) {
        String key = "\"" + field + "\"";
        int k = json.indexOf(key);
        if (k < 0) return null;
        int colon = json.indexOf(':', k + key.length());
        if (colon < 0) return null;
        int i = colon + 1;
        while (i < json.length() && Character.isWhitespace(json.charAt(i))) i++;
        if (i >= json.length() || json.charAt(i) != '"') return null;
        i++;
        StringBuilder sb = new StringBuilder();
        while (i < json.length()) {
            char c = json.charAt(i);
            if (c == '\\' && i + 1 < json.length()) {
                char n = json.charAt(i + 1);
                if (n == 'n') sb.append('\n');
                else if (n == 'r') sb.append('\r');
                else if (n == 't') sb.append('\t');
                else sb.append(n);
                i += 2;
            } else if (c == '"') {
                break;
            } else {
                sb.append(c);
                i++;
            }
        }
        return sb.toString();
    }

    private void pushWorkflow(String b64, String sha, String message)
            throws IOException, InterruptedException {
        StringBuilder body = new StringBuilder("{\"message\":\"" + message + "\",\"branch\":\"" + cfg.branch
                + "\",\"content\":\"" + b64 + "\"");
        if (sha != null) body.append(",\"sha\":\"").append(sha).append("\"");
        body.append("}");
        call("PUT", repoPath("/contents/" + WORKFLOW_PATH), body.toString());
    }

    // --------------------------------------------------------------- put files

    /** একটা ফাইল repo-তে push করে (commit)। 409 conflict-এ কয়েকবার retry করে। */
    public void putFile(String path, byte[] content, String message) throws IOException, InterruptedException {
        String b64 = Base64.getEncoder().encodeToString(content);
        String body = "{\"message\":\"" + JsonUtil.esc(message) + "\",\"branch\":\"" + cfg.branch
                + "\",\"content\":\"" + b64 + "\"}";
        IOException last = null;
        for (int attempt = 0; attempt < 5; attempt++) {
            try {
                call("PUT", repoPath("/contents/" + encodePath(path)), body);
                return;
            } catch (IOException e) {
                last = e;
                if (!e.getMessage().contains("409") && !e.getMessage().contains("422")) throw e;
                Thread.sleep(400L * (attempt + 1)); // backoff — repo commit race
            }
        }
        throw last;
    }

    // ---------------------------------------------------------------- dispatch

    /** build workflow শুরু করে। */
    public void dispatch(String buildId) throws IOException, InterruptedException {
        String body = "{\"event_type\":\"build-apk\",\"client_payload\":{\"buildId\":\""
                + JsonUtil.esc(buildId) + "\"}}";
        call("POST", repoPath("/dispatches"), body);
    }

    // ----------------------------------------------------------------- polling

    /** এই buildId-র workflow run খোঁজে। null মানে এখনো শুরু হয়নি। */
    @SuppressWarnings("unchecked")
    public Map<String, Object> findRun(String buildId) throws IOException, InterruptedException {
        String json = call("GET", repoPath("/actions/runs?per_page=50"), null);
        Map<String, Object> resp = JsonUtil.parseObject(json);
        List<Object> runs = (List<Object>) resp.get("workflow_runs");
        if (runs == null) return null;
        for (Object o : runs) {
            Map<String, Object> run = (Map<String, Object>) o;
            String name = JsonUtil.str(run.get("name"));
            if (("APK-" + buildId).equals(name)) {
                return run;
            }
        }
        return null;
    }

    /** run-এর "apk" নামে artifact খোঁজে; পেলে artifact id দেয়, নাহলে null। */
    @SuppressWarnings("unchecked")
    public Long findApkArtifact(long runId) throws IOException, InterruptedException {
        String json = call("GET", repoPath("/actions/runs/" + runId + "/artifacts?per_page=20"), null);
        Map<String, Object> resp = JsonUtil.parseObject(json);
        List<Object> arts = (List<Object>) resp.get("artifacts");
        if (arts == null) return null;
        for (Object o : arts) {
            Map<String, Object> a = (Map<String, Object>) o;
            if ("apk".equals(JsonUtil.str(a.get("name")))) {
                return ((Number) a.get("id")).longValue();
            }
        }
        return null;
    }

    /**
     * ব্যর্থ run-এর log থেকে আসল compile error লাইনগুলো বের করে —
     * ইউজারকে "log দেখো" না বলে সরাসরি কারণ দেখানোর জন্য।
     */
    public String failureReason(long runId) {
        try {
            String json = call("GET", repoPath("/actions/runs/" + runId + "/jobs"), null);
            Map<String, Object> resp = JsonUtil.parseObject(json);
            List<Object> jobList = (List<Object>) resp.get("jobs");
            if (jobList == null || jobList.isEmpty()) return null;
            long jobId = ((Number) ((Map<String, Object>) jobList.get(0)).get("id")).longValue();
            byte[] log = callBytes(repoPath("/actions/jobs/" + jobId + "/logs"));
            return extractErrors(new String(log, StandardCharsets.UTF_8));
        } catch (Exception e) {
            System.err.println("⚠️ failure log আনা যায়নি: " + e.getMessage());
            return null;
        }
    }

    /** (unit-testable) build log টেক্সট থেকে compile error লাইনগুলো বের করে। */
    public static String extractErrors(String log) {
        if (log == null || log.isEmpty()) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("^.*?(?:e: file:|error: |ERROR: |FAILURE:|What went wrong:|"
                        + "A problem occurred|Execution failed for task|BUILD FAILED)(.*)$"
                        + "|^.*?\\b(?:symbol|location):.*$",
                        java.util.regex.Pattern.MULTILINE)
                .matcher(log);
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        while (m.find() && out.size() < 8) {
            String line = m.group(1) != null ? m.group(1) : m.group();
            line = line.trim().replaceFirst("^\\d{4}-\\d{2}-\\d{2}T[^ ]+Z\\s*", "");
            if (line.isEmpty()) continue;
            if (line.matches("in \\d+m[ .].*") || line.startsWith("Build failed with an exception")) continue;
            // দীর্ঘ runner path ছোট করা: .../projects/<id>/app/... → app/...
            int idx = line.indexOf("/projects/");
            if (idx >= 0) {
                int slash = line.indexOf('/', idx + 10);
                if (slash >= 0) line = line.substring(slash + 1);
            }
            line = line.replaceFirst("^\\[?Gradle\\]?\\s*", "");
            if (line.length() > 200) line = line.substring(0, 200) + "…";
            out.add(line);
        }
        // "What went wrong:"-এর ঠিক পরের detail লাইনগুলো (Gradle/configuration error)
        String[] all = log.split("\n");
        for (int i = 0; i < all.length; i++) {
            if (!all[i].contains("What went wrong:")) continue;
            for (int j = i + 1; j < Math.min(all.length, i + 14); j++) {
                String l = all[j].trim().replaceFirst("^\\d{4}-\\d{2}-\\d{2}T[^ ]+Z\\s*", "").trim();
                if (l.startsWith("* Try:") || l.startsWith("BUILD FAILED")) break;
                if (l.startsWith(">") || l.startsWith("Execution failed") || l.startsWith("A failure occurred")) {
                    if (l.length() > 200) l = l.substring(0, 200) + "…";
                    out.add(l);
                }
            }
            break;
        }
        if (out.isEmpty()) return null;
        StringBuilder sb = new StringBuilder("Build failed:\n");
        for (String s : out) sb.append("• ").append(s).append("\n");
        sb.append("Fix these errors in your ZIP and rebuild.");
        return sb.toString().trim();
    }

    /** artifact (zip) download করে — ভেতর থেকে .apk ও .aab আলাদা করে। */
    public static class ArtifactContents {
        public byte[] apk;
        public byte[] aab;
    }

    public ArtifactContents downloadArtifact(long artifactId) throws IOException, InterruptedException {
        byte[] zip = callBytes(repoPath("/actions/artifacts/" + artifactId + "/zip"));
        ArtifactContents out = extractArtifact(zip);
        if (out.apk == null) throw new IOException("No APK found inside the artifact");
        return out;
    }

    /** zip bytes থেকে বৃহত্তম .apk ও .aab বের করে (unit-testable)। */
    public static ArtifactContents extractArtifact(byte[] zip) throws IOException {
        ArtifactContents out = new ArtifactContents();
        try (ZipInputStream zin = new ZipInputStream(new java.io.ByteArrayInputStream(zip))) {
            ZipEntry e;
            while ((e = zin.getNextEntry()) != null) {
                String name = e.getName().toLowerCase();
                if (!name.endsWith(".apk") && !name.endsWith(".aab")) continue;
                ByteArrayOutputStream bout = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = zin.read(buf)) > 0) bout.write(buf, 0, n);
                byte[] data = bout.toByteArray();
                if (name.endsWith(".apk")) {
                    if (out.apk == null || data.length > out.apk.length) out.apk = data;
                } else {
                    if (out.aab == null || data.length > out.aab.length) out.aab = data;
                }
            }
        }
        return out;
    }

    // --------------------------------------------------------------- cleanup

    /** build শেষে repo থেকে projects/{id}/ ফোল্ডার মুছে দেয় (best effort)। */
    @SuppressWarnings("unchecked")
    public void cleanupProject(String dir) {
        try {
            String json = call("GET", repoPath("/git/trees/" + cfg.branch + "?recursive=1"), null);
            Map<String, Object> resp = JsonUtil.parseObject(json);
            List<Object> tree = (List<Object>) resp.get("tree");
            if (tree == null) return;
            String prefix = dir + "/";
            for (Object o : tree) {
                Map<String, Object> item = (Map<String, Object>) o;
                String path = JsonUtil.str(item.get("path"));
                if (path.startsWith(prefix) && "blob".equals(JsonUtil.str(item.get("type")))) {
                    try {
                        String sha = JsonUtil.str(item.get("sha"));
                        String body = "{\"message\":\"cleanup " + buildDirOf(dir) + "\",\"sha\":\"" + sha
                                + "\",\"branch\":\"" + cfg.branch + "\"}";
                        call("DELETE", repoPath("/contents/" + encodePath(path)), body);
                    } catch (Exception ignore) {
                        // একটা ফাইল মুছতে ব্যর্থ হলে বাকিগুলো চেষ্টা চলবে
                    }
                }
            }
        } catch (Exception e) {
            System.err.println("⚠️ cleanup ব্যর্থ (উপরের কাজে বাধা নেই): " + e.getMessage());
        }
    }

    private String buildDirOf(String dir) { return dir; }

    // ------------------------------------------------------------------ utils

    private String repoPath(String suffix) {
        return "/repos/" + cfg.repo + suffix;
    }

    private static String encodePath(String path) {
        return path.replace(" ", "%20");
    }
}
