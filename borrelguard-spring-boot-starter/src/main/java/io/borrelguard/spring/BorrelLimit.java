package io.borrelguard.spring;

import io.borrelguard.QuotaManager;
import io.borrelguard.exception.LimitExceededException;
import io.borrelguard.usage.Usage;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Runs a method only within the limits of a resource. This is a shortcut for {@link QuotaManager#protect}.
 *
 * <pre>{@code
 * @BorrelLimit(resource = "upload",
 *         consumer = "#request.userId",
 *         reserve = "#request.size",
 *         measure = "#result.storedBytes")
 * public UploadResult store(UploadRequest request) { ... }
 * }</pre>
 *
 * <p>If a limit is reached, the caller gets a {@link LimitExceededException} and the method doesn't run. If
 * the method returns a {@code CompletionStage} or a {@code CompletableFuture}, the future fails with that
 * exception instead, and the usage is counted when the work is done.
 *
 * <p><b>A call from inside the same class checks no limit,</b> because it skips the Spring proxy. Call the
 * method from another bean, or use {@link QuotaManager#protect}.
 *
 * <p>All attributes except {@link #resource} are expressions in the Spring Expression Language. They see the
 * parameters of the method by name, such as {@code #request}, and by position, such as {@code #p0} or
 * {@code #a0}. The names need the compiler option {@code -parameters}, which Spring Boot turns on.
 *
 * <p>{@link #reserve}, {@link #measure} and {@link #measureFailure} return a {@link Usage} or a whole number.
 * A number is an amount in the base unit of the quota, for example bytes. If the quotas of the resource have
 * different units, a number is not clear enough, so return a {@link Usage}.
 *
 * <p>The limits are checked before a {@code @Transactional} on the same method opens its transaction.
 */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface BorrelLimit {

    /** The name of the resource. This is plain text and not an expression. */
    String resource();

    /**
     * Who uses the resource: the ID of a user, a team, an API key or anything else that has its own limits.
     * It may be a String, a UUID, a number and so on.
     */
    String consumer();

    /**
     * How much to set aside before the method runs. Without it, a call uses one item.
     *
     * <p>If you don't know the exact amount, estimate high. Then parallel calls can't pass the limit
     * together, and {@link #measure} corrects the count afterwards.
     */
    String reserve() default "";

    /** The real usage. It can use {@code #result}. Without it, the estimate is final. */
    String measure() default "";

    /** How much to count when the method fails. It can use {@code #failure}. Without it, failed work is free. */
    String measureFailure() default "";

    /**
     * What makes a call unique, such as an order number. If the same call comes again, it is not counted again.
     *
     * <p>This is an idempotency key for the count only. The method itself runs again.
     *
     * <p>Don't take the key from a client that you don't trust. With an old key, requests are free.
     */
    String requestKey() default "";
}
