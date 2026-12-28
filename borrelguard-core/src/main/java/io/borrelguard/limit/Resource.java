package io.borrelguard.limit;

import io.borrelguard.usage.Usage;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.ToLongFunction;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Something that consumers use up, together with its limits.
 *
 * <pre>{@code
 * Resource.named("file-upload")
 *         .quota(Quota.of("storage").limit(10, GB).perMonth())
 *         .rateLimit(Rate.of(10).perMinute())
 *         .maxConcurrent(3)
 *         .build();
 * }</pre>
 */
public final class Resource {

    private final String name;
    private final List<Limit> limits;
    private final CrashPolicy crashPolicy;
    private final StorageFailurePolicy storageFailurePolicy;
    private final Duration reservationTimeout;

    private Resource(Builder builder) {
        this.name = builder.name;
        this.limits = List.copyOf(builder.limits);
        this.crashPolicy = builder.crashPolicy;
        this.storageFailurePolicy = builder.storageFailurePolicy;
        this.reservationTimeout = builder.reservationTimeout;
    }

    /** @param name up to 50 letters, digits, dots, dashes and underscores */
    public static Builder named(String name) {
        return new Builder(Names.check("resource", name));
    }

    public String name() {
        return name;
    }

    /** All limits, in the order in which they were added. */
    public List<Limit> limits() {
        return limits;
    }

    CrashPolicy crashPolicy() {
        return crashPolicy;
    }

    public StorageFailurePolicy storageFailurePolicy() {
        return storageFailurePolicy;
    }

    public Duration reservationTimeout() {
        return reservationTimeout;
    }

    /** Only the limits on how much may be used. */
    public Stream<Quota> quotas() {
        return limits.stream().filter(Quota.class::isInstance).map(Quota.class::cast);
    }

    /** The usage of a request that doesn't state one. */
    public Usage defaultUsage() {
        return countedUnits().isEmpty() ? Usage.none() : Usage.one();
    }

    /** Checks that the usage has an amount for every quota, and nothing else. */
    public void requireCompleteUsage(Usage usage) {
        Objects.requireNonNull(usage, "usage");
        if (!usage.baseUnits().equals(countedUnits())) {
            throw wrongUnits(usage);
        }
    }

    /** Checks that the usage has an amount for at least one quota, and nothing else. */
    public void requirePartialUsage(Usage usage) {
        Objects.requireNonNull(usage, "usage");
        if (usage.baseUnits().isEmpty() || !countedUnits().containsAll(usage.baseUnits())) {
            throw wrongUnits(usage);
        }
    }

    private Set<String> countedUnits() {
        return quotas().map(Quota::unit).collect(Collectors.toSet());
    }

    private IllegalArgumentException wrongUnits(Usage usage) {
        Set<String> units = countedUnits();
        String expected = units.isEmpty() ? "has no quota" : "has quotas for " + String.join(" and ", units);
        return new IllegalArgumentException(
                "The resource '" + name + "' " + expected + ", but the given usage is: " + usage);
    }

    /** Builds a {@link Resource}. */
    public static final class Builder {

        private static final int MAX_LIMITS = 20;

        private final String name;
        private final List<Limit> limits = new ArrayList<>();
        private CrashPolicy crashPolicy = CrashPolicy.CHARGE_ESTIMATE;
        private StorageFailurePolicy storageFailurePolicy = StorageFailurePolicy.REFUSE;
        private Duration reservationTimeout = Duration.ofMinutes(15);

        private Builder(String name) {
            this.name = name;
        }

        /** Limits how much may be used. Call this again to add more quotas. */
        public Builder quota(Quota quota) {
            return add(quota);
        }

        /** Limits how often the resource may be used. Call this again to add other periods. */
        public Builder rateLimit(Rate rate) {
            return add(rate);
        }

        /** Limits how many pieces of work one consumer may run at the same time. */
        public Builder maxConcurrent(int maximum) {
            return add(new Concurrency(Maximum.fixed(maximum)));
        }

        /** @param lookup returns the maximum for a consumer, for example from their plan */
        public Builder maxConcurrentPerConsumer(ToLongFunction<String> lookup) {
            return add(new Concurrency(Maximum.perConsumer(lookup)));
        }

        /** What to do with the estimate when the work never reports back. */
        public Builder whenWorkCrashes(CrashPolicy policy) {
            this.crashPolicy = Objects.requireNonNull(policy, "policy");
            return this;
        }

        /** What to do with a request when the storage can't be reached. */
        public Builder whenStorageFails(StorageFailurePolicy policy) {
            this.storageFailurePolicy = Objects.requireNonNull(policy, "policy");
            return this;
        }

        /**
         * After how long borrelguard assumes that the work crashed. The default is 15 minutes.
         *
         * <p>Make this longer than your slowest work. Otherwise a slow request loses its place in
         * {@link #maxConcurrent} while it is still running.
         */
        public Builder reservationTimeout(Duration timeout) {
            if (timeout.toMillis() < 1) {
                throw new IllegalArgumentException("The reservation timeout must be positive, but was " + timeout);
            }
            this.reservationTimeout = timeout;
            return this;
        }

        public Resource build() {
            if (limits.isEmpty()) {
                throw new IllegalStateException("The resource '" + name + "' has no limits");
            }
            if (limits.size() > MAX_LIMITS) {
                throw new IllegalStateException(
                        "The resource '" + name + "' has more than " + MAX_LIMITS + " limits");
            }
            return new Resource(this);
        }

        private Builder add(Limit limit) {
            String counter = limit.counterName(name);
            if (limits.stream().anyMatch(existing -> existing.counterName(name).equals(counter))) {
                throw new IllegalArgumentException(
                        "The resource '" + name + "' has the limit '" + limit.name() + "' twice");
            }
            limits.add(limit);
            return this;
        }
    }
}
