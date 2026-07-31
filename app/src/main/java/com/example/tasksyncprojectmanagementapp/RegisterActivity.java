package com.example.tasksyncprojectmanagementapp;

import android.os.Bundle;
import android.util.Patterns;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.example.tasksyncprojectmanagementapp.data.repository.AuthError;
import com.example.tasksyncprojectmanagementapp.data.repository.AuthRepository;
import com.example.tasksyncprojectmanagementapp.util.AppExecutors;
import com.google.android.material.textfield.TextInputLayout;

public class RegisterActivity extends AppCompatActivity {

    private static final int MINIMUM_PASSWORD_LENGTH = 8;

    private ImageButton btnBack;
    private EditText etFullName, etEmail, etPassword, etConfirm;
    private TextInputLayout nameLayout, emailLayout, passwordLayout, confirmLayout;
    private Button btnCreate;
    private AuthRepository authRepository;
    private AppExecutors.Cancellation registrationRequest;
    private boolean submitting;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_register);

        authRepository = AuthRepository.getInstance(this);

        btnBack = findViewById(R.id.btnBack);
        etFullName = findViewById(R.id.etFullName);
        etEmail = findViewById(R.id.etEmail);
        etPassword = findViewById(R.id.etPassword);
        etConfirm = findViewById(R.id.etConfirm);
        nameLayout = findViewById(R.id.cardName);
        emailLayout = findViewById(R.id.cardEmail);
        passwordLayout = findViewById(R.id.cardPass);
        confirmLayout = findViewById(R.id.cardConfirm);
        etPassword.setSaveEnabled(false);
        etConfirm.setSaveEnabled(false);
        btnCreate = findViewById(R.id.btnCreate);

        btnBack.setOnClickListener(v -> finish());

        btnCreate.setOnClickListener(v -> {
            if (submitting) {
                return;
            }

            String name = etFullName.getText().toString().trim();
            String email = etEmail.getText().toString().trim();
            char[] password = copyCharacters(etPassword);
            char[] confirm = copyCharacters(etConfirm);
            clearFieldErrors();

            if (name.isEmpty() || email.isEmpty()
                    || password.length == 0 || confirm.length == 0) {
                setRequiredError(nameLayout, name.isEmpty());
                setRequiredError(emailLayout, email.isEmpty());
                setRequiredError(passwordLayout, password.length == 0);
                setRequiredError(confirmLayout, confirm.length == 0);
                clear(password, confirm);
                Toast.makeText(
                        this,
                        R.string.validation_fill_all_fields,
                        Toast.LENGTH_SHORT
                ).show();
                return;
            }

            if (!Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
                emailLayout.setError(getString(R.string.validation_invalid_email));
                clear(password, confirm);
                Toast.makeText(
                        this,
                        R.string.validation_invalid_email,
                        Toast.LENGTH_SHORT
                ).show();
                return;
            }

            if (password.length < MINIMUM_PASSWORD_LENGTH) {
                passwordLayout.setError(getString(R.string.validation_password_min_length));
                clear(password, confirm);
                Toast.makeText(
                        this,
                        R.string.validation_password_min_length,
                        Toast.LENGTH_SHORT
                ).show();
                return;
            }

            if (!java.util.Arrays.equals(password, confirm)) {
                confirmLayout.setError(getString(R.string.validation_passwords_mismatch));
                clear(password, confirm);
                Toast.makeText(
                        this,
                        R.string.validation_passwords_mismatch,
                        Toast.LENGTH_SHORT
                ).show();
                return;
            }
            clear(confirm);

            setLoading(true);
            registrationRequest = authRepository.register(
                    name,
                    email,
                    password,
                    new AuthRepository.Callback<Integer>() {
                        @Override
                        public void onSuccess(Integer localUserId) {
                            setLoading(false);
                            Toast.makeText(
                                    RegisterActivity.this,
                                    R.string.account_created_successfully,
                                    Toast.LENGTH_SHORT
                            ).show();
                            android.content.Intent intent = new android.content.Intent(
                                    RegisterActivity.this,
                                    ProjectListActivity.class
                            );
                            intent.setFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                                    | android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK);
                            startActivity(intent);
                            finish();
                        }

                        @Override
                        public void onFailure(AuthError error) {
                            setLoading(false);
                            Toast.makeText(
                                    RegisterActivity.this,
                                    error.messageResource(),
                                    Toast.LENGTH_LONG
                            ).show();
                        }
                    }
            );
            etPassword.getText().clear();
            etConfirm.getText().clear();
        });
    }

    private void clearFieldErrors() {
        nameLayout.setError(null);
        emailLayout.setError(null);
        passwordLayout.setError(null);
        confirmLayout.setError(null);
    }

    private void setRequiredError(TextInputLayout layout, boolean required) {
        if (required) {
            layout.setError(getString(R.string.validation_fill_all_fields));
        }
    }

    private void setLoading(boolean loading) {
        submitting = loading;
        btnCreate.setEnabled(!loading);
        btnCreate.setText(
                loading ? R.string.creating_account : R.string.create_account
        );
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
        if (registrationRequest != null) {
            registrationRequest.cancel();
        }
        super.onDestroy();
    }
}
