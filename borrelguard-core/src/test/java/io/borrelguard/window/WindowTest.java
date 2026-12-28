package io.borrelguard.window;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class WindowTest {

    private static final ZoneId CAIRO = ZoneId.of("Africa/Cairo");

    @ParameterizedTest
    @CsvSource({
        "MINUTES, 2026-12-27T10:15:00Z, 2026-12-27T10:16:00Z",
        "HOURS,   2026-12-27T10:00:00Z, 2026-12-27T11:00:00Z",
        "DAYS,    2026-12-27T00:00:00Z, 2026-12-28T00:00:00Z",
        "WEEKS,   2026-12-21T00:00:00Z, 2026-12-28T00:00:00Z",
        "MONTHS,  2026-12-01T00:00:00Z, 2027-01-01T00:00:00Z",
        "YEARS,   2026-01-01T00:00:00Z, 2027-01-01T00:00:00Z"
    })
    void followsTheCalendar(ChronoUnit unit, Instant start, Instant end) {
        WindowSpan span = Window.calendar(unit, ZoneOffset.UTC).spanAt("ann", Instant.parse("2026-12-27T10:15:30Z"));

        assertThat(span).isEqualTo(WindowSpan.fixed(start, end));
    }

    @Test
    void startsTheDayInTheGivenZone() {
        WindowSpan span = Window.calendar(ChronoUnit.DAYS, CAIRO).spanAt("ann", Instant.parse("2026-12-27T23:00:00Z"));

        assertThat(span.start()).isEqualTo("2026-12-27T22:00:00Z");
    }

    @Test
    void leavesNoGapWhenTheClockChangeSkipsMidnight() {
        Window days = Window.calendar(ChronoUnit.DAYS, CAIRO);
        WindowSpan shortDay = days.spanAt("ann", Instant.parse("2026-04-24T10:00:00Z"));
        WindowSpan nextDay = days.spanAt("ann", Instant.parse("2026-04-25T10:00:00Z"));

        assertThat(Duration.between(shortDay.start(), shortDay.end())).hasHours(23);
        assertThat(shortDay.end()).isEqualTo(nextDay.start());
    }

    @Test
    void rejectsACalendarUnitThatHasNoClearStart() {
        assertThatThrownBy(() -> Window.calendar(ChronoUnit.DECADES, ZoneOffset.UTC))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @CsvSource({
        "2026-01-31, 2026-02-10T00:00:00Z, 2026-01-31, 2026-02-28",
        "2026-01-31, 2026-02-28T00:00:00Z, 2026-02-28, 2026-03-31",
        "2026-01-31, 2026-03-31T00:00:00Z, 2026-03-31, 2026-04-30",
        "2026-01-15, 2026-01-15T00:00:00Z, 2026-01-15, 2026-02-15",
        "2026-01-15, 2027-01-14T23:59:59Z, 2026-12-15, 2027-01-15",
        "2027-06-20, 2026-12-27T00:00:00Z, 2026-12-20, 2027-01-20"
    })
    void startsTheBillingMonthOnTheDayOfTheConsumer(LocalDate firstDay, Instant now, String start, String end) {
        WindowSpan span = Window.billingMonth(consumer -> firstDay, ZoneOffset.UTC).spanAt("ann", now);

        assertThat(span.start()).isEqualTo(start + "T00:00:00Z");
        assertThat(span.end()).isEqualTo(end + "T00:00:00Z");
    }

    @Test
    void countsLessOfThePreviousSpanAsTimePasses() {
        Window lastMinute = Window.sliding(Duration.ofMinutes(1));

        WindowSpan atStart = lastMinute.spanAt("ann", Instant.parse("2026-12-27T10:15:00Z"));
        WindowSpan afterQuarter = lastMinute.spanAt("ann", Instant.parse("2026-12-27T10:15:15Z"));

        assertThat(atStart.usedWith(5, 100)).isEqualTo(105);
        assertThat(afterQuarter.usedWith(5, 100)).isEqualTo(80);
        assertThat(afterQuarter.previousStart()).isEqualTo("2026-12-27T10:14:00Z");
    }

    @ParameterizedTest
    @CsvSource({
        "0, 10, 6",
        "5, 10, 36",
        "10, 0, 66",
        "10, 10, 66",
        "9, 1, 60"
    })
    void saysExactlyWhenARequestFitsInASlidingWindow(long current, long previous, long seconds) {
        Window lastMinute = Window.sliding(Duration.ofMinutes(1));
        Instant start = Instant.parse("2026-12-27T10:15:00Z");

        Instant fitsAt = lastMinute.spanAt("ann", start).fitsAt(1, 10, current, previous).orElseThrow();

        assertThat(Duration.between(start, fitsAt))
                .isCloseTo(Duration.ofSeconds(seconds), Duration.ofMillis(1));
        assertThat(usedAt(lastMinute, start, fitsAt, current, previous)).isLessThanOrEqualTo(9);
        assertThat(usedAt(lastMinute, start, fitsAt.minusMillis(2), current, previous)).isGreaterThan(9);
    }

    @Test
    void doesNotAllowADoubleBurstAroundTheStartOfASpan() {
        WindowSpan justAfterTheStart = Window.sliding(Duration.ofMinutes(1))
                .spanAt("ann", Instant.parse("2026-12-27T10:15:00.001Z"));

        assertThat(justAfterTheStart.usedWith(0, 1)).isEqualTo(1);
    }

    @Test
    void promisesNothingWhenWaitingDoesNotHelp() {
        Instant now = Instant.parse("2026-12-27T10:15:00Z");
        WindowSpan forever = Window.forever().spanAt("ann", now);
        WindowSpan day = Window.calendar(ChronoUnit.DAYS, ZoneOffset.UTC).spanAt("ann", now);

        assertThat(forever.fitsAt(1, 10, 10, 0)).isEmpty();
        assertThat(day.fitsAt(11, 10, 0, 0)).isEmpty();
        assertThat(day.fitsAt(1, 10, 10, 0)).contains(day.end());
    }

    private static long usedAt(Window window, Instant start, Instant time, long current, long previous) {
        WindowSpan span = window.spanAt("ann", time);
        boolean nextSpan = !span.start().equals(start);
        return nextSpan ? span.usedWith(0, current) : span.usedWith(current, previous);
    }
}
