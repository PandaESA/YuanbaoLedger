package com.yuanbao.ledger.testing;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.json.JSONObject;

/** Native local target in the test APK, with a different UID from the ledger. */
public final class ShareReceiverActivity extends Activity {
    @SuppressWarnings("deprecation")
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (getActionBar() != null) getActionBar().hide();
        Uri uri = android.os.Build.VERSION.SDK_INT >= 33
            ? getIntent().getParcelableExtra(Intent.EXTRA_STREAM, Uri.class)
            : getIntent().getParcelableExtra(Intent.EXTRA_STREAM);
        // A stale task can be relaunched without its stream after test-APK
        // replacement. It is not a successful receipt and must not crash.
        if (uri == null) { finish(); return; }
        try {
            JSONObject result = ShareControlProvider.probe(this, uri);
            result.put("launches", getPreferences().getInt("launches", 0) + (state == null ? 1 : 0));
            result.put("creations", getPreferences().getInt("creations", 0) + 1);
            result.put("action", getIntent().getAction());
            result.put("mime", getIntent().getType());
            result.put("flags", getIntent().getFlags());
            result.put("clipMatches", getIntent().getClipData() != null &&
                uri.equals(getIntent().getClipData().getItemAt(0).getUri()));
            getPreferences().edit().putString("result", result.toString())
                .putInt("launches", result.getInt("launches"))
                .putInt("creations", result.getInt("creations")).commit();
            LinearLayout layout = new LinearLayout(this);
            layout.setOrientation(LinearLayout.VERTICAL);
            layout.setPadding(32, 48, 32, 32);
            layout.setOnApplyWindowInsetsListener((view, insets) -> {
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets bars = insets.getInsets(
                        android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout());
                    view.setPadding(32 + bars.left, 32 + bars.top, 32 + bars.right, 32 + bars.bottom);
                } else {
                    view.setPadding(32 + insets.getSystemWindowInsetLeft(), 32 + insets.getSystemWindowInsetTop(),
                        32 + insets.getSystemWindowInsetRight(), 32 + insets.getSystemWindowInsetBottom());
                }
                return insets;
            });
            TextView text = new TextView(this);
            text.setText("Ledger PNG received\n" + result.toString(2));
            Button close = new Button(this);
            close.setText("Finish receiver");
            close.setContentDescription("Finish receiver");
            close.setAllCaps(false);
            close.setOnClickListener(view -> finish());
            layout.addView(close);
            layout.addView(text);
            setContentView(layout);
            layout.requestApplyInsets();
        } catch (Exception error) { throw new IllegalStateException(error); }
    }
    private android.content.SharedPreferences getPreferences() {
        return getSharedPreferences("share-audit", MODE_PRIVATE);
    }
}
