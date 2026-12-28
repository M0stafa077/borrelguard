package io.borrelguard.limit;

import io.borrelguard.exception.ConcurrencyLimitExceededException;
import io.borrelguard.exception.LimitExceededException;
import io.borrelguard.exception.Refusal;
import io.borrelguard.storage.model.ChargePolicy;
import io.borrelguard.usage.Usage;
import io.borrelguard.window.Window;
import java.util.OptionalLong;
import java.util.function.ToLongFunction;

final class Concurrency extends Limit {

    Concurrency(ToLongFunction<String> maximum) {
        super("concurrency", maximum, Window.forever());
    }

    @Override
    public String counterName(String resource) {
        return "concurrency:" + resource;
    }

    @Override
    public String unit() {
        return "running";
    }

    @Override
    long amountToReserve(Usage estimate) {
        return 1;
    }

    @Override
    public OptionalLong amountToKeep(Usage actual) {
        return OptionalLong.of(0);
    }

    @Override
    public boolean countsOnlyRunningWork() {
        return true;
    }

    @Override
    ChargePolicy chargePolicy(CrashPolicy crashPolicy) {
        return ChargePolicy.REFUND_ON_EXPIRY;
    }

    @Override
    public LimitExceededException exceeded(Refusal refusal) {
        return new ConcurrencyLimitExceededException(refusal);
    }
}
