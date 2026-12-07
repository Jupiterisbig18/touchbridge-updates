package com.touchbridge;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

public class UpdateActivity extends android.app.Activity {
    private static final int REQUEST_PICK_APK = 9001;

    private EditText urlInput;
    private TextView statusText;
    private TextView releaseNotesTitle;
    private TextView releaseNotes;
    private ProgressBar progress;
    private Button installOnlineButton;
    private boolean pendingInstaller;
    private UpdateManager.Info available;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_update);

        urlInput = findViewById(R.id.updateUrlInput);
        statusText = findViewById(R.id.updateStatus);
        releaseNotesTitle = findViewById(R.id.releaseNotesTitle);
        releaseNotes = findViewById(R.id.releaseNotes);
        progress = findViewById(R.id.updateProgress);
        installOnlineButton = findViewById(R.id.buttonInstallOnline);

        TextView installed = findViewById(R.id.installedVersion);
        installed.setText(getString(R.string.updates_current,
                BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE));
        urlInput.setText(Prefs.getUpdateUrl(this));

        findViewById(R.id.buttonSaveUrl).setOnClickListener(v -> {
            Prefs.setUpdateUrl(this, urlInput.getText().toString());
            Toast.makeText(this, R.string.updates_save_url, Toast.LENGTH_SHORT).show();
        });
        findViewById(R.id.buttonCheck).setOnClickListener(v -> checkForUpdate());
        findViewById(R.id.buttonPickApk).setOnClickListener(v -> pickApk());
        findViewById(R.id.buttonInstallPermission).setOnClickListener(v -> openInstallSettings());
        installOnlineButton.setOnClickListener(v -> downloadAndInstall());

        if (UpdateManager.isFdroidInstall(this)) {
            setUpFdroidMode();
        }
    }

    /**
     * F-Droid installs update through the F-Droid client. Its builds are signed
     * with F-Droid's key, so the GitHub feed and manual APK install would only
     * fail with a signature mismatch — hide them instead.
     */
    private void setUpFdroidMode() {
        findViewById(R.id.updateFeedCard).setVisibility(View.GONE);
        findViewById(R.id.manualInstallCard).setVisibility(View.GONE);
        findViewById(R.id.fdroidCard).setVisibility(View.VISIBLE);
        findViewById(R.id.buttonOpenFdroid).setOnClickListener(v -> openFdroid());
        TextView help = findViewById(R.id.updateHelp);
        help.setText(R.string.updates_fdroid_text);
    }

    private void openFdroid() {
        Intent launch = getPackageManager().getLaunchIntentForPackage("org.fdroid.fdroid");
        if (launch == null) {
            launch = getPackageManager().getLaunchIntentForPackage("org.fdroid.basic");
        }
        if (launch != null) {
            try {
                startActivity(launch);
                return;
            } catch (Throwable ignored) {
            }
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW,
                    Uri.parse("https://f-droid.org/packages/" + getPackageName() + "/")));
        } catch (Throwable error) {
            Toast.makeText(this, R.string.updates_fdroid_missing, Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (pendingInstaller && UpdateManager.canInstallPackages(this)
                && ApkProvider.apkFile(this).isFile()) {
            pendingInstaller = false;
            launchInstaller();
        }
    }

    private void checkForUpdate() {
        String url = urlInput.getText().toString().trim();
        if (url.isEmpty()) {
            statusText.setText(R.string.updates_no_url);
            return;
        }
        Prefs.setUpdateUrl(this, url);
        progress.setVisibility(View.GONE);
        statusText.setText(R.string.updates_checking);
        releaseNotes.setVisibility(View.GONE);
        releaseNotesTitle.setVisibility(View.GONE);
        installOnlineButton.setVisibility(View.GONE);
        available = null;

        UpdateManager.check(this, url, (info, error) -> runOnUiThread(() -> {
            if (error != null) {
                statusText.setText(error);
                return;
            }
            if (info == null) {
                statusText.setText(R.string.updates_manifest_error);
                return;
            }
            if (info.versionCode > BuildConfig.VERSION_CODE) {
                available = info;
                String label = getString(R.string.updates_available,
                        info.versionName.isEmpty() ? String.valueOf(info.versionCode)
                                : info.versionName);
                statusText.setText(label);
                if (!info.notes.isEmpty()) {
                    releaseNotesTitle.setVisibility(View.VISIBLE);
                    releaseNotes.setText(info.notes);
                    releaseNotes.setVisibility(View.VISIBLE);
                }
                installOnlineButton.setText(R.string.updates_install_file);
                installOnlineButton.setVisibility(View.VISIBLE);
            } else {
                statusText.setText(R.string.updates_up_to_date);
            }
        }));
    }

    private void downloadAndInstall() {
        if (available == null) {
            return;
        }
        progress.setVisibility(View.VISIBLE);
        progress.setProgress(0);
        installOnlineButton.setEnabled(false);
        statusText.setText(R.string.updates_downloading);

        UpdateManager.download(this, available.apkUrl, new UpdateManager.DownloadCallback() {
            @Override
            public void onProgress(int percent) {
                runOnUiThread(() -> progress.setProgress(percent));
            }

            @Override
            public void onFinished(String error) {
                runOnUiThread(() -> {
                    installOnlineButton.setEnabled(true);
                    progress.setVisibility(View.GONE);
                    if (error != null) {
                        statusText.setText(getString(R.string.updates_download_failed) + " " + error);
                        return;
                    }
                    statusText.setText(R.string.update_install_opened);
                    pendingInstaller = true;
                    launchInstaller();
                });
            }
        });
    }

    private void pickApk() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "application/vnd.android.package-archive",
                "application/octet-stream"
        });
        try {
            startActivityForResult(intent, REQUEST_PICK_APK);
        } catch (Throwable error) {
            Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show();
        }
    }

    private void openInstallSettings() {
        if (UpdateManager.canInstallPackages(this)) {
            Toast.makeText(this, R.string.updates_open_install_settings, Toast.LENGTH_SHORT).show();
        }
        try {
            startActivity(UpdateManager.installPermissionIntent(this));
        } catch (Throwable error) {
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS));
            } catch (Throwable ignored) {
                Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void launchInstaller() {
        if (!ApkProvider.apkFile(this).isFile()) {
            statusText.setText(R.string.updates_download_failed);
            return;
        }
        if (!UpdateManager.canInstallPackages(this)) {
            pendingInstaller = true;
            Toast.makeText(this, R.string.updates_install_permission, Toast.LENGTH_LONG).show();
            openInstallSettings();
            return;
        }
        pendingInstaller = false;
        try {
            UpdateManager.startInstaller(this);
        } catch (Throwable error) {
            Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_PICK_APK || resultCode != RESULT_OK || data == null) {
            return;
        }
        Uri uri = data.getData();
        if (uri == null) {
            return;
        }
        statusText.setText(R.string.updates_downloading);
        progress.setVisibility(View.VISIBLE);
        progress.setProgress(0);

        UpdateManager.importApk(this, uri, new UpdateManager.DownloadCallback() {
            @Override
            public void onProgress(int percent) {
                runOnUiThread(() -> progress.setProgress(percent));
            }

            @Override
            public void onFinished(String error) {
                runOnUiThread(() -> {
                    progress.setVisibility(View.GONE);
                    if (error != null) {
                        statusText.setText(error);
                        return;
                    }
                    statusText.setText(R.string.update_install_opened);
                    pendingInstaller = true;
                    launchInstaller();
                });
            }
        });
    }
}
