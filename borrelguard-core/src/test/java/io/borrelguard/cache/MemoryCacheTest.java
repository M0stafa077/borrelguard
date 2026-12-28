package io.borrelguard.cache;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class MemoryCacheTest extends CacheContract {

    private final Cache cache = Cache.inMemory();

    @Override
    protected Cache cache() {
        return cache;
    }

    @Test
    void forgetsTheLeastRecentlyUsedConsumer() {
        Cache small = Cache.inMemory(2);
        CachedRefusal refusal = new CachedRefusal(Instant.EPOCH, 1, 1, 1, 0, Instant.MAX);
        small.save("ann", "limit", refusal);
        small.save("bob", "limit", refusal);
        small.find("ann", "limit");
        small.save("cem", "limit", refusal);

        assertThat(small.find("ann", "limit")).isPresent();
        assertThat(small.find("bob", "limit")).isEmpty();
        assertThat(small.find("cem", "limit")).isPresent();
    }
}
