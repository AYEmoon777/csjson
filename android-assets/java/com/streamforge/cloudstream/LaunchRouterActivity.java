package com.streamforge.cloudstream;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

/**
 * Pure Android Activity trampoline that decides whether to cold-start into the
 * zero-WebView Jetpack Compose shell (NativeMainActivity) or the legacy
 * Capacitor WebView shell (MainActivity).
 *
 * Uses android.app.Activity directly (NOT BridgeActivity) so that when
 * NativeStore.isPreferNativeStart(this) is true, zero WebView classes or
 * Chromium processes are ever initialized on cold start.
 */
public class LaunchRouterActivity extends Activity {

    public static final String EXTRA_FORCE_WEB = "force_web";

    @Override
    @SuppressWarnings("deprecation")
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Intent incoming = getIntent();
        boolean forceWeb = incoming != null && incoming.getBooleanExtra(EXTRA_FORCE_WEB, false);

        // Guard against duplicate activity stacks when reopening from the launcher icon
        // or installer while an existing task is already alive.
        if (!isTaskRoot()
                && incoming != null
                && Intent.ACTION_MAIN.equals(incoming.getAction())
                && incoming.hasCategory(Intent.CATEGORY_LAUNCHER)
                && !forceWeb) {
            finish();
            return;
        }

        boolean preferNative = false;
        if (!forceWeb) {
            try {
                preferNative = NativeStore.isPreferNativeStart(this);
            } catch (Throwable ignored) {
                preferNative = false;
            }
        }

        // Deep-link / external VIEW intents still route through MainActivity unless
        // the user explicitly cold-starts from the launcher icon.
        boolean isLauncherMain = incoming == null
                || incoming.getAction() == null
                || Intent.ACTION_MAIN.equals(incoming.getAction());

        Class<?> target = (preferNative && isLauncherMain)
                ? NativeMainActivity.class
                : MainActivity.class;

        Intent next = buildForwardIntent(incoming, target);
        try {
            startActivity(next);
        } catch (Throwable primaryErr) {
            if (target != MainActivity.class) {
                try {
                    startActivity(buildForwardIntent(incoming, MainActivity.class));
                } catch (Throwable ignoredFallback) {
                    // Nothing else we can safely launch.
                }
            }
        }
        overridePendingTransition(0, 0);
        finish();
    }

    private Intent buildForwardIntent(Intent incoming, Class<?> target) {
        Intent next = new Intent(this, target);
        if (incoming != null) {
            String action = incoming.getAction();
            if (action != null) {
                next.setAction(action);
            }
            Uri data = incoming.getData();
            String type = incoming.getType();
            if (data != null && type != null) {
                next.setDataAndType(data, type);
            } else if (data != null) {
                next.setData(data);
            } else if (type != null) {
                next.setType(type);
            }
            if (incoming.getCategories() != null) {
                for (String category : incoming.getCategories()) {
                    next.addCategory(category);
                }
            }
            Bundle extras = incoming.getExtras();
            if (extras != null) {
                next.putExtras(extras);
            }
        }
        next.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return next;
    }
}
