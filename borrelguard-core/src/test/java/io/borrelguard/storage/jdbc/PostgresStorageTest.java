package io.borrelguard.storage.jdbc;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariConfig;
import io.borrelguard.QuotaManager;
import io.borrelguard.limit.Quota;
import io.borrelguard.limit.Resource;
import java.sql.Connection;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
class PostgresStorageTest extends JdbcStorageContract {

    @Container
    static final GenericContainer<?> SERVER = new GenericContainer<>("postgres:18-alpine")
            .withEnv("POSTGRES_PASSWORD", "secret")
            .withExposedPorts(5432)
            .waitingFor(Wait.forLogMessage(".*ready to accept connections.*", 2));

    @Override
    protected void configure(HikariConfig config) {
        config.setJdbcUrl("jdbc:postgresql://" + SERVER.getHost() + ":" + SERVER.getMappedPort(5432) + "/postgres");
        config.setUsername("postgres");
        config.setPassword("secret");
    }

    @Override
    protected SqlDialect expectedDialect() {
        return SqlDialect.POSTGRES;
    }

    @Test
    void keepsTheCountWhenTheApplicationRollsBack() throws SQLException {
        try (QuotaManager manager = QuotaManager.builder().storage(storage()).build();
                Connection application = dataSource().getConnection()) {
            manager.define(Resource.named("email").quota(Quota.of("emails").limit(5).neverResets()).build());

            application.setAutoCommit(false);
            manager.consume("email", "rollback-user");
            application.rollback();
            application.setAutoCommit(true);

            assertThat(manager.usage("email", "rollback-user").quota("emails").used()).isEqualTo(1);
        }
    }
}
