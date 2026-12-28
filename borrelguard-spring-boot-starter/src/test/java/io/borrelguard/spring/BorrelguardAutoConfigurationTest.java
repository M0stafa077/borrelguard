package io.borrelguard.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.borrelguard.LimitListener;
import io.borrelguard.QuotaManager;
import io.borrelguard.exception.LimitExceededException;
import io.borrelguard.exception.QuotaExceededException;
import io.borrelguard.limit.Quota;
import io.borrelguard.limit.Resource;
import io.borrelguard.storage.Storage;
import io.borrelguard.storage.jdbc.JdbcStorage;
import io.borrelguard.storage.memory.MemoryStorage;
import io.borrelguard.storage.redis.RedisStorage;
import io.borrelguard.usage.Usage;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.EnabledIfDockerAvailable;
import org.testcontainers.junit.jupiter.Testcontainers;

class BorrelguardAutoConfigurationTest {

    private final ApplicationContextRunner application = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    RedisScriptingAutoConfiguration.class,
                    BorrelguardAutoConfiguration.class,
                    LimitExceededAutoConfiguration.class))
            .withUserConfiguration(EmailLimits.class);

    @Configuration(proxyBeanMethods = false)
    static class EmailLimits {

        static final AtomicInteger REFUSALS = new AtomicInteger();

        @Bean
        Resource email() {
            return Resource.named("email").quota(Quota.of("emails").limit(2).perDay()).build();
        }

        @Bean
        LimitListener refusalCounter() {
            return new LimitListener() {
                @Override
                public void onRefused(LimitExceededException refusal) {
                    REFUSALS.incrementAndGet();
                }
            };
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class Database {

        @Bean
        DataSource dataSource() {
            JdbcDataSource dataSource = new JdbcDataSource();
            dataSource.setUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
            return dataSource;
        }
    }

    private static void assertThatLimitsWork(QuotaManager manager) {
        int refusalsBefore = EmailLimits.REFUSALS.get();
        manager.consume("email", "ann", Usage.items(2));
        assertThatThrownBy(() -> manager.consume("email", "ann")).isInstanceOf(QuotaExceededException.class);
        assertThatThrownBy(() -> manager.consume("email", "ann")).isInstanceOf(QuotaExceededException.class);
        assertThat(EmailLimits.REFUSALS).hasValue(refusalsBefore + 2);
    }

    @Test
    void countsInMemoryWithoutADatabase() {
        application.run(context -> {
            assertThat(context.getBean(Storage.class)).isInstanceOf(MemoryStorage.class);
            assertThatLimitsWork(context.getBean(QuotaManager.class));
        });
    }

    @Test
    void usesTheDatabaseOfTheApplication() {
        application.withUserConfiguration(Database.class)
                .withPropertyValues("borrelguard.jdbc.table-prefix=limits_", "borrelguard.cache=memory")
                .run(context -> {
                    assertThat(context.getBean(Storage.class)).isInstanceOf(JdbcStorage.class);
                    assertThatLimitsWork(context.getBean(QuotaManager.class));
                    try (var connection = context.getBean(DataSource.class).getConnection();
                            var statement = connection.createStatement()) {
                        assertThat(statement.executeQuery("SELECT * FROM limits_counter").next()).isTrue();
                    }
                });
    }

    @Test
    void prefersTheStorageOfTheApplication() {
        Storage own = Storage.inMemory();
        application.withUserConfiguration(Database.class)
                .withBean(Storage.class, () -> own)
                .run(context -> assertThat(context.getBean(Storage.class)).isSameAs(own));
    }

    @Test
    void failsClearlyWhenRedisIsMissing() {
        application.withPropertyValues("borrelguard.storage=redis")
                .run(context -> assertThat(context).getFailure().rootCause().hasMessageContaining("RedisScripting"));
    }

    @Testcontainers
    @EnabledIfDockerAvailable
    @org.junit.jupiter.api.Nested
    class WithRedis {

        @Container
        static final GenericContainer<?> SERVER = new GenericContainer<>("redis:8-alpine").withExposedPorts(6379);

        @Test
        void usesTheRedisConnectionOfTheApplication() {
            var connections = new LettuceConnectionFactory(SERVER.getHost(), SERVER.getMappedPort(6379));
            connections.afterPropertiesSet();
            connections.start();
            application.withBean(StringRedisTemplate.class, () -> new StringRedisTemplate(connections))
                    .withPropertyValues("borrelguard.storage=redis", "borrelguard.cache=redis")
                    .run(context -> {
                        assertThat(context.getBean(Storage.class)).isInstanceOf(RedisStorage.class);
                        assertThatLimitsWork(context.getBean(QuotaManager.class));
                    });
            connections.destroy();
        }
    }
}
