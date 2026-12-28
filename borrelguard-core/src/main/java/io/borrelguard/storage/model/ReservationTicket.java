package io.borrelguard.storage.model;

import java.time.Instant;
import java.util.Objects;

/**
 * Asks the storage to remember a reservation, so that its charges can be corrected later.
 *
 * @param id         unique for one consumer
 * @param expiresAt  when the storage must assume that the work crashed
 * @param forgetAt   when the storage may delete the record
 * @param replayable whether the ID comes from the caller, who may send it again on a retry. A replayable
 *                   record stays until {@code forgetAt}. Others go away as soon as the work is finished
 * @param committed  whether the charges are final from the start, because no work follows
 */
public record ReservationTicket(
        String id, Instant expiresAt, Instant forgetAt, boolean replayable, boolean committed) {

    public ReservationTicket {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(expiresAt, "expiresAt");
        Objects.requireNonNull(forgetAt, "forgetAt");
    }
}
