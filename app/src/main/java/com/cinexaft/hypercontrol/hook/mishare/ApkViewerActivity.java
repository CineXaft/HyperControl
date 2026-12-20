package com.cinexaft.hypercontrol.hook.mishare;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.widget.Toast;

import com.cinexaft.hypercontrol.R;

/** Forward APK viewing to Android's current default handler as HyperControl. */
public final class ApkViewerActivity extends Activity {
    private static final String APK = "application/vnd.android.package-archive";

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        try {
            Intent request = getIntent();
            Uri uri = request.getData();
            if (state != null || !Intent.ACTION_VIEW.equals(request.getAction()) || !APK.equals(request.getType())
                    || uri == null || !"content".equals(uri.getScheme())
                    || !("media".equals(uri.getAuthority()) || "com.miui.mishare".equals(uri.getAuthority()))
                    || (request.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) == 0) return;

            // Keep this implicit so Android honors the user's preferred installer or shows a chooser.
            // Never forward incoming extras, ClipData, a component, or a caller-supplied package.
            Intent view = new Intent(Intent.ACTION_VIEW).setDataAndType(uri, APK)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(view);
        } catch (RuntimeException error) {
            Log.w("HyperControl.MiShare", "Installer unavailable: " + error.getClass().getSimpleName());
            Toast.makeText(this, R.string.hc_unavailable, Toast.LENGTH_LONG).show();
        } finally {
            finish();
        }
    }
}
