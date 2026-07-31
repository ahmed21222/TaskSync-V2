package com.example.tasksyncprojectmanagementapp;

import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.example.tasksyncprojectmanagementapp.data.repository.AuthError;
import com.example.tasksyncprojectmanagementapp.data.repository.AuthRepository;
import com.example.tasksyncprojectmanagementapp.util.AppExecutors;

public class LoginGatewayActivity extends AppCompatActivity {

    Button btnLogin;
    Button btnCreateAccount;
    private SessionManager sessionManager;
    private AuthRepository authRepository;
    private AppExecutors.Cancellation restoreRequest;
    private boolean routing;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        setContentView(R.layout.activity_login_gateway);

        sessionManager = new SessionManager(this);
        authRepository = AuthRepository.getInstance(this);
        btnLogin = findViewById(R.id.btnLogin);
        btnCreateAccount = findViewById(R.id.btnCreateAccount);

        btnLogin.setOnClickListener(v -> {
            Intent intent = new Intent(LoginGatewayActivity.this, LoginActivity.class);
            startActivity(intent);
        });

        btnCreateAccount.setOnClickListener(v -> {
            Intent intent = new Intent(LoginGatewayActivity.this, RegisterActivity.class);
            startActivity(intent);
        });

    }

    private void setRouting(boolean routing) {
        this.routing = routing;
        btnLogin.setEnabled(!routing);
        btnCreateAccount.setEnabled(!routing);
    }

    private void attemptSessionRestore() {
        if (routing) {
            return;
        }
        if (!authRepository.isSignedIn()) {
            if (sessionManager.isLoggedIn()
                    || sessionManager.isAccountSetupPending()) {
                authRepository.logout();
            }
            return;
        }
        setRouting(true);
        restoreRequest = authRepository.restoreSession(
                new AuthRepository.Callback<Integer>() {
                    @Override
                    public void onSuccess(Integer localUserId) {
                        openProjectList();
                    }

                    @Override
                    public void onFailure(AuthError error) {
                        setRouting(false);
                        Toast.makeText(
                                LoginGatewayActivity.this,
                                error.messageResource(),
                                Toast.LENGTH_LONG
                        ).show();
                    }
                }
        );
    }

    private void openProjectList() {
        Intent intent = new Intent(this, ProjectListActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(intent);
        finish();
    }

    @Override
    protected void onStart() {
        super.onStart();
        attemptSessionRestore();
    }

    @Override
    protected void onDestroy() {
        if (restoreRequest != null) {
            restoreRequest.cancel();
        }
        super.onDestroy();
    }
}
