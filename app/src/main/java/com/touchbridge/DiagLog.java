package com.touchbridge;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.net.Uri;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
        Button uploadButton = dialogButton(activity, R.string.diagnostics_upload);
        uploadButton.setOnClickListener(v -> {
            dialog.dismiss();
            uploadAnonymous(activity);
        });
        Button githubButton = dialogButton(activity, R.string.diagnostics_upload_github);
        githubButton.setOnClickListener(v -> {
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
        buttons.addView(githubButton, weightParams());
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

    private static final Pattern MAC_PATTERN =
            Pattern.compile("(?i)\\b(?:[0-9a-f]{2}:){5}[0-9a-f]{2}\\b");

    /** Redacts Bluetooth MAC addresses before a log leaves the phone. */
    static String redactMacs(String text) {
        if (text == null) {
            return "";
        }
        return MAC_PATTERN.matcher(text).replaceAll("[BT-MAC]");
    }

    private static void share(Activity activity) {
        String text = redactMacs(readAll(activity));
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
            String text = redactMacs(readAll(activity));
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

    /**
     * Fixed diagnostics drop: an ntfy topic baked into the app. Anyone who
     * knows the topic can fetch recent uploads from
     * https://ntfy.sh/<topic>/json?since=...&poll=1 — no account on either
     * side, and no random link to copy. Messages are kept ~12 h by the
     * public ntfy server. If that fails, falls back to anonymous file hosts
     * (Litterbox → tmpfiles.org → 0x0.st) which return a link. Bluetooth
     * MACs are redacted before anything leaves the phone either way.
     */
    private static final String FIXED_DROP_TOPIC = "touchbridge-diag-7f3k9q2x8w";
    private static final int FIXED_DROP_TAIL_CHARS = 24000;
    private static final int FIXED_CHUNK_BYTES = 2500;
    private static void uploadAnonymous(Activity activity) {
        String role = activity instanceof ControllerActivity ? "controller"
                : activity instanceof ReceiverActivity ? "receiver" : "app";
        String raw = redactMacs(readAll(activity));
        if (raw.isEmpty()) {
            Toast.makeText(activity, R.string.diagnostics_empty, Toast.LENGTH_LONG).show();
            return;
        }
        String header = "TouchBridge diagnostics (" + role + ")\n"
                + "App: " + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")\n"
                + "Device: " + android.os.Build.MODEL
                + " · Android " + android.os.Build.VERSION.RELEASE
                + " (API " + android.os.Build.VERSION.SDK_INT + ")\n\n";
        byte[] payload = (header + raw).getBytes(StandardCharsets.UTF_8);
        String filename = "touchbridge-diagnostics-" + role + ".log";

        LinearLayout progressRoot = new LinearLayout(activity);
        progressRoot.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(24f * activity.getResources().getDisplayMetrics().density);
        progressRoot.setPadding(pad, pad, pad, pad);
        progressRoot.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        ProgressBar progressBar = new ProgressBar(activity);
        progressRoot.addView(progressBar);
        TextView progressText = new TextView(activity);
        progressText.setText(R.string.diagnostics_uploading);
        progressText.setPadding(0, pad / 2, 0, 0);
        progressRoot.addView(progressText);
        AlertDialog progress = new AlertDialog.Builder(activity)
                .setTitle(R.string.diagnostics_upload)
                .setView(progressRoot)
                .setCancelable(false)
                .create();
        progress.show();

        log(activity, "DIAG", "anonymous upload started", "role=" + role
                + " bytes=" + payload.length);

        Thread thread = new Thread(() -> {
            // 1) Fixed drop first: no link to copy, the assistant polls the topic.
            int fixedChunks = 0;
            String fixedError = null;
            try {
                fixedChunks = uploadToFixedDrop(role, header, raw);
            } catch (Exception failure) {
                fixedError = failure.getMessage();
            }
            if (fixedChunks > 0) {
                int sent = fixedChunks;
                activity.runOnUiThread(() -> {
                    try {
                        progress.dismiss();
                    } catch (Throwable ignored) {
                    }
                    if (activity.isFinishing() || activity.isDestroyed()) {
                        return;
                    }
                    log(activity, "DIAG", "fixed-drop upload OK",
                            "topic=" + FIXED_DROP_TOPIC + " chunks=" + sent);
                    showFixedDropResult(activity, sent);
                });
                return;
            }
            log(activity, "DIAG", "fixed-drop upload failed, trying file hosts",
                    String.valueOf(fixedError));

            // 2) Fallback: anonymous file hosts return a link to copy.
            String url = null;
            String error = null;
            // {url, file field, reqtype (nullable), time (nullable)}
            String[][] endpoints = {
                    {"https://litterbox.catbox.moe/resources/internals/api.php",
                            "fileToUpload", "fileupload", "1week"},
                    {"https://tmpfiles.org/api/v1/upload", "file", null, null},
                    {"https://0x0.st", "file", null, null},
            };
            for (String[] endpoint : endpoints) {
                try {
                    String response = postMultipart(endpoint[0], endpoint[1],
                            endpoint[2], endpoint[3], filename, payload);
                    url = extractUploadUrl(endpoint[0], response);
                    if (url != null) {
                        break;
                    }
                    error = "no URL in response from " + endpoint[0];
                } catch (Exception failure) {
                    error = failure.getMessage();
                }
            }
            String resultUrl = url;
            String resultError = error;
            activity.runOnUiThread(() -> {
                try {
                    progress.dismiss();
                } catch (Throwable ignored) {
                }
                if (activity.isFinishing() || activity.isDestroyed()) {
                    return;
                }
                if (resultUrl != null) {
                    log(activity, "DIAG", "anonymous upload OK", resultUrl);
                    showUploadResult(activity, resultUrl);
                } else {
                    log(activity, "DIAG", "anonymous upload FAILED", String.valueOf(resultError));
                    Toast.makeText(activity, R.string.diagnostics_upload_failed_all,
                            Toast.LENGTH_LONG).show();
                }
            });
        }, "TouchBridge-DiagUpload");
        thread.start();
    }

    /**
     * Publishes the log tail to the fixed ntfy topic in sequenced chunks.
     * Returns the number of chunks sent; throws on the first failure so the
     * caller can fall back to file hosts.
     */
    private static int uploadToFixedDrop(String role, String header, String rawText)
            throws Exception {
        String tail = rawText.length() > FIXED_DROP_TAIL_CHARS
                ? rawText.substring(rawText.length() - FIXED_DROP_TAIL_CHARS)
                : rawText;
        String text = header + tail;
        long session = System.currentTimeMillis() / 1000L;
        java.util.List<String> chunks = chunkText(text, FIXED_CHUNK_BYTES);
        for (int i = 0; i < chunks.size(); i++) {
            String message = "TBDIAG role=" + role + " session=" + session
                    + " part=" + (i + 1) + "/" + chunks.size() + "\n" + chunks.get(i);
            postNtfyChunk(message);
            if (i + 1 < chunks.size()) {
                try {
                    Thread.sleep(120L);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw interrupted;
                }
            }
        }
        return chunks.size();
    }

    /** Splits text into chunks of at most maxBytes UTF-8 bytes (never splits a code point). */
    static java.util.List<String> chunkText(String text, int maxBytes) {
        java.util.List<String> chunks = new java.util.ArrayList<>();
        StringBuilder current = new StringBuilder();
        int currentBytes = 0;
        int index = 0;
        while (index < text.length()) {
            int codePoint = text.codePointAt(index);
            int chrCount = Character.charCount(codePoint);
            int chrBytes = text.substring(index, index + chrCount)
                    .getBytes(StandardCharsets.UTF_8).length;
            if (currentBytes > 0 && currentBytes + chrBytes > maxBytes) {
                chunks.add(current.toString());
                current.setLength(0);
                currentBytes = 0;
            }
            current.appendCodePoint(codePoint);
            currentBytes += chrBytes;
            index += chrCount;
        }
        if (current.length() > 0 || chunks.isEmpty()) {
            chunks.add(current.toString());
        }
        return chunks;
    }

    private static void postNtfyChunk(String message) throws Exception {
        org.json.JSONObject body = new org.json.JSONObject();
        body.put("topic", FIXED_DROP_TOPIC);
        body.put("title", "TouchBridge diagnostics");
        body.put("message", message);
        byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
        HttpURLConnection connection =
                (HttpURLConnection) new URL("https://ntfy.sh/").openConnection();
        connection.setRequestMethod("POST");
        connection.setConnectTimeout(20000);
        connection.setReadTimeout(45000);
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "application/json");
        connection.setRequestProperty("Accept", "application/json");
        try (OutputStream out = connection.getOutputStream()) {
            out.write(payload);
        }
        int code = connection.getResponseCode();
        InputStream stream = code >= 200 && code < 300
                ? connection.getInputStream() : connection.getErrorStream();
        String response = "";
        if (stream != null) {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int read;
            try (InputStream in = stream) {
                while ((read = in.read(chunk)) >= 0) {
                    buffer.write(chunk, 0, read);
                }
            }
            response = buffer.toString(StandardCharsets.UTF_8.name());
        }
        connection.disconnect();
        if (code < 200 || code >= 300) {
            String trimmed = response.trim();
            throw new IOException("ntfy HTTP " + code + ": "
                    + trimmed.substring(0, Math.min(160, trimmed.length())));
        }
    }

    private static void showFixedDropResult(Activity activity, int chunks) {
        new AlertDialog.Builder(activity)
                .setTitle(R.string.diagnostics_fixed_uploaded_title)
                .setMessage(activity.getString(
                        R.string.diagnostics_fixed_uploaded_text, chunks))
                .setPositiveButton(R.string.close, null)
                .show();
    }

    private static String extractUploadUrl(String endpoint, String response) {
        if (response == null) {
            return null;
        }
        String body = response.trim();
        if (endpoint.contains("tmpfiles.org")) {
            Matcher matcher = Pattern.compile("\"url\"\\s*:\\s*\"(https://[^\"]+)\"")
                    .matcher(body);
            return matcher.find() ? matcher.group(1) : null;
        }
        return body.startsWith("http") ? body.split("\\s+")[0] : null;
    }

    private static String postMultipart(String url, String field, String reqtype,
                                        String time, String filename,
                                        byte[] payload) throws Exception {
        String boundary = "TouchBridgeBoundary" + System.currentTimeMillis();
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setRequestMethod("POST");
        connection.setConnectTimeout(20000);
        connection.setReadTimeout(60000);
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type",
                "multipart/form-data; boundary=" + boundary);
        connection.setRequestProperty("Accept", "text/plain, application/json");
        try (OutputStream out = connection.getOutputStream()) {
            ByteArrayOutputStream head = new ByteArrayOutputStream();
            if (reqtype != null) {
                head.write(("--" + boundary + "\r\n"
                        + "Content-Disposition: form-data; name=\"reqtype\"\r\n\r\n"
                        + reqtype + "\r\n").getBytes(StandardCharsets.UTF_8));
            }
            if (time != null) {
                head.write(("--" + boundary + "\r\n"
                        + "Content-Disposition: form-data; name=\"time\"\r\n\r\n"
                        + time + "\r\n").getBytes(StandardCharsets.UTF_8));
            }
            head.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
            head.write(("Content-Disposition: form-data; name=\"" + field
                    + "\"; filename=\"" + filename + "\"\r\n").getBytes(StandardCharsets.UTF_8));
            head.write("Content-Type: text/plain; charset=utf-8\r\n\r\n"
                    .getBytes(StandardCharsets.UTF_8));
            out.write(head.toByteArray());
            out.write(payload);
            out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        }
        int code = connection.getResponseCode();
        InputStream stream = code >= 200 && code < 300
                ? connection.getInputStream() : connection.getErrorStream();
        String body = "";
        if (stream != null) {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int read;
            try (InputStream in = stream) {
                while ((read = in.read(chunk)) >= 0) {
                    buffer.write(chunk, 0, read);
                }
            }
            body = buffer.toString(StandardCharsets.UTF_8.name());
        }
        connection.disconnect();
        if (code < 200 || code >= 300) {
            throw new IOException("HTTP " + code + " from " + url + ": "
                    + body.trim().substring(0, Math.min(160, body.trim().length())));
        }
        return body;
    }

    private static void showUploadResult(Activity activity, String url) {
        new AlertDialog.Builder(activity)
                .setTitle(R.string.diagnostics_uploaded_title)
                .setMessage(url)
                .setPositiveButton(R.string.diagnostics_open_link, (dialog, which) -> {
                    try {
                        activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                    } catch (Throwable ignored) {
                    }
                })
                .setNeutralButton(R.string.diagnostics_copy_link, (dialog, which) -> {
                    ClipboardManager clipboard = (ClipboardManager)
                            activity.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (clipboard != null) {
                        clipboard.setPrimaryClip(ClipData.newPlainText("diagnostics link", url));
                        Toast.makeText(activity, R.string.diagnostics_link_copied,
                                Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton(R.string.close, null)
                .show();
    }
}
