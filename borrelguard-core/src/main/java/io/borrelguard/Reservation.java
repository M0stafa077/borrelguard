package io.borrelguard;

import io.borrelguard.limit.Resource;
import io.borrelguard.usage.Usage;

/**
 * A part of the quota that is set aside for running work.
 *
 * <p>You need this class only when {@link QuotaManager#protect} doesn't fit, for example because the
 * work ends in another method:
 *
 * <pre>{@code
 * try (Reservation reservation = manager.reserve("video-render", userId, Usage.of(10, MINUTE))) {
 *     Video video = render();
 *     reservation.commit(Usage.of(video.length()));
 * }   // without a commit, closing gives everything back
 * }</pre>
 *
 * <p>If the work ends in another process, send the {@link #id()} there and call
 * {@link QuotaManager#resume}.
 */
public final class Reservation implements AutoCloseable {

    private final LimitEngine engine;
    private final Resource resource;
    private final String consumer;
    private final String id;
    private final boolean counted;
    private volatile boolean finished;

    Reservation(LimitEngine engine, Resource resource, String consumer, String id, boolean counted) {
        this.engine = engine;
        this.resource = resource;
        this.consumer = consumer;
        this.id = id;
        this.counted = counted;
    }

    /** Identifies this reservation for one consumer. */
    public String id() {
        return id;
    }

    public String consumer() {
        return consumer;
    }

    /** The name of the resource. */
    public String resource() {
        return resource.name();
    }

    /** The work is done, and the estimate was right. */
    public void commit() {
        finishWithCommit(null);
    }

    /**
     * The work is done. Replaces the estimate with the real usage, also when that is above the limit.
     *
     * <p>Only the first commit counts. If it throws, you can call it again.
     */
    public void commit(Usage actual) {
        resource.requireCompleteUsage(actual);
        finishWithCommit(actual);
    }

    /** The work didn't happen. Gives everything back, except for the rate limit. */
    public void release() {
        finished = true;
        if (counted) {
            engine.release(this);
        }
    }

    /** Releases the reservation, unless it was committed or released before. */
    @Override
    public void close() {
        if (!finished) {
            release();
        }
    }

    Resource definition() {
        return resource;
    }

    private void finishWithCommit(Usage actual) {
        finished = true;
        if (counted) {
            engine.commit(this, actual);
        }
    }
}
