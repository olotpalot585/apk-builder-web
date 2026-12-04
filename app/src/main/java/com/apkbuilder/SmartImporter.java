package com.apkbuilder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Smart Importer: user sudhu file dey, eta nije thik folder-e bosay.
 * Manual editor jemon chilo temoni thake — eta extra auto-place layer.
 * Kono Android API nei, tai plain JVM-eo test kora jay.
 */
public final class SmartImporter {

    private SmartImporter() {}

    public static class Entry {
        public String source;
        public String dest;
        public String note;
        Entry(String s, String d, String n) { source = s; dest = d; note = n; }
    }

    public static class Report {
        public final List<Entry> placed = new ArrayList<>();
        public final List<String> warnings = new ArrayList<>();
        public boolean manifestChanged;
        public int skipped;
        public boolean isEmpty() { return placed.isEmpty(); }
        public String summaryText() {
            StringBuilder sb = new StringBuilder();
            sb.append(placed.size()).append(" ta file bosano hoyeche");
            if (manifestChanged) sb.append(" (Manifest-e Activity jog hoyeche)");
            sb.append("\n\n");
            for (Entry e : placed) {
                sb.append("\u2022 ").append(e.dest);
                if (e.note != null && !e.note.isEmpty()) sb.append("\n  \u21B3 ").append(e.note);
                sb.append("\n");
            }
            if (skipped > 0) sb.append("\nSkipped (agei chilo): ").append(skipped).append("\n");
            if (!warnings.isEmpty()) {
                sb.append("\n\u26A0 Ektu dekhe nin:\n");
                for (String w : warnings) sb.append("\u2022 ").append(w).append("\n");
            }
            sb.append("\nSave hoye geche — ekhon Build chaplei hobe.");
            return sb.toString();
        }
    }

    /** Ekta file import kore. fileName = picker-er dekhano naam. */
    public static Report importOne(ProjectConfig cfg, String fileName, byte[] data) {
        Report r = new Report();
        if (cfg == null || fileName == null || data == null) return r;
        String clean = cleanName(fileName);
        if (clean.isEmpty()) clean = "imported_file";
        try {
            String lower = clean.toLowerCase(Locale.ROOT);
            if (lower.endsWith(".zip")) importZip(cfg, data, r);
            else importSingle(cfg, clean, data, r);
        } catch (Exception e) {
            r.warnings.add(clean + ": " + e.getMessage());
        }
        return r;
    }

    /** Koyekta file ekbare (multi-select picker). */
    public static Report importMany(ProjectConfig cfg, Map<String, byte[]> files) {
        Report total = new Report();
        if (files == null) return total;
        for (Map.Entry<String, byte[]> e : files.entrySet()) {
            Report one = importOne(cfg, e.getKey(), e.getValue());
            total.placed.addAll(one.placed);
            total.warnings.addAll(one.warnings);
            total.skipped += one.skipped;
            if (one.manifestChanged) total.manifestChanged = true;
        }
        return total;
    }

    private static void importZip(ProjectConfig cfg, byte[] zipBytes, Report r) throws Exception {
        int n = 0;
        try (ZipInputStream zi = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry e;
            while ((e = zi.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                String name = e.getName();
                if (name.contains("__MACOSX")) continue;
                int slash = name.lastIndexOf('/');
                if (slash >= 0) name = name.substring(slash + 1);
                if (name.isEmpty() || name.startsWith(".")) continue;
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[32768];
                int k;
                while ((k = zi.read(buf)) > 0) bo.write(buf, 0, k);
                if (bo.size() == 0) continue;
                importSingle(cfg, cleanName(name), bo.toByteArray(), r);
                n++;
                if (n > 200) { r.warnings.add("zip-er 200 tar beshi file neoa hoy ni"); break; }
            }
        }
        if (n == 0) r.warnings.add("zip-er bhitor kono file pelam na");
    }

    private static void importSingle(ProjectConfig cfg, String name, byte[] data, Report r) throws Exception {
        String lower = name.toLowerCase(Locale.ROOT);
        boolean text = isText(name, data);
        if (name.equalsIgnoreCase("AndroidManifest.xml") || (text && looksLikeManifest(asText(data)))) {
            mergeManifest(cfg, name, asText(data), r);
            return;
        }
        if (lower.endsWith(".java")) { importJava(cfg, name, data, r); return; }
        if (lower.endsWith(".xml") && text) { importXml(cfg, name, asText(data), r); return; }
        if (lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg")
                || lower.endsWith(".webp") || lower.endsWith(".gif")) {
            placeBytes(cfg, name, data, "src/main/res/drawable", r, null);
            return;
        }
        if (lower.endsWith(".ttf") || lower.endsWith(".otf")) {
            placeBytes(cfg, name, data, "assets/fonts", r, "assets-e gelo (Typeface diye load korun)");
            return;
        }
        if (lower.endsWith(".jar") || lower.endsWith(".aar")) {
            File dir = cfg.localLibsDir();
            if (dir == null) dir = new File(cfg.root, "libs"); // null until the folder exists
            String relp = rel(cfg.root, writeUnique(dir, name, data));
            r.placed.add(new Entry(name, relp, "libs-e gelo — import korlei compile+dex-e jabe"));
            return;
        }
        if (lower.endsWith(".so")) {
            placeBytes(cfg, name, data, "nativeLibs/arm64-v8a", r, null);
            return;
        }
        if (lower.endsWith(".txt") || lower.endsWith(".md") || lower.endsWith(".json")
                || lower.endsWith(".properties") || lower.endsWith(".pro")) {
            placeBytes(cfg, name, data, "assets", r, "assets-e gelo");
            return;
        }
        placeBytes(cfg, name, data, "assets", r, "type chena jay ni, tai assets-e rakha holo");
    }

    private static final Pattern PKG_LINE = Pattern.compile("(?m)^\\s*package\\s+([A-Za-z0-9_.]+)\\s*;");
    private static final Pattern CLASS_NAME =
            Pattern.compile("(?m)^\\s*(public\\s+)?(final\\s+|abstract\\s+)*(class|interface|enum)\\s+([A-Za-z0-9_]+)");
    private static final Pattern EXTENDS_ACT = Pattern.compile(
            "extends\\s+([A-Za-z0-9_.]*)(Activity|AppCompatActivity|FragmentActivity|ListActivity)");
    private static final Pattern LAYOUT_REF = Pattern.compile("R\\.layout\\.([A-Za-z0-9_]+)");
    private static final Pattern STRING_REF = Pattern.compile("R\\.string\\.([A-Za-z0-9_]+)");

    private static void importJava(ProjectConfig cfg, String name, byte[] data, Report r) throws Exception {
        String text = asText(data);
        String targetPkg = cfg.packageName != null ? cfg.packageName.trim() : "";
        String cls = null;
        Matcher cm = CLASS_NAME.matcher(text);
        if (cm.find()) cls = cm.group(4);
        if (cls == null || cls.isEmpty()) { cls = toJavaId(stripExt(name)); if (cls.isEmpty()) cls = "Imported"; }
        String destName = cls + ".java";
        Matcher pm = PKG_LINE.matcher(text);
        String oldPkg = pm.find() ? pm.group(1) : null;
        String fixed = text;
        String pkgNote = null;
        if (targetPkg.isEmpty()) {
            if (oldPkg == null) { fixed = "package com.example.app;\n\n" + fixed; pkgNote = "package chilo na"; }
        } else if (oldPkg == null) {
            fixed = "package " + targetPkg + ";\n\n" + fixed;
            pkgNote = "package " + targetPkg + " bosano holo";
        } else if (!oldPkg.equals(targetPkg)) {
            fixed = pm.replaceFirst("package " + Matcher.quoteReplacement(targetPkg) + ";");
            pkgNote = "package " + oldPkg + " thik kora holo";
            fixed = fixed.replaceAll("(?m)^\\s*import\\s+" + Pattern.quote(oldPkg) + "\\.(R|BuildConfig)\\s*;\\s*\n?", "");
        }
        File pkgDir = cfg.javaDir();
        if (!targetPkg.isEmpty()) pkgDir = new File(pkgDir, targetPkg.replace('.', '/'));
        pkgDir.mkdirs();
        File dest = new File(pkgDir, destName);
        if (dest.isFile()) {
            if (Util.readText(dest).equals(fixed)) { r.skipped++; return; }
            dest = unique(pkgDir, cls, ".java");
            pkgNote = (pkgNote == null ? "" : pkgNote + "; ") + dest.getName() + " rakha holo";
        }
        Util.writeAtomic(dest, fixed);
        String relp = rel(cfg.root, dest);
        String note = pkgNote;
        if (EXTENDS_ACT.matcher(fixed).find()) {
            if (ensureManifestActivity(cfg, cls)) {
                r.manifestChanged = true;
                note = (note == null ? "" : note + "; ") + "Activity, Manifest-e jog hoyeche";
            } else note = (note == null ? "" : note + "; ") + "Activity (Manifest-e chilo)";
        }
        scanJavaWarnings(cfg, fixed, r);
        r.placed.add(new Entry(name, relp, note));
    }

    private static void scanJavaWarnings(ProjectConfig cfg, String t, Report r) {
        try {
            Matcher lm = LAYOUT_REF.matcher(t);
            while (lm.find()) {
                String lay = lm.group(1);
                if (!new File(cfg.resDir(), "layout/" + lay + ".xml").isFile())
                    warnOnce(r, "R.layout." + lay + " lagbe kintu pelam na — oi xml-tao import korun");
            }
            String strings = "";
            try {
                File sf = new File(cfg.resDir(), "values/strings.xml");
                if (sf.isFile()) strings = Util.readText(sf);
            } catch (Exception ignored) {}
            Matcher sm = STRING_REF.matcher(t);
            while (sm.find()) {
                String s = sm.group(1);
                if (!strings.contains("name=\"" + s + "\""))
                    warnOnce(r, "R.string." + s + " strings.xml-e nei — values import korun");
            }
        } catch (Exception ignored) {}
        if (t.contains("androidx.") && !cfg.appCompat && !cfg.material)
            warnOnce(r, "androidx use korechen — Settings theke AppCompat ON korun");
        if (t.contains("com.google.android.material.") && !cfg.material)
            warnOnce(r, "Material lib use korechen — Settings theke Material ON korun");
    }

    private static void warnOnce(Report r, String w) { if (!r.warnings.contains(w)) r.warnings.add(w); }

    private static void importXml(ProjectConfig cfg, String name, String text, Report r) throws Exception {
        String t = text.trim();
        if (t.contains("<resources")) { mergeValues(cfg, name, text, r); return; }
        String root = rootTag(t);
        if (root.equals("vector") || root.equals("shape") || root.equals("selector")
                || root.equals("bitmap") || root.equals("layer-list") || root.equals("ripple")) {
            placeText(cfg, name, text, "src/main/res/drawable", r, "drawable hisebe rakha holo");
            return;
        }
        if (root.equals("menu")) { placeText(cfg, name, text, "src/main/res/menu", r, "menu hisebe"); return; }
        if (root.equals("preference-screen")) { placeText(cfg, name, text, "src/main/res/xml", r, "xml/ hisebe"); return; }
        String lower = name.toLowerCase(Locale.ROOT);
        if (!lower.endsWith(".xml")) name = name + ".xml";
        placeText(cfg, name, text, "src/main/res/layout", r, "layout hisebe rakha holo");
    }

    private static String rootTag(String xml) {
        try {
            String s = xml.replaceAll("(?s)<\\?.*?\\?>", "").replaceAll("(?s)<!--.*?-->", "").trim();
            Matcher m = Pattern.compile("<\\s*([A-Za-z0-9_.:]+)").matcher(s);
            if (m.find()) {
                String tag = m.group(1);
                int dot = tag.lastIndexOf('.');
                if (dot >= 0) tag = tag.substring(dot + 1);
                return tag;
            }
        } catch (Exception ignored) {}
        return "";
    }

    private static void mergeValues(ProjectConfig cfg, String name, String text, Report r) throws Exception {
        File valuesDir = new File(cfg.resDir(), "values");
        valuesDir.mkdirs();
        Map<String, String> kindFile = new LinkedHashMap<>();
        kindFile.put("string", "strings.xml");
        kindFile.put("color", "colors.xml");
        kindFile.put("style", "styles.xml");
        kindFile.put("dimen", "dimens.xml");
        kindFile.put("integer", "integers.xml");
        kindFile.put("bool", "bools.xml");
        kindFile.put("string-array", "arrays.xml");
        kindFile.put("integer-array", "arrays.xml");
        int added = 0, dup = 0;
        List<String> leftovers = new ArrayList<>();
        Matcher m = Pattern.compile(
                "(?s)<\\s*(string|color|style|dimen|integer|bool|string-array|integer-array|item|plurals|attr)\\b([^>]*?)(/>|>(.*?)</\\s*\\1\\s*>)").matcher(text);
        while (m.find()) {
            String kind = m.group(1);
            String full = m.group(0);
            Matcher nm = Pattern.compile("name\\s*=\\s*\"([^\"]+)\"").matcher(m.group(2));
            String en = nm.find() ? nm.group(1) : null;
            String fn = kindFile.get(kind);
            if (fn == null || en == null) { leftovers.add(full); continue; }
            File target = new File(valuesDir, fn);
            if (!target.isFile()) Util.writeAtomic(target, "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n</resources>\n");
            String cur = Util.readText(target);
            if (cur.contains("name=\"" + en + "\"")) { dup++; continue; }
            Util.writeAtomic(target, cur.replace("</resources>", "    " + full.trim() + "\n</resources>"));
            added++;
        }
        if (added > 0 || dup > 0) {
            String note = "values-e merge (" + added + " jog" + (dup > 0 ? ", " + dup + " skip" : "") + ")";
            r.placed.add(new Entry(name, "src/main/res/values/ (" + added + " merged)", note));
        }
        if (!leftovers.isEmpty()) {
            StringBuilder sb = new StringBuilder("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n");
            for (String l : leftovers) sb.append("    ").append(l.trim()).append("\n");
            sb.append("</resources>\n");
            placeText(cfg, name, sb.toString(), "src/main/res/values", r, "bisesh values alada file-e");
        }
        if (added == 0 && leftovers.isEmpty()) {
            if (dup > 0) r.skipped += dup;
            else r.warnings.add(name + ": values-er bhitor kichu pelam na");
        }
    }

    private static boolean looksLikeManifest(String text) {
        return text != null && text.contains("<manifest");
    }

    private static void mergeManifest(ProjectConfig cfg, String n, String t, Report r) throws Exception {
        File mf = cfg.manifest();
        if (!mf.isFile()) { r.warnings.add("project-er Manifest pelam na"); return; }
        String cur = Util.readText(mf);
        String upd = cur;
        int p = 0, c = 0;
        Matcher pm = Pattern.compile("<\\s*uses-permission\\b[^>]*?/>").matcher(t);
        while (pm.find()) {
            String tag = pm.group(0);
            String pn = attr(tag, "android:name");
            if (pn != null && !upd.contains("\"" + pn + "\"")) {
                upd = upd.replace("<application", "    " + tag.trim() + "\n\n    <application");
                p++;
            }
        }
        Matcher cm = Pattern.compile(
                "(?s)<\\s*(activity|service|receiver|provider)\\b[^>]*?(?:/>|>.*?</\\s*\\1\\s*>)").matcher(t);
        while (cm.find()) {
            String tag = cm.group(0).trim();
            String kind = cm.group(1);
            String an = attr(tag, "android:name");
            if (an == null) continue;
            String sn = an.startsWith(".") ? an.substring(1) : simple(an);
            if (upd.contains("\"" + an + "\"") || upd.contains("\"." + sn + "\"")) continue;
            // Second LAUNCHER would break the app icon; MAIN alone is fine.
            if (kind.equals("activity") && tag.contains("android.intent.category.LAUNCHER")) continue;
            if (tag.contains("<intent-filter") && !tag.contains("android:exported"))
                tag = tag.replaceFirst("<\\s*" + kind + "\\b", "<" + kind + " android:exported=\"false\"");
            upd = upd.replace("</application>", "        " + tag + "\n    </application>");
            c++;
        }
        if (!upd.equals(cur)) {
            Util.writeAtomic(mf, upd);
            r.manifestChanged = true;
            r.placed.add(new Entry(n, "src/main/AndroidManifest.xml (merge)", p + " permission + " + c + " component"));
        } else { r.skipped++; r.warnings.add(n + ": Manifest-e notun kichu nei"); }
    }

    public static boolean ensureManifestActivity(ProjectConfig cfg, String cls) {
        try {
            File mf = cfg.manifest();
            if (!mf.isFile()) return false;
            String cur = Util.readText(mf);
            if (cur.contains("\"." + cls + "\"") || cur.contains("\"" + cls + "\"")) return false;
            String upd = cur.replace("</application>",
                    "        <activity android:name=\"." + cls + "\" />\n    </application>");
            if (upd.equals(cur)) return false;
            Util.writeAtomic(mf, upd);
            return true;
        } catch (Exception ignored) { return false; }
    }

    private static String attr(String tag, String key) {
        Matcher m = Pattern.compile(Pattern.quote(key) + "\\s*=\\s*\"([^\"]+)\"").matcher(tag);
        return m.find() ? m.group(1) : null;
    }

    private static String simple(String d) {
        int i = d.lastIndexOf('.');
        return i >= 0 ? d.substring(i + 1) : d;
    }

    private static void placeBytes(ProjectConfig cfg, String n, byte[] d, String dir, Report r, String note) throws Exception {
        File folder = new File(cfg.root, dir);
        folder.mkdirs();
        r.placed.add(new Entry(n, rel(cfg.root, writeUnique(folder, n, d)), note));
    }

    private static void placeText(ProjectConfig cfg, String n, String t, String dir, Report r, String note) throws Exception {
        try { placeBytes(cfg, n, t.getBytes("UTF-8"), dir, r, note); }
        catch (java.io.UnsupportedEncodingException e) { placeBytes(cfg, n, t.getBytes(), dir, r, note); }
    }

    private static File writeUnique(File dir, String n, byte[] d) throws Exception {
        File dest = new File(dir, n);
        if (!dest.exists()) { Util.copyStreamToFile(new ByteArrayInputStream(d), dest); return dest; }
        try {
            if (java.util.Arrays.equals(Util.readAll(new java.io.FileInputStream(dest)), d)) return dest;
        } catch (Exception ignored) {}
        dest = unique(dir, stripExt(n), ext(n));
        Util.copyStreamToFile(new ByteArrayInputStream(d), dest);
        return dest;
    }

    private static File unique(File dir, String b, String e) {
        File d = new File(dir, b + e);
        int n = 1;
        while (d.exists()) d = new File(dir, b + "_" + (n++) + e);
        return d;
    }

    private static String rel(File root, File f) {
        try {
            String b = root.getCanonicalPath();
            String p = f.getCanonicalPath();
            if (p.startsWith(b)) {
                String s = p.substring(b.length());
                if (s.startsWith(File.separator)) s = s.substring(1);
                return s.replace(File.separatorChar, '/');
            }
        } catch (Exception ignored) {}
        return f.getName();
    }

    private static boolean isText(String n, byte[] d) {
        String l = n.toLowerCase(Locale.ROOT);
        if (l.endsWith(".java") || l.endsWith(".xml") || l.endsWith(".txt") || l.endsWith(".md") || l.endsWith(".json")) return true;
        int k = Math.min(d.length, 4096);
        for (int i = 0; i < k; i++) if (d[i] == 0) return false;
        return true;
    }

    private static String asText(byte[] d) {
        try { return new String(d, "UTF-8"); }
        catch (Exception e) { return new String(d); }
    }

    private static String cleanName(String s) {
        if (s == null) return "";
        int sl = Math.max(s.lastIndexOf('/'), s.lastIndexOf('\\'));
        if (sl >= 0) s = s.substring(sl + 1);
        s = s.replace('/', '_').replace('\\', '_').trim();
        if (s.isEmpty() || s.equals(".") || s.equals("..")) return "";
        return s;
    }

    private static String stripExt(String n) {
        int i = n.lastIndexOf('.');
        return i > 0 ? n.substring(0, i) : n;
    }

    private static String ext(String n) {
        int i = n.lastIndexOf('.');
        return i > 0 ? n.substring(i) : "";
    }

    private static String toJavaId(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isJavaIdentifierPart(c)) sb.append(c);
        }
        String o = sb.toString();
        if (o.isEmpty() || !Character.isJavaIdentifierStart(o.charAt(0))) o = "C" + o;
        return Character.toUpperCase(o.charAt(0)) + o.substring(1);
    }
}

