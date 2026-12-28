package io.borrelguard.cache;

import static org.assertj.core.api.Assertions.assertThatCode;

import io.borrelguard.QuotaManager;
import io.borrelguard.limit.Quota;
import io.borrelguard.limit.Resource;
import io.borrelguard.storage.Storage;
import io.borrelguard.support.RedisServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import redis.clients.jedis.RedisClient;

@Testcontainers(disabledWithoutDocker = true)
class RedisCacheTest extends CacheContract {

    @Container
    static final RedisServer SERVER = new RedisServer();

    static RedisClient jedis;

    @BeforeAll
    static void connect() {
        jedis = RedisClient.create(SERVER.url());
    }

    @AfterAll
    static void disconnect() {
        jedis.close();
    }

    @Override
    protected Cache cache() {
        return Cache.redis(jedis::eval);
    }

    @Test
    void continuesWithTheStorageWhenTheCacheIsDown() {
        QuotaManager manager = QuotaManager.builder()
                .storage(Storage.inMemory())
                .cache(Cache.redis((script, keys, args) -> {
                    throw new IllegalStateException("Redis is down");
                }))
                .build()
                .define(Resource.named("email").quota(Quota.of("emails").limit(5).perDay()).build());

        assertThatCode(() -> manager.consume("email", "ann")).doesNotThrowAnyException();
    }
}
