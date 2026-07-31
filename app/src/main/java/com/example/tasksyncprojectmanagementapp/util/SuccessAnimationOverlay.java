package com.example.tasksyncprojectmanagementapp.util;

import android.app.Activity;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.StringRes;

import com.airbnb.lottie.LottieAnimationView;
import com.example.tasksyncprojectmanagementapp.R;

import java.util.concurrent.atomic.AtomicBoolean;

public final class SuccessAnimationOverlay {

    private static final String OVERLAY_TAG = "tasksync_success_animation_overlay";
    private static final long DISPLAY_DURATION_MS = 1050L;

    private SuccessAnimationOverlay() {
    }

    public static void show(
            @NonNull Activity activity,
            @StringRes int message,
            @NonNull Runnable onFinished
    ) {
        if (activity.isFinishing() || activity.isDestroyed()) {
            onFinished.run();
            return;
        }

        ViewGroup content = activity.findViewById(android.R.id.content);
        boolean alreadyShowing = content.findViewWithTag(OVERLAY_TAG) != null;
        if (!AnimationPolicy.shouldShowSuccess(true, alreadyShowing)) {
            onFinished.run();
            return;
        }
        if (!TaskSyncAnimations.areAnimationsEnabled(activity)) {
            Toast.makeText(activity, message, Toast.LENGTH_SHORT).show();
            onFinished.run();
            return;
        }

        View overlay = LayoutInflater.from(activity)
                .inflate(R.layout.view_success_animation, content, false);
        overlay.setTag(OVERLAY_TAG);
        TextView messageView = overlay.findViewById(R.id.tvSuccessMessage);
        LottieAnimationView animationView = overlay.findViewById(R.id.successLottie);
        messageView.setText(message);

        FrameLayout.LayoutParams layoutParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
        );
        content.addView(overlay, layoutParams);

        AtomicBoolean completed = new AtomicBoolean(false);
        Runnable finishOnce = () -> {
            if (completed.compareAndSet(false, true)) {
                onFinished.run();
            }
        };
        Runnable dismiss = () -> {
            animationView.cancelAnimation();
            if (overlay.getParent() instanceof ViewGroup) {
                ((ViewGroup) overlay.getParent()).removeView(overlay);
            }
            finishOnce.run();
        };

        overlay.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(@NonNull View view) {
            }

            @Override
            public void onViewDetachedFromWindow(@NonNull View view) {
                overlay.removeCallbacks(dismiss);
                animationView.cancelAnimation();
                finishOnce.run();
            }
        });

        overlay.setAlpha(0f);
        overlay.setScaleX(0.92f);
        overlay.setScaleY(0.92f);
        overlay.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(160L)
                .start();
        animationView.playAnimation();
        overlay.postDelayed(dismiss, DISPLAY_DURATION_MS);
    }
}
