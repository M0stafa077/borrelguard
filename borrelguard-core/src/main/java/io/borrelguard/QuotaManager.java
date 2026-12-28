package io.borrelguard;

import io.borrelguard.cache.Cache;
import io.borrelguard.cache.CachingStorage;
import io.borrelguard.exception.LimitExceededException;
import io.borrelguard.limit.Quota;
import io.borrelguard.limit.Resource;
import io.borrelguard.operation.OperationBuilder;
import io.borrelguard.storage.Storage;
import io.borrelguard.usage.ResourceUsage;
import io.borrelguard.usage.Usage;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The entry point of borrelguard. It knows your resources and enforces their limits.
 *
 * <pre>{@code
 * QuotaManager manager = QuotaManager.builder()
 *         .storage(Storage.postgres(dataSource))
 *         .build();
 *
 * manager.define(Resource.named("file-upload")
 *         .quota(Quota.of("storage").limit(10, GB).perMonth())
 *         .rateLimit(Rate.of(10).perMinute())
 *         .build());
 *
 * var upload = manager.protect("file-upload", UploadRequest.class)
 *         .forConsumer(request -> request.userId())
 *         .reserve(request -> Usage.bytes(request.fileSize()))
 *         .action(request -> files.upload(request.file()))
 *         .measure(result -> Usage.bytes(result.actualSize()));
 *
 * UploadResult result = upload.execute(request);
 * }</pre>
 *
 * <p>Create one manager for the whole application. It is safe for use by many threads.
 */
public final class QuotaManager implements AutoCloseable {

    private final LimitEngine engine;
    private final BackgroundCleanup cleanup;
    private final Map<String, Resource> resources = new LinkedHashMap<>();

    private QuotaManager(LimitEngine engine, Duration cleanupInterval) {
        this.engine = engine;
        this.cleanup = new BackgroundCleanup(engine::cleanUp, cleanupInterval);
    }

    public static Builder builder() {
        return new Builder();
    }

    /**
     * Adds a resource. Do this once for each resource, when the application starts.
     *
     * @throws IllegalStateException if the name is taken, or if another resource has a quota with the same
     *     name but with other rules
     */
    public QuotaManager define(Resource resource) {
        synchronized (resources) {
            if (resources.containsKey(resource.name())) {
                throw new IllegalStateException("The resource '" + resource.name() + "' is already defined");
            }
            resource.quotas().forEach(this::requireSameRulesEverywhere);
            resources.put(resource.name(), resource);
        }
        return this;
    }

    /**
     * Returns the definition of a resource.
     *
     * @throws IllegalArgumentException if the resource is not defined
     */
    public Resource resource(String name) {
        return find(name);
    }

    /**
     * Puts work behind the limits of a resource. This is the main way to use borrelguard.
     *
     * @param requestType what the work needs. Java uses it to find the types of the next steps
     * @throws IllegalArgumentException if the resource is not defined
     */
    public <T> OperationBuilder.ConsumerStep<T> protect(String resource, Class<T> requestType) {
        Objects.requireNonNull(requestType, "requestType");
        return new OperationBuilder.ConsumerStep<>(this, find(resource));
    }

    /**
     * Counts one use of a resource, for work with a known cost.
     *
     * @throws LimitExceededException if a limit is reached. Nothing was counted
     */
    public void consume(String resource, Object consumer) {
        consume(resource, consumer, find(resource).defaultUsage());
    }

    /**
     * Counts some usage of a resource, for work with a known cost. A limit on work that runs at the same
     * time is not checked, because there is no work to wait for.
     *
     * @param consumer the ID of a user, a team and so on. It may be a String, a UUID or a number
     * @throws LimitExceededException if a limit is reached. Nothing was counted
     */
    public void consume(String resource, Object consumer, Usage usage) {
        engine.consume(find(resource), Checks.consumer(consumer), usage, null);
    }

    /**
     * Like {@link #consume(String, Object, Usage)}, but a retry with the same key is not counted again.
     *
     * @param requestKey what makes the request unique, such as an order number
     */
    public void consume(String resource, Object consumer, Usage usage, Object requestKey) {
        engine.consume(find(resource), Checks.consumer(consumer), usage, Checks.requestKey(requestKey));
    }

    /**
     * Sets a part of the quota aside, for work that doesn't fit {@link #protect}. Finish the reservation
     * with {@link Reservation#commit(Usage)} or {@link Reservation#release()}.
     *
     * @throws LimitExceededException if a limit is reached. Nothing was counted
     */
    public Reservation reserve(String resource, Object consumer, Usage estimate) {
        return engine.reserve(find(resource), Checks.consumer(consumer), estimate, null);
    }

    /**
     * Like {@link #reserve(String, Object, Usage)}, but a retry with the same key is not counted again.
     *
     * @param requestKey what makes the request unique, such as an order number
     */
    public Reservation reserve(String resource, Object consumer, Usage estimate, Object requestKey) {
        return engine.reserve(find(resource), Checks.consumer(consumer), estimate, Checks.requestKey(requestKey));
    }

    /**
     * Continues with a reservation that another method or another process made.
     *
     * <p>This doesn't check whether the reservation exists. Finishing an unknown reservation does nothing.
     *
     * @param reservationId the value of {@link Reservation#id()}
     */
    public Reservation resume(String resource, Object consumer, String reservationId) {
        Objects.requireNonNull(reservationId, "reservationId");
        return new Reservation(engine, find(resource), Checks.consumer(consumer), reservationId, true);
    }

    /**
     * Reduces the usage in the current window, for example because a user deleted a file or left a team.
     * The usage never goes below zero.
     */
    public void giveBack(String resource, Object consumer, Usage usage) {
        engine.giveBack(find(resource), Checks.consumer(consumer), usage);
    }

    /**
     * Replaces the usage in the current window, for example to repair a count or to import old data.
     * Work that is still running corrects this number when it is done.
     */
    public void setUsage(String resource, Object consumer, Usage usage) {
        engine.setUsage(find(resource), Checks.consumer(consumer), usage);
    }

    /** Shows how far a consumer is with each limit, for example for a page with their usage. */
    public ResourceUsage usage(String resource, Object consumer) {
        return engine.usage(find(resource), Checks.consumer(consumer));
    }

    /** Stops the background cleanup. The storage and its connections stay open, because they are yours. */
    @Override
    public void close() {
        cleanup.close();
    }

    private Resource find(String name) {
        synchronized (resources) {
            Resource resource = resources.get(name);
            if (resource == null) {
                throw new IllegalArgumentException(
                        "Unknown resource '" + name + "'. Defined resources: " + resources.keySet());
            }
            return resource;
        }
    }

    private void requireSameRulesEverywhere(Quota quota) {
        for (Resource other : resources.values()) {
            other.quotas()
                    .filter(existing -> existing.name().equals(quota.name()))
                    .filter(existing -> !existing.hasSameRulesAs(quota))
                    .findFirst()
                    .ifPresent(conflict -> {
                        throw new IllegalStateException("The quota '" + quota.name() + "' has other rules in '"
                                + other.name() + "'. To share a quota, create it once and pass the same object to"
                                + " both resources. Otherwise give it another name");
                    });
        }
    }

    /** Builds a {@link QuotaManager}. Only the storage is required. */
    public static final class Builder {

        private Storage storage;
        private Cache cache;
        private Duration cacheRefusalsFor = Duration.ofSeconds(5);
        private Clock clock = Clock.systemUTC();
        private Duration rememberRequestsFor = Duration.ofDays(1);
        private Duration cleanupInterval = Duration.ofMinutes(10);
        private final List<LimitListener> listeners = new ArrayList<>();

        private Builder() {}

        /** Where to count, such as {@code Storage.postgres(dataSource)}. */
        public Builder storage(Storage storage) {
            this.storage = Objects.requireNonNull(storage, "storage");
            return this;
        }

        /** Keeps blocked consumers away from the storage. Without this, there is no cache. */
        public Builder cache(Cache cache) {
            this.cache = Objects.requireNonNull(cache, "cache");
            return this;
        }

        /**
         * How long the cache may repeat a refusal. The default is 5 seconds.
         *
         * <p>This is also the longest time for which a consumer can be refused by mistake, after another
         * instance of the application gave usage back.
         */
        public Builder cacheRefusalsFor(Duration duration) {
            this.cacheRefusalsFor = requirePositive(duration);
            return this;
        }

        /** Adds a listener, for example for metrics. Call this again to add more. */
        public Builder listener(LimitListener listener) {
            listeners.add(Objects.requireNonNull(listener, "listener"));
            return this;
        }

        /** How long a request key protects against counting twice. The default is one day. */
        public Builder rememberRequestsFor(Duration duration) {
            this.rememberRequestsFor = requirePositive(duration);
            return this;
        }

        /** How often to delete old rows. The default is every 10 minutes. */
        public Builder cleanUpEvery(Duration interval) {
            this.cleanupInterval = requirePositive(interval);
            return this;
        }

        /** Replaces the system clock, so that a test can move time forward. */
        public Builder clock(Clock clock) {
            this.clock = Objects.requireNonNull(clock, "clock");
            return this;
        }

        public QuotaManager build() {
            if (storage == null) {
                throw new IllegalStateException(
                        "Choose a storage first, for example .storage(Storage.postgres(dataSource))");
            }
            Storage usedStorage = cache == null ? storage : new CachingStorage(storage, cache, cacheRefusalsFor);
            LimitListener listener = new SafeListeners(listeners);
            var engine = new LimitEngine(usedStorage, clock, rememberRequestsFor, listener);
            return new QuotaManager(engine, cleanupInterval);
        }

        private static Duration requirePositive(Duration duration) {
            if (duration.toMillis() < 1) {
                throw new IllegalArgumentException("The duration must be positive, but was " + duration);
            }
            return duration;
        }
    }
}
