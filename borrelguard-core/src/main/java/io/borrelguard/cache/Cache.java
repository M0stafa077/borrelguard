package io.borrelguard.cache;

import io.borrelguard.storage.redis.RedisScripting;
import java.util.Optional;

/**
 * Remembers refusals for a short time, so that a consumer who is over the limit doesn't reach the
 * database with every request.
 *
 * <p>Only refusals are cached. The storage still decides every time a request is admitted, so a cache
 * can never let a consumer pass a limit.
 *
 * <pre>{@code
 * QuotaManager.builder()
 *         .storage(Storage.postgres(dataSource))
 *         .cache(Cache.inMemory())
 *         .build();
 * }</pre>
 *
 * <p>Implementations must be safe for use by many threads. If one throws an exception, borrelguard logs
 * it and asks the storage.
 */
public interface Cache {

    Optional<CachedRefusal> find(String consumer, String limitName);

    void save(String consumer, String limitName, CachedRefusal refusal);

    /** Forgets all refusals of a consumer, because some usage was given back. */
    void forget(String consumer);

    /** A cache for this process, for up to 10,000 blocked consumers. */
    static Cache inMemory() {
        return inMemory(10_000);
    }

    /** @param maxConsumers the number of blocked consumers to remember. The least recently used go first */
    static Cache inMemory(int maxConsumers) {
        return new MemoryCache(maxConsumers);
    }

    /** A cache that all instances of the application share. */
    static Cache redis(RedisScripting redis) {
        return new RedisCache(redis);
    }
}
