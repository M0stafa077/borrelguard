package io.borrelguard.storage.jdbc;

import com.zaxxer.hikari.HikariConfig;
import java.time.Duration;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
class SqlServerStorageTest extends JdbcStorageContract {

    private static final String PASSWORD = "Str0ng-Secret";

    @Container
    static final GenericContainer<?> SERVER = new GenericContainer<>("mcr.microsoft.com/mssql/server:2022-latest")
            .withCreateContainerCmdModifier(command -> command.withPlatform("linux/amd64"))
            .withEnv("ACCEPT_EULA", "Y")
            .withEnv("MSSQL_SA_PASSWORD", PASSWORD)
            .withExposedPorts(1433)
            .waitingFor(Wait.forLogMessage(".*Recovery is complete.*", 1))
            .withStartupTimeout(Duration.ofMinutes(5));

    @Override
    protected void configure(HikariConfig config) {
        config.setJdbcUrl("jdbc:sqlserver://" + SERVER.getHost() + ":" + SERVER.getMappedPort(1433)
                + ";encrypt=false");
        config.setUsername("sa");
        config.setPassword(PASSWORD);
    }

    @Override
    protected SqlDialect expectedDialect() {
        return SqlDialect.SQL_SERVER;
    }
}
