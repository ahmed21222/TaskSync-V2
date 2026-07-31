package com.example.tasksyncprojectmanagementapp;

import android.os.Bundle;
import android.util.Patterns;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.example.tasksyncprojectmanagementapp.data.repository.AuthError;
import com.example.tasksyncprojectmanagementapp.data.repository.AuthRepository;
import com.example.tasksyncprojectmanagementapp.util.AppExecutors;

public class EditProfileActivity extends AppCompatActivity {

    private EditText etFullName, etPhone, etUsername, etEmail;
    private TextView tvProfileName, tvProfileUsernameTop;
    private Button btnSave;
    private ImageButton btnBack;
    private AuthRepository authRepository;
    private AppExecutors.Cancellation loadRequest;
    private AppExecutors.Cancellation saveRequest;
    private int userId;
    private boolean submitting;
    private boolean restoreFormValues;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_edit_profile);

        authRepository = AuthRepository.getInstance(this);
        userId = new SessionManager(this).getUserId();
        restoreFormValues = savedInstanceState != null;

        btnBack = findViewById(R.id.btnBack);
        tvProfileName = findViewById(R.id.tvProfileName);
        tvProfileUsernameTop = findViewById(R.id.tvProfileUsernameTop);
        etFullName = findViewById(R.id.etProfileFullName);
        etPhone = findViewById(R.id.etProfilePhone);
        etEmail = findViewById(R.id.etProfileEmail);
        etUsername = findViewById(R.id.etProfileUsername);
        btnSave = findViewById(R.id.btnProfileSave);
        etEmail.setEnabled(false);

        setLoading(true);
        loadUserData();

        btnBack.setOnClickListener(v -> finish());

        btnSave.setOnClickListener(v -> {
            if (submitting) {
                return;
            }
            String name = etFullName.getText().toString().trim();
            String email = etEmail.getText().toString().trim();
            String phone = etPhone.getText().toString().trim();
            String username = etUsername.getText().toString().trim();

            if (name.isEmpty() || username.isEmpty() || email.isEmpty()) {
                Toast.makeText(
                        this,
                        R.string.validation_profile_required_fields,
                        Toast.LENGTH_SHORT
                ).show();
                return;
            }
            if (!Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
                Toast.makeText(
                        this,
                        R.string.validation_invalid_email,
                        Toast.LENGTH_SHORT
                ).show();
                return;
            }
            if (name.length() > 120 || phone.length() > 32 || username.length() > 64) {
                Toast.makeText(
                        this,
                        R.string.validation_profile_field_too_long,
                        Toast.LENGTH_SHORT
                ).show();
                return;
            }

            setLoading(true);
            saveRequest = authRepository.updateProfile(
                    userId,
                    name,
                    phone,
                    username,
                    new AuthRepository.Callback<AuthRepository.ProfileSaveResult>() {
                        @Override
                        public void onSuccess(AuthRepository.ProfileSaveResult result) {
                            setLoading(false);
                            updateHeader(name, username);
                            CharSequence message = result.isSynced()
                                    ? getString(R.string.profile_updated_synced)
                                    : getString(
                                            R.string.profile_saved_cloud_pending,
                                            getString(
                                                    result.getPendingReason()
                                                            .messageResource()
                                            )
                                    );
                            Toast.makeText(
                                    EditProfileActivity.this,
                                    message,
                                    Toast.LENGTH_LONG
                            ).show();
                        }

                        @Override
                        public void onFailure(AuthError error) {
                            setLoading(false);
                            Toast.makeText(
                                    EditProfileActivity.this,
                                    error.messageResource(),
                                    Toast.LENGTH_LONG
                            ).show();
                        }
                    }
            );
        });
    }

    private void loadUserData() {
        loadRequest = authRepository.loadLocalProfile(
                userId,
                new AuthRepository.Callback<User>() {
                    @Override
                    public void onSuccess(User user) {
                        setLoading(false);
                        String username = valueOrFallback(
                                user.getUsername(),
                                getString(R.string.profile_default_username)
                        );
                        updateHeader(user.getFullName(), username);
                        if (!restoreFormValues) {
                            etFullName.setText(user.getFullName());
                            etPhone.setText(user.getPhone());
                            etEmail.setText(user.getEmail());
                            etUsername.setText(user.getUsername());
                        }
                    }

                    @Override
                    public void onFailure(AuthError error) {
                        setLoading(false);
                        btnSave.setEnabled(false);
                        Toast.makeText(
                                EditProfileActivity.this,
                                error.messageResource(),
                                Toast.LENGTH_LONG
                        ).show();
                    }
                }
        );
    }

    private void setLoading(boolean loading) {
        submitting = loading;
        btnSave.setEnabled(!loading);
        btnSave.setText(
                loading ? R.string.syncing_profile : R.string.save_changes
        );
    }

    private void updateHeader(String name, String username) {
        tvProfileName.setText(name);
        tvProfileUsernameTop.setText(
                getString(R.string.profile_username_format, username)
        );
    }

    private static String valueOrFallback(String value, String fallback) {
        return value == null || value.trim().isEmpty() ? fallback : value.trim();
    }

    @Override
    protected void onDestroy() {
        if (loadRequest != null) {
            loadRequest.cancel();
        }
        if (saveRequest != null) {
            saveRequest.cancel();
        }
        super.onDestroy();
    }
}
