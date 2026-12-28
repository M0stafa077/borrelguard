package io.borrelguard.cache;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

final class MemoryCache implements Cache {

    private final Map<String, Map<String, CachedRefusal>> refusalsByConsumer;

    MemoryCache(int maxConsumers) {
        if (maxConsumers < 1) {
            throw new IllegalArgumentException("A cache needs room for at least one consumer");
        }
        boolean orderByLastUse = true;
        refusalsByConsumer = new LinkedHashMap<>(16, 0.75f, orderByLastUse) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Map<String, CachedRefusal>> eldest) {
                return size() > maxConsumers;
            }
        };
    }

    @Override
    public synchronized Optional<CachedRefusal> find(String consumer, String limitName) {
        return Optional.ofNullable(refusalsByConsumer.get(consumer)).map(refusals -> refusals.get(limitName));
    }

    @Override
    public synchronized void save(String consumer, String limitName, CachedRefusal refusal) {
        refusalsByConsumer.computeIfAbsent(consumer, key -> new HashMap<>()).put(limitName, refusal);
    }

    @Override
    public synchronized void forget(String consumer) {
        refusalsByConsumer.remove(consumer);
    }
}
