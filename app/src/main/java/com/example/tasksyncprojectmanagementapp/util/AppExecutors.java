package com.example.tasksyncprojectmanagementapp.util;

import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Process-safe executors. No Activity, Fragment, View, or short-lived Context is retained.
 */
public final class AppExecutors {

    public interface Cancellation {
        void cancel();
        boolean isCancelled();
    }

    private static volatile AppExecutors instance;

    private final ExecutorService diskIo;
    private final Handler mainHandler;

    private AppExecutors() {
        diskIo = Executors.newFixedThreadPool(2, new NamedThreadFactory());
        mainHandler = new Handler(Looper.getMainLooper());
    }

    public static AppExecutors getInstance() {
        AppExecutors local = instance;
        if (local == null) {
            synchronized (AppExecutors.class) {
                local = instance;
                if (local == null) {
                    local = new AppExecutors();
                    instance = local;
                }
            }
        }
        return local;
    }

    public Cancellation executeDisk(Runnable operation) {
        if (operation == null) {
            throw new IllegalArgumentException("operation is required");
        }
        CancellableTask task = new CancellableTask(operation);
        diskIo.execute(task);
        return task;
    }

    public void postToMain(Runnable operation) {
        if (operation == null) {
            throw new IllegalArgumentException("operation is required");
        }
        mainHandler.post(operation);
    }

    private static final class CancellableTask implements Runnable, Cancellation {
        private final Runnable delegate;
        private final AtomicBoolean cancelled = new AtomicBoolean();

        CancellableTask(Runnable delegate) {
            this.delegate = delegate;
        }

        @Override
        public void run() {
            if (!cancelled.get()) {
                delegate.run();
            }
        }

        @Override
        public void cancel() {
            cancelled.set(true);
        }

        @Override
        public boolean isCancelled() {
            return cancelled.get();
        }
    }

    private static final class NamedThreadFactory implements ThreadFactory {
        private final AtomicInteger sequence = new AtomicInteger();

        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(
                    runnable,
                    "tasksync-local-" + sequence.incrementAndGet()
            );
            thread.setPriority(Thread.NORM_PRIORITY - 1);
            return thread;
        }
    }
}
