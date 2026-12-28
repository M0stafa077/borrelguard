package io.borrelguard.window;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.function.Function;

record BillingMonthWindow(Function<String, LocalDate> firstDay, ZoneId zone) implements Window {

    BillingMonthWindow {
        Objects.requireNonNull(firstDay, "firstDay");
        Objects.requireNonNull(zone, "zone");
    }

    @Override
    public WindowSpan spanAt(String consumer, Instant now) {
        LocalDate anchor = Objects.requireNonNull(firstDay.apply(consumer), "The billing day can't be null");
        LocalDate today = now.atZone(zone).toLocalDate();

        long month = ChronoUnit.MONTHS.between(anchor.withDayOfMonth(1), today.withDayOfMonth(1));
        if (anchor.plusMonths(month).isAfter(today)) {
            month--;
        }
        return WindowSpan.fixed(startOf(anchor.plusMonths(month)), startOf(anchor.plusMonths(month + 1)));
    }

    private Instant startOf(LocalDate day) {
        return day.atStartOfDay(zone).toInstant();
    }
}
