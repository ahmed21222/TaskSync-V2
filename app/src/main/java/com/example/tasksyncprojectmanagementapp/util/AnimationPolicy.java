package com.example.tasksyncprojectmanagementapp.util;

public final class AnimationPolicy {

    private AnimationPolicy() {
    }

    public static boolean shouldShowEmptyState(int itemCount) {
        return itemCount <= 0;
    }

    public static boolean shouldShowSuccess(
            boolean operationSucceeded,
            boolean animationAlreadyShowing
    ) {
        return operationSucceeded && !animationAlreadyShowing;
    }

    public static boolean canHandleAnimatedClick(
            boolean viewEnabled,
            boolean animationRunning
    ) {
        return viewEnabled && !animationRunning;
    }
}
