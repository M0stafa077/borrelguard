package io.borrelguard.storage.model;

/** What can happen to a charge after it was added to a counter. */
public enum ChargePolicy {

    /** Nothing. The charge is not part of a reservation. Rate limits work like this. */
    FINAL,

    /** The charge can be corrected. If the reservation expires, the charge stays. */
    KEEP_ON_EXPIRY,

    /** The charge can be corrected. If the reservation expires, the charge is given back. */
    REFUND_ON_EXPIRY
}
