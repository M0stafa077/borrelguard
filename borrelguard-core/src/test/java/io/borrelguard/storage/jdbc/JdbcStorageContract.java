package io.borrelguard.storage.jdbc;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.borrelguard.storage.Storage;
import io.borrelguard.storage.StorageContract;
import io.borrelguard.storage.model.Counter;
import io.borrelguard.storage.model.CounterUpdate;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestInstance.Lifecycle;

@TestInstance(Lifecycle.PER_CLASS)
abstract class JdbcStorageContract extends StorageContract {

    private static final Instant NOW = Instant.parse("2090-03-15T12:00:00Z");

    private HikariDataSource dataSource;

    protected abstract void configure(HikariConfig config);

    protected abstract SqlDialect expectedDialect();

    @BeforeAll
    void connect() {
        HikariConfig config = new HikariConfig();
        config.setMaximumPoolSize(16);
        configure(config);
        dataSource = new HikariDataSource(config);
    }

    @AfterAll
    void disconnect() {
        if (dataSource != null) {
            dataSource.close();
        }
    }

    protected final DataSource dataSource() {
        return dataSource;
    }

    @Override
    protected Storage storage() {
        return Storage.jdbc(dataSource);
    }

    @Test
    void recognizesTheDatabase() throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            assertThat(SqlDialect.detect(connection)).isEqualTo(expectedDialect());
        }
    }

    @Test
    void createsTheTablesOnceWhenManyInstancesStart() throws Exception {
        String prefix = newPrefix();
        ExecutorService instances = Executors.newFixedThreadPool(8);
        try {
            List<Future<JdbcStorage>> starting = IntStream.range(0, 8)
                    .mapToObj(i -> instances.submit(() ->
                            JdbcStorage.builder(dataSource).tablePrefix(prefix).build()))
                    .toList();
            for (Future<JdbcStorage> instance : starting) {
                assertThat(countAndRead(instance.get(), "consumer")).isPositive();
            }
        } finally {
            instances.shutdownNow();
        }
    }

    @Test
    void worksWithTablesFromAMigrationTool() throws SQLException {
        JdbcStorage.Builder builder = JdbcStorage.builder(dataSource).tablePrefix(newPrefix()).createTables(false);
        try (Connection connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            for (String sql : builder.schemaSql()) {
                statement.execute(sql);
            }
        }

        assertThat(countAndRead(builder.build(), "consumer")).isEqualTo(1);
    }

    @Test
    void leavesTheSharedConnectionsAsTheyWere() throws SQLException {
        countAndRead(storage(), "consumer-" + UUID.randomUUID());

        try (Connection connection = dataSource.getConnection()) {
            assertThat(connection.getAutoCommit()).isTrue();
        }
    }

    private static long countAndRead(Storage storage, String consumer) {
        Counter counter = new Counter("quota:test", Instant.EPOCH);
        storage.update(consumer, List.of(CounterUpdate.add(counter, 1, NOW.plusSeconds(60))));
        return storage.read(consumer, List.of(counter), NOW).get(0);
    }

    private static String newPrefix() {
        return "t" + UUID.randomUUID().toString().substring(0, 8) + "_";
    }
}
