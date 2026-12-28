package io.borrelguard.storage.jdbc;

import io.borrelguard.exception.StorageException;
import io.borrelguard.storage.Ledger;
import io.borrelguard.storage.TransactionalStorage;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import javax.sql.DataSource;

/**
 * Counts in a SQL database.
 *
 * <p>The tables are created when the storage is built. To create them yourself, for example with Flyway,
 * turn that off and use the statements from {@link Builder#schemaSql()}.
 *
 * <pre>{@code
 * Storage storage = JdbcStorage.builder(dataSource)
 *         .tablePrefix("billing.quota_")
 *         .createTables(false)
 *         .build();
 * }</pre>
 */
public final class JdbcStorage extends TransactionalStorage {

    private static final int MAX_LOCK_ATTEMPTS = 5;
    private static final Duration KEEP_UNUSED_CONSUMERS = Duration.ofDays(1);

    private final JdbcTransactions transactions;
    private final JdbcSchema schema;

    private JdbcStorage(JdbcTransactions transactions, JdbcSchema schema) {
        this.transactions = transactions;
        this.schema = schema;
    }

    public static Builder builder(DataSource dataSource) {
        return new Builder(dataSource);
    }

    @Override
    protected <R> R inTransaction(String consumer, Function<Ledger, R> work) {
        StorageException registrationFailure = null;
        for (int attempt = 1; attempt <= MAX_LOCK_ATTEMPTS; attempt++) {
            Optional<R> result = transactions.run(session -> lock(session, consumer)
                    ? Optional.of(work.apply(new JdbcLedger(session, schema, consumer)))
                    : Optional.empty());
            if (result.isPresent()) {
                return result.get();
            }
            registrationFailure = tryToRegister(consumer);
        }
        throw new StorageException("Could not lock the consumer after several attempts", registrationFailure);
    }

    private boolean lock(JdbcSession session, String consumer) {
        String sql = "UPDATE " + schema.consumers + " SET lock_count = lock_count + 1, touched_at = ?"
                + " WHERE consumer = ?";
        return session.update(sql, System.currentTimeMillis(), consumer) == 1;
    }

    private StorageException tryToRegister(String consumer) {
        String sql = "INSERT INTO " + schema.consumers + " (consumer, lock_count, touched_at) VALUES (?, ?, ?)";
        try {
            transactions.run(session -> session.update(sql, consumer, 0L, System.currentTimeMillis()));
            return null;
        } catch (StorageException e) {
            return e;
        }
    }

    @Override
    protected Collection<String> findConsumersToRefund(Instant now) {
        String sql = "SELECT DISTINCT consumer FROM " + schema.reservations + " WHERE refund_at <= ?";
        return transactions.run(session ->
                session.query(sql, row -> row.getString("consumer"), now.toEpochMilli()));
    }

    @Override
    protected void deleteForgotten(Instant now) {
        deleteUpTo(schema.counters, "keep_until", now.toEpochMilli());
        deleteUpTo(schema.reservations, "forget_at", now.toEpochMilli());
        deleteUpTo(schema.consumers, "touched_at",
                System.currentTimeMillis() - KEEP_UNUSED_CONSUMERS.toMillis());
    }

    private void deleteUpTo(String table, String column, long time) {
        String sql = "DELETE FROM " + table + " WHERE " + column + " <= ?";
        transactions.run(session -> session.update(sql, time));
    }

    /** Builds a {@link JdbcStorage}. */
    public static final class Builder {

        private final DataSource dataSource;
        private SqlDialect dialect;
        private JdbcSchema schema = new JdbcSchema("borrelguard_");
        private boolean createTables = true;

        private Builder(DataSource dataSource) {
            this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
        }

        /** Names the database. Without this, the storage asks the connection. */
        public Builder dialect(SqlDialect dialect) {
            this.dialect = Objects.requireNonNull(dialect, "dialect");
            return this;
        }

        /** The start of every table name, optionally with a schema. The default is {@code borrelguard_}. */
        public Builder tablePrefix(String prefix) {
            this.schema = new JdbcSchema(prefix);
            return this;
        }

        /** Whether to create missing tables. The default is true. */
        public Builder createTables(boolean createTables) {
            this.createTables = createTables;
            return this;
        }

        /** The statements that create the tables, for your own migration tool. */
        public List<String> schemaSql() {
            return schema.tables(findDialect()).stream()
                    .flatMap(table -> table.statements().stream())
                    .toList();
        }

        /** @throws StorageException if the database can't be reached or refuses to create the tables */
        public JdbcStorage build() {
            SqlDialect usedDialect = findDialect();
            var transactions = new JdbcTransactions(dataSource, usedDialect.isolationLevel());
            if (createTables) {
                new JdbcTableCreator(transactions).createMissing(schema.tables(usedDialect));
            }
            return new JdbcStorage(transactions, schema);
        }

        private SqlDialect findDialect() {
            if (dialect != null) {
                return dialect;
            }
            try (Connection connection = dataSource.getConnection()) {
                return SqlDialect.detect(connection);
            } catch (SQLException e) {
                throw new StorageException("Could not find out which database this is", e);
            }
        }
    }
}
