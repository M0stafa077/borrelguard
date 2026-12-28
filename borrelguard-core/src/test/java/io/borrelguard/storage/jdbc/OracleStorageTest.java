package io.borrelguard.storage.jdbc;

import com.zaxxer.hikari.HikariConfig;
import java.time.Duration;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
class OracleStorageTest extends JdbcStorageContract {

    @Container
    static final GenericContainer<?> SERVER = new GenericContainer<>("gvenzl/oracle-free:23-slim-faststart")
            .withEnv("ORACLE_PASSWORD", "secret")
            .withEnv("APP_USER", "test")
            .withEnv("APP_USER_PASSWORD", "secret")
            .withExposedPorts(1521)
            .waitingFor(Wait.forLogMessage(".*DATABASE IS READY TO USE!.*", 1))
            .withStartupTimeout(Duration.ofMinutes(5));

    @Override
    protected void configure(HikariConfig config) {
        config.setJdbcUrl("jdbc:oracle:thin:@//" + SERVER.getHost() + ":" + SERVER.getMappedPort(1521) + "/FREEPDB1");
        config.setUsername("test");
        config.setPassword("secret");
    }

    @Override
    protected SqlDialect expectedDialect() {
        return SqlDialect.ORACLE;
    }
}
