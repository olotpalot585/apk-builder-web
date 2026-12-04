package com.apkbuilder;

import android.content.Context;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** "Build Environment" screen data source. Never fakes a green check. */
public class ToolchainChecker {
    private final Context ctx;

    public ToolchainChecker(Context ctx) { this.ctx = ctx; }

    public File androidJar() { return new File(ctx.getFilesDir(), "toolchain/android.jar"); }
    public File nativeLibDir() { return new File(ctx.getApplicationInfo().nativeLibraryDir); }
    public File aapt2() { return new File(nativeLibDir(), "libaapt2.so"); }
    public File zipalign() { return new File(nativeLibDir(), "libzipalign.so"); }
    public File toolchainDir() { return new File(ctx.getFilesDir(), "toolchain"); }
    public File importedAapt2() { return new File(toolchainDir(), "aapt2"); }
    public File importedZipalign() { return new File(toolchainDir(), "zipalign"); }

    /** Current device CPU ABI, e.g. arm64-v8a, armeabi-v7a, x86_64, x86. */
    public static String deviceAbi() {
        String[] abis = android.os.Build.SUPPORTED_ABIS;
        return (abis != null && abis.length > 0) ? abis[0] : android.os.Build.CPU_ABI;
    }

    /** True on non-arm64 devices where bundled libaapt2.so cannot run. */
    public static boolean needsImportedToolchain() {
        String abi = deviceAbi();
        return abi == null || !abi.equals("arm64-v8a");
    }

    /** Prepares the bundled toolchain into app-private storage the first time the app runs. */
    public void ensureBundledToolchain() {
        File jar = androidJar();
        if (!jar.exists()) {
            try {
                jar.getParentFile().mkdirs();
                Util.copyStreamToFile(ctx.getAssets().open("toolchain/android.jar"), jar);
            } catch (Exception ignored) { }
        }
    }

    public File resolvedAapt2() { return importedAapt2().isFile() ? importedAapt2() : aapt2(); }
    public File resolvedZipalign() { return importedZipalign().isFile() ? importedZipalign() : zipalign(); }

    /** True only if the resolved aapt2 binary looks runnable on THIS device. */
    public boolean aapt2Usable() {
        File a2 = resolvedAapt2();
        if (!a2.isFile()) return false;
        // On non-arm64 the bundled .so can never run - only an imported matching binary can.
        if (needsImportedToolchain() && !importedAapt2().isFile()) return false;
        return a2.canExecute() || a2.setExecutable(true);
    }

    public List<ToolStatus> check() {
        List<ToolStatus> out = new ArrayList<>();
        out.add(new ToolStatus("This device (" + deviceAbi() + ")", true,
                needsImportedToolchain()
                        ? "arm64 tools bundled - import matching aapt2/zipalign below for full native speed"
                        : "arm64 tools bundled - runs at full native speed"));
        out.add(new ToolStatus("Java compiler (ECJ)", classExists("org.eclipse.jdt.internal.compiler.batch.Main"),
                "bundled in app/libs"));
        out.add(new ToolStatus("android.jar", androidJar().isFile(), androidJar().getAbsolutePath()));
        File a2 = resolvedAapt2();
        out.add(new ToolStatus("AAPT2", a2.isFile() && aapt2Usable(), a2.getAbsolutePath()
                + (aapt2Usable() ? "" : " - import a matching aapt2 binary below")));
        // zipalign always OK: binary when present, pure-Java fallback otherwise.
        out.add(new ToolStatus("zipalign", true,
                resolvedZipalign().isFile() ? resolvedZipalign().getAbsolutePath() : "pure-Java fallback (built-in)"));
        out.add(new ToolStatus("DX dexer", classExists("com.android.dx.command.dexer.Main"), "bundled in app/libs (legacy fallback)"));
        out.add(new ToolStatus("D8 dexer", R8Tools.has("com.android.tools.r8.D8"),
                R8Tools.has("com.android.tools.r8.D8") ? "bundled - desugars for any minSdk" : "not bundled - rebuild with r8.jar in app/libs"));
        out.add(new ToolStatus("R8 shrinker", R8Tools.has("com.android.tools.r8.R8"),
                R8Tools.has("com.android.tools.r8.R8") ? "bundled" : "not bundled - drop r8.jar into app/libs"));
        out.add(new ToolStatus("ProGuard", R8Tools.has("proguard.ProGuard"),
                R8Tools.has("proguard.ProGuard") ? "bundled" : "not bundled - drop proguard-base.jar into app/libs"));
        out.add(new ToolStatus("APK signer (apksig)", classExists("com.android.apksig.ApkSigner"), "bundled in app/libs"));
        return out;
    }

    private static boolean classExists(String c) {
        try { Class.forName(c); return true; } catch (Throwable t) { return false; }
    }

    /** Imports a user-picked toolchain folder (expects aapt2 / zipalign executables inside it) into app storage. */
    public void importToolchain(File externalDir) throws java.io.IOException {
        toolchainDir().mkdirs();
        File a2 = new File(externalDir, "aapt2");
        File za = new File(externalDir, "zipalign");
        if (a2.isFile()) { Util.copyFile(a2, importedAapt2()); importedAapt2().setExecutable(true); }
        if (za.isFile()) { Util.copyFile(za, importedZipalign()); importedZipalign().setExecutable(true); }
        File jar = new File(externalDir, "android.jar");
        if (jar.isFile()) Util.copyFile(jar, androidJar());
        if (!importedAapt2().isFile() && !importedZipalign().isFile() && !jar.isFile())
            throw new java.io.IOException("No aapt2 / zipalign / android.jar found in " + externalDir);
    }

    /** Imports one picked file (aapt2, zipalign or android.jar) - used by the file-picker import flow. */
    public String importSingleFile(File src, String name) throws java.io.IOException {
        toolchainDir().mkdirs();
        String n = name == null ? "" : name.toLowerCase(java.util.Locale.ROOT);
        File dst;
        if (n.contains("aapt2")) dst = importedAapt2();
        else if (n.contains("zipalign")) dst = importedZipalign();
        else if (n.endsWith(".jar")) dst = androidJar();
        else throw new java.io.IOException("Pick an aapt2 or zipalign binary, or android.jar (got: " + name + ")");
        Util.copyFile(src, dst);
        if (!n.endsWith(".jar")) dst.setExecutable(true);
        return dst.getName() + " imported";
    }
}
