package io.borrelguard.exception;

import io.borrelguard.usage.LimitStatus;
import java.time.Duration;
import java.util.Optional;

/**
 * A request was refused, and the work did not start. Nothing was counted.
 *
 * <p>Catch this class to handle every kind of limit in the same way, for example with an HTTP status
 * 429. Catch a subclass to handle one kind differently.
 */
public abstract sealed class LimitExceededException extends BorrelguardException
        permits QuotaExceededException, RateLimitExceededException, ConcurrencyLimitExceededException {

    private final transient Refusal refusal;

    LimitExceededException(String message, Refusal refusal) {
        super(message, null);
        this.refusal = refusal;
    }

    /** The name of the resource. */
    public String resource() {
        return refusal.resource();
    }

    /** Who was refused. This is not part of the message, because it may be personal data. */
    public String consumer() {
        return refusal.consumer();
    }

    /** The limit that refused the request, and its usage at that moment. */
    public LimitStatus status() {
        return refusal.status();
    }

    /** How much the request asked for, in the unit of {@link #status()}. */
    public long requested() {
        return refusal.requested();
    }

    /**
     * How long to wait before the same request can fit.
     *
     * @return empty if time alone doesn't help. For example, the request is larger than the whole limit
     */
    public Optional<Duration> retryAfter() {
        return refusal.retryAfter();
    }

    static String retryHint(Refusal refusal) {
        return refusal.retryAfter()
                .map(LimitExceededException::roundUpToSeconds)
                .map(seconds -> " Try again in " + seconds + " seconds.")
                .orElse("");
    }

    private static long roundUpToSeconds(Duration wait) {
        return wait.plusMillis(999).toSeconds();
    }
}
