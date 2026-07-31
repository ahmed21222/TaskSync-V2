package com.example.tasksyncprojectmanagementapp.data.repository;

import com.example.tasksyncprojectmanagementapp.util.AppExecutors;

import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;

abstract class LocalRepositorySupport {

    private final AppExecutors executors = AppExecutors.getInstance();
    private final Object lifecycleLock = new Object();
    private int activeOperations;
    private boolean closed;
    private Runnable deferredClose;

    final <T> AppExecutors.Cancellation runAsync(
            Callable<T> operation,
            RepositoryCallback<T> callback
    ) {
        if (operation == null || callback == null) {
            throw new IllegalArgumentException("operation and callback are required");
        }
        AtomicBoolean cancelled = new AtomicBoolean();
        synchronized (lifecycleLock) {
            if (closed) {
                cancelled.set(true);
                executors.postToMain(callback::onError);
                return cancelledCancellation(cancelled);
            }
            activeOperations++;
        }
        executors.executeDisk(() -> {
            try {
                T value = operation.call();
                executors.postToMain(() -> {
                    if (!cancelled.get() && !isClosed()) {
                        callback.onSuccess(value);
                    }
                });
            } catch (Exception exception) {
                executors.postToMain(() -> {
                    if (!cancelled.get() && !isClosed()) {
                        callback.onError();
                    }
                });
            } finally {
                finishOperation();
            }
        });
        return cancelledCancellation(cancelled);
    }

    /**
     * Stops future work immediately and closes the backing resource only after
     * operations which already entered the disk executor have completed.
     */
    final void closeWhenIdle(Runnable closeAction) {
        if (closeAction == null) {
            throw new IllegalArgumentException("closeAction is required");
        }
        Runnable action = null;
        synchronized (lifecycleLock) {
            if (closed) {
                return;
            }
            closed = true;
            if (activeOperations == 0) {
                action = closeAction;
            } else {
                deferredClose = closeAction;
            }
        }
        if (action != null) {
            action.run();
        }
    }

    private boolean isClosed() {
        synchronized (lifecycleLock) {
            return closed;
        }
    }

    private void finishOperation() {
        Runnable action = null;
        synchronized (lifecycleLock) {
            activeOperations--;
            if (activeOperations == 0 && deferredClose != null) {
                action = deferredClose;
                deferredClose = null;
            }
        }
        if (action != null) {
            action.run();
        }
    }

    private static AppExecutors.Cancellation cancelledCancellation(
            AtomicBoolean cancelled
    ) {
        return new AppExecutors.Cancellation() {
            @Override
            public void cancel() {
                cancelled.set(true);
            }

            @Override
            public boolean isCancelled() {
                return cancelled.get();
            }
        };
    }
}
