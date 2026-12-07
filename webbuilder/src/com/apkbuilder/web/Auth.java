package com.apkbuilder.web;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.security.MessageDigest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * User login ব্যবস্থা — ইমেইল + password (PBKDF2 hash), session token (cookie)।
 * users.json-এ সংরক্ষিত; password কখনো সরাসরি সেভ হয় না।
 */
public class Auth {

    private static final Path FILE = Path.of("data", "users.json");
    private static final Path BACKUP = Path.of("data", "users.json.bak");
    private static final long SESSION_TTL = 7L * 24 * 3600 * 1000; // ৭ দিন
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private static class User {
        String email;
        String salt;
        String hash;
        String ghToken;   // AES-GCM encrypted — never sent to frontend
        String ghLogin;
    }

    private static class Session {
        String email;
        long expiry;
    }

    private final Map<String, User> users = new ConcurrentHashMap<>();
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();
    private final Config cfg;

    public Auth() { this(null); }

    public Auth(Config cfg) {
        this.cfg = cfg;
        load();
        System.out.println("✓ Users loaded: " + users.size());
    }

    // -------------------------------------------------------- GitHub token (encrypted)

    /** token শুধু server-side রাখা হয় — কখনো JSON/frontend/log-এ দেখানো হয় না। */
    public synchronized void setGitHubToken(String email, String token, String login) {
        User u = users.get(email == null ? "" : email.trim().toLowerCase());
        if (u == null) throw new IllegalArgumentException("Please log in first");
        u.ghToken = token == null || token.isBlank() ? null : encrypt(token, u.email);
        u.ghLogin = login;
        save();
    }

    /** decrypted token — শুধু server-side GitHub API call-এর জন্য। */
    public String gitHubToken(String email) {
        User u = users.get(email == null ? "" : email.trim().toLowerCase());
        if (u == null || u.ghToken == null) return null;
        try { return decrypt(u.ghToken, u.email); }
        catch (Exception e) {
            System.err.println("⚠️ GitHub token decrypt ব্যর্থ (সংযোগ বিচ্ছিন্ন করা হচ্ছে)");
            clearGitHubToken(u.email);
            return null;
        }
    }

    public boolean hasGitHub(String email) { return gitHubToken(email) != null; }
    public String gitHubLogin(String email) {
        User u = users.get(email == null ? "" : email.trim().toLowerCase());
        return u == null ? null : u.ghLogin;
    }

    public synchronized void clearGitHubToken(String email) {
        User u = users.get(email == null ? "" : email.trim().toLowerCase());
        if (u != null) { u.ghToken = null; u.ghLogin = null; save(); }
    }

    private byte[] key(String email) throws Exception {
        String secret = cfg == null ? "" : cfg.githubClientSecret;
        if (secret.isBlank()) throw new IllegalStateException("GitHub OAuth is not configured");
        return MessageDigest.getInstance("SHA-256")
                .digest((secret + "|bongo-apk-builder|" + email).getBytes(StandardCharsets.UTF_8));
    }

    private String encrypt(String plain, String email) {
        try {
            byte[] iv = new byte[12];
            new SecureRandom().nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key(email), "AES"), new GCMParameterSpec(128, iv));
            byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] all = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, all, 0, iv.length);
            System.arraycopy(ct, 0, all, iv.length, ct.length);
            return b64(all);
        } catch (Exception e) {
            throw new IllegalStateException("Could not encrypt GitHub token: " + e.getMessage(), e);
        }
    }

    private String decrypt(String stored, String email) throws Exception {
        byte[] all = Base64.getDecoder().decode(stored);
        byte[] iv = new byte[12];
        byte[] ct = new byte[all.length - 12];
        System.arraycopy(all, 0, iv, 0, 12);
        System.arraycopy(all, 12, ct, 0, ct.length);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key(email), "AES"), new GCMParameterSpec(128, iv));
        return new String(c.doFinal(ct), StandardCharsets.UTF_8);
    }

    // ------------------------------------------------------------------ api

    public synchronized void register(String email, String password) {
        email = email == null ? "" : email.trim().toLowerCase();
        if (!EMAIL.matcher(email).matches()) {
            throw new IllegalArgumentException("Please enter a valid email address");
        }
        if (password == null || password.length() < 6) {
            throw new IllegalArgumentException("Password must be at least 6 characters");
        }
        if (users.containsKey(email)) {
            throw new IllegalArgumentException("An account with this email already exists — please log in");
        }
        User u = new User();
        u.email = email;
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        u.salt = b64(salt);
        u.hash = hash(password, salt);
        users.put(email, u);
        save();
    }

    /** সফল হলে session token দেয় (cookie-তে বসানো হবে)। */
    public synchronized String login(String email, String password) {
        User u = users.get(email == null ? "" : email.trim().toLowerCase());
        byte[] salt = u == null ? new byte[16] : Base64.getDecoder().decode(u.salt);
        String candidate = hash(password == null ? "" : password, salt);
        if (u == null || !constantEq(u.hash, candidate)) {
            throw new IllegalArgumentException("Invalid email or password");
        }
        String token = newToken();
        Session s = new Session();
        s.email = u.email;
        s.expiry = System.currentTimeMillis() + SESSION_TTL;
        sessions.put(token, s);
        return token;
    }

    /** token → ইমেইল; মেয়াদ শেষ/ভুল হলে null। */
    public String emailOf(String token) {
        if (token == null) return null;
        Session s = sessions.get(token);
        if (s == null) return null;
        if (s.expiry < System.currentTimeMillis()) {
            sessions.remove(token);
            return null;
        }
        return s.email;
    }

    public void logout(String token) {
        if (token != null) sessions.remove(token);
    }

    public int userCount() {
        return users.size();
    }

    // ---------------------------------------------------------------- internals

    private String newToken() {
        byte[] b = new byte[24];
        new SecureRandom().nextBytes(b);
        return b64(b).replace("+", "-").replace("/", "_").replace("=", "");
    }

    private static boolean constantEq(String a, String b) {
        if (a == null || b == null || a.length() != b.length()) return false;
        int r = 0;
        for (int i = 0; i < a.length(); i++) r |= a.charAt(i) ^ b.charAt(i);
        return r == 0;
    }

    private static String hash(String password, byte[] salt) {
        try {
            PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, 60_000, 256);
            return b64(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(spec).getEncoded());
        } catch (Exception e) {
            throw new RuntimeException("Password hashing failed: " + e.getMessage(), e);
        }
    }

    private static String b64(byte[] b) {
        return Base64.getEncoder().encodeToString(b);
    }

    // ---------------------------------------------------------------- persistence

    private void save() {
        try {
            Files.createDirectories(FILE.getParent());
            StringBuilder json = new StringBuilder("[");
            boolean first = true;
            for (User u : users.values()) {
                if (!first) json.append(",");
                first = false;
                json.append("{\"email\":\"").append(JsonUtil.esc(u.email))
                        .append("\",\"salt\":\"").append(JsonUtil.esc(u.salt))
                        .append("\",\"hash\":\"").append(JsonUtil.esc(u.hash))
                        .append("\",\"ghToken\":\"").append(JsonUtil.esc(u.ghToken == null ? "" : u.ghToken))
                        .append("\",\"ghLogin\":\"").append(JsonUtil.esc(u.ghLogin == null ? "" : u.ghLogin))
                        .append("\"}");
            }
            json.append("]");
            // Atomic write + one backup copy: a crash/restart cannot leave a half-written file.
            Files.createDirectories(FILE.getParent());
            if (Files.exists(FILE)) {
                Files.copy(FILE, BACKUP, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            Path tmp = FILE.resolveSibling("users.json.tmp");
            Files.writeString(tmp, json.toString(), StandardCharsets.UTF_8);
            try {
                Files.move(tmp, FILE, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                Files.move(tmp, FILE, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            System.err.println("⚠️ users.json সেভ ব্যর্থ: " + e.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    private void load() {
        if (Files.exists(FILE) && loadFrom(FILE)) return;
        if (Files.exists(BACKUP) && loadFrom(BACKUP)) {
            System.out.println("✓ users.json.bak থেকে accounts পুনরুদ্ধার করা হয়েছে");
            return;
        }
        if (Files.exists(FILE)) System.err.println("⚠️ users.json পড়া যায়নি — backup-ও পাওয়া যায়নি");
    }

    @SuppressWarnings("unchecked")
    private boolean loadFrom(Path file) {
        try {
            Map<String, Object> wrapper = JsonUtil.parseObject(
                    "{\"a\":" + Files.readString(file, StandardCharsets.UTF_8) + "}");
            Object raw = wrapper.get("a");
            if (raw instanceof List) {
                for (Object o : (List<?>) raw) {
                    if (o instanceof Map) {
                        Map<String, Object> m = (Map<String, Object>) o;
                        User u = new User();
                        u.email = JsonUtil.str(m.get("email"));
                        u.salt = JsonUtil.str(m.get("salt"));
                        u.hash = JsonUtil.str(m.get("hash"));
                        u.ghToken = JsonUtil.str(m.get("ghToken"));
                        if (u.ghToken != null && u.ghToken.isBlank()) u.ghToken = null;
                        u.ghLogin = JsonUtil.str(m.get("ghLogin"));
                        if (u.email != null && u.salt != null && u.hash != null) {
                            users.put(u.email, u);
                        }
                    }
                }
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
