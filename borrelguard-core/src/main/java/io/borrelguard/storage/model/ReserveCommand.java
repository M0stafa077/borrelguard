package io.borrelguard.storage.model;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * A request to add several charges at once: all of them, or none.
 *
 * @param consumer who uses the resource
 * @param charges  the charges to check and add, in the order in which refusals are reported
 * @param now      the time of the request
 * @param ticket   the reservation to remember, or empty if nothing needs correction later
 */
public record ReserveCommand(
        String consumer, List<Charge> charges, Instant now, Optional<ReservationTicket> ticket) {

    public ReserveCommand {
        Objects.requireNonNull(consumer, "consumer");
        Objects.requireNonNull(now, "now");
        Objects.requireNonNull(ticket, "ticket");
        charges = List.copyOf(charges);
    }

    /** Whether an earlier attempt with the same reservation ID may exist. */
    public boolean mayBeRetry() {
        return ticket.map(ReservationTicket::replayable).orElse(false);
    }
}
