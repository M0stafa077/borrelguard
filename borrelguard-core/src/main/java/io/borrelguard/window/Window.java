package io.borrelguard.window;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.function.Function;

/**
 * Decides when a count starts again from zero.
 *
 * <p>Use one of the ready-made windows, or write your own:
 *
 * <pre>{@code
 * Window schoolYear = (consumer, now) -> WindowSpan.fixed(lastSeptember(now), nextSeptember(now));
 * }</pre>
 *
 * <p>For one consumer, spans must not overlap, and the same moment must always give the same span.
 */
@FunctionalInterface
public interface Window {

    /** The span that contains {@code now} for this consumer. */
    WindowSpan spanAt(String consumer, Instant now);

    /**
     * A calendar period, such as a day that starts at midnight in the given time zone.
     *
     * @param unit from {@link ChronoUnit#SECONDS} to {@link ChronoUnit#YEARS}. Weeks start on Monday
     */
    static Window calendar(ChronoUnit unit, ZoneId zone) {
        return new CalendarWindow(unit, zone);
    }

    /**
     * A month that starts on the consumer's own billing day.
     *
     * <p>A consumer who signed up on 31 January gets a new window on 28 or 29 February, then on 31 March.
     *
     * @param firstDay finds the day on which the consumer's first billing month started
     */
    static Window billingMonth(Function<String, LocalDate> firstDay, ZoneId zone) {
        return new BillingMonthWindow(firstDay, zone);
    }

    /**
     * The most recent stretch of time, such as "the last 24 hours".
     *
     * <p>The count is an estimate. It assumes that usage in the previous stretch was spread evenly.
     */
    static Window sliding(Duration length) {
        return new SlidingWindow(length);
    }

    /** One window that never ends, for things that are given back, such as seats or stored files. */
    static Window forever() {
        return ForeverWindow.INSTANCE;
    }
}
