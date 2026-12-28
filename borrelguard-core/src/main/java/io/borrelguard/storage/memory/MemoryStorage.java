package io.borrelguard.storage.memory;

import io.borrelguard.storage.Ledger;
import io.borrelguard.storage.TransactionalStorage;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Counts in the memory of this process. The counts are lost on a restart, and each instance of an
 * application has its own.
 */
public final class MemoryStorage extends TransactionalStorage {

    private final ConcurrentMap<String, MemoryLedger> ledgers = new ConcurrentHashMap<>();

    @Override
    protected <R> R inTransaction(String consumer, Function<Ledger, R> work) {
        AtomicReference<R> result = new AtomicReference<>();
        changeLedger(consumer, ledger -> result.set(work.apply(ledger)));
        return result.get();
    }

    @Override
    protected Collection<String> findConsumersToRefund(Instant now) {
        return ledgers.entrySet().stream()
                .filter(entry -> !entry.getValue().findReservationsToRefund(now).isEmpty())
                .map(Map.Entry::getKey)
                .toList();
    }

    @Override
    protected void deleteForgotten(Instant now) {
        for (String consumer : ledgers.keySet()) {
            changeLedger(consumer, ledger -> ledger.deleteForgotten(now));
        }
    }

    private void changeLedger(String consumer, Consumer<MemoryLedger> change) {
        ledgers.compute(consumer, (key, existing) -> {
            MemoryLedger ledger = existing == null ? new MemoryLedger() : existing;
            change.accept(ledger);
            return ledger.isEmpty() ? null : ledger;
        });
    }
}
