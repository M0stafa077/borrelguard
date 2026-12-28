package io.borrelguard.exception;

import io.borrelguard.usage.LimitStatus;

/** The request needs more than what is left of a quota. */
public final class QuotaExceededException extends LimitExceededException {

    public QuotaExceededException(Refusal refusal) {
        super(message(refusal), refusal);
    }

    private static String message(Refusal refusal) {
        LimitStatus status = refusal.status();
        return "The quota '%s' has %d of %d %s left, but '%s' asked for %d.%s".formatted(
                status.name(), status.remaining(), status.limit(), status.unit(),
                refusal.resource(), refusal.requested(), retryHint(refusal));
    }
}
