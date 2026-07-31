package com.example.tasksyncprojectmanagementapp;

import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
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
import com.google.android.material.textfield.TextInputLayout;

public class LoginActivity extends AppCompatActivity {

    private ImageButton btnBack, btnTogglePass;
    private EditText etEmail, etPassword;
    private TextInputLayout emailLayout, passwordLayout;
    private Button btnLoginNow;
    private TextView tvForgot, tvSignUp;
    private AuthRepository authRepository;
    private AppExecutors.Cancellation loginRequest;
    private AppExecutors.Cancellation resetRequest;

    private boolean passVisible = false;
    private boolean submitting;
    private boolean resettingPassword;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_login);

        authRepository = AuthRepository.getInstance(this);

        btnBack = findViewById(R.id.btnBack);
        btnTogglePass = findViewById(R.id.btnTogglePass);
        etEmail = findViewById(R.id.etEmail);
        etPassword = findViewById(R.id.etPassword);
        emailLayout = findViewById(R.id.cardEmail);
        passwordLayout = findViewById(R.id.cardPassword);
        etPassword.setSaveEnabled(false);
        btnLoginNow = findViewById(R.id.btnLoginNow);
        tvForgot = findViewById(R.id.tvForgot);
        tvSignUp = findViewById(R.id.tvSignUp);

        etPassword.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        btnTogglePass.setImageResource(R.drawable.ic_eye_off);

        btnBack.setOnClickListener(v -> finish());

        btnTogglePass.setOnClickListener(v -> {
            passVisible = !passVisible;
            if (passVisible) {
                etPassword.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
                btnTogglePass.setImageResource(R.drawable.ic_visibility);
            } else {
                etPassword.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
                btnTogglePass.setImageResource(R.drawable.ic_eye_off);
            }
            etPassword.setSelection(etPassword.getText().length());
        });

        btnLoginNow.setOnClickListener(v -> {
            if (submitting) {
                return;
            }
            String email = etEmail.getText().toString().trim();
            char[] credential = copyCharacters(etPassword);
            clearFieldErrors();

            if (email.isEmpty() || credential.length == 0) {
                if (email.isEmpty()) {
                    emailLayout.setError(getString(R.string.validation_fill_all_fields));
                }
                if (credential.length == 0) {
                    passwordLayout.setError(getString(R.string.validation_fill_all_fields));
                }
                clear(credential);
                Toast.makeText(
                        this,
                        R.string.validation_fill_all_fields,
                        Toast.LENGTH_SHORT
                ).show();
                return;
            }
            if (!Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
                emailLayout.setError(getString(R.string.validation_invalid_email));
                clear(credential);
                Toast.makeText(
                        this,
                        R.string.validation_invalid_email,
                        Toast.LENGTH_SHORT
                ).show();
                return;
            }

            setLoading(true);
            loginRequest = authRepository.login(
                    email,
                    credential,
                    new AuthRepository.Callback<Integer>() {
                @Override
                public void onSuccess(Integer localUserId) {
                    setLoading(false);
                    Toast.makeText(
                            LoginActivity.this,
                            R.string.login_successful,
                            Toast.LENGTH_SHORT
                    ).show();
                    openProjectList();
                }

                @Override
                public void onFailure(AuthError error) {
                    setLoading(false);
                    Toast.makeText(
                            LoginActivity.this,
                            error.messageResource(),
                            Toast.LENGTH_LONG
                    ).show();
                }
            });
            etPassword.getText().clear();
        });

        tvForgot.setOnClickListener(v -> {
            if (resettingPassword) {
                return;
            }
            String email = etEmail.getText().toString().trim();
            if (email.isEmpty()) {
                Toast.makeText(
                        this,
                        R.string.enter_email_first,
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
            resettingPassword = true;
            tvForgot.setEnabled(false);
            resetRequest = authRepository.sendPasswordReset(
                    email,
                    new AuthRepository.Callback<Void>() {
                        @Override
                        public void onSuccess(Void ignored) {
                            resettingPassword = false;
                            tvForgot.setEnabled(true);
                            Toast.makeText(
                                    LoginActivity.this,
                                    R.string.password_reset_sent,
                                    Toast.LENGTH_LONG
                            ).show();
                        }

                        @Override
                        public void onFailure(AuthError error) {
                            resettingPassword = false;
                            tvForgot.setEnabled(true);
                            Toast.makeText(
                                    LoginActivity.this,
                                    error.messageResource(),
                                    Toast.LENGTH_LONG
                            ).show();
                        }
                    }
            );
        });

        tvSignUp.setOnClickListener(v -> {
            Intent intent = new Intent(LoginActivity.this, RegisterActivity.class);
            startActivity(intent);
        });
    }

    private void clearFieldErrors() {
        emailLayout.setError(null);
        passwordLayout.setError(null);
    }

    private void setLoading(boolean loading) {
        submitting = loading;
        btnLoginNow.setEnabled(!loading);
        btnLoginNow.setText(loading ? R.string.logging_in : R.string.log_in);
    }

    private void openProjectList() {
        Intent intent = new Intent(LoginActivity.this, ProjectListActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(intent);
        finish();
    }

    private static char[] copyCharacters(EditText editText) {
        CharSequence value = editText.getText();
        char[] copy = new char[value.length()];
        for (int index = 0; index < value.length(); index++) {
            copy[index] = value.charAt(index);
        }
        return copy;
    }

    private static void clear(char[] credential) {
        java.util.Arrays.fill(credential, '\0');
    }

    @Override
    protected void onDestroy() {
        if (loginRequest != null) {
            loginRequest.cancel();
        }
        if (resetRequest != null) {
            resetRequest.cancel();
        }
        super.onDestroy();
    }
}
