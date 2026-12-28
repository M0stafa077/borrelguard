package io.borrelguard;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

final class BackgroundCleanup implements AutoCloseable {

    private static final Logger LOG = System.getLogger(QuotaManager.class.getName());

    private final ScheduledExecutorService scheduler;

    BackgroundCleanup(Runnable cleanup, Duration interval) {
        scheduler = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "borrelguard-cleanup");
            thread.setDaemon(true);
            return thread;
        });
        long millis = interval.toMillis();
        scheduler.scheduleWithFixedDelay(() -> runSafely(cleanup), millis, millis, TimeUnit.MILLISECONDS);
    }

    @Override
    public void close() {
        scheduler.shutdownNow();
    }

    private static void runSafely(Runnable cleanup) {
        try {
            cleanup.run();
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "The borrelguard cleanup failed. It will run again later.", e);
        }
    }
}
