package io.borrelguard.storage.memory;

import io.borrelguard.storage.Ledger;
import io.borrelguard.storage.model.Counter;
import io.borrelguard.storage.model.StoredReservation;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

final class MemoryLedger implements Ledger {

    private final Map<Counter, Usage> counters = new ConcurrentHashMap<>();
    private final Map<String, StoredReservation> reservations = new ConcurrentHashMap<>();

    @Override
    public long readCounter(Counter counter) {
        Usage usage = counters.get(counter);
        return usage == null ? 0 : usage.amount();
    }

    @Override
    public void writeCounter(Counter counter, long amount, Instant keepUntil) {
        if (amount == 0) {
            counters.remove(counter);
        } else {
            counters.put(counter, new Usage(amount, keepUntil));
        }
    }

    @Override
    public Optional<StoredReservation> findReservation(String id) {
        return Optional.ofNullable(reservations.get(id));
    }

    @Override
    public List<StoredReservation> findReservationsToRefund(Instant now) {
        return reservations.values().stream()
                .filter(reservation -> reservation.refundAt().filter(time -> !time.isAfter(now)).isPresent())
                .toList();
    }

    @Override
    public void saveReservation(StoredReservation reservation) {
        reservations.put(reservation.id(), reservation);
    }

    @Override
    public void deleteReservation(String id) {
        reservations.remove(id);
    }

    void deleteForgotten(Instant now) {
        counters.values().removeIf(usage -> !usage.keepUntil().isAfter(now));
        reservations.values().removeIf(reservation -> !reservation.forgetAt().isAfter(now));
    }

    boolean isEmpty() {
        return counters.isEmpty() && reservations.isEmpty();
    }

    private record Usage(long amount, Instant keepUntil) {}
}
