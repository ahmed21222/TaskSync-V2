package com.example.tasksyncprojectmanagementapp;

import android.os.Bundle;
import android.text.InputType;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.example.tasksyncprojectmanagementapp.data.repository.AuthError;
import com.example.tasksyncprojectmanagementapp.data.repository.AuthRepository;
import com.example.tasksyncprojectmanagementapp.util.AppExecutors;

public class ChangePasswordActivity extends AppCompatActivity {

    private static final int MINIMUM_PASSWORD_LENGTH = 8;

    private EditText etCurrentPassword, etNewPassword;
    private ImageButton btnToggleCurrent, btnToggleNew;
    private Button btnDone;
    private AuthRepository authRepository;
    private AppExecutors.Cancellation passwordRequest;
    private AppExecutors.Cancellation resetRequest;
    private int userId;
    private boolean submitting;
    private boolean resettingPassword;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_change_password);

        authRepository = AuthRepository.getInstance(this);
        userId = new SessionManager(this).getUserId();

        etCurrentPassword = findViewById(R.id.etCurrentPassword);
        etNewPassword = findViewById(R.id.etNewPassword);
        etCurrentPassword.setSaveEnabled(false);
        etNewPassword.setSaveEnabled(false);
        btnToggleCurrent = findViewById(R.id.btnToggleCurrent);
        btnToggleNew = findViewById(R.id.btnToggleNew);
        btnDone = findViewById(R.id.btnDone);

        setupPasswordToggle(etCurrentPassword, btnToggleCurrent);
        setupPasswordToggle(etNewPassword, btnToggleNew);

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());

        btnDone.setOnClickListener(v -> {
            if (submitting) {
                return;
            }
            char[] currentPass = copyCharacters(etCurrentPassword);
            char[] newPass = copyCharacters(etNewPassword);

            if (currentPass.length == 0 || newPass.length == 0) {
                clear(currentPass, newPass);
                Toast.makeText(
                        this,
                        R.string.validation_fill_all_fields,
                        Toast.LENGTH_SHORT
                ).show();
                return;
            }

            if (newPass.length < MINIMUM_PASSWORD_LENGTH) {
                clear(currentPass, newPass);
                Toast.makeText(
                        this,
                        R.string.validation_password_min_length,
                        Toast.LENGTH_SHORT
                ).show();
                return;
            }

            setLoading(true);
            passwordRequest = authRepository.changePassword(
                    userId,
                    currentPass,
                    newPass,
                    new AuthRepository.Callback<Void>() {
                        @Override
                        public void onSuccess(Void ignored) {
                            setLoading(false);
                            Toast.makeText(
                                    ChangePasswordActivity.this,
                                    R.string.password_updated_successfully,
                                    Toast.LENGTH_SHORT
                            ).show();
                            finish();
                        }

                        @Override
                        public void onFailure(AuthError error) {
                            setLoading(false);
                            Toast.makeText(
                                    ChangePasswordActivity.this,
                                    error.messageResource(),
                                    Toast.LENGTH_LONG
                            ).show();
                        }
                    }
            );
            etCurrentPassword.getText().clear();
            etNewPassword.getText().clear();
        });

        TextView forgotPassword = findViewById(R.id.tvForget);
        forgotPassword.setOnClickListener(v -> {
            if (resettingPassword) {
                return;
            }
            String email = new SessionManager(this).getUserEmail();
            if (email == null || email.trim().isEmpty()) {
                Toast.makeText(
                        this,
                        R.string.auth_error_authentication_required,
                        Toast.LENGTH_SHORT
                ).show();
                return;
            }
            resettingPassword = true;
            forgotPassword.setEnabled(false);
            resetRequest = authRepository.sendPasswordReset(
                    email,
                    new AuthRepository.Callback<Void>() {
                        @Override
                        public void onSuccess(Void ignored) {
                            resettingPassword = false;
                            forgotPassword.setEnabled(true);
                            Toast.makeText(
                                    ChangePasswordActivity.this,
                                    R.string.password_reset_sent,
                                    Toast.LENGTH_LONG
                            ).show();
                        }

                        @Override
                        public void onFailure(AuthError error) {
                            resettingPassword = false;
                            forgotPassword.setEnabled(true);
                            Toast.makeText(
                                    ChangePasswordActivity.this,
                                    error.messageResource(),
                                    Toast.LENGTH_LONG
                            ).show();
                        }
                    }
            );
        });
    }

    private void setLoading(boolean loading) {
        submitting = loading;
        btnDone.setEnabled(!loading);
        btnDone.setText(loading ? R.string.updating : R.string.done);
    }

    private void setupPasswordToggle(EditText editText, ImageButton toggleButton) {
        toggleButton.setOnClickListener(v -> {
            if (editText.getInputType() == (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD)) {
                editText.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
                toggleButton.setImageResource(R.drawable.ic_visibility);
            } else {
                editText.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
                toggleButton.setImageResource(R.drawable.ic_eye_off);
            }
            editText.setSelection(editText.length());
        });
    }

    private static char[] copyCharacters(EditText editText) {
        CharSequence value = editText.getText();
        char[] copy = new char[value.length()];
        for (int index = 0; index < value.length(); index++) {
            copy[index] = value.charAt(index);
        }
        return copy;
    }

    private static void clear(char[]... credentials) {
        for (char[] credential : credentials) {
            if (credential != null) {
                java.util.Arrays.fill(credential, '\0');
            }
        }
    }

    @Override
    protected void onDestroy() {
        if (passwordRequest != null) {
            passwordRequest.cancel();
        }
        if (resetRequest != null) {
            resetRequest.cancel();
        }
        super.onDestroy();
    }
}
