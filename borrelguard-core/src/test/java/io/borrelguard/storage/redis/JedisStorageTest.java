package io.borrelguard.storage.redis;

import static org.assertj.core.api.Assertions.assertThat;

import io.borrelguard.QuotaManager;
import io.borrelguard.limit.CrashPolicy;
import io.borrelguard.limit.Quota;
import io.borrelguard.limit.Rate;
import io.borrelguard.limit.Resource;
import io.borrelguard.storage.Storage;
import io.borrelguard.storage.StorageContract;
import io.borrelguard.support.RedisServer;
import io.borrelguard.usage.Usage;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import redis.clients.jedis.RedisClient;

@Testcontainers(disabledWithoutDocker = true)
class JedisStorageTest extends StorageContract {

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
    protected Storage storage() {
        return Storage.redis(jedis::eval);
    }

    @Test
    void letsRedisDeleteWhatIsNoLongerNeeded() throws InterruptedException {
        try (QuotaManager manager = QuotaManager.builder()
                .storage(new RedisStorage(jedis::eval, "expiry-test"))
                .rememberRequestsFor(Duration.ofMillis(200))
                .build()) {
            manager.define(Resource.named("work")
                    .quota(Quota.of("work").limit(100).perLast(Duration.ofMillis(200)))
                    .rateLimit(Rate.of(100).per(Duration.ofMillis(200)))
                    .maxConcurrent(10)
                    .whenWorkCrashes(CrashPolicy.REFUND)
                    .reservationTimeout(Duration.ofMillis(200))
                    .build());

            manager.reserve("work", "user", Usage.one()).commit();
            manager.reserve("work", "user", Usage.one(), "key-1").commit();
            manager.reserve("work", "user", Usage.one());
            assertThat(jedis.keys("expiry-test:*")).isNotEmpty();

            Thread.sleep(500);
            manager.usage("work", "user");
            Thread.sleep(500);

            assertThat(jedis.keys("expiry-test:*")).isEmpty();
        }
    }
}
