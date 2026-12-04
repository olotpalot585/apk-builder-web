package com.apkbuilder;

import android.app.Activity;
import android.os.Bundle;

/** Help / How-to-use screen: static guide, GOT IT just closes. No logic change elsewhere. */
public class HelpActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_help);
        findViewById(R.id.gotIt).setOnClickListener(v -> finish());
    }
}
