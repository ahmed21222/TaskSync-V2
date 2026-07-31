package com.example.tasksyncprojectmanagementapp;

import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.appcompat.widget.SwitchCompat;
import androidx.core.os.LocaleListCompat;

import com.example.tasksyncprojectmanagementapp.data.repository.AuthError;
import com.example.tasksyncprojectmanagementapp.data.repository.AuthRepository;
import com.example.tasksyncprojectmanagementapp.util.AppExecutors;

public class ProfileActivity extends AppCompatActivity {

    private TextView tvProfileName, tvProfileUsername;
    private TextView tvThemeValue, tvLanguageValue;
    private Button btnEditProfile;
    private ImageButton btnBack;
    private SwitchCompat swDarkMode, swArabic;
    private SessionManager sessionManager;
    private AuthRepository authRepository;
    private AppExecutors.Cancellation profileRequest;
    private int userId;
    private boolean profileLoadInProgress;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_profile);

        sessionManager = new SessionManager(this);
        authRepository = AuthRepository.getInstance(this);
        userId = sessionManager.getUserId();

        btnBack = findViewById(R.id.btnBack);
        tvProfileName = findViewById(R.id.tvProfileName);
        tvProfileUsername = findViewById(R.id.tvProfileUsername);
        tvThemeValue = findViewById(R.id.tvThemeValue);
        tvLanguageValue = findViewById(R.id.tvLanguageValue);
        btnEditProfile = findViewById(R.id.btnEditProfile);
        swDarkMode = findViewById(R.id.swDarkMode);
        swArabic = findViewById(R.id.swArabic);

        setupAppearanceControls();

        btnBack.setOnClickListener(v -> finish());

        btnEditProfile.setOnClickListener(v -> {
            startActivity(new Intent(this, EditProfileActivity.class));
        });

        findViewById(R.id.itemNotification).setOnClickListener(v -> {
            startActivity(new Intent(this, NotificationsActivity.class));
        });

        findViewById(R.id.itemChangePassword).setOnClickListener(v -> {
            startActivity(new Intent(this, ChangePasswordActivity.class));
        });

        findViewById(R.id.itemAbout).setOnClickListener(v -> {
            startActivity(new Intent(this, AboutActivity.class));
        });

        findViewById(R.id.itemContact).setOnClickListener(v -> {
            startActivity(new Intent(this, ContactSupportActivity.class));
        });

        findViewById(R.id.itemLogout).setOnClickListener(v -> {
            authRepository.logout();
            Intent intent = new Intent(this, LoginActivity.class);
            intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            startActivity(intent);
            finish();
        });
    }

    private void setupAppearanceControls() {
        swDarkMode.setChecked(sessionManager.isDarkModeEnabled());
        swArabic.setChecked("ar".equals(sessionManager.getLanguage()));
        updateAppearanceLabels();

        findViewById(R.id.itemTheme).setOnClickListener(v -> swDarkMode.toggle());
        findViewById(R.id.itemLanguage).setOnClickListener(v -> swArabic.toggle());

        swDarkMode.setOnCheckedChangeListener((buttonView, isChecked) -> {
            sessionManager.setDarkModeEnabled(isChecked);
            updateAppearanceLabels();
            AppearanceMode.apply(this, isChecked);
        });

        swArabic.setOnCheckedChangeListener((buttonView, isChecked) -> {
            String language = isChecked ? "ar" : "en";
            sessionManager.setLanguage(language);
            updateAppearanceLabels();
            AppCompatDelegate.setApplicationLocales(
                    LocaleListCompat.forLanguageTags(language)
            );
        });
    }

    private void updateAppearanceLabels() {
        tvThemeValue.setText(swDarkMode.isChecked()
                ? R.string.theme_value_dark
                : R.string.theme_value_light);
        tvLanguageValue.setText(swArabic.isChecked()
                ? R.string.language_value_arabic
                : R.string.language_value_english);
    }

    private void loadUserData() {
        if (profileLoadInProgress) {
            return;
        }
        profileLoadInProgress = true;
        profileRequest = authRepository.loadLocalProfile(
                userId,
                new AuthRepository.Callback<User>() {
                    @Override
                    public void onSuccess(User user) {
                        profileLoadInProgress = false;
                        String username = user.getUsername() == null
                                || user.getUsername().trim().isEmpty()
                                ? getString(R.string.profile_default_username)
                                : user.getUsername().trim();
                        tvProfileName.setText(user.getFullName());
                        tvProfileUsername.setText(
                                getString(R.string.profile_username_format, username)
                        );
                    }

                    @Override
                    public void onFailure(AuthError error) {
                        profileLoadInProgress = false;
                        Toast.makeText(
                                ProfileActivity.this,
                                error.messageResource(),
                                Toast.LENGTH_LONG
                        ).show();
                    }
                }
        );
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadUserData();
    }

    @Override
    protected void onDestroy() {
        if (profileRequest != null) {
            profileRequest.cancel();
        }
        super.onDestroy();
    }
}
