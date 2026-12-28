package io.borrelguard.usage;

import java.time.Instant;
import java.util.Optional;

/**
 * How far a consumer is with one limit.
 *
 * @param name     the name of the limit, such as {@code "storage"}
 * @param unit     what is counted, such as {@code "bytes"}. All amounts are in this unit
 * @param limit    the highest usage that is allowed
 * @param used     the current usage, including running work. It can be above the limit, because work can
 *                 use more than its estimate
 * @param resetsAt when the count starts again from zero, or empty if it never does
 */
public record LimitStatus(String name, String unit, long limit, long used, Optional<Instant> resetsAt) {

    /** What is left, and never less than zero. */
    public long remaining() {
        return Math.max(0, limit - used);
    }
}
