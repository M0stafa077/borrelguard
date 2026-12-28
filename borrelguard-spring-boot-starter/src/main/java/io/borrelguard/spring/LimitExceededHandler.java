package io.borrelguard.spring;

import io.borrelguard.exception.LimitExceededException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Turns a reached limit into HTTP status 429, with a {@code Retry-After} header if waiting helps.
 *
 * <p>It has the lowest order, so a handler of the application for the same exception wins.
 */
@RestControllerAdvice
@Order(Ordered.LOWEST_PRECEDENCE)
public class LimitExceededHandler {

    @ExceptionHandler
    ResponseEntity<ProblemDetail> handle(LimitExceededException refusal) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, refusal.getMessage());
        problem.setProperty("resource", refusal.resource());
        problem.setProperty("limit", refusal.status().limit());
        problem.setProperty("remaining", refusal.status().remaining());
        problem.setProperty("unit", refusal.status().unit());

        ResponseEntity.BodyBuilder response = ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS);
        refusal.retryAfter().ifPresent(wait -> {
            long roundedUp = wait.plusMillis(999).toSeconds();
            response.header(HttpHeaders.RETRY_AFTER, Long.toString(roundedUp));
        });
        return response.body(problem);
    }
}
