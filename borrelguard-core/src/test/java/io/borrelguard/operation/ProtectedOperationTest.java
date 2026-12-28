package io.borrelguard.operation;

import static io.borrelguard.usage.Unit.GB;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.borrelguard.QuotaManager;
import io.borrelguard.exception.QuotaExceededException;
import io.borrelguard.limit.Quota;
import io.borrelguard.limit.Rate;
import io.borrelguard.limit.Resource;
import io.borrelguard.storage.Storage;
import io.borrelguard.usage.Usage;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class ProtectedOperationTest {

    private static final long ONE_GB = 1_000_000_000;

    private final QuotaManager manager = QuotaManager.builder().storage(Storage.inMemory()).build()
            .define(Resource.named("file-upload")
                    .quota(Quota.of("storage").limit(10, GB).perMonth())
                    .rateLimit(Rate.of(10).perMinute())
                    .build())
            .define(Resource.named("email").quota(Quota.of("emails").limit(2).perDay()).build());

    private final AtomicInteger uploads = new AtomicInteger();

    @AfterEach
    void close() {
        manager.close();
    }

    private record UploadRequest(String userId, long fileSize) {}

    private record UploadResult(long actualSize) {}

    private UploadResult store(UploadRequest request) {
        uploads.incrementAndGet();
        return new UploadResult(request.fileSize() / 2);
    }

    private long usedStorage() {
        return manager.usage("file-upload", "ann").quota("storage").used();
    }

    @Test
    void reservesRunsAndMeasures() {
        var upload = manager.protect("file-upload", UploadRequest.class)
                .forConsumer(request -> request.userId())
                .reserve(request -> Usage.bytes(request.fileSize()))
                .action(request -> store(request))
                .measure(result -> Usage.bytes(result.actualSize()));

        UploadResult result = upload.execute(new UploadRequest("ann", 4 * ONE_GB));

        assertThat(result.actualSize()).isEqualTo(2 * ONE_GB);
        assertThat(usedStorage()).isEqualTo(2 * ONE_GB);
    }

    @Test
    void doesNotRunTheWorkWhenALimitIsReached() {
        var upload = manager.protect("file-upload", UploadRequest.class)
                .forConsumer(UploadRequest::userId)
                .reserve(request -> Usage.bytes(request.fileSize()))
                .action(this::store);

        assertThatThrownBy(() -> upload.execute(new UploadRequest("ann", 11 * ONE_GB)))
                .isInstanceOf(QuotaExceededException.class)
                .hasMessage("The quota 'storage' has 10000000000 of 10000000000 bytes left, "
                        + "but 'file-upload' asked for 11000000000.");
        assertThat(uploads).hasValue(0);
    }

    @Test
    void countsOneItemWhenNothingElseIsSaid() {
        var send = manager.protect("email", String.class)
                .forConsumer(userId -> userId)
                .action(userId -> "sent to " + userId);

        assertThat(send.execute("ann")).isEqualTo("sent to ann");
        send.execute("ann");

        assertThatThrownBy(() -> send.execute("ann")).isInstanceOf(QuotaExceededException.class);
    }

    @Test
    void givesTheEstimateBackAndKeepsTheTypeOfTheErrorWhenTheWorkFails() {
        var upload = manager.protect("file-upload", UploadRequest.class)
                .forConsumer(UploadRequest::userId)
                .reserve(request -> Usage.bytes(request.fileSize()))
                .action(ProtectedOperationTest::failToStore);

        try {
            upload.execute(new UploadRequest("ann", ONE_GB));
        } catch (IOException e) {
            assertThat(e).hasMessage("disk full");
        }

        assertThat(usedStorage()).isZero();
    }

    private static UploadResult failToStore(UploadRequest request) throws IOException {
        throw new IOException("disk full");
    }

    @Test
    void canChargeForFailedWork() {
        var upload = manager.protect("file-upload", UploadRequest.class)
                .forConsumer(UploadRequest::userId)
                .reserve(request -> Usage.bytes(request.fileSize()))
                .action(ProtectedOperationTest::failToStore)
                .measureFailure((request, failure) -> Usage.bytes(request.fileSize() / 4));

        assertThatThrownBy(() -> upload.execute(new UploadRequest("ann", ONE_GB))).isInstanceOf(IOException.class);

        assertThat(usedStorage()).isEqualTo(ONE_GB / 4);
    }

    @Test
    void returnsTheResultAndKeepsTheEstimateWhenMeasuringFails() {
        var broken = manager.protect("file-upload", UploadRequest.class)
                .forConsumer(UploadRequest::userId)
                .reserve(request -> Usage.bytes(request.fileSize()))
                .action(this::store)
                .measure(result -> {
                    throw new IllegalStateException("no size");
                });

        assertThat(broken.execute(new UploadRequest("ann", ONE_GB))).isNotNull();
        assertThat(usedStorage()).isEqualTo(ONE_GB);

        var wrongUnit = manager.protect("file-upload", UploadRequest.class)
                .forConsumer(UploadRequest::userId)
                .reserve(request -> Usage.bytes(request.fileSize()))
                .action(this::store)
                .measure(result -> Usage.tokens(1));

        assertThat(wrongUnit.execute(new UploadRequest("ann", ONE_GB))).isNotNull();
        assertThat(usedStorage()).isEqualTo(2 * ONE_GB);
    }

    @Test
    void runsARetryAgainButCountsItOnce() {
        var upload = manager.protect("file-upload", UploadRequest.class)
                .forConsumer(UploadRequest::userId)
                .reserve(request -> Usage.bytes(request.fileSize()))
                .requestKey(UploadRequest::fileSize)
                .action(this::store);

        upload.execute(new UploadRequest("ann", ONE_GB));
        upload.execute(new UploadRequest("ann", ONE_GB));

        assertThat(uploads).hasValue(2);
        assertThat(usedStorage()).isEqualTo(ONE_GB);
    }

    @Test
    void releasesTheOuterLimitWhenAnInnerLimitRefuses() {
        manager.define(Resource.named("team-email").quota(Quota.of("team-emails").limit(100).perDay()).build());
        var userEmail = manager.protect("email", String.class).forConsumer(id -> id).action(id -> id);
        var teamEmail = manager.protect("team-email", String.class).forConsumer(id -> "team-1")
                .action(userEmail::execute);

        teamEmail.execute("ann");
        teamEmail.execute("ann");
        assertThatThrownBy(() -> teamEmail.execute("ann")).hasMessageContaining("'emails'");

        assertThat(manager.usage("team-email", "team-1").quota("team-emails").used()).isEqualTo(2);
    }
}
