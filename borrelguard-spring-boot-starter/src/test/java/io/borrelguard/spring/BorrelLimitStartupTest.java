package io.borrelguard.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.borrelguard.QuotaManager;
import io.borrelguard.limit.Quota;
import io.borrelguard.limit.Resource;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Lazy;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

class BorrelLimitStartupTest {

    private final ApplicationContextRunner application = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    BorrelguardAutoConfiguration.class, BorrelLimitAutoConfiguration.class))
            .withUserConfiguration(Limits.class);

    @Configuration(proxyBeanMethods = false)
    static class Limits {

        @Bean
        Resource email() {
            return Resource.named("email").quota(Quota.of("emails").limit(2).perDay()).build();
        }
    }

    private void assertThatItFails(Class<?> service, String... messageParts) {
        application.withBean(service).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure())
                    .hasMessageContaining("@BorrelLimit")
                    .hasMessageContaining(service.getName() + ".send")
                    .hasMessageContainingAll(messageParts);
        });
    }

    static class UnknownResource {
        @BorrelLimit(resource = "emial", consumer = "#userId")
        public void send(String userId) {}
    }

    @Test
    void needsADefinedResource() {
        assertThatItFails(UnknownResource.class, "Unknown resource 'emial'", "[email]", "Resource bean");
    }

    static class SyntaxError {
        @BorrelLimit(resource = "email", consumer = "#userId", reserve = "1 +* 2")
        public void send(String userId) {}
    }

    static class EmptyConsumer {
        @BorrelLimit(resource = "email", consumer = "")
        public void send(String userId) {}
    }

    @Test
    void needsValidExpressions() {
        assertThatItFails(SyntaxError.class, "reserve", "1 +* 2");
        assertThatItFails(EmptyConsumer.class, "consumer");
    }

    static class UnknownVariable {
        @BorrelLimit(resource = "email", consumer = "#user")
        public void send(String userId) {}
    }

    static class NestedUnknownVariable {
        @BorrelLimit(resource = "email", consumer = "#userId", reserve = "{1, 2}.?[#this > #minimum].size()")
        public void send(String userId) {}
    }

    static class ResultBeforeTheWork {
        @BorrelLimit(resource = "email", consumer = "#userId", reserve = "#result")
        public int send(String userId) {
            return 1;
        }
    }

    static class FailureInMeasure {
        @BorrelLimit(resource = "email", consumer = "#userId", measure = "#failure == null ? 1 : 2")
        public void send(String userId) {}
    }

    static class MissingHash {
        @BorrelLimit(resource = "email", consumer = "userId.toString()")
        public void send(String userId) {}
    }

    @Test
    void needsKnownVariables() {
        assertThatItFails(UnknownVariable.class, "consumer", "#user", "#userId", "#p0", "-parameters");
        assertThatItFails(NestedUnknownVariable.class, "reserve", "#minimum");
        assertThatItFails(ResultBeforeTheWork.class, "reserve", "#result");
        assertThatItFails(FailureInMeasure.class, "measure", "#failure");
        assertThatItFails(MissingHash.class, "consumer", "#userId");
    }

    static class PrivateMethod {
        @BorrelLimit(resource = "email", consumer = "#userId")
        private void send(String userId) {}
    }

    static class StaticMethod {
        @BorrelLimit(resource = "email", consumer = "#userId")
        public static void send(String userId) {}
    }

    static class FinalMethod {
        @BorrelLimit(resource = "email", consumer = "#userId")
        public final void send(String userId) {}
    }

    static final class FinalClass {
        @BorrelLimit(resource = "email", consumer = "#userId")
        public void send(String userId) {}
    }

    static class HiddenByAnInterface implements Runnable {
        @Override
        public void run() {}

        @BorrelLimit(resource = "email", consumer = "#userId")
        public void send(String userId) {}
    }

    @Test
    void needsAMethodThatSpringCanIntercept() {
        assertThatItFails(PrivateMethod.class, "private", "public");
        assertThatItFails(StaticMethod.class, "static");
        assertThatItFails(FinalMethod.class, "final");
        assertThatItFails(FinalClass.class, "class is final");
        assertThatItFails(HiddenByAnInterface.class, "interface", "spring.aop.proxy-target-class");
    }

    static class ReturnsMono {
        @BorrelLimit(resource = "email", consumer = "#userId")
        public Mono<String> send(String userId) {
            return Mono.empty();
        }
    }

    static class ReturnsFlux {
        @BorrelLimit(resource = "email", consumer = "#userId")
        public Flux<String> send(String userId) {
            return Flux.empty();
        }
    }

    static class ReturnsFuture {
        @BorrelLimit(resource = "email", consumer = "#userId")
        public Future<String> send(String userId) {
            return new CompletableFuture<>();
        }
    }

    static class ReturnsCallable {
        @BorrelLimit(resource = "email", consumer = "#userId")
        public Callable<String> send(String userId) {
            return () -> "sent";
        }
    }

    static class OwnFuture<T> extends CompletableFuture<T> {}

    static class ReturnsOwnFuture {
        @BorrelLimit(resource = "email", consumer = "#userId")
        public OwnFuture<String> send(String userId) {
            return new OwnFuture<>();
        }
    }

    @Test
    void needsAReturnTypeThatTellsWhenTheWorkIsDone() {
        assertThatItFails(ReturnsMono.class, "Mono", "CompletableFuture");
        assertThatItFails(ReturnsFlux.class, "Flux", "CompletableFuture");
        assertThatItFails(ReturnsFuture.class, "Future", "CompletableFuture");
        assertThatItFails(ReturnsCallable.class, "Callable", "CompletableFuture");
        assertThatItFails(ReturnsOwnFuture.class, "OwnFuture", "CompletableFuture");
    }

    static class Correct {
        @BorrelLimit(resource = "email", consumer = "#userId", reserve = "{1, 2}.?[#this > 1].size()",
                measure = "#result.length()", measureFailure = "#failure == null ? 0 : 1", requestKey = "#p0")
        public String send(String userId) {
            return "1";
        }

        @BorrelLimit(resource = "email", consumer = "#a0")
        public CompletionStage<String> sendLater(String userId) {
            return CompletableFuture.completedFuture("sent");
        }

        @BorrelLimit(resource = "email", consumer = "T(java.util.Objects).toString(#userId)")
        void sendInsideThePackage(String userId) {}
    }

    @Test
    void acceptsCorrectMethods() {
        application.withBean(Correct.class).run(context -> assertThat(context).hasNotFailed());
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @Import(Limits.class)
    static class CompleteApplication {}

    private static SpringApplicationBuilder completeApplicationWith(Class<?> service) {
        return new SpringApplicationBuilder(CompleteApplication.class, service)
                .web(WebApplicationType.NONE)
                .properties("borrelguard.storage=memory");
    }

    @Test
    void isPartOfTheAutoConfiguration() {
        try (var context = completeApplicationWith(HiddenByAnInterface.class).run()) {
            context.getBean(HiddenByAnInterface.class).send("ann");

            assertThat(context.getBean(QuotaManager.class).usage("email", "ann").quota("emails").used()).isEqualTo(1);
        }
    }

    @Test
    void checksAnApplicationWithLazyInitialization() {
        assertThatThrownBy(() -> completeApplicationWith(UnknownVariable.class).lazyInitialization(true).run())
                .hasMessageContaining("UnknownVariable.send");
    }

    @Configuration(proxyBeanMethods = false)
    static class LazyService {
        @Bean
        @Lazy
        UnknownVariable unknownVariable() {
            throw new AssertionError("The check must not create this bean");
        }
    }

    @Test
    void checksLazyBeansWithoutCreatingThem() {
        application.withUserConfiguration(LazyService.class).run(context ->
                assertThat(context.getStartupFailure()).hasMessageContaining("UnknownVariable.send"));
    }
}
