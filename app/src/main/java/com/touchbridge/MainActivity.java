package com.touchbridge;

import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

public class MainActivity extends android.app.Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        Button receiverButton = findViewById(R.id.buttonReceiver);
        Button controllerButton = findViewById(R.id.buttonController);
        Button updatesButton = findViewById(R.id.buttonUpdates);
        TextView versionText = findViewById(R.id.versionText);

        receiverButton.setOnClickListener(v -> startActivity(
                new android.content.Intent(this, ReceiverActivity.class)));
        controllerButton.setOnClickListener(v -> startActivity(
                new android.content.Intent(this, ControllerActivity.class)));
        updatesButton.setOnClickListener(v -> startActivity(
                new android.content.Intent(this, UpdateActivity.class)));

        versionText.setText(getString(R.string.version_label,
                BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE));

        // Background update check (throttled to once a day inside).
        UpdateManager.autoCheckAndDownload(this);

        // Automation hook: lets a shell start the receiver without touching the UI.
        if (getIntent() != null && getIntent().getBooleanExtra("start_receiver", false)) {
            ReceiverService.start(this);
            finish();
        }
    }
}
