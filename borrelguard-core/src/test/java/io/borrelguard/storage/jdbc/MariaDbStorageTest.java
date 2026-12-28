package io.borrelguard.storage.jdbc;

import com.zaxxer.hikari.HikariConfig;
import java.time.Duration;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
class MariaDbStorageTest extends JdbcStorageContract {

    @Container
    static final GenericContainer<?> SERVER = new GenericContainer<>("mariadb:11.8")
            .withEnv("MARIADB_ROOT_PASSWORD", "secret")
            .withEnv("MARIADB_DATABASE", "test")
            .withExposedPorts(3306)
            .waitingFor(Wait.forLogMessage(".*port: 3306 .*", 1))
            .withStartupTimeout(Duration.ofMinutes(3));

    @Override
    protected void configure(HikariConfig config) {
        config.setJdbcUrl("jdbc:mariadb://" + SERVER.getHost() + ":" + SERVER.getMappedPort(3306) + "/test");
        config.setUsername("root");
        config.setPassword("secret");
    }

    @Override
    protected SqlDialect expectedDialect() {
        return SqlDialect.MARIADB;
    }
}
