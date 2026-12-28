package io.borrelguard.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.borrelguard.QuotaManager;
import io.borrelguard.limit.Quota;
import io.borrelguard.limit.Resource;
import io.borrelguard.storage.Storage;
import io.borrelguard.storage.jdbc.JdbcStorage;
import io.borrelguard.storage.redis.RedisStorage;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers(disabledWithoutDocker = true)
class CompleteApplicationTest {

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:8-alpine").withExposedPorts(6379);

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @RestController
    static class Application {

        private final QuotaManager manager;

        Application(QuotaManager manager) {
            this.manager = manager;
        }

        @Bean
        static Resource email() {
            return Resource.named("email").quota(Quota.of("emails").limit(2).perYear()).build();
        }

        @GetMapping("/send/{userId}")
        String send(@PathVariable("userId") String userId) {
            manager.consume("email", userId);
            return "sent";
        }
    }

    private static ConfigurableApplicationContext start(String... properties) {
        return new SpringApplicationBuilder(Application.class)
                .properties("server.port=0", "spring.datasource.url=jdbc:h2:mem:app;DB_CLOSE_DELAY=-1",
                        "spring.data.redis.host=" + REDIS.getHost(),
                        "spring.data.redis.port=" + REDIS.getMappedPort(6379))
                .properties(properties)
                .run();
    }

    private static HttpResponse<String> send(ConfigurableApplicationContext application) throws Exception {
        String port = application.getEnvironment().getProperty("local.server.port");
        URI uri = URI.create("http://localhost:" + port + "/send/ann");
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(uri).build(), BodyHandlers.ofString());
    }

    private static void assertThatTheThirdEmailIsRefused(ConfigurableApplicationContext application) throws Exception {
        assertThat(send(application).statusCode()).isEqualTo(200);
        assertThat(send(application).statusCode()).isEqualTo(200);

        HttpResponse<String> refusal = send(application);
        assertThat(refusal.statusCode()).isEqualTo(429);
        assertThat(refusal.headers().firstValueAsLong("Retry-After")).isPresent();
        assertThat(refusal.body())
                .contains("\"resource\":\"email\"", "\"limit\":2", "\"remaining\":0", "\"unit\":\"items\"");
    }

    @Test
    void usesTheDatabaseWithoutAnySetting() throws Exception {
        try (ConfigurableApplicationContext application = start()) {
            assertThat(application.getBean(Storage.class)).isInstanceOf(JdbcStorage.class);
            assertThatTheThirdEmailIsRefused(application);
        }
    }

    @Test
    void usesRedisWhenAskedTo() throws Exception {
        try (ConfigurableApplicationContext application = start("borrelguard.storage=redis", "borrelguard.cache=redis")) {
            assertThat(application.getBean(Storage.class)).isInstanceOf(RedisStorage.class);
            assertThatTheThirdEmailIsRefused(application);
        }
    }
}
