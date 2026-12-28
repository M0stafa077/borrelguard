package io.borrelguard.cache;

import io.borrelguard.storage.redis.RedisScript;
import io.borrelguard.storage.redis.RedisScripting;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.LongStream;

final class RedisCache implements Cache {

    private static final RedisScript FIND = RedisScript.load(RedisCache.class, "find.lua");
    private static final RedisScript SAVE = RedisScript.load(RedisCache.class, "save.lua");
    private static final RedisScript FORGET = RedisScript.load(RedisCache.class, "forget.lua");

    private final RedisScripting redis;

    RedisCache(RedisScripting redis) {
        this.redis = Objects.requireNonNull(redis, "redis");
    }

    @Override
    public Optional<CachedRefusal> find(String consumer, String limitName) {
        return FIND.run(redis, keyOf(consumer), List.of(limitName)).stream()
                .findFirst()
                .map(RedisCache::decode);
    }

    @Override
    public void save(String consumer, String limitName, CachedRefusal refusal) {
        String validUntil = Long.toString(refusal.validUntil().toEpochMilli());
        SAVE.run(redis, keyOf(consumer), List.of(limitName, encode(refusal), validUntil));
    }

    @Override
    public void forget(String consumer) {
        FORGET.run(redis, keyOf(consumer), List.of());
    }

    private static List<String> keyOf(String consumer) {
        return List.of("borrelguard:refusals:" + consumer);
    }

    private static String encode(CachedRefusal refusal) {
        return LongStream.of(
                        refusal.windowStart().toEpochMilli(),
                        refusal.limit(),
                        refusal.amount(),
                        refusal.current(),
                        refusal.previous(),
                        refusal.validUntil().toEpochMilli())
                .mapToObj(Long::toString)
                .collect(Collectors.joining("|"));
    }

    private static CachedRefusal decode(String text) {
        long[] fields = Arrays.stream(text.split("\\|")).mapToLong(Long::parseLong).toArray();
        return new CachedRefusal(Instant.ofEpochMilli(fields[0]),
                fields[1], fields[2], fields[3], fields[4], Instant.ofEpochMilli(fields[5]));
    }
}
