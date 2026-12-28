package io.borrelguard;

import static io.borrelguard.usage.Unit.GB;
import static io.borrelguard.usage.Unit.MINUTE;
import static io.borrelguard.usage.Unit.TOKEN;
import static org.assertj.core.api.Assertions.assertThat;

import io.borrelguard.limit.Quota;
import io.borrelguard.limit.Rate;
import io.borrelguard.limit.Resource;
import io.borrelguard.storage.Storage;
import io.borrelguard.usage.LimitStatus;
import io.borrelguard.usage.Unit;
import io.borrelguard.usage.Usage;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

class ReadmeExamplesTest {

    private final QuotaManager manager = QuotaManager.builder().storage(Storage.inMemory()).build();

    record UploadRequest(String userId, byte[] file) {
        long fileSize() {
            return file.length;
        }
    }

    record UploadResult(long actualSize) {}

    record ChatRequest(String userId, String prompt) {}

    record Answer(String text, long tokens, long cents) {}

    record Email(String userId, String teamId) {}

    record ReportRequest(String userId, long orderNumber) {}

    @Test
    void quickStart() {
        manager.define(Resource.named("file-upload")
                .quota(Quota.of("storage").limit(10, GB).perMonth())
                .rateLimit(Rate.of(10).perMinute())
                .build());

        var upload = manager.protect("file-upload", UploadRequest.class)
                .forConsumer(request -> request.userId())
                .reserve(request -> Usage.bytes(request.fileSize()))
                .action(request -> new UploadResult(request.file().length - 1))
                .measure(result -> Usage.bytes(result.actualSize()));

        UploadResult result = upload.execute(new UploadRequest("ann", new byte[100]));

        assertThat(result.actualSize()).isEqualTo(99);
        LimitStatus storage = manager.usage("file-upload", "ann").quota("storage");
        assertThat(storage.used()).isEqualTo(99);
        assertThat(storage.resetsAt()).isPresent();
    }

    @Test
    void knownCost() {
        manager.define(Resource.named("email").quota(Quota.of("emails").limit(500).perDay()).build());

        manager.consume("email", "ann");
        manager.consume("email", "ann", Usage.items(20));

        assertThat(manager.usage("email", "ann").quota("emails").used()).isEqualTo(21);
    }

    @Test
    void tokensAndMoney() {
        Unit cent = Unit.of("cents");
        manager.define(Resource.named("chat")
                .quota(Quota.of("tokens").limit(1_000_000, TOKEN).perMonth())
                .quota(Quota.of("budget").limit(2_000, cent).perMonth())
                .maxConcurrent(3)
                .build());

        var chat = manager.protect("chat", ChatRequest.class)
                .forConsumer(request -> request.userId())
                .reserve(request -> Usage.tokens(4_000).and(Usage.of(5, cent)))
                .action(request -> new Answer("Hello", 1_200, 2))
                .measure(answer -> Usage.tokens(answer.tokens()).and(Usage.of(answer.cents(), cent)));
        chat.execute(new ChatRequest("ann", "Hi"));

        assertThat(manager.usage("chat", "ann").quota("tokens").used()).isEqualTo(1_200);
        assertThat(manager.usage("chat", "ann").quota("budget").used()).isEqualTo(2);
    }

    @Test
    void asynchronousWork() {
        manager.define(Resource.named("chat").quota(Quota.of("tokens").limit(1_000_000, TOKEN).perMonth()).build());

        var chat = manager.protect("chat", ChatRequest.class)
                .forConsumer(request -> request.userId())
                .reserve(request -> Usage.tokens(4_000))
                .asyncAction(request -> CompletableFuture.supplyAsync(() -> new Answer("Hello", 1_200, 2)))
                .measure(answer -> Usage.tokens(answer.tokens()));

        CompletableFuture<Answer> answer = chat.execute(new ChatRequest("ann", "Hi"));

        assertThat(answer.join().text()).isEqualTo("Hello");
        assertThat(manager.usage("chat", "ann").quota("tokens").used()).isEqualTo(1_200);
    }

    @Test
    void seats() {
        manager.define(Resource.named("seat").quota(Quota.of("seats").limit(25).neverResets()).build());

        manager.consume("seat", "team-1");
        manager.giveBack("seat", "team-1", Usage.one());
        manager.setUsage("seat", "team-1", Usage.items(12));

        assertThat(manager.usage("seat", "team-1").quota("seats").remaining()).isEqualTo(13);
    }

    @Test
    void userAndTeam() {
        manager.define(Resource.named("user-email").quota(Quota.of("user-emails").limit(5).perDay()).build());
        manager.define(Resource.named("team-email").quota(Quota.of("team-emails").limit(50).perDay()).build());

        var forUser = manager.protect("user-email", Email.class)
                .forConsumer(email -> email.userId())
                .action(email -> "sent");
        var forTeam = manager.protect("team-email", Email.class)
                .forConsumer(email -> email.teamId())
                .action(email -> forUser.execute(email));

        assertThat(forTeam.execute(new Email("ann", "team-1"))).isEqualTo("sent");
        assertThat(manager.usage("team-email", "team-1").quota("team-emails").used()).isEqualTo(1);
    }

    @Test
    void retries() {
        manager.define(Resource.named("report").quota(Quota.of("reports").limit(5).perDay()).build());

        var report = manager.protect("report", ReportRequest.class)
                .forConsumer(request -> request.userId())
                .requestKey(request -> request.orderNumber())
                .action(request -> "report");
        report.execute(new ReportRequest("ann", 7));
        report.execute(new ReportRequest("ann", 7));

        assertThat(manager.usage("report", "ann").quota("reports").used()).isEqualTo(1);
    }

    @Test
    void workThatEndsSomewhereElse() {
        manager.define(Resource.named("video-render").quota(Quota.of("video").limit(60, MINUTE).perMonth()).build());

        Reservation reservation = manager.reserve("video-render", "ann", Usage.of(10, MINUTE));
        manager.resume("video-render", "ann", reservation.id()).commit(Usage.of(Duration.ofMinutes(7)));

        assertThat(manager.usage("video-render", "ann").quota("video").used())
                .isEqualTo(Duration.ofMinutes(7).toMillis());
    }
}
