package io.borrelguard.limit;

import io.borrelguard.exception.LimitExceededException;
import io.borrelguard.exception.Refusal;
import io.borrelguard.storage.model.Charge;
import io.borrelguard.storage.model.ChargePolicy;
import io.borrelguard.usage.LimitStatus;
import io.borrelguard.usage.Usage;
import io.borrelguard.window.Window;
import io.borrelguard.window.WindowSpan;
import java.time.Instant;
import java.util.OptionalLong;
import java.util.function.ToLongFunction;

/**
 * Anything that can refuse a request. Each kind of limit answers the same questions in its own way, so
 * the rest of borrelguard never needs to know which kind it has. This is the strategy pattern.
 *
 * <p>You create limits with {@link Quota}, {@link Rate} and {@link Resource.Builder#maxConcurrent}. The
 * methods here are for borrelguard itself.
 */
public abstract sealed class Limit permits Quota, Rate, Concurrency {

    private final String name;
    private final ToLongFunction<String> maximum;
    private final Window window;

    Limit(String name, ToLongFunction<String> maximum, Window window) {
        this.name = name;
        this.maximum = maximum;
        this.window = window;
    }

    /** The name of the stored counter. Limits with the same counter name share their usage. */
    public abstract String counterName(String resource);

    /** What is counted, for messages and reports. */
    public abstract String unit();

    abstract long amountToReserve(Usage estimate);

    /** How much stays counted when the work is done, or empty if the reserved amount simply stays. */
    public abstract OptionalLong amountToKeep(Usage actual);

    abstract ChargePolicy chargePolicy(CrashPolicy crashPolicy);

    /** Creates the exception for a request that this limit refuses. */
    public abstract LimitExceededException exceeded(Refusal refusal);

    /** Whether this limit counts only while work is running. */
    public boolean countsOnlyRunningWork() {
        return false;
    }

    public final String name() {
        return name;
    }

    final ToLongFunction<String> maximum() {
        return maximum;
    }

    public final Window window() {
        return window;
    }

    /** The highest usage that is allowed for this consumer. */
    public final long maximumFor(String consumer) {
        return maximum.applyAsLong(consumer);
    }

    /** What to add to the counter before the work starts. */
    public final Charge charge(Resource resource, String consumer, Usage estimate, Instant now) {
        return new Charge(
                counterName(resource.name()),
                window.spanAt(consumer, now),
                amountToReserve(estimate),
                maximumFor(consumer),
                chargePolicy(resource.crashPolicy()));
    }

    /** Describes the stored usage in the words of this limit. */
    public final LimitStatus status(WindowSpan span, long maximum, long current, long previous) {
        return new LimitStatus(name, unit(), maximum, span.usedWith(current, previous), span.resetsAt());
    }
}
