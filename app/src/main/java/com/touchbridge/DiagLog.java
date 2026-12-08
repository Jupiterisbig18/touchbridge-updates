package com.touchbridge;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.net.Uri;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.net.URLEncoder;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Persistent disconnect diagnostics. Both roles append here whenever a
 * Bluetooth link connects, drops, times out, or is closed locally, so the
 * two logs can be compared to see which side initiated (or suffered) a drop.
 * The file lives in the app's external files directory so it can also be
 * pulled off the phone without root.
 */
public final class DiagLog {
    private static final String FILE_NAME = "touchbridge-diagnostics.log";
    private static final long MAX_FILE_BYTES = 1_000_000L;
    private static final int SHARE_TAIL_CHARS = 80_000;

    private static Context appContext;
    private static File logFile;

    private DiagLog() {
    }

    public static synchronized void init(Context context) {
        if (context == null) {
            return;
        }
        if (appContext == null) {
            appContext = context.getApplicationContext();
        }
        if (logFile == null) {
            logFile = resolveFile(appContext);
        }
    }

    private static File resolveFile(Context context) {
        try {
            File dir = context.getExternalFilesDir(null);
            if (dir == null) {
                dir = context.getFilesDir();
            }
            if (dir != null && !dir.exists()) {
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
            }
            if (dir != null) {
                return new File(dir, FILE_NAME);
            }
        } catch (Throwable ignored) {
        }
        return new File(context.getFilesDir(), FILE_NAME);
    }

    public static void log(Context context, String tag, String event) {
        log(context, tag, event, null);
    }

    public static synchronized void log(Context context, String tag, String event, String detail) {
        try {
            init(context);
            if (logFile == null) {
                return;
            }
            rotateIfNeeded();
            StringBuilder line = new StringBuilder(192);
            line.append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
                    .format(new Date()));
            line.append(" +").append(SystemClock.elapsedRealtime()).append("ms");
            line.append(" [").append(tag == null ? "?" : tag).append(']');
            line.append(" ").append(event == null ? "" : event);
            if (detail != null && !detail.isEmpty()) {
                line.append(" :: ").append(detail);
            }
            line.append('\n');
            try (FileOutputStream out = new FileOutputStream(logFile, true);
                 OutputStreamWriter writer = new OutputStreamWriter(out, StandardCharsets.UTF_8)) {
                writer.write(line.toString());
            }
        } catch (Throwable ignored) {
            // Diagnostics must never break the link logic.
        }
    }

    private static void rotateIfNeeded() throws IOException {
        if (logFile != null && logFile.exists() && logFile.length() > MAX_FILE_BYTES) {
            File previous = new File(logFile.getParentFile(), FILE_NAME + ".1");
            //noinspection ResultOfMethodCallIgnored
            previous.delete();
            //noinspection ResultOfMethodCallIgnored
            logFile.renameTo(previous);
        }
    }

    public static synchronized String readAll(Context context) {
        init(context);
        if (logFile == null || !logFile.exists()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new FileReader(logFile))) {
            char[] buffer = new char[8192];
            int read;
            while ((read = reader.read(buffer)) >= 0) {
                sb.append(buffer, 0, read);
            }
        } catch (Throwable ignored) {
        }
        String text = sb.toString();
        if (text.length() > SHARE_TAIL_CHARS) {
            text = "… (older lines trimmed)\n" + text.substring(text.length() - SHARE_TAIL_CHARS);
        }
        return text;
    }

    public static synchronized void clear(Context context) {
        init(context);
        try {
            if (logFile != null) {
                //noinspection ResultOfMethodCallIgnored
                logFile.delete();
                File previous = new File(logFile.getParentFile(), FILE_NAME + ".1");
                //noinspection ResultOfMethodCallIgnored
                previous.delete();
            }
        } catch (Throwable ignored) {
        }
    }

    public static File logFile(Context context) {
        init(context);
        return logFile;
    }

    public static void showDialog(Activity activity) {
        String text = readAll(activity);
        float density = activity.getResources().getDisplayMetrics().density;
        int pad = Math.round(16f * density);

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);

        TextView view = new TextView(activity);
        view.setTextSize(10f);
        view.setTypeface(android.graphics.Typeface.MONOSPACE);
        view.setTextIsSelectable(true);
        view.setText(text.isEmpty()
                ? activity.getString(R.string.diagnostics_empty)
                : text);
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(view);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout buttons = new LinearLayout(activity);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setPadding(0, pad, 0, 0);

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.diagnostics_title)
                .setView(root)
                .create();

        Button shareButton = dialogButton(activity, R.string.diagnostics_share);
        shareButton.setOnClickListener(v -> {
            dialog.dismiss();
            share(activity);
        });
        Button uploadButton = dialogButton(activity, R.string.diagnostics_upload_github);
        uploadButton.setOnClickListener(v -> {
            dialog.dismiss();
            uploadToGitHub(activity);
        });
        Button clearButton = dialogButton(activity, R.string.diagnostics_clear);
        clearButton.setOnClickListener(v -> {
            clear(activity);
            log(activity, "DIAG", "log cleared by user");
            Toast.makeText(activity, R.string.diagnostics_cleared,
                    Toast.LENGTH_SHORT).show();
            dialog.dismiss();
            activity.getWindow().getDecorView().post(() -> showDialog(activity));
        });
        Button closeButton = dialogButton(activity, R.string.close);
        closeButton.setOnClickListener(v -> dialog.dismiss());

        buttons.addView(shareButton, weightParams());
        buttons.addView(uploadButton, weightParams());
        buttons.addView(clearButton, weightParams());
        buttons.addView(closeButton, weightParams());
        root.addView(buttons, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        dialog.show();
        if (dialog.getWindow() != null && scroll.getLayoutParams() != null) {
            // Cap dialog height so the log scrolls instead of overflowing.
            int maxHeight = Math.round(activity.getResources().getDisplayMetrics().heightPixels * 0.72f);
            dialog.getWindow().setLayout(
                    Math.round(activity.getResources().getDisplayMetrics().widthPixels * 0.94f),
                    Math.min(maxHeight, Math.round(560f * density)));
        }
    }

    private static Button dialogButton(Activity activity, int textRes) {
        Button button = new Button(activity);
        button.setText(textRes);
        button.setAllCaps(false);
        button.setTextSize(11f);
        button.setMinWidth(0);
        return button;
    }

    private static LinearLayout.LayoutParams weightParams() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        params.setMargins(2, 0, 2, 0);
        return params;
    }

    private static void share(Activity activity) {
        String text = readAll(activity);
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType("text/plain");
        intent.putExtra(Intent.EXTRA_SUBJECT, "TouchBridge diagnostics");
        intent.putExtra(Intent.EXTRA_TEXT, text.isEmpty()
                ? activity.getString(R.string.diagnostics_empty)
                : text);
        activity.startActivity(Intent.createChooser(intent,
                activity.getString(R.string.diagnostics_share)));
    }

    /**
     * Opens GitHub with a pre-filled issue containing this log (tail only —
     * URL length limits). The user taps Submit in the browser; the issue then
     * lives in the touchbridge-updates repo where it can be read back.
     */
    private static void uploadToGitHub(Activity activity) {
        try {
            String role = activity instanceof ControllerActivity ? "controller"
                    : activity instanceof ReceiverActivity ? "receiver" : "app";
            String text = readAll(activity);
            if (text.length() > 6000) {
                text = text.substring(text.length() - 6000);
            }
            String header = "TouchBridge diagnostics upload\n"
                    + "Role: " + role + "\n"
                    + "App: " + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")\n"
                    + "Device: " + android.os.Build.MODEL
                    + " · Android " + android.os.Build.VERSION.RELEASE
                    + " (API " + android.os.Build.VERSION.SDK_INT + ")\n"
                    + "Tap Submit below to send this log.\n\n```\n";
            String body = header + text + "\n```\n";
            String title = "[Diagnostics] " + role + " log "
                    + new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date());
            String url = "https://github.com/Jupiterisbig18/touchbridge-updates/issues/new"
                    + "?title=" + URLEncoder.encode(title, "UTF-8")
                    + "&body=" + URLEncoder.encode(body, "UTF-8");
            log(activity, "DIAG", "upload to GitHub requested", "role=" + role);
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            activity.startActivity(intent);
        } catch (Throwable error) {
            Toast.makeText(activity, R.string.diagnostics_upload_failed,
                    Toast.LENGTH_LONG).show();
        }
    }
}
