package io.borrelguard.storage.jdbc;

import java.util.List;
import java.util.regex.Pattern;

final class JdbcSchema {

    private static final Pattern SAFE_PREFIX = Pattern.compile("([A-Za-z_][A-Za-z0-9_]*\\.)?[A-Za-z_][A-Za-z0-9_]*");

    final String consumers;
    final String counters;
    final String reservations;

    JdbcSchema(String prefix) {
        if (!SAFE_PREFIX.matcher(prefix).matches()) {
            throw new IllegalArgumentException(
                    "A table prefix may contain letters, digits, underscores and one schema name, but was: " + prefix);
        }
        consumers = prefix + "consumer";
        counters = prefix + "counter";
        reservations = prefix + "reservation";
    }

    List<Table> tables(SqlDialect dialect) {
        String number = dialect.numberType();
        return List.of(
                new Table(consumers, List.of("""
                        CREATE TABLE %s (
                            consumer   %s NOT NULL PRIMARY KEY,
                            lock_count %s NOT NULL,
                            touched_at %s NOT NULL
                        )""".formatted(consumers, dialect.text(200), number, number))),
                new Table(counters, List.of("""
                        CREATE TABLE %s (
                            consumer     %s NOT NULL,
                            limit_name   %s NOT NULL,
                            window_start %s NOT NULL,
                            used         %s NOT NULL,
                            keep_until   %s NOT NULL,
                            PRIMARY KEY (consumer, limit_name, window_start)
                        )""".formatted(counters, dialect.text(200), dialect.text(80), number, number, number),
                        createIndex(counters, "keep_until"))),
                new Table(reservations, List.of("""
                        CREATE TABLE %s (
                            consumer   %s NOT NULL,
                            id         %s NOT NULL,
                            state      %s NOT NULL,
                            expires_at %s NOT NULL,
                            forget_at  %s NOT NULL,
                            refund_at  %s,
                            replayable %s NOT NULL,
                            charges    %s,
                            PRIMARY KEY (consumer, id)
                        )""".formatted(reservations, dialect.text(200), dialect.text(160), dialect.text(10),
                                number, number, number, number, dialect.text(3000)),
                        createIndex(reservations, "refund_at"),
                        createIndex(reservations, "forget_at"))));
    }

    private static String createIndex(String table, String column) {
        String tableWithoutSchema = table.substring(table.lastIndexOf('.') + 1);
        return "CREATE INDEX %s_%s ON %s (%s)".formatted(tableWithoutSchema, column, table, column);
    }

    record Table(String name, List<String> statements) {}
}
