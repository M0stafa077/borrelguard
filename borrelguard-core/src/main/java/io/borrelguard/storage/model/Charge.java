package io.borrelguard.storage.model;

import io.borrelguard.window.WindowSpan;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * An amount to add to a counter, if the limit allows it.
 *
 * @param limitName the name of the limit, such as {@code "quota:storage"}
 * @param window    the window that the amount belongs to
 * @param amount    how much to add
 * @param limit     the highest usage that is allowed
 * @param policy    what can happen to the charge later
 */
public record Charge(String limitName, WindowSpan window, long amount, long limit, ChargePolicy policy) {

    public Charge {
        Objects.requireNonNull(limitName, "limitName");
        Objects.requireNonNull(window, "window");
        Objects.requireNonNull(policy, "policy");
        if (amount < 0 || limit < 0) {
            throw new IllegalArgumentException("Amount and limit can't be negative: " + amount + ", " + limit);
        }
    }

    /** The counter that the amount is added to. */
    public Counter counter() {
        return new Counter(limitName, window.start());
    }

    /** The counter of the window before this one, if that window still counts. */
    public Optional<Counter> previousCounter() {
        return window.isSliding()
                ? Optional.of(new Counter(limitName, window.previousStart()))
                : Optional.empty();
    }

    /** Decides whether the amount fits next to the usage in this window and in the previous one. */
    public boolean fits(long current, long previous) {
        return window.usedWith(current, previous) + amount <= limit;
    }

    /** The earliest moment at which the amount fits, or empty if waiting doesn't help. */
    public Optional<Instant> fitsAt(long current, long previous) {
        return window.fitsAt(amount, limit, current, previous);
    }

    /** Whether the charge belongs to the reservation, so that it can be corrected later. */
    public boolean isAdjustable() {
        return policy != ChargePolicy.FINAL;
    }
}
