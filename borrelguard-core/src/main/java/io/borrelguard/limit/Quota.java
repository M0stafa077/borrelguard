package io.borrelguard.limit;

import io.borrelguard.QuotaManager;
import io.borrelguard.exception.LimitExceededException;
import io.borrelguard.exception.QuotaExceededException;
import io.borrelguard.exception.Refusal;
import io.borrelguard.storage.model.ChargePolicy;
import io.borrelguard.usage.Unit;
import io.borrelguard.usage.Usage;
import io.borrelguard.window.Window;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.function.Function;
import java.util.function.ToLongFunction;

/**
 * How much a consumer may use in a period.
 *
 * <pre>{@code
 * Quota.of("storage").limit(10, GB).perMonth();
 * Quota.of("emails").limit(500).perDay();
 * Quota.of("tokens").limitPerConsumer(plans::monthlyTokens, TOKEN).perBillingMonth(users::signUpDate);
 * Quota.of("seats").limit(25).neverResets();
 * }</pre>
 *
 * <p>Resources that use a quota with the same name share it. Create the quota once and pass the same
 * object to each of those resources.
 */
public final class Quota extends Limit {

    /** A limit that nobody reaches. The usage is still counted. */
    public static final long UNLIMITED = Usage.MAX_AMOUNT;

    private final Unit unit;

    private Quota(String name, Unit unit, ToLongFunction<String> maximum, Window window) {
        super(name, maximum, window);
        this.unit = unit;
    }

    /** @param name up to 50 letters, digits, dots, dashes and underscores */
    public static LimitStep of(String name) {
        return new LimitStep(Names.check("quota", name));
    }

    @Override
    public String counterName(String resource) {
        return "quota:" + name();
    }

    @Override
    public String unit() {
        return unit.base();
    }

    @Override
    long amountToReserve(Usage estimate) {
        return estimate.amountOf(unit.base()).orElseThrow();
    }

    @Override
    public OptionalLong amountToKeep(Usage actual) {
        return actual.amountOf(unit.base());
    }

    @Override
    ChargePolicy chargePolicy(CrashPolicy crashPolicy) {
        return crashPolicy == CrashPolicy.REFUND ? ChargePolicy.REFUND_ON_EXPIRY : ChargePolicy.KEEP_ON_EXPIRY;
    }

    @Override
    public LimitExceededException exceeded(Refusal refusal) {
        return new QuotaExceededException(refusal);
    }

    /** Whether both quotas can safely use the same stored counter. */
    public boolean hasSameRulesAs(Quota other) {
        return this == other
                || (unit.base().equals(other.unit.base())
                        && maximum().equals(other.maximum())
                        && window().equals(other.window()));
    }

    /** Asks how high the limit is. */
    public static final class LimitStep {

        private final String name;

        private LimitStep(String name) {
            this.name = name;
        }

        /** A number of items, such as emails or reports. */
        public WindowStep limit(long amount) {
            return limit(amount, Unit.ITEM);
        }

        public WindowStep limit(long amount, Unit unit) {
            return new WindowStep(name, unit, Maximum.fixed(unit.toBaseUnits(amount)));
        }

        /** Like {@link #limitPerConsumer(ToLongFunction, Unit)}, for a number of items. */
        public WindowStep limitPerConsumer(ToLongFunction<String> lookup) {
            return limitPerConsumer(lookup, Unit.ITEM);
        }

        /**
         * A limit that depends on the consumer, for example on their plan.
         *
         * <p>borrelguard asks for it on every request. So a plan change works immediately, and keeps the
         * usage so far. Make the lookup fast, or cache it.
         *
         * @param lookup returns the limit for a consumer, in the given unit. It may return
         *               {@link Quota#UNLIMITED}
         */
        public WindowStep limitPerConsumer(ToLongFunction<String> lookup, Unit unit) {
            Objects.requireNonNull(lookup, "lookup");
            return new WindowStep(name, unit,
                    Maximum.perConsumer(consumer -> unit.toBaseUnits(lookup.applyAsLong(consumer))));
        }
    }

    /** Asks when the count starts again from zero. Calendar periods use UTC unless you pass a zone. */
    public static final class WindowStep {

        private final String name;
        private final Unit unit;
        private final ToLongFunction<String> maximum;

        private WindowStep(String name, Unit unit, ToLongFunction<String> maximum) {
            this.name = name;
            this.unit = unit;
            this.maximum = maximum;
        }

        public Quota perMinute() {
            return per(Window.calendar(ChronoUnit.MINUTES, ZoneOffset.UTC));
        }

        public Quota perHour() {
            return per(Window.calendar(ChronoUnit.HOURS, ZoneOffset.UTC));
        }

        public Quota perDay() {
            return perDay(ZoneOffset.UTC);
        }

        public Quota perDay(ZoneId zone) {
            return per(Window.calendar(ChronoUnit.DAYS, zone));
        }

        /** Weeks start on Monday. */
        public Quota perWeek() {
            return perWeek(ZoneOffset.UTC);
        }

        /** Weeks start on Monday. */
        public Quota perWeek(ZoneId zone) {
            return per(Window.calendar(ChronoUnit.WEEKS, zone));
        }

        public Quota perMonth() {
            return perMonth(ZoneOffset.UTC);
        }

        public Quota perMonth(ZoneId zone) {
            return per(Window.calendar(ChronoUnit.MONTHS, zone));
        }

        public Quota perYear() {
            return perYear(ZoneOffset.UTC);
        }

        public Quota perYear(ZoneId zone) {
            return per(Window.calendar(ChronoUnit.YEARS, zone));
        }

        /**
         * A month that starts on each consumer's own day.
         *
         * @param firstDay returns the day on which the consumer's first billing month started
         */
        public Quota perBillingMonth(Function<String, LocalDate> firstDay) {
            return per(Window.billingMonth(firstDay, ZoneOffset.UTC));
        }

        /** The most recent stretch of time, such as the last 24 hours. See {@link Window#sliding}. */
        public Quota perLast(Duration length) {
            return per(Window.sliding(length));
        }

        /**
         * Usage goes down only when you give it back with {@link QuotaManager#giveBack}. Use this for
         * things that are kept, such as seats or stored files.
         */
        public Quota neverResets() {
            return per(Window.forever());
        }

        /** Any other rule. */
        public Quota per(Window window) {
            return new Quota(name, unit, maximum, Objects.requireNonNull(window, "window"));
        }
    }
}
