package com.apkbuilder;

import java.io.File;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;

/** Runs the real zipalign binary, or the pure-Java fallback where it cannot run. */
public class ZipAlignRunner {
    private final File zipalign;
    public ZipAlignRunner(File zipalign) { this.zipalign = zipalign; }

    public String unavailableReason() {
        // Never "unavailable": JavaZipAligner always works. Binary preferred for speed.
        return null;
    }

    private boolean binaryUsable() {
        if (zipalign == null || !zipalign.isFile()) return false;
        if (ToolchainChecker.needsImportedToolchain()) {
            // Bundled arm64 .so can never run here; only trust it if the user imported one.
            // Heuristic: imported file lives under files/toolchain, bundled under nativeLibraryDir.
            String p = zipalign.getAbsolutePath();
            if (!p.contains("toolchain")) return false;
        }
        return zipalign.canExecute() || zipalign.setExecutable(true);
    }

    public void align(File in, File out, BuildLogger log, AtomicReference<Process> holder) throws BuildException {
        if (out.exists()) out.delete();
        if (binaryUsable()) {
            try {
                ToolRunner.Result r = ToolRunner.run(
                        Arrays.asList(zipalign.getAbsolutePath(), "-f", "4", in.getAbsolutePath(), out.getAbsolutePath()),
                        null, log, "ZipAlign", holder);
                if (r.code == 0 && out.exists()) return;
                if (log != null) log.log("ZipAlign", "Binary failed (exit " + r.code + ") - using Java fallback");
            } catch (BuildException e) {
                if (log != null) log.log("ZipAlign", "Binary cannot run (" + e.getMessage() + ") - using Java fallback");
            }
        } else if (log != null) {
            log.log("ZipAlign", "No runnable binary on " + ToolchainChecker.deviceAbi() + " - using Java fallback");
        }
        JavaZipAligner.align(in, out, log);
    }

    /** -c = verify only. Returns true if aligned. */
    public boolean verify(File apk, BuildLogger log) {
        if (binaryUsable()) {
            try {
                ToolRunner.Result r = ToolRunner.run(
                        Arrays.asList(zipalign.getAbsolutePath(), "-c", "4", apk.getAbsolutePath()),
                        null, log, "ZipAlign", null);
                return r.code == 0;
            } catch (BuildException e) {
                return JavaZipAligner.verify(apk);
            }
        }
        return JavaZipAligner.verify(apk);
    }
}
