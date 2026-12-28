package io.borrelguard.spring;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication.Type;
import org.springframework.context.annotation.Bean;
import org.springframework.web.servlet.DispatcherServlet;

/** Answers with HTTP 429 when a limit is reached. Turn it off with {@code borrelguard.web.enabled=false}. */
@AutoConfiguration
@ConditionalOnClass(DispatcherServlet.class)
@ConditionalOnWebApplication(type = Type.SERVLET)
@ConditionalOnProperty(name = "borrelguard.web.enabled", matchIfMissing = true)
public class LimitExceededAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    LimitExceededHandler limitExceededHandler() {
        return new LimitExceededHandler();
    }
}
