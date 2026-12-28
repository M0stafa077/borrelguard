package io.borrelguard.spring;

import static io.borrelguard.usage.Unit.BYTE;
import static io.borrelguard.usage.Unit.TOKEN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.borrelguard.QuotaManager;
import io.borrelguard.exception.QuotaExceededException;
import io.borrelguard.limit.Quota;
import io.borrelguard.limit.Resource;
import io.borrelguard.usage.Unit;
import io.borrelguard.usage.Usage;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

class BorrelLimitTest {

    private static final Unit CENT = Unit.of("cents");

    private final ApplicationContextRunner application = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    BorrelguardAutoConfiguration.class, BorrelLimitAutoConfiguration.class))
            .withUserConfiguration(Limits.class)
            .withBean(UploadService.class);

    @Configuration(proxyBeanMethods = false)
    static class Limits {

        @Bean
        Resource upload() {
            return Resource.named("upload").quota(Quota.of("storage").limit(100, BYTE).perYear()).build();
        }

        @Bean
        Resource email() {
            return Resource.named("email").quota(Quota.of("emails").limit(2).perYear()).build();
        }

        @Bean
        Resource chat() {
            return Resource.named("chat")
                    .quota(Quota.of("tokens").limit(100, TOKEN).perYear())
                    .quota(Quota.of("budget").limit(50, CENT).perYear())
                    .build();
        }
    }

    record UploadRequest(String userId, long size) {}

    record UploadResult(long storedBytes) {}

    static class UploadService {

        final AtomicInteger runs = new AtomicInteger();
        final CompletableFuture<UploadResult> pending = new CompletableFuture<>();

        AtomicInteger runs() {
            return runs;
        }

        CompletableFuture<UploadResult> pending() {
            return pending;
        }

        @BorrelLimit(resource = "upload", consumer = "#request.userId", reserve = "#request.size",
                measure = "#result.storedBytes")
        public UploadResult store(UploadRequest request) {
            runs.incrementAndGet();
            return new UploadResult(request.size() / 2);
        }

        @BorrelLimit(resource = "upload", consumer = "#request.userId", reserve = "#request.size")
        public void storeUnmeasured(UploadRequest request) {
            runs.incrementAndGet();
        }

        @BorrelLimit(resource = "upload", consumer = "#p0", reserve = "#a1", measure = "#p1 - #result")
        public int storeByPosition(String userId, int size) {
            return 10;
        }

        @BorrelLimit(resource = "upload", consumer = "#request.userId", reserve = "#request.size")
        public void failWith(UploadRequest request, Throwable failure) throws Throwable {
            throw failure;
        }

        @BorrelLimit(resource = "upload", consumer = "#request.userId", reserve = "#request.size",
                measureFailure = "#failure.message.length() + #request.size / 10")
        public void failAtACost(UploadRequest request) throws IOException {
            throw new IOException("12345");
        }

        @BorrelLimit(resource = "upload", consumer = "#request.userId", reserve = "#request.size",
                requestKey = "#orderNumber")
        public void storeOnce(UploadRequest request, String orderNumber) {
            runs.incrementAndGet();
        }

        @BorrelLimit(resource = "email", consumer = "#userId")
        public void sendEmail(String userId) {}

        @BorrelLimit(resource = "chat", consumer = "#userId", reserve = "#usage")
        public void chat(String userId, Object usage) {
            runs.incrementAndGet();
        }

        @BorrelLimit(resource = "upload", consumer = "#request.userId", reserve = "#size")
        public void storeAnything(UploadRequest request, Object size) {
            runs.incrementAndGet();
        }

        @BorrelLimit(resource = "upload", consumer = "#request.userId", reserve = "#request.sise")
        public void misspelledReserve(UploadRequest request) {
            runs.incrementAndGet();
        }

        @BorrelLimit(resource = "upload", consumer = "#request.userId", reserve = "#request.size",
                measure = "#result.storedBites")
        public UploadResult misspelledMeasure(UploadRequest request) {
            return new UploadResult(1);
        }

        @BorrelLimit(resource = "upload", consumer = "#request.userId", reserve = "#request.size",
                measure = "#result.storedBytes")
        public CompletableFuture<UploadResult> storeAsync(UploadRequest request) {
            runs.incrementAndGet();
            return pending;
        }

        @BorrelLimit(resource = "upload", consumer = "#request.userId", reserve = "#request.size")
        public CompletableFuture<UploadResult> neverStarts(UploadRequest request) {
            throw new AssertionError("no thread");
        }
    }

    private static long used(QuotaManager manager, String resource, String quota) {
        return manager.usage(resource, "ann").quota(quota).used();
    }

    private void withUploads(UploadTest test) {
        application.run(context -> {
            QuotaManager manager = context.getBean(QuotaManager.class);
            test.run(context.getBean(UploadService.class), () -> used(manager, "upload", "storage"));
        });
    }

    @FunctionalInterface
    private interface UploadTest {
        void run(UploadService uploads, java.util.function.LongSupplier usedBytes) throws Throwable;
    }

    private static UploadRequest annUploads(long size) {
        return new UploadRequest("ann", size);
    }

    @Test
    void countsTheMeasuredUsageAndNotTheEstimate() {
        withUploads((uploads, usedBytes) -> {
            UploadResult result = uploads.store(annUploads(80));

            assertThat(result.storedBytes()).isEqualTo(40);
            assertThat(usedBytes.getAsLong()).isEqualTo(40);
        });
    }

    @Test
    void keepsTheEstimateWithoutAMeasure() {
        withUploads((uploads, usedBytes) -> {
            uploads.storeUnmeasured(annUploads(80));

            assertThat(usedBytes.getAsLong()).isEqualTo(80);
        });
    }

    @Test
    void usesOneItemWithoutAReserve() {
        application.run(context -> {
            context.getBean(UploadService.class).sendEmail("ann");

            assertThat(used(context.getBean(QuotaManager.class), "email", "emails")).isEqualTo(1);
        });
    }

    @Test
    void doesNotRunTheMethodWhenALimitIsReached() {
        withUploads((uploads, usedBytes) -> {
            assertThatThrownBy(() -> uploads.store(annUploads(101)))
                    .isInstanceOf(QuotaExceededException.class)
                    .hasNoCause();

            assertThat(uploads.runs()).hasValue(0);
            assertThat(usedBytes.getAsLong()).isZero();
        });
    }

    @Test
    void givesTheEstimateBackAndKeepsTheOriginalExceptionOrError() {
        withUploads((uploads, usedBytes) -> {
            for (Throwable original : List.of(
                    new IOException("disk full"), new IllegalStateException("bug"), new AssertionError("error"),
                    new Throwable("neither"))) {
                assertThatThrownBy(() -> uploads.failWith(annUploads(80), original)).isSameAs(original);
                assertThat(usedBytes.getAsLong()).isZero();
            }
        });
    }

    @Test
    void canChargeForFailedWork() {
        withUploads((uploads, usedBytes) -> {
            assertThatThrownBy(() -> uploads.failAtACost(annUploads(80))).isInstanceOf(IOException.class);

            assertThat(usedBytes.getAsLong()).isEqualTo(5 + 8);
        });
    }

    @Test
    void countsARequestKeyOnce() {
        withUploads((uploads, usedBytes) -> {
            uploads.storeOnce(annUploads(60), "order-1");
            uploads.storeOnce(annUploads(60), "order-1");

            assertThat(uploads.runs()).hasValue(2);
            assertThat(usedBytes.getAsLong()).isEqualTo(60);
        });
    }

    @Test
    void knowsTheParametersByPosition() {
        withUploads((uploads, usedBytes) -> {
            uploads.storeByPosition("ann", 70);

            assertThat(usedBytes.getAsLong()).isEqualTo(60);
        });
    }

    @Test
    void needsAUsageWhenTheQuotasHaveSeveralUnits() {
        application.run(context -> {
            UploadService service = context.getBean(UploadService.class);
            QuotaManager manager = context.getBean(QuotaManager.class);

            assertThatThrownBy(() -> service.chat("ann", 5)).hasStackTraceContaining("Return a Usage");
            assertThat(service.runs()).hasValue(0);

            service.chat("ann", Usage.tokens(30).and(Usage.of(4, CENT)));
            assertThat(used(manager, "chat", "tokens")).isEqualTo(30);
            assertThat(used(manager, "chat", "budget")).isEqualTo(4);
        });
    }

    @Test
    void acceptsOnlyAUsageOrAWholeNumber() {
        withUploads((uploads, usedBytes) -> {
            for (Object wrong : new Object[] {1.5, "10", null}) {
                assertThatThrownBy(() -> uploads.storeAnything(annUploads(1), wrong))
                        .hasMessageContaining("reserve")
                        .hasMessageContaining("storeAnything")
                        .hasStackTraceContaining("whole number");
            }
            assertThat(uploads.runs()).hasValue(0);

            for (Object right : new Object[] {(short) 1, 2, 4L, Usage.bytes(8)}) {
                uploads.storeAnything(annUploads(1), right);
            }
            assertThat(usedBytes.getAsLong()).isEqualTo(15);
        });
    }

    @Test
    void doesNotRunTheMethodWhenAnExpressionFailsBeforeIt() {
        withUploads((uploads, usedBytes) -> {
            assertThatThrownBy(() -> uploads.misspelledReserve(annUploads(10)))
                    .hasMessageContaining("#request.sise")
                    .hasMessageContaining("UploadService.misspelledReserve");
            assertThatThrownBy(() -> uploads.store(new UploadRequest(null, 10)))
                    .hasMessageContaining("consumer is missing");

            assertThat(uploads.runs()).hasValue(0);
            assertThat(usedBytes.getAsLong()).isZero();
        });
    }

    @Test
    void returnsTheResultAndKeepsTheEstimateWhenMeasuringFails() {
        withUploads((uploads, usedBytes) -> {
            assertThat(uploads.misspelledMeasure(annUploads(30))).isEqualTo(new UploadResult(1));

            assertThat(usedBytes.getAsLong()).isEqualTo(30);
        });
    }

    @Test
    void measuresAsynchronousWorkWhenItIsDone() {
        withUploads((uploads, usedBytes) -> {
            CompletableFuture<UploadResult> result = uploads.storeAsync(annUploads(80));
            assertThat(result).isNotDone();
            assertThat(usedBytes.getAsLong()).isEqualTo(80);

            uploads.pending().complete(new UploadResult(25));

            assertThat(result).isCompletedWithValue(new UploadResult(25));
            assertThat(usedBytes.getAsLong()).isEqualTo(25);
        });
    }

    @Test
    void failsTheFutureWhenALimitIsReached() {
        withUploads((uploads, usedBytes) -> {
            CompletableFuture<UploadResult> refused = uploads.storeAsync(annUploads(101));

            assertThat(failureOf(refused)).isInstanceOf(QuotaExceededException.class);
            assertThat(uploads.runs()).hasValue(0);
        });
    }

    @Test
    void givesTheOriginalFailureOfAsynchronousWork() {
        withUploads((uploads, usedBytes) -> {
            IOException original = new IOException("disk full");
            CompletableFuture<UploadResult> result = uploads.storeAsync(annUploads(80));

            uploads.pending().completeExceptionally(original);

            assertThat(failureOf(result)).isSameAs(original);
            assertThat(usedBytes.getAsLong()).isZero();
        });
    }

    @Test
    void givesTheEstimateBackWhenAsynchronousWorkDoesNotEvenStart() {
        withUploads((uploads, usedBytes) -> {
            CompletableFuture<UploadResult> result = uploads.neverStarts(annUploads(80));

            assertThat(failureOf(result)).isInstanceOf(AssertionError.class).hasMessage("no thread");
            assertThat(usedBytes.getAsLong()).isZero();
        });
    }

    private static Throwable failureOf(CompletableFuture<?> future) {
        AtomicReference<Throwable> seen = new AtomicReference<>();
        future.whenComplete((result, failure) -> seen.set(failure));
        return seen.get();
    }

    interface Archive {
        @BorrelLimit(resource = "upload", consumer = "#request.userId", reserve = "#request.size")
        void archive(UploadRequest request);
    }

    static class DiskArchive implements Archive {
        @Override
        public void archive(UploadRequest request) {}
    }

    @Test
    void worksOnTheMethodOfAnInterface() {
        application.withBean(DiskArchive.class).run(context -> {
            Archive archive = context.getBean(Archive.class);
            assertThat(AopUtils.isJdkDynamicProxy(archive)).isTrue();

            archive.archive(annUploads(70));

            assertThat(used(context.getBean(QuotaManager.class), "upload", "storage")).isEqualTo(70);
        });
    }

    static class TransactionalService {

        @Transactional
        @BorrelLimit(resource = "upload", consumer = "'ann'", reserve = "#size")
        public void store(int size) {}
    }

    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    static class Transactions {

        static final List<String> EVENTS = new ArrayList<>();

        @Bean
        PlatformTransactionManager transactionManager(QuotaManager manager) {
            return new AbstractPlatformTransactionManager() {
                @Override
                protected Object doGetTransaction() {
                    return this;
                }

                @Override
                protected void doBegin(Object transaction, TransactionDefinition definition) {
                    EVENTS.add("begin with " + used(manager, "upload", "storage") + " bytes counted");
                }

                @Override
                protected void doCommit(DefaultTransactionStatus status) {}

                @Override
                protected void doRollback(DefaultTransactionStatus status) {}
            };
        }
    }

    @Test
    void checksTheLimitsBeforeATransactionStarts() {
        application.withUserConfiguration(Transactions.class).withBean(TransactionalService.class).run(context -> {
            Transactions.EVENTS.clear();
            TransactionalService service = context.getBean(TransactionalService.class);

            assertThatThrownBy(() -> service.store(101)).isInstanceOf(QuotaExceededException.class);
            assertThat(Transactions.EVENTS).isEmpty();

            service.store(60);
            assertThat(Transactions.EVENTS).containsExactly("begin with 60 bytes counted");
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class LatePostProcessor {

        static final List<String> SEEN = new ArrayList<>();

        @Bean
        static BeanPostProcessor recorder() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String beanName) {
                    SEEN.add(beanName);
                    return bean;
                }
            };
        }
    }

    @Test
    void doesNotCreateTheManagerWhileSpringSetsUpTheProxies() {
        LatePostProcessor.SEEN.clear();
        application.withUserConfiguration(LatePostProcessor.class).run(context ->
                assertThat(LatePostProcessor.SEEN).contains("quotaManager", "borrelguardStorage", "upload"));
    }

    @RestController
    static class UploadController {

        private final UploadService uploads;

        UploadController(UploadService uploads) {
            this.uploads = uploads;
        }

        @GetMapping("/upload")
        String upload(@RequestParam("size") long size) {
            uploads.store(annUploads(size));
            return "stored";
        }
    }

    @Test
    void answersWith429WhenAControllerCallsTheMethod() {
        application.withBean(UploadController.class).run(context -> {
            MockMvc web = MockMvcBuilders.standaloneSetup(context.getBean(UploadController.class))
                    .setControllerAdvice(new LimitExceededHandler())
                    .build();

            web.perform(get("/upload?size=100")).andExpect(status().isOk());
            web.perform(get("/upload?size=101")).andExpect(status().isTooManyRequests());
        });
    }
}
