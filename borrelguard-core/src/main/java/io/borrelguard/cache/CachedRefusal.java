package io.borrelguard.cache;

import io.borrelguard.storage.model.Charge;
import io.borrelguard.storage.model.ReserveResult;
import io.borrelguard.storage.model.ReserveResult.Refused;
import java.time.Instant;

/**
 * A refusal that was seen before.
 *
 * @param windowStart the window in which it happened
 * @param limit       the limit at that time
 * @param amount      the amount that didn't fit
 * @param current     the usage of the window
 * @param previous    the usage of the window before
 * @param validUntil  when to ask the storage again
 */
public record CachedRefusal(
        Instant windowStart, long limit, long amount, long current, long previous, Instant validUntil) {

    static CachedRefusal of(Refused refused, Instant latestEnd) {
        Charge charge = refused.charge();
        Instant validUntil = charge.fitsAt(refused.current(), refused.previous())
                .filter(fitsAt -> fitsAt.isBefore(latestEnd))
                .orElse(latestEnd);
        return new CachedRefusal(charge.window().start(), charge.limit(), charge.amount(),
                refused.current(), refused.previous(), validUntil);
    }

    boolean appliesTo(Charge charge, Instant now) {
        return now.isBefore(validUntil)
                && charge.window().start().equals(windowStart)
                && charge.limit() <= limit
                && charge.amount() >= amount;
    }

    ReserveResult refuse(Charge charge) {
        return ReserveResult.refused(charge, current, previous);
    }
}
