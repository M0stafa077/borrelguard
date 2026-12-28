package io.borrelguard.cache;

import io.borrelguard.storage.Storage;
import io.borrelguard.storage.model.Charge;
import io.borrelguard.storage.model.Counter;
import io.borrelguard.storage.model.CounterUpdate;
import io.borrelguard.storage.model.ReserveCommand;
import io.borrelguard.storage.model.ReserveResult;
import io.borrelguard.storage.model.ReserveResult.Refused;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/** Puts a {@link Cache} in front of any other storage. This is the decorator pattern. */
public final class CachingStorage implements Storage {

    private static final Logger LOG = System.getLogger(CachingStorage.class.getName());

    private final Storage storage;
    private final Cache cache;
    private final Duration maxAge;

    /**
     * @param maxAge how long a refusal may be reused. If usage is given back in a way that the cache
     *               can't see, a consumer may be refused for this long although there is room again
     */
    public CachingStorage(Storage storage, Cache cache, Duration maxAge) {
        this.storage = Objects.requireNonNull(storage, "storage");
        this.cache = Objects.requireNonNull(cache, "cache");
        this.maxAge = Objects.requireNonNull(maxAge, "maxAge");
    }

    @Override
    public ReserveResult reserve(ReserveCommand command) {
        if (!command.mayBeRetry()) {
            Optional<ReserveResult> refusal = findRefusal(command);
            if (refusal.isPresent()) {
                return refusal.get();
            }
        }
        ReserveResult result = storage.reserve(command);
        if (result instanceof Refused refused) {
            CachedRefusal refusal = CachedRefusal.of(refused, command.now().plus(maxAge));
            useCache(() -> cache.save(command.consumer(), refused.charge().limitName(), refusal));
        }
        return result;
    }

    @Override
    public void commit(String consumer, String reservationId, Map<String, Long> actualAmounts) {
        storage.commit(consumer, reservationId, actualAmounts);
        useCache(() -> cache.forget(consumer));
    }

    @Override
    public void release(String consumer, String reservationId) {
        storage.release(consumer, reservationId);
        useCache(() -> cache.forget(consumer));
    }

    @Override
    public void update(String consumer, List<CounterUpdate> updates) {
        storage.update(consumer, updates);
        useCache(() -> cache.forget(consumer));
    }

    @Override
    public List<Long> read(String consumer, List<Counter> counters, Instant now) {
        return storage.read(consumer, counters, now);
    }

    @Override
    public void cleanUp(Instant now) {
        storage.cleanUp(now);
    }

    private Optional<ReserveResult> findRefusal(ReserveCommand command) {
        for (Charge charge : command.charges()) {
            Optional<CachedRefusal> refusal = readCache(() -> cache.find(command.consumer(), charge.limitName()))
                    .filter(cached -> cached.appliesTo(charge, command.now()));
            if (refusal.isPresent()) {
                return Optional.of(refusal.get().refuse(charge));
            }
        }
        return Optional.empty();
    }

    private static Optional<CachedRefusal> readCache(Supplier<Optional<CachedRefusal>> read) {
        try {
            return read.get();
        } catch (RuntimeException e) {
            logFailure(e);
            return Optional.empty();
        }
    }

    private static void useCache(Runnable change) {
        try {
            change.run();
        } catch (RuntimeException e) {
            logFailure(e);
        }
    }

    private static void logFailure(RuntimeException e) {
        LOG.log(Level.WARNING, "The borrelguard cache failed. The storage is used instead.", e);
    }
}
