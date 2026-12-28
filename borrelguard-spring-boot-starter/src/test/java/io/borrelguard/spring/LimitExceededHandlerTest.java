package io.borrelguard.spring;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.borrelguard.QuotaManager;
import io.borrelguard.limit.Quota;
import io.borrelguard.limit.Resource;
import io.borrelguard.storage.Storage;
import io.borrelguard.usage.Usage;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

class LimitExceededHandlerTest {

    private static final Clock ONE_MINUTE_BEFORE_MIDNIGHT =
            Clock.fixed(Instant.parse("2026-12-27T23:59:00Z"), ZoneOffset.UTC);

    private final MockMvc web = MockMvcBuilders.standaloneSetup(new EmailController())
            .setControllerAdvice(new LimitExceededHandler())
            .build();

    @RestController
    static class EmailController {

        private final QuotaManager manager = QuotaManager.builder()
                .storage(Storage.inMemory())
                .clock(ONE_MINUTE_BEFORE_MIDNIGHT)
                .build()
                .define(Resource.named("email").quota(Quota.of("emails").limit(2).perDay()).build());

        @GetMapping("/send")
        String send(@RequestParam("count") int count) {
            manager.consume("email", "ann", Usage.items(count));
            return "sent";
        }
    }

    @Test
    void answersWith429AndSaysWhenToTryAgain() throws Exception {
        web.perform(get("/send?count=1")).andExpect(status().isOk());

        web.perform(get("/send?count=2"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "60"))
                .andExpect(content().string(containsString("\"resource\":\"email\"")))
                .andExpect(content().string(containsString("\"remaining\":1")));
    }

    @Test
    void promisesNothingWhenWaitingDoesNotHelp() throws Exception {
        web.perform(get("/send?count=3"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().doesNotExist("Retry-After"));
    }
}
