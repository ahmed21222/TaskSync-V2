package com.example.tasksyncprojectmanagementapp;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;

import androidx.appcompat.app.AppCompatActivity;
import androidx.cardview.widget.CardView;
import androidx.core.splashscreen.SplashScreen;

import com.example.tasksyncprojectmanagementapp.data.repository.AuthRepository;
import com.example.tasksyncprojectmanagementapp.util.TaskSyncAnimations;

public class MainActivity extends AppCompatActivity {

    CardView btnStart;
    private Animator splashExitAnimator;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        SplashScreen splashScreen = SplashScreen.installSplashScreen(this);
        super.onCreate(savedInstanceState);
        splashScreen.setOnExitAnimationListener(provider -> {
            View icon = provider.getIconView();
            if (!TaskSyncAnimations.areAnimationsEnabled(this)) {
                provider.remove();
                return;
            }
            icon.setAlpha(0f);
            icon.setScaleX(0.85f);
            icon.setScaleY(0.85f);
            AnimatorSet entrance = new AnimatorSet();
            entrance.playTogether(
                    ObjectAnimator.ofFloat(icon, View.ALPHA, 0f, 1f),
                    ObjectAnimator.ofFloat(icon, View.SCALE_X, 0.85f, 1f),
                    ObjectAnimator.ofFloat(icon, View.SCALE_Y, 0.85f, 1f)
            );
            entrance.setDuration(800L);
            entrance.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    provider.remove();
                    splashExitAnimator = null;
                }

                @Override
                public void onAnimationCancel(Animator animation) {
                    provider.remove();
                }
            });
            splashExitAnimator = entrance;
            entrance.start();
        });

        SessionManager sessionManager = new SessionManager(this);
        AuthRepository authRepository = AuthRepository.getInstance(this);
        if (!sessionManager.isFirstLaunch() || authRepository.isSignedIn()) {
            startActivity(new Intent(this, LoginGatewayActivity.class));
            finish();
            return;
        }

        setContentView(R.layout.activity_main);

        btnStart = findViewById(R.id.btnStart);
        TaskSyncAnimations.applyPressAnimation(btnStart);

        btnStart.setOnClickListener(v -> {
            sessionManager.markFirstLaunchComplete();
            Intent intent = new Intent(MainActivity.this, LoginGatewayActivity.class);
            startActivity(intent);
            finish();
        });
    }

    @Override
    protected void onDestroy() {
        if (splashExitAnimator != null) {
            splashExitAnimator.cancel();
            splashExitAnimator = null;
        }
        super.onDestroy();
    }
}
