package io.borrelguard.storage.model;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;

/** The record that a storage keeps of a reservation. */
public record StoredReservation(
        String id,
        State state,
        Instant expiresAt,
        Instant forgetAt,
        boolean replayable,
        List<StoredCharge> charges) {

    /** Where a reservation is in its life. */
    public enum State {
        /** The work is still running, or it crashed. */
        OPEN,
        /** The work is done and the real amounts are counted. */
        COMMITTED,
        /** The work failed and nothing is counted. */
        RELEASED
    }

    public StoredReservation {
        charges = List.copyOf(charges);
    }

    public static StoredReservation of(ReservationTicket ticket, List<Charge> charges) {
        return new StoredReservation(
                ticket.id(),
                ticket.committed() ? State.COMMITTED : State.OPEN,
                ticket.expiresAt(),
                ticket.forgetAt(),
                ticket.replayable(),
                charges.stream().filter(Charge::isAdjustable).map(StoredCharge::of).toList());
    }

    /** When the storage must refund this reservation, or empty if there is nothing to refund. */
    public Optional<Instant> refundAt() {
        boolean refundable = state == State.OPEN && charges.stream().anyMatch(StoredCharge::isRefundable);
        return refundable ? Optional.of(expiresAt) : Optional.empty();
    }

    /** Whether a retry with the same ID is already paid for by this reservation. */
    public boolean coversRetryAt(Instant now) {
        return switch (state) {
            case OPEN -> now.isBefore(expiresAt);
            case COMMITTED -> now.isBefore(forgetAt);
            case RELEASED -> false;
        };
    }

    public StoredReservation withState(State newState) {
        return new StoredReservation(id, newState, expiresAt, forgetAt, replayable, charges);
    }

    public StoredReservation withCharges(UnaryOperator<StoredCharge> change) {
        List<StoredCharge> changed = charges.stream().map(change).toList();
        return new StoredReservation(id, state, expiresAt, forgetAt, replayable, changed);
    }
}
