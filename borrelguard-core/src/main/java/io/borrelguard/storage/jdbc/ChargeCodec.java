package io.borrelguard.storage.jdbc;

import io.borrelguard.storage.model.ChargePolicy;
import io.borrelguard.storage.model.Counter;
import io.borrelguard.storage.model.StoredCharge;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

final class ChargeCodec {

    private static final String BETWEEN_CHARGES = ";";
    private static final String BETWEEN_FIELDS = "|";

    private ChargeCodec() {}

    static String encode(List<StoredCharge> charges) {
        return charges.stream().map(ChargeCodec::encode).collect(Collectors.joining(BETWEEN_CHARGES));
    }

    static List<StoredCharge> decode(String text) {
        if (text == null || text.isEmpty()) {
            return List.of();
        }
        return Arrays.stream(text.split(BETWEEN_CHARGES)).map(ChargeCodec::decodeOne).toList();
    }

    private static String encode(StoredCharge charge) {
        return String.join(BETWEEN_FIELDS,
                charge.counter().limit(),
                Long.toString(charge.counter().windowStart().toEpochMilli()),
                Long.toString(charge.amount()),
                charge.policy().name(),
                Long.toString(charge.keepUntil().toEpochMilli()));
    }

    private static StoredCharge decodeOne(String text) {
        String[] fields = text.split("\\" + BETWEEN_FIELDS);
        return new StoredCharge(
                new Counter(fields[0], instant(fields[1])),
                Long.parseLong(fields[2]),
                ChargePolicy.valueOf(fields[3]),
                instant(fields[4]));
    }

    private static Instant instant(String millis) {
        return Instant.ofEpochMilli(Long.parseLong(millis));
    }
}
