package io.borrelguard.storage.model;

import java.time.Instant;

/**
 * A change to a counter that doesn't check any limit.
 *
 * @param keepUntil when the counter may be deleted
 */
public record CounterUpdate(Counter counter, Mode mode, long amount, Instant keepUntil) {

    /** How the amount changes the counter. */
    public enum Mode {
        /** Adds the amount, which may be negative. The counter never goes below zero. */
        ADD,
        /** Replaces the value of the counter. */
        SET
    }

    public static CounterUpdate add(Counter counter, long amount, Instant keepUntil) {
        return new CounterUpdate(counter, Mode.ADD, amount, keepUntil);
    }

    public static CounterUpdate set(Counter counter, long amount, Instant keepUntil) {
        return new CounterUpdate(counter, Mode.SET, amount, keepUntil);
    }

    /** The new value of the counter, which is never below zero. */
    public long applyTo(long current) {
        return Math.max(0, mode == Mode.SET ? amount : current + amount);
    }
}
