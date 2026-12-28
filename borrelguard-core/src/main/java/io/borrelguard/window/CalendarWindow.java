package io.borrelguard.window;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.Objects;

record CalendarWindow(ChronoUnit unit, ZoneId zone) implements Window {

    CalendarWindow {
        Objects.requireNonNull(zone, "zone");
        startOf(unit, ZonedDateTime.now(zone));
    }

    @Override
    public WindowSpan spanAt(String consumer, Instant now) {
        ZonedDateTime start = startOf(unit, now.atZone(zone));
        ZonedDateTime end = start.plus(1, unit);
        if (unit.isDateBased()) {
            end = startOfDay(end);
        }
        return WindowSpan.fixed(start.toInstant(), end.toInstant());
    }

    private static ZonedDateTime startOf(ChronoUnit unit, ZonedDateTime time) {
        return switch (unit) {
            case SECONDS, MINUTES, HOURS -> time.truncatedTo(unit);
            case DAYS -> startOfDay(time);
            case WEEKS -> startOfDay(time.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)));
            case MONTHS -> startOfDay(time.withDayOfMonth(1));
            case YEARS -> startOfDay(time.withDayOfYear(1));
            default -> throw new IllegalArgumentException("Calendar windows don't support " + unit);
        };
    }

    private static ZonedDateTime startOfDay(ZonedDateTime time) {
        return time.toLocalDate().atStartOfDay(time.getZone());
    }
}
