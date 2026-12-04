package com.apkbuilder;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.ArrayAdapter;
import android.widget.ListView;
import android.widget.Toast;

import java.io.File;
import java.util.List;

/** "Build Environment" screen: shows toolchain status (green/red for each tool), import button. */
public class ToolchainActivity extends Activity {
    private static final int REQ_PICK_TOOL = 2001;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_toolchain);
        refresh();
        findViewById(R.id.importBtn).setOnClickListener(v -> pickToolFile());
    }

    private void refresh() {
        ToolchainChecker tc = new ToolchainChecker(this);
        tc.ensureBundledToolchain();
        List<ToolStatus> tools = tc.check();

        ArrayAdapter<ToolStatus> adapter = new ArrayAdapter<ToolStatus>(this, R.layout.item_tool, tools) {
            @Override
            public android.view.View getView(int i, android.view.View cv, android.view.ViewGroup p) {
                if (cv == null) cv = android.view.LayoutInflater.from(getContext()).inflate(R.layout.item_tool, p, false);
                ToolStatus t = getItem(i);
                ((android.widget.TextView) cv.findViewById(R.id.name)).setText(t.name);
                ((android.widget.TextView) cv.findViewById(R.id.detail)).setText(t.detail);
                ((android.widget.TextView) cv.findViewById(R.id.status)).setText(t.ok ? "✓" : "✗");
                return cv;
            }
        };
        ((ListView) findViewById(R.id.list)).setAdapter(adapter);
    }

    /** Non-arm64 devices need a matching aapt2/zipalign binary. Any file manager can provide one. */
    private void pickToolFile() {
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.setType("*/*");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(Intent.createChooser(i, "Pick aapt2, zipalign or android.jar"), REQ_PICK_TOOL);
        } catch (Exception e) {
            Toast.makeText(this, "No file picker found", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PICK_TOOL || resultCode != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null) return;
        try {
            String name = fileNameOf(uri);
            File tmp = new File(getCacheDir(), "import_" + System.currentTimeMillis() + "_" + name);
            java.io.InputStream in = getContentResolver().openInputStream(uri);
            try {
                Util.copyStreamToFile(in, tmp);
            } finally {
                try { in.close(); } catch (Exception ignored) { }
            }
            String msg = new ToolchainChecker(this).importSingleFile(tmp, name);
            tmp.delete();
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
            refresh();
        } catch (Exception e) {
            Toast.makeText(this, "Import failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private String fileNameOf(Uri uri) {
        String s = uri.getLastPathSegment();
        if (s == null || s.trim().isEmpty()) return "toolchain_file";
        int cut = s.indexOf(':');
        if (cut >= 0 && cut + 1 < s.length()) s = s.substring(cut + 1);
        int slash = s.lastIndexOf('/');
        if (slash >= 0 && slash + 1 < s.length()) s = s.substring(slash + 1);
        return s;
    }
}
