package io.borrelguard.exception;

/** The consumer already runs as much work at the same time as allowed. */
public final class ConcurrencyLimitExceededException extends LimitExceededException {

    public ConcurrencyLimitExceededException(Refusal refusal) {
        super(message(refusal), refusal);
    }

    private static String message(Refusal refusal) {
        return "Too many requests for '%s' are running. The limit is %d at the same time.".formatted(
                refusal.resource(), refusal.status().limit());
    }
}
