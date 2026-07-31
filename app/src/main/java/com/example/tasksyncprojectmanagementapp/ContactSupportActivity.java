package com.example.tasksyncprojectmanagementapp;

import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.os.BundleCompat;

public class ContactSupportActivity extends AppCompatActivity {

    private static final String STATE_ATTACHMENT_URI = "attachment_uri";

    private EditText etSubject;
    private EditText etMessage;
    private Spinner spPriority;
    private TextView tvAttach;
    private Uri attachmentUri;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_contact_support);

        ActivityResultLauncher<String[]> attachmentPicker = registerForActivityResult(
                new ActivityResultContracts.OpenDocument(),
                uri -> {
                    attachmentUri = uri;
                    if (uri != null) {
                        try {
                            getContentResolver().takePersistableUriPermission(
                                    uri,
                                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                            );
                        } catch (SecurityException ignored) {
                            // The one-time URI grant can still be used by the composer.
                        }
                        tvAttach.setText(R.string.support_attachment_added);
                    }
                }
        );

        ImageButton btnBack = findViewById(R.id.btnBack);
        etSubject = findViewById(R.id.etSubject);
        etMessage = findViewById(R.id.etMessage);
        spPriority = findViewById(R.id.spPriority);
        tvAttach = findViewById(R.id.tvAttach);
        Button btnSubmit = findViewById(R.id.btnSubmit);
        Button btnCancel = findViewById(R.id.btnCancel);

        if (savedInstanceState != null) {
            attachmentUri = BundleCompat.getParcelable(
                    savedInstanceState,
                    STATE_ATTACHMENT_URI,
                    Uri.class
            );
            if (attachmentUri != null) {
                tvAttach.setText(R.string.support_attachment_added);
            }
        }

        btnBack.setOnClickListener(v -> finish());
        btnCancel.setOnClickListener(v -> finish());
        tvAttach.setOnClickListener(v -> attachmentPicker.launch(new String[]{"*/*"}));
        btnSubmit.setOnClickListener(v -> openEmailComposer());
    }

    private void openEmailComposer() {
        String subject = etSubject.getText().toString().trim();
        String message = etMessage.getText().toString().trim();
        if (subject.isEmpty() || message.isEmpty()) {
            Toast.makeText(
                    this,
                    R.string.support_fields_required,
                    Toast.LENGTH_SHORT
            ).show();
            return;
        }

        String priority = spPriority.getSelectedItem().toString();
        String recipient = getString(R.string.support_email_address);
        String emailSubject = getString(
                R.string.support_email_subject,
                getString(R.string.app_name),
                priority,
                subject
        );
        String emailBody = getString(
                R.string.support_email_body,
                message,
                getString(R.string.app_name),
                appVersionName(),
                Build.VERSION.RELEASE,
                Build.VERSION.SDK_INT,
                safeDeviceName()
        );

        Uri mailtoUri = Uri.parse(
                "mailto:" + Uri.encode(recipient)
                        + "?subject=" + Uri.encode(emailSubject)
                        + "&body=" + Uri.encode(emailBody)
        );
        Intent emailIntent = new Intent(Intent.ACTION_SENDTO, mailtoUri);
        emailIntent.putExtra(Intent.EXTRA_EMAIL, new String[]{recipient});
        emailIntent.putExtra(Intent.EXTRA_SUBJECT, emailSubject);
        emailIntent.putExtra(Intent.EXTRA_TEXT, emailBody);
        if (attachmentUri != null) {
            emailIntent.putExtra(Intent.EXTRA_STREAM, attachmentUri);
            emailIntent.setClipData(
                    ClipData.newUri(
                            getContentResolver(),
                            getString(R.string.support_attachment_added),
                            attachmentUri
                    )
            );
            emailIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }

        if (emailIntent.resolveActivity(getPackageManager()) == null) {
            Toast.makeText(
                    this,
                    R.string.support_no_email_app,
                    Toast.LENGTH_LONG
            ).show();
            return;
        }

        try {
            startActivity(Intent.createChooser(
                    emailIntent,
                    getString(R.string.support_email_chooser_title)
            ));
        } catch (ActivityNotFoundException exception) {
            Toast.makeText(
                    this,
                    R.string.support_no_email_app,
                    Toast.LENGTH_LONG
            )
                    .show();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (attachmentUri != null) {
            outState.putParcelable(STATE_ATTACHMENT_URI, attachmentUri);
        }
    }

    private String safeDeviceName() {
        String manufacturer = Build.MANUFACTURER == null
                ? ""
                : Build.MANUFACTURER.trim();
        String model = Build.MODEL == null ? "" : Build.MODEL.trim();
        String combined = (manufacturer + " " + model).trim();
        return combined.isEmpty()
                ? getString(R.string.support_unknown_device)
                : combined;
    }

    // The legacy int-flags overload is the only compatible API below Android 13 and is reached
    // only behind the SDK check; Android 13+ uses PackageInfoFlags.
    @SuppressWarnings("deprecation")
    private String appVersionName() {
        try {
            PackageInfo packageInfo;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageInfo = getPackageManager().getPackageInfo(
                        getPackageName(),
                        PackageManager.PackageInfoFlags.of(0L)
                );
            } else {
                packageInfo = getPackageManager().getPackageInfo(
                        getPackageName(),
                        0
                );
            }
            return packageInfo.versionName == null
                    ? getString(R.string.support_unknown_version)
                    : packageInfo.versionName;
        } catch (PackageManager.NameNotFoundException exception) {
            return getString(R.string.support_unknown_version);
        }
    }
}
