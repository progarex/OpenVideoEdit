package org.libreframe.app;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.net.Uri;

public class FixtureGrantActivity extends Activity {
    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        int flags = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION;
        if (getIntent().getBooleanExtra("write", false)) flags |= Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
        grantUriPermission("org.libreframe.app", getIntent().getData(), flags);
        if ("org.libreframe.app.test.serviceoutput".equals(getIntent().getData().getAuthority())) {
            grantUriPermission("org.libreframe.app", Uri.parse("content://org.libreframe.app.test.serviceoutput"),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        }
        String completion = getIntent().getStringExtra("completionToken");
        if (completion != null) {
            sendBroadcast(new Intent("org.libreframe.app.test.GRANT_COMPLETE")
                    .setPackage("org.libreframe.app").putExtra("completionToken", completion));
        }
        finish();
    }
}
