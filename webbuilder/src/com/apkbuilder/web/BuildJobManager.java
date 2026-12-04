package com.apkbuilder.web;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Build job-এর state ট্র্যাক করে: GitHub polling, persistence (jobs.json),
 * শেষ হলে user-কে email, প্রতি user-এর statistics।
 */
public class BuildJobManager {

    public static class Job {
        public final String id;
        public String owner;                       // user-এর ইমেইল
        public String mode, appName, packageName, versionName;
        public boolean ads, push, signing, splash;
        public volatile String status = "QUEUED"; // QUEUED → RUNNING → FINALIZING → SUCCESS | FAILED
        public volatile String message = "Waiting in queue…";
        public volatile long runId = -1;
        public volatile Long artifactId;
        public volatile byte[] apk;   // ক্যাশ (persist হয় না — artifact থেকে আবার নামানো যায়)
        public volatile byte[] aab;
        public final String downloadToken;         // email লিংকে ব্যবহার হয়
        public final long createdAt;
        public volatile long finishedAt;

        Job(String id) {
            this(id, System.currentTimeMillis(), null);
        }

        /** persistence (jobs.json) থেকে load করার সময় পুরনো createdAt/downloadToken রাখতে হয়। */
        Job(String id, long createdAt, String downloadToken) {
            this.id = id;
            this.createdAt = createdAt;
            this.downloadToken = (downloadToken == null || downloadToken.isBlank())
                    ? UUID.randomUUID().toString().replace("-", "") : downloadToken;
        }
    }

    private static final long TIMEOUT_MS = 45 * 60 * 1000L; // ৪৫ মিনিট
    private static final Path FILE = Path.of("data", "jobs.json");

    private final GitHubService gh;
    private final Config cfg;
    private final Mailer mailer;
    private final Map<String, Job> jobs = new ConcurrentHashMap<>();
    private final ScheduledExecutorService poller;

    public BuildJobManager(GitHubService gh, Config cfg, Mailer mailer) {
        this.gh = gh;
        this.cfg = cfg;
        this.mailer = mailer;
        load();
        poller = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "job-poller");
            t.setDaemon(true);
            return t;
        });
        // নিয়মিত active job গুলো poll করে — user browser বন্ধ করলেও email যাবে
        poller.scheduleWithFixedDelay(this::pollActive, 20, 20, TimeUnit.SECONDS);
    }

    // ------------------------------------------------------------------ create

    public Job create(BuildRequest req, String owner) {
        Job job = new Job(req.buildId);
        job.owner = owner;
        job.mode = req.mode;
        job.appName = req.appName;
        job.packageName = req.packageName;
        job.versionName = req.versionName;
        job.ads = req.ads;
        job.push = req.push;
        job.signing = req.signing;
        job.splash = req.splash;
        jobs.put(job.id, job);
        save();
        return job;
    }

    public Job get(String id) {
        return jobs.get(id);
    }

    public List<Job> jobsOf(String email) {
        List<Job> list = new ArrayList<>();
        for (Job j : jobs.values()) {
            if (email != null && email.equals(j.owner)) list.add(j);
        }
        list.sort((a, b) -> Long.compare(b.createdAt, a.createdAt));
        return list;
    }

    public List<Job> allJobs() {
        List<Job> list = new ArrayList<>(jobs.values());
        list.sort((a, b) -> Long.compare(b.createdAt, a.createdAt));
        return list;
    }

    // ----------------------------------------------------------------- polling

    private void pollActive() {
        for (Job j : jobs.values()) {
            String s = j.status;
            if ("QUEUED".equals(s) || "RUNNING".equals(s) || "FINALIZING".equals(s)) {
                refresh(j);
            }
        }
    }

    /** প্রয়োজনে GitHub-এ polling করে job-এর status আপডেট করে। */
    @SuppressWarnings("unchecked")
    public void refresh(Job job) {
        String s = job.status;
        if ("SUCCESS".equals(s) || "FAILED".equals(s)) return;
        try {
            Map<String, Object> run = gh.findRun(job.id);
            if (run == null) {
                if (System.currentTimeMillis() - job.createdAt > TIMEOUT_MS) {
                    complete(job, "FAILED", "Workflow did not start within 45 minutes — timeout");
                }
                return;
            }
            job.runId = ((Number) run.get("id")).longValue();
            String status = JsonUtil.str(run.get("status"));
            if ("completed".equals(status)) {
                String conclusion = JsonUtil.str(run.get("conclusion"));
                if ("success".equals(conclusion)) {
                    Long art = gh.findApkArtifact(job.runId);
                    if (art == null) {
                        job.status = "FINALIZING";
                        job.message = "Preparing APK…";
                    } else {
                        job.artifactId = art;
                        complete(job, "SUCCESS", "Your APK is ready! 🎉");
                        cleanupAsync(job);
                    }
                } else {
                    String reason = null;
                    try {
                        reason = gh.failureReason(job.runId);
                    } catch (Exception ignore) { }
                    if (reason == null || reason.isBlank()) {
                        reason = "Build failed — check the GitHub Actions log (" + conclusion + ")";
                    }
                    complete(job, "FAILED", reason);
                    // fail করলে project ফাইল repo-তে রাখা হয় — error debug-এর জন্য;
                    // কিন্তু GitHub repo থেকে clone করা কোড রাখব না (privacy)
                    if ("github".equals(job.mode)) cleanupAsync(job);                }
            } else {
                job.status = "RUNNING";
                job.message = "Gradle build in progress… (usually 3–6 minutes)";
            }
        } catch (Exception e) {
            job.message = "Could not fetch status: " + e.getMessage();
        }
    }

    private void complete(Job job, String status, String message) {
        boolean alreadyDone = "SUCCESS".equals(job.status) || "FAILED".equals(job.status);
        if (alreadyDone) return;
        job.status = status;
        job.message = message;
        job.finishedAt = System.currentTimeMillis();
        save();
        if (!alreadyDone) notifyEmail(job);
    }

    // ------------------------------------------------------------- apk / aab

    public byte[] apk(Job job) throws IOException, InterruptedException {
        if (job.apk != null) return job.apk;
        if (job.artifactId == null) throw new IOException("APK is not ready yet");
        GitHubService.ArtifactContents a = gh.downloadArtifact(job.artifactId);
        job.apk = a.apk;
        if (job.aab == null) job.aab = a.aab;
        return job.apk;
    }

    public byte[] aab(Job job) throws IOException, InterruptedException {
        if (job.aab != null) return job.aab;
        apk(job); // একসাথে দুটোই নামে
        if (job.aab == null) throw new IOException("No AAB in this build (available only for signed releases)");
        return job.aab;
    }

    private void cleanupAsync(Job job) {
        Thread t = new Thread(() -> gh.cleanupProject("projects/" + job.id), "cleanup-" + job.id);
        t.setDaemon(true);
        t.start();
    }

    // ------------------------------------------------------------------ email

    private void notifyEmail(Job job) {
        if (mailer == null || !mailer.enabled() || job.owner == null || job.owner.isBlank()) return;
        Thread t = new Thread(() -> {
            String base = cfg.publicBaseUrl;
            String apkLink = base + "/api/build/" + job.id + "/apk?token=" + job.downloadToken;
            if ("SUCCESS".equals(job.status)) {
                StringBuilder body = new StringBuilder();
                body.append("Your app \"").append(job.appName).append("\" was built successfully! 🎉\n\n")
                        .append("⬇️ Download your APK:\n").append(apkLink).append("\n");
                if (job.signing) {
                    body.append("\n📦 AAB for the Play Store:\n")
                            .append(base).append("/api/build/").append(job.id).append("/aab?token=").append(job.downloadToken).append("\n");
                }
                body.append("\n(Works on any device — no login required)\n\n")
                        .append("Package: ").append(job.packageName).append("\n")
                        .append("— Bongo APK Builder");
                mailer.send(job.owner, "✅ Your APK is ready — " + job.appName, body.toString());
            } else {
                mailer.send(job.owner, "❌ Build failed — " + job.appName,
                        "Your app \"" + job.appName + "\" build failed.\n\n"
                                + "Reason: " + job.message + "\n\n"
                                + "Log in on the website and try again: " + base + "\n\n"
                                + "— Bongo APK Builder");
            }
        }, "mail-" + job.id);
        t.setDaemon(true);
        t.start();
    }

    // -------------------------------------------------------------------- JSON

    public String statusJson(Job job) {
        if (job == null) return "{\"error\":\"Build ID not found\"}";
        return "{\"id\":\"" + JsonUtil.esc(job.id)
                + "\",\"status\":\"" + job.status
                + "\",\"message\":\"" + JsonUtil.esc(job.message)
                + "\",\"appName\":\"" + JsonUtil.esc(job.appName)
                + "\",\"packageName\":\"" + JsonUtil.esc(job.packageName)
                + "\",\"signing\":" + job.signing
                + ",\"token\":\"" + job.downloadToken + "\""
                + "}";
    }

    public String buildsJson(String email) {
        StringBuilder b = new StringBuilder("[");
        boolean first = true;
        for (Job j : jobsOf(email)) {
            if (!first) b.append(",");
            first = false;
            b.append("{\"id\":\"").append(JsonUtil.esc(j.id))
                    .append("\",\"appName\":\"").append(JsonUtil.esc(j.appName))
                    .append("\",\"packageName\":\"").append(JsonUtil.esc(j.packageName))
                    .append("\",\"mode\":\"").append(JsonUtil.esc(j.mode))
                    .append("\",\"status\":\"").append(j.status)
                    .append("\",\"message\":\"").append(JsonUtil.esc(j.message))
                    .append("\",\"signing\":").append(j.signing)
                    .append(",\"createdAt\":").append(j.createdAt)
                    .append(",\"finishedAt\":").append(j.finishedAt)
                    .append(",\"token\":\"").append(j.downloadToken).append("\"}");
        }
        return b.append("]").toString();
    }

    public String statsJson(String email) {
        int total = 0, success = 0, failed = 0, active = 0, today = 0;
        long todayDay = System.currentTimeMillis() / 86_400_000L;
        for (Job j : jobsOf(email)) {
            total++;
            if ("SUCCESS".equals(j.status)) success++;
            else if ("FAILED".equals(j.status)) failed++;
            else active++;
            if (j.createdAt / 86_400_000L == todayDay) today++;
        }
        return "{\"total\":" + total + ",\"success\":" + success
                + ",\"failed\":" + failed + ",\"active\":" + active
                + ",\"today\":" + today + "}";
    }

    public static String jsonError(String msg) {
        return "{\"error\":\"" + JsonUtil.esc(msg) + "\"}";
    }

    public String adminStatsJson(int userCount) {
        int total = 0, success = 0, failed = 0, active = 0, signed = 0;
        for (Job j : allJobs()) {
            total++;
            if ("SUCCESS".equals(j.status)) success++;
            else if ("FAILED".equals(j.status)) failed++;
            else active++;
            if (j.signing) signed++;
        }
        return "{\"total\":" + total + ",\"success\":" + success + ",\"failed\":" + failed
                + ",\"active\":" + active + ",\"signed\":" + signed
                + ",\"users\":" + userCount + "}";
    }

    // ------------------------------------------------------------- persistence

    private void save() {
        try {
            Files.createDirectories(FILE.getParent());
            StringBuilder b = new StringBuilder("[");
            boolean first = true;
            for (Job j : jobs.values()) {
                if (!first) b.append(",");
                first = false;
                b.append("{\"id\":\"").append(JsonUtil.esc(j.id))
                        .append("\",\"owner\":\"").append(JsonUtil.esc(j.owner))
                        .append("\",\"mode\":\"").append(JsonUtil.esc(j.mode))
                        .append("\",\"appName\":\"").append(JsonUtil.esc(j.appName))
                        .append("\",\"packageName\":\"").append(JsonUtil.esc(j.packageName))
                        .append("\",\"versionName\":\"").append(JsonUtil.esc(j.versionName))
                        .append("\",\"ads\":").append(j.ads)
                        .append(",\"push\":").append(j.push)
                        .append(",\"signing\":").append(j.signing)
                        .append(",\"splash\":").append(j.splash)
                        .append(",\"status\":\"").append(j.status)
                        .append("\",\"message\":\"").append(JsonUtil.esc(j.message))
                        .append("\",\"createdAt\":").append(j.createdAt)
                        .append(",\"finishedAt\":").append(j.finishedAt)
                        .append(",\"runId\":").append(j.runId)
                        .append(",\"artifactId\":").append(j.artifactId == null ? -1 : j.artifactId)
                        .append(",\"downloadToken\":\"").append(j.downloadToken).append("\"}");
            }
            b.append("]");
            Files.writeString(FILE, b.toString(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            System.err.println("⚠️ jobs.json সেভ ব্যর্থ: " + e.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    private void load() {
        if (!Files.exists(FILE)) return;
        try {
            Map<String, Object> wrapper = JsonUtil.parseObject(
                    "{\"a\":" + Files.readString(FILE, StandardCharsets.UTF_8) + "}");
            Object raw = wrapper.get("a");
            if (!(raw instanceof List)) return;
            for (Object o : (List<?>) raw) {
                if (!(o instanceof Map)) continue;
                Map<String, Object> m = (Map<String, Object>) o;
                long createdAt = m.get("createdAt") instanceof Number n ? n.longValue() : System.currentTimeMillis();
                Job j = new Job(JsonUtil.str(m.get("id")), createdAt, JsonUtil.str(m.get("downloadToken")));
                j.owner = JsonUtil.str(m.get("owner"));
                j.mode = JsonUtil.str(m.get("mode"));
                j.appName = JsonUtil.str(m.get("appName"));
                j.packageName = JsonUtil.str(m.get("packageName"));
                j.versionName = JsonUtil.str(m.get("versionName"));
                j.ads = JsonUtil.bool(m.get("ads"));
                j.push = JsonUtil.bool(m.get("push"));
                j.signing = JsonUtil.bool(m.get("signing"));
                j.splash = JsonUtil.bool(m.get("splash"));
                j.status = JsonUtil.str(m.get("status"));
                j.message = JsonUtil.str(m.get("message"));
                j.finishedAt = m.get("finishedAt") instanceof Number n ? n.longValue() : 0;
                Object rid = m.get("runId");
                j.runId = rid instanceof Number n ? n.longValue() : -1;
                Object aid = m.get("artifactId");
                if (aid instanceof Number n && n.longValue() > 0) j.artifactId = n.longValue();
                if ("RUNNING".equals(j.status)) j.status = "RUNNING"; // poller আবার ধরবে
                jobs.put(j.id, j);
            }
            System.out.println("✓ Builds loaded: " + jobs.size());
        } catch (Exception e) {
            System.err.println("⚠️ jobs.json পড়া যায়নি: " + e.getMessage());
        }
    }
}
