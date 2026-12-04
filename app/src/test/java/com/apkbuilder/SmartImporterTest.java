package com.apkbuilder;

import java.io.File;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;

/** JVM test for SmartImporter: no Android APIs involved. */
public class SmartImporterTest {
    static int pass = 0, fail = 0;

    static void check(String name, boolean ok, String detail) {
        if (ok) { pass++; System.out.println("PASS  " + name); }
        else { fail++; System.out.println("FAIL  " + name + "  -> " + detail); }
    }

    public static void main(String[] args) throws Exception {
        File base = Files.createTempDirectory("si_test").toFile();
        File root = new File(base, "MyApp");
        ProjectConfig cfg = new ProjectConfig();
        cfg.root = root;
        cfg.name = "MyApp";
        cfg.packageName = "com.example.myapp";
        cfg.minSdk = 21;
        cfg.targetSdk = 34;
        new File(root, "src/main/java").mkdirs();
        new File(root, "src/main/res/values").mkdirs();
        Util.writeAtomic(new File(root, "src/main/AndroidManifest.xml"),
                "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n" +
                "<manifest xmlns:android=\"http://schemas.android.com/apk/res/android\" package=\"com.example.myapp\">\n" +
                "    <application android:label=\"@string/app_name\">\n" +
                "        <activity android:name=\".MainActivity\" android:exported=\"true\">\n" +
                "            <intent-filter>\n" +
                "                <action android:name=\"android.intent.action.MAIN\" />\n" +
                "                <category android:name=\"android.intent.category.LAUNCHER\" />\n" +
                "            </intent-filter>\n" +
                "        </activity>\n" +
                "    </application>\n" +
                "</manifest>");
        Util.writeAtomic(new File(root, "src/main/res/values/strings.xml"),
                "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n    <string name=\"app_name\">MyApp</string>\n</resources>");

        // 1. Java file: wrong package + Activity class
        String javaSrc =
                "package com.other.app;\n\n" +
                "import android.app.Activity;\nimport android.os.Bundle;\n\n" +
                "public class SecondActivity extends Activity {\n" +
                "    protected void onCreate(Bundle b) { super.onCreate(b); setContentView(R.layout.second); }\n" +
                "}";
        SmartImporter.Report r1 = SmartImporter.importOne(cfg, "MyCode.java", javaSrc.getBytes("UTF-8"));
        File f1 = new File(root, "src/main/java/com/example/myapp/SecondActivity.java");
        check("java placed in package folder", f1.isFile(), "expected " + f1);
        String t1 = f1.isFile() ? Util.readText(f1) : "";
        check("package rewritten", t1.contains("package com.example.myapp;"), t1.substring(0, Math.min(80, t1.length())));
        String mf = Util.readText(new File(root, "src/main/AndroidManifest.xml"));
        check("activity added to manifest", mf.contains(".SecondActivity"), mf);
        check("manifest flag in report", r1.manifestChanged, "manifestChanged=false");
        check("layout warning raised", r1.warnings.toString().contains("R.layout.second"), r1.warnings.toString());

        // 2. Layout xml -> res/layout
        SmartImporter.importOne(cfg, "second.xml",
                "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<LinearLayout xmlns:android=\"http://schemas.android.com/apk/res/android\"></LinearLayout>".getBytes("UTF-8"));
        check("layout placed", new File(root, "src/main/res/layout/second.xml").isFile(), "missing");

        // 3. values merge
        SmartImporter.importOne(cfg, "strings.xml",
                "<?xml version=\"1.0\"?>\n<resources>\n    <string name=\"app_name\">DUP</string>\n    <string name=\"welcome\">Hello</string>\n</resources>".getBytes("UTF-8"));
        String sv = Util.readText(new File(root, "src/main/res/values/strings.xml"));
        check("new string merged", sv.contains("name=\"welcome\""), sv);
        check("duplicate skipped", !sv.contains("DUP"), sv);

        // 4. Manifest merge: permission once, component added, launcher not duplicated
        SmartImporter.importOne(cfg, "AndroidManifest.xml",
                ("<?xml version=\"1.0\"?>\n<manifest xmlns:android=\"http://schemas.android.com/apk/res/android\">\n" +
                 "  <uses-permission android:name=\"android.permission.INTERNET\" />\n" +
                 "  <uses-permission android:name=\"android.permission.INTERNET\" />\n" +
                 "  <activity android:name=\".OtherActivity\">\n" +
                 "    <intent-filter><action android:name=\"android.intent.action.MAIN\" /></intent-filter>\n" +
                 "  </activity>\n" +
                 "</manifest>").getBytes("UTF-8"));
        String mf2 = Util.readText(new File(root, "src/main/AndroidManifest.xml"));
        int permCount = mf2.split("android.permission.INTERNET", -1).length - 1;
        check("permission merged once", permCount == 1, "count=" + permCount);
        check("other activity added", mf2.contains(".OtherActivity"), mf2);

        // 5. helper class: no manifest entry
        SmartImporter.importOne(cfg, "Utils.java", "package x.y;\npublic class Utils { }\n".getBytes("UTF-8"));
        String mf3 = Util.readText(new File(root, "src/main/AndroidManifest.xml"));
        check("helper class placed", new File(root, "src/main/java/com/example/myapp/Utils.java").isFile(), "missing");
        check("no manifest entry for helper", !mf3.contains(".Utils\""), mf3);

        // 6. identical re-import -> skipped
        SmartImporter.Report r6 = SmartImporter.importOne(cfg, "Utils.java", "package x.y;\npublic class Utils { }\n".getBytes("UTF-8"));
        check("identical re-import skipped", r6.placed.isEmpty() && r6.skipped == 1,
                "placed=" + r6.placed.size() + " skipped=" + r6.skipped);

        // 7. drawable vector
        SmartImporter.importOne(cfg, "ic_star.xml",
                "<vector xmlns:android=\"http://schemas.android.com/apk/res/android\" android:width=\"24dp\"></vector>".getBytes("UTF-8"));
        check("vector placed in drawable", new File(root, "src/main/res/drawable/ic_star.xml").isFile(), "missing");

        // 8. jar -> libs
        SmartImporter.importOne(cfg, "lib.jar", new byte[]{1, 2, 3});
        check("jar placed in libs", new File(root, "libs/lib.jar").isFile(), "missing");

        // 9. multi import
        Map<String, byte[]> many = new LinkedHashMap<>();
        many.put("Profile.java", "public class Profile extends Activity {}".getBytes("UTF-8"));
        many.put("profile.xml", "<FrameLayout xmlns:android=\"http://schemas.android.com/apk/res/android\"/>".getBytes("UTF-8"));
        SmartImporter.Report r9 = SmartImporter.importMany(cfg, many);
        check("multi: 2 placed", r9.placed.size() == 2, "placed=" + r9.placed.size());
        check("multi: profile in manifest",
                Util.readText(new File(root, "src/main/AndroidManifest.xml")).contains(".Profile"), "");
        check("multi: packageless java got package",
                Util.readText(new File(root, "src/main/java/com/example/myapp/Profile.java"))
                        .startsWith("package com.example.myapp;"), "no package line");

        System.out.println("\nRESULT: " + pass + " passed, " + fail + " failed");
        if (fail > 0) System.exit(1);
    }
}
