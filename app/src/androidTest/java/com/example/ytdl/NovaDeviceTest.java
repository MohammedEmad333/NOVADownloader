package com.example.ytdl;

import android.Manifest;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;

import androidx.lifecycle.Lifecycle;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.rule.GrantPermissionRule;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.UUID;

import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public final class NovaDeviceTest {
    @Rule public final GrantPermissionRule notifications =
            android.os.Build.VERSION.SDK_INT >= 33
                    ? GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)
                    : GrantPermissionRule.grant();

    private Context target() {
        return InstrumentationRegistry.getInstrumentation().getTargetContext();
    }

    @Test public void activityResumesAndRecreatesWithAnUnsafeShareIgnored() {
        final String rejected = "https://127.0.0.1/private.mp4";
        final Intent share = new Intent(target(), MainActivity.class)
                .setAction(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, rejected);
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(share)) {
            scenario.onActivity(activity -> {
                assertNotNull(activity.getWindow().getDecorView());
                assertFalse(hasInput(activity.getWindow().getDecorView(), rejected));
            });
            scenario.moveToState(Lifecycle.State.CREATED);
            scenario.moveToState(Lifecycle.State.RESUMED);
            scenario.recreate();
            assertEquals(Lifecycle.State.RESUMED, scenario.getState());
            scenario.onActivity(activity ->
                    assertFalse(hasInput(activity.getWindow().getDecorView(), rejected)));
        }
    }

    private static boolean hasInput(View view, String text) {
        if (view instanceof EditText && text.contentEquals(((EditText) view).getText())) return true;
        if (view instanceof ViewGroup) {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (hasInput(group.getChildAt(i), text)) return true;
            }
        }
        return false;
    }

    @Test public void publishesOnlyCompleteBytesToMediaStore() throws Exception {
        final Context context = target();
        final ContentResolver resolver = context.getContentResolver();
        final File source = File.createTempFile("nova-instrumentation-", ".bin", context.getCacheDir());
        final byte[] fixture = {1, 2, 3, 4};
        Uri row = null;
        try {
            Files.write(source.toPath(), fixture);
            row = new MediaPublication(context).download(source, "nova-test-" + UUID.randomUUID() + ".bin",
                    "application/octet-stream", () -> {});
            try (Cursor result = resolver.query(row, new String[]{MediaStore.Downloads.IS_PENDING},
                    null, null, null)) {
                assertNotNull(result);
                assertTrue(result.moveToFirst());
                assertEquals(0, result.getInt(0));
            }
            try (InputStream data = resolver.openInputStream(row)) {
                assertNotNull(data);
                assertArrayEquals(fixture, Net.readLimited(data, fixture.length, "Test download"));
            }
        } finally {
            if (row != null) resolver.delete(row, null, null);
            Files.deleteIfExists(source.toPath());
        }
    }
}
