package io.borrelguard.storage.model;

import java.time.Instant;

/**
 * What a reservation currently adds to one counter.
 *
 * @param amount    the amount that is in the counter now. It is 0 after a refund
 * @param keepUntil when the counter may be deleted
 */
public record StoredCharge(Counter counter, long amount, ChargePolicy policy, Instant keepUntil) {

    static StoredCharge of(Charge charge) {
        return new StoredCharge(charge.counter(), charge.amount(), charge.policy(), charge.window().keepUntil());
    }

    public StoredCharge withAmount(long newAmount) {
        return new StoredCharge(counter, newAmount, policy, keepUntil);
    }

    public boolean isRefundable() {
        return policy == ChargePolicy.REFUND_ON_EXPIRY && amount > 0;
    }
}
