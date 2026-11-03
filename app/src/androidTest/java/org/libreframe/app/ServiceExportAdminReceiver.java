package org.libreframe.app;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/** Test-package owner bridge for fixture administration requested by the host runner. */
public final class ServiceExportAdminReceiver extends BroadcastReceiver {
    public static final String ACTION = "org.libreframe.app.test.SERVICE_EXPORT_ADMIN";
    public static final String EXTRA_METHOD = "method";
    public static final String EXTRA_DOCUMENT_ID = "documentId";
    public static final String EXTRA_RESULT = "result";
    public static final String EXTRA_ERROR = "error";

    private static final Set<String> METHODS = new HashSet<>(Arrays.asList(
            "fixture-create", "fixture-opening", "fixture-cleanup", "fixture-unblock"));

    @Override public void onReceive(Context context, Intent intent) {
        Bundle response = new Bundle();
        try {
            String method = intent.getStringExtra(EXTRA_METHOD);
            String documentId = intent.getStringExtra(EXTRA_DOCUMENT_ID);
            if (!METHODS.contains(method)) throw new IllegalArgumentException("Unsupported fixture method.");
            if (documentId == null || documentId.isEmpty() || documentId.contains("/")) {
                throw new IllegalArgumentException("Invalid fixture document id.");
            }
            Bundle result = context.getContentResolver().call(
                    ServiceExportProvider.AUTHORITY, method, documentId, null);
            if (result == null) throw new IllegalStateException("Fixture provider returned no result.");
            response.putBundle(EXTRA_RESULT, result);
            setResultCode(Activity.RESULT_OK);
        } catch (Throwable error) {
            response.putString(EXTRA_ERROR, error.toString());
            setResultCode(Activity.RESULT_CANCELED);
        }
        setResultExtras(response);
    }
}
