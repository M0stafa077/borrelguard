package io.borrelguard.storage;

import io.borrelguard.storage.model.Counter;
import io.borrelguard.storage.model.StoredReservation;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * The stored rows of one consumer, inside one transaction.
 *
 * <p>These are plain reads and writes without any rules. {@link TransactionalStorage} knows the rules.
 */
public interface Ledger {

    /** Reads a counter. An unknown counter is 0. */
    long readCounter(Counter counter);

    /**
     * Creates or replaces a counter.
     *
     * @param keepUntil when the counter may be deleted
     */
    void writeCounter(Counter counter, long amount, Instant keepUntil);

    Optional<StoredReservation> findReservation(String id);

    /** Finds the reservations whose {@link StoredReservation#refundAt()} is not after {@code now}. */
    List<StoredReservation> findReservationsToRefund(Instant now);

    /** Creates or replaces a reservation. */
    void saveReservation(StoredReservation reservation);

    void deleteReservation(String id);
}
