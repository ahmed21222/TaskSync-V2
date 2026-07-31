package com.example.tasksyncprojectmanagementapp.util;

import android.annotation.SuppressLint;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.provider.Settings;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DefaultItemAnimator;
import androidx.recyclerview.widget.RecyclerView;

import com.airbnb.lottie.LottieAnimationView;
import com.google.android.material.button.MaterialButton;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

public final class TaskSyncAnimations {

    private static final long PRESS_DURATION_MS = 80L;
    private static final long ITEM_DURATION_MS = 320L;
    private static final long ICON_ROTATION_DURATION_MS = 280L;
    private static final float PRESSED_SCALE = 0.97f;

    private TaskSyncAnimations() {
    }

    public static boolean areAnimationsEnabled(@NonNull Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            return ValueAnimator.areAnimatorsEnabled();
        }
        try {
            return Settings.Global.getFloat(
                    context.getContentResolver(),
                    Settings.Global.ANIMATOR_DURATION_SCALE,
                    1f
            ) > 0f;
        } catch (RuntimeException exception) {
            return true;
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    public static void applyPressAnimation(@NonNull View view) {
        view.setOnTouchListener((pressedView, event) -> {
            if (!pressedView.isEnabled()
                    || !areAnimationsEnabled(pressedView.getContext())) {
                pressedView.setScaleX(1f);
                pressedView.setScaleY(1f);
                return false;
            }
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                animateScale(pressedView, PRESSED_SCALE);
            } else if (event.getActionMasked() == MotionEvent.ACTION_UP
                    || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                animateScale(pressedView, 1f);
            }
            return false;
        });
    }

    public static void configureRecyclerView(@NonNull RecyclerView recyclerView) {
        DefaultItemAnimator itemAnimator = new DefaultItemAnimator();
        itemAnimator.setAddDuration(ITEM_DURATION_MS);
        itemAnimator.setChangeDuration(ITEM_DURATION_MS);
        itemAnimator.setMoveDuration(ITEM_DURATION_MS);
        itemAnimator.setRemoveDuration(250L);
        itemAnimator.setSupportsChangeAnimations(false);
        recyclerView.setItemAnimator(itemAnimator);

        Set<View> animatedViews = Collections.newSetFromMap(new WeakHashMap<>());
        Map<View, Animator> activeAnimations = new WeakHashMap<>();
        recyclerView.addOnChildAttachStateChangeListener(
                new RecyclerView.OnChildAttachStateChangeListener() {
                    @Override
                    public void onChildViewAttachedToWindow(@NonNull View view) {
                        if (!animatedViews.add(view)
                                || !areAnimationsEnabled(view.getContext())) {
                            view.setAlpha(1f);
                            view.setTranslationY(0f);
                            return;
                        }
                        float offset = 12f * view.getResources()
                                .getDisplayMetrics().density;
                        view.setAlpha(0f);
                        view.setTranslationY(offset);
                        AnimatorSet entrance = new AnimatorSet();
                        entrance.playTogether(
                                ObjectAnimator.ofFloat(view, View.ALPHA, 0f, 1f),
                                ObjectAnimator.ofFloat(
                                        view,
                                        View.TRANSLATION_Y,
                                        offset,
                                        0f
                                )
                        );
                        entrance.setDuration(ITEM_DURATION_MS);
                        activeAnimations.put(view, entrance);
                        entrance.addListener(new AnimatorListenerAdapter() {
                            @Override
                            public void onAnimationEnd(@NonNull Animator animation) {
                                activeAnimations.remove(view);
                            }
                        });
                        entrance.start();
                    }

                    @Override
                    public void onChildViewDetachedFromWindow(@NonNull View view) {
                        Animator animation = activeAnimations.remove(view);
                        if (animation != null) {
                            animation.cancel();
                        }
                        view.setAlpha(1f);
                        view.setTranslationY(0f);
                    }
                }
        );
    }

    public static void playLottie(@NonNull LottieAnimationView animationView) {
        if (areAnimationsEnabled(animationView.getContext())) {
            if (!animationView.isAnimating()) {
                animationView.playAnimation();
            }
        } else {
            animationView.cancelAnimation();
            animationView.setProgress(1f);
        }
    }

    public static void stopLottie(@NonNull LottieAnimationView animationView) {
        animationView.cancelAnimation();
    }

    public static void animateButtonIconRotation(@NonNull MaterialButton button) {
        Drawable icon = button.getIcon();
        boolean animationRunning = !button.isEnabled();
        if (!AnimationPolicy.canHandleAnimatedClick(
                button.isEnabled(),
                animationRunning
        )) {
            return;
        }
        if (icon == null || !areAnimationsEnabled(button.getContext())) {
            button.setEnabled(true);
            return;
        }
        button.setEnabled(false);
        ObjectAnimator rotation = ObjectAnimator.ofInt(icon, "level", 0, 10000);
        rotation.setDuration(ICON_ROTATION_DURATION_MS);
        rotation.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(@NonNull Animator animation) {
                icon.setLevel(0);
                button.setEnabled(true);
            }
        });
        rotation.start();
    }

    private static void animateScale(View view, float scale) {
        view.animate()
                .scaleX(scale)
                .scaleY(scale)
                .setDuration(PRESS_DURATION_MS)
                .start();
    }
}
