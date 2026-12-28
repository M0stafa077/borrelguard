package io.borrelguard.limit;

/**
 * What happens to a reserved quota when the work never reports back, for example because the application
 * crashed. borrelguard can't know whether the resource was used, so you choose.
 */
public enum CrashPolicy {

    /** Keep the estimate counted. This protects your costs, and it is the default. */
    CHARGE_ESTIMATE,

    /** Give the estimate back when the reservation times out. This is kinder to the consumer. */
    REFUND
}
