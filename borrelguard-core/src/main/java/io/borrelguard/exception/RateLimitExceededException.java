package io.borrelguard.exception;

/** The consumer sent too many requests in a short time. */
public final class RateLimitExceededException extends LimitExceededException {

    public RateLimitExceededException(Refusal refusal) {
        super(message(refusal), refusal);
    }

    private static String message(Refusal refusal) {
        return "Too many requests for '%s'. The limit is %d.%s".formatted(
                refusal.resource(), refusal.status().limit(), retryHint(refusal));
    }
}
