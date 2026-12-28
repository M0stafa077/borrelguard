package io.borrelguard.window;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * The stretch of time in which usage is counted together.
 *
 * <p>A <em>fixed</em> span counts from zero. A <em>sliding</em> span also counts a part of the span
 * before it, so a limit can't be used twice around the moment where one span ends and the next begins.
 *
 * @param start          when the span begins
 * @param end            when the span ends, or {@link #FOREVER}
 * @param previousWeight the part of the previous span that still counts, from 0 to 1. It is 0 for a
 *                       fixed span
 */
public record WindowSpan(Instant start, Instant end, double previousWeight) {

    /** The end of a span that never ends. */
    public static final Instant FOREVER = Instant.ofEpochMilli(Long.MAX_VALUE);

    public WindowSpan {
        if (!start.isBefore(end)) {
            throw new IllegalArgumentException("A window must start before it ends: " + start + " to " + end);
        }
        if (previousWeight < 0 || previousWeight > 1) {
            throw new IllegalArgumentException("previousWeight must be from 0 to 1, but was " + previousWeight);
        }
    }

    public static WindowSpan fixed(Instant start, Instant end) {
        return new WindowSpan(start, end, 0);
    }

    public static WindowSpan sliding(Instant start, Instant end, double previousWeight) {
        return new WindowSpan(start, end, previousWeight);
    }

    public boolean isSliding() {
        return previousWeight > 0;
    }

    public boolean neverEnds() {
        return end.equals(FOREVER);
    }

    /** When the previous span began. It has meaning only for a sliding span. */
    public Instant previousStart() {
        return start.minus(length());
    }

    /** Until when the usage of this span can influence a decision. */
    public Instant keepUntil() {
        return isSliding() ? end.plus(length()) : end;
    }

    /**
     * The usage that counts right now.
     *
     * <p>A part of one request counts as a whole request. Rounding down would allow "one per minute" twice
     * within a millisecond, just before and just after a new span begins.
     */
    public long usedWith(long current, long previous) {
        return current + (long) Math.ceil(previous * previousWeight);
    }

    /** When usage goes back to zero by itself, or empty if it never does. */
    public Optional<Instant> resetsAt() {
        return neverEnds() ? Optional.empty() : Optional.of(end);
    }

    /**
     * The earliest moment at which an amount fits, if nobody else uses anything until then.
     *
     * @return empty if waiting doesn't help
     */
    public Optional<Instant> fitsAt(long amount, long limit, long current, long previous) {
        if (amount > limit || neverEnds()) {
            return Optional.empty();
        }
        if (!isSliding()) {
            return Optional.of(end);
        }
        long roomInThisSpan = limit - amount - current;
        if (roomInThisSpan >= 0) {
            return Optional.of(whenWeighsAtMost(roomInThisSpan, previous, start));
        }
        return Optional.of(whenWeighsAtMost(limit - amount, current, end));
    }

    private Instant whenWeighsAtMost(long room, long countedAmount, Instant spanStart) {
        if (countedAmount <= room) {
            return spanStart;
        }
        double elapsedPart = 1 - (double) room / countedAmount;
        long millisToWait = (long) Math.floor(elapsedPart * length().toMillis());
        return spanStart.plusMillis(millisToWait + 1);
    }

    private Duration length() {
        return Duration.between(start, end);
    }
}
