package io.borrelguard.limit;

import io.borrelguard.exception.LimitExceededException;
import io.borrelguard.exception.RateLimitExceededException;
import io.borrelguard.exception.Refusal;
import io.borrelguard.storage.model.ChargePolicy;
import io.borrelguard.usage.Usage;
import io.borrelguard.window.Window;
import java.time.Duration;
import java.util.OptionalLong;
import java.util.function.ToLongFunction;

/**
 * How often a consumer may use a resource.
 *
 * <pre>{@code
 * Rate.of(10).perMinute();
 * Rate.perConsumer(plans::requestsPerSecond).perSecond();
 * }</pre>
 *
 * <p>Each request counts as one, also when the work fails later. The window slides, so a consumer can't
 * send a double burst around the start of a new minute.
 */
public final class Rate extends Limit {

    private final Duration period;

    private Rate(ToLongFunction<String> maximum, Duration period) {
        super("rate-" + period, maximum, Window.sliding(period));
        this.period = period;
    }

    public static PeriodStep of(long requests) {
        return new PeriodStep(Maximum.fixed(requests));
    }

    /** @param lookup returns the number of requests for a consumer, for example from their plan */
    public static PeriodStep perConsumer(ToLongFunction<String> lookup) {
        return new PeriodStep(Maximum.perConsumer(lookup));
    }

    @Override
    public String counterName(String resource) {
        return "rate:" + resource + ":" + period;
    }

    @Override
    public String unit() {
        return "requests";
    }

    @Override
    long amountToReserve(Usage estimate) {
        return 1;
    }

    @Override
    public OptionalLong amountToKeep(Usage actual) {
        return OptionalLong.empty();
    }

    @Override
    ChargePolicy chargePolicy(CrashPolicy crashPolicy) {
        return ChargePolicy.FINAL;
    }

    @Override
    public LimitExceededException exceeded(Refusal refusal) {
        return new RateLimitExceededException(refusal);
    }

    /** Asks for the period in which the requests are counted. */
    public static final class PeriodStep {

        private final ToLongFunction<String> maximum;

        private PeriodStep(ToLongFunction<String> maximum) {
            this.maximum = maximum;
        }

        public Rate perSecond() {
            return per(Duration.ofSeconds(1));
        }

        public Rate perMinute() {
            return per(Duration.ofMinutes(1));
        }

        public Rate perHour() {
            return per(Duration.ofHours(1));
        }

        public Rate perDay() {
            return per(Duration.ofDays(1));
        }

        public Rate per(Duration period) {
            return new Rate(maximum, period);
        }
    }
}
