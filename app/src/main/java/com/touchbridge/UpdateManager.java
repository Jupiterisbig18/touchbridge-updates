package com.touchbridge;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

public final class UpdateManager {
    private static final int CONNECT_TIMEOUT_MS = 15000;
    private static final int READ_TIMEOUT_MS = 25000;

    public static final class Info {
        public int versionCode;
        public String versionName = "";
        public String apkUrl = "";
        public String notes = "";
    }

    public interface CheckCallback {
        void onChecked(Info info, String error);
    }

    public interface DownloadCallback {
        void onProgress(int percent);

        void onFinished(String error);
    }

    private UpdateManager() {
    }

    private static final long AUTO_CHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L;
    private static final String UPDATE_CHANNEL_ID = "touchbridge_updates";
    private static final int UPDATE_NOTIFICATION_ID = 4102;

    /**
     * Automatic update feed: at most once a day, check the (hardcoded or
     * saved) manifest URL and download a newer APK in the background.
     * Installing still needs the user's tap on the system confirmation —
     * Android does not allow silent installs for normal apps.
     */
    public static void autoCheckAndDownload(Context context) {
        Context appContext = context.getApplicationContext();
        // F-Droid builds are signed with F-Droid's key, so a GitHub APK could
        // never install over them. Leave updates to the F-Droid client instead.
        if (isFdroidInstall(appContext)) {
            return;
        }
        String url = Prefs.getUpdateUrl(appContext);
        if (url == null || !url.startsWith("https://")) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - Prefs.getLastUpdateCheck(appContext) < AUTO_CHECK_INTERVAL_MS) {
            return;
        }
        Prefs.setLastUpdateCheck(appContext, now);
        check(appContext, url, (info, error) -> {
            if (info == null || info.versionCode <= BuildConfig.VERSION_CODE) {
                return;
            }
            if (info.versionCode <= Prefs.getUpdateReadyVersion(appContext)) {
                return;
            }
            download(appContext, info.apkUrl, new DownloadCallback() {
                @Override
                public void onProgress(int percent) {
                }

                @Override
                public void onFinished(String downloadError) {
                    if (downloadError == null) {
                        Prefs.setUpdateReadyVersion(appContext, info.versionCode);
                        notifyUpdateReady(appContext, info.versionName);
                    }
                }
            });
        });
    }

    private static void notifyUpdateReady(Context context, String versionName) {
        try {
            android.app.NotificationManager manager = (android.app.NotificationManager)
                    context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager == null) {
                return;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                android.app.NotificationChannel channel = new android.app.NotificationChannel(
                        UPDATE_CHANNEL_ID,
                        context.getString(R.string.updates_title),
                        android.app.NotificationManager.IMPORTANCE_DEFAULT);
                manager.createNotificationChannel(channel);
            }
            Intent intent = new Intent(context, UpdateActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            PendingIntent pending = PendingIntent.getActivity(context, 0, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            android.app.Notification notification = new android.app.Notification.Builder(
                    context, UPDATE_CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle(context.getString(R.string.updates_ready_title))
                    .setContentText(context.getString(R.string.updates_ready_text,
                            versionName == null || versionName.isEmpty()
                                    ? "new" : versionName))
                    .setContentIntent(pending)
                    .setAutoCancel(true)
                    .build();
            manager.notify(UPDATE_NOTIFICATION_ID, notification);
        } catch (Throwable ignored) {
        }
    }

    public static void check(Context context, String manifestUrl, CheckCallback callback) {
        Thread thread = new Thread(() -> {
            Info info = null;
            String error = null;
            HttpURLConnection connection = null;
            try {
                if (manifestUrl == null || !manifestUrl.startsWith("https://")) {
                    throw new IOException("The update URL must start with https://");
                }
                URL url = new URL(manifestUrl);
                connection = (HttpURLConnection) url.openConnection();
                connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
                connection.setReadTimeout(READ_TIMEOUT_MS);
                connection.setRequestProperty("Accept", "application/json");
                connection.setInstanceFollowRedirects(true);
                int code = connection.getResponseCode();
                if (code < 200 || code >= 300) {
                    throw new IOException("Server returned HTTP " + code);
                }
                String body;
                try (InputStream in = connection.getInputStream()) {
                    body = readFully(in, 256 * 1024);
                }
                JSONObject json = new JSONObject(body);
                Info parsed = new Info();
                parsed.versionCode = json.optInt("versionCode", 0);
                parsed.versionName = json.optString("versionName", "");
                parsed.apkUrl = json.optString("apkUrl", "");
                parsed.notes = json.optString("notes", "");
                if (parsed.versionCode <= 0 || parsed.apkUrl.isEmpty()) {
                    throw new IOException("The update manifest is incomplete");
                }
                Uri apkUri = Uri.parse(parsed.apkUrl);
                if (!"https".equals(apkUri.getScheme())) {
                    throw new IOException("The APK URL must start with https://");
                }
                info = parsed;
            } catch (Exception failure) {
                error = failure.getMessage() == null ? "Update check failed" : failure.getMessage();
            } finally {
                if (connection != null) {
                    connection.disconnect();
                }
            }
            Info result = info;
            String resultError = error;
            if (callback != null) {
                callback.onChecked(result, resultError);
            }
        }, "TouchBridge-UpdateCheck");
        thread.start();
    }

    /**
     * Downloads an APK to the shared cache file that ApkProvider serves.
     */
    public static void download(Context context, String apkUrl, DownloadCallback callback) {
        Thread thread = new Thread(() -> {
            String error = null;
            HttpURLConnection connection = null;
            File target = ApkProvider.apkFile(context);
            File temporary = new File(target.getParentFile(), "update.part");
            try {
                if (apkUrl == null || !apkUrl.startsWith("https://")) {
                    throw new IOException("The APK URL must start with https://");
                }
                URL url = new URL(apkUrl);
                connection = (HttpURLConnection) url.openConnection();
                connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
                connection.setReadTimeout(READ_TIMEOUT_MS);
                connection.setInstanceFollowRedirects(true);
                int code = connection.getResponseCode();
                if (code < 200 || code >= 300) {
                    throw new IOException("Server returned HTTP " + code);
                }
                int total = connection.getContentLength();
                long copied = 0L;
                int lastPercent = -1;
                try (InputStream in = new BufferedInputStream(connection.getInputStream());
                     FileOutputStream out = new FileOutputStream(temporary)) {
                    byte[] buffer = new byte[32 * 1024];
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        out.write(buffer, 0, read);
                        copied += read;
                        if (total > 0 && callback != null) {
                            int percent = (int) Math.min(100L, copied * 100L / total);
                            if (percent != lastPercent) {
                                lastPercent = percent;
                                callback.onProgress(percent);
                            }
                        }
                    }
                    out.flush();
                }
                if (copied <= 0) {
                    throw new IOException("The downloaded file is empty");
                }
                if (target.exists() && !target.delete()) {
                    throw new IOException("Could not replace the old update file");
                }
                if (!temporary.renameTo(target)) {
                    throw new IOException("Could not save the update file");
                }
                if (!isOurApk(context, target)) {
                    //noinspection ResultOfMethodCallIgnored
                    target.delete();
                    throw new IOException("The downloaded file is not a TouchBridge APK");
                }
            } catch (Exception failure) {
                error = failure.getMessage() == null ? "Download failed" : failure.getMessage();
            } finally {
                //noinspection ResultOfMethodCallIgnored
                temporary.delete();
                if (connection != null) {
                    connection.disconnect();
                }
            }
            String resultError = error;
            if (callback != null) {
                callback.onFinished(resultError);
            }
        }, "TouchBridge-UpdateDownload");
        thread.start();
    }

    public static boolean isOurApk(Context context, File file) {
        PackageManager manager = context.getPackageManager();
        PackageInfo info = manager.getPackageArchiveInfo(file.getAbsolutePath(), 0);
        return info != null && context.getPackageName().equals(info.packageName);
    }

    public static boolean canInstallPackages(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            return context.getPackageManager().canRequestPackageInstalls();
        }
        return true;
    }

    /**
     * True when this copy came from an F-Droid client. Those builds carry
     * F-Droid's signature, so the GitHub updater must stay out of the way.
     * Any other installer (sideload, adb, file manager, unknown) keeps the
     * normal GitHub update path.
     */
    public static boolean isFdroidInstall(Context context) {
        try {
            PackageManager manager = context.getPackageManager();
            String installer = null;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                android.content.pm.InstallSourceInfo source =
                        manager.getInstallSourceInfo(context.getPackageName());
                installer = source.getInstallingPackageName();
                if (installer == null) {
                    installer = source.getInitiatingPackageName();
                }
            } else {
                installer = manager.getInstallerPackageName(context.getPackageName());
            }
            if (installer == null) {
                return false;
            }
            return installer.equals("org.fdroid.fdroid")
                    || installer.equals("org.fdroid.basic")
                    || installer.startsWith("org.fdroid.");
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Copies a user-picked APK into the provider's cache file.
     */
    public static void importApk(Context context, Uri source, DownloadCallback callback) {
        Thread thread = new Thread(() -> {
            String error = null;
            File target = ApkProvider.apkFile(context);
            File temporary = new File(target.getParentFile(), "update.part");
            try (InputStream in = context.getContentResolver().openInputStream(source);
                 BufferedOutputStream out = new BufferedOutputStream(new FileOutputStream(temporary))) {
                if (in == null) {
                    throw new IOException("The selected file could not be read");
                }
                byte[] buffer = new byte[32 * 1024];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
                out.flush();
            } catch (Exception failure) {
                error = failure.getMessage() == null ? "Could not read the selected file" : failure.getMessage();
            }
            if (error == null) {
                try {
                    if (target.exists() && !target.delete()) {
                        throw new IOException("Could not replace the old update file");
                    }
                    if (!temporary.renameTo(target)) {
                        throw new IOException("Could not save the update file");
                    }
                    if (!isOurApk(context, target)) {
                        //noinspection ResultOfMethodCallIgnored
                        target.delete();
                        throw new IOException("That file is not a TouchBridge APK");
                    }
                } catch (Exception failure) {
                    error = failure.getMessage() == null ? "Could not save the update" : failure.getMessage();
                }
            }
            //noinspection ResultOfMethodCallIgnored
            temporary.delete();
            String resultError = error;
            if (callback != null) {
                callback.onFinished(resultError);
            }
        }, "TouchBridge-UpdateImport");
        thread.start();
    }

    /**
     * Installs the prepared APK through the PackageInstaller session API —
     * the same method the Play Store uses. Session installs are treated as
     * trusted by Android's restricted-settings protection, unlike tapping an
     * APK in a file manager, so Accessibility stays enabled across these
     * updates. Falls back to the legacy VIEW intent if a session fails.
     */
    public static void startInstaller(Context context) {
        try {
            installViaSession(context);
        } catch (Throwable ignored) {
            startInstallerLegacy(context);
        }
    }

    private static void installViaSession(Context context) throws Exception {
        File apk = ApkProvider.apkFile(context);
        if (!apk.isFile()) {
            throw new IOException("APK is missing");
        }
        Context appContext = context.getApplicationContext();
        PackageInstaller installer = appContext.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params =
                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(appContext.getPackageName());
        params.setSize(apk.length());
        int sessionId = installer.createSession(params);
        try (PackageInstaller.Session session = installer.openSession(sessionId)) {
            try (InputStream in = new FileInputStream(apk);
                 OutputStream out = session.openWrite("base.apk", 0, apk.length())) {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
                session.fsync(out);
            }
            Intent receiverIntent = new Intent(appContext, InstallReceiver.class);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                flags |= PendingIntent.FLAG_MUTABLE;
            }
            PendingIntent pending = PendingIntent.getBroadcast(
                    appContext, sessionId, receiverIntent, flags);
            session.commit(pending.getIntentSender());
        }
    }

    private static void startInstallerLegacy(Context context) {
        Uri uri = ApkProvider.uriFor(context);
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(uri, "application/vnd.android.package-archive");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        intent.setClipData(android.content.ClipData.newRawUri("TouchBridge update", uri));
        context.startActivity(intent);
    }

    public static Intent installPermissionIntent(Context context) {
        Intent intent = new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES);
        intent.setData(Uri.parse("package:" + context.getPackageName()));
        return intent;
    }

    private static String readFully(InputStream in, int limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) != -1) {
            out.write(buffer, 0, read);
            if (out.size() > limit) {
                throw new IOException("The update manifest is too large");
            }
        }
        return out.toString(StandardCharsets.UTF_8.name());
    }
}
