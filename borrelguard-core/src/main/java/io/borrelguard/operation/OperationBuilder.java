package io.borrelguard.operation;

import io.borrelguard.QuotaManager;
import io.borrelguard.Reservation;
import io.borrelguard.limit.Resource;
import io.borrelguard.usage.Usage;
import java.util.Objects;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;

/**
 * Describes how a request uses a resource. Start with {@link QuotaManager#protect}.
 *
 * @param <T> the type of the request
 */
public final class OperationBuilder<T> {

    private final QuotaManager manager;
    private final Resource resource;
    private final Function<? super T, ?> consumerOf;
    private Function<? super T, Usage> estimateOf;
    private Function<? super T, ?> requestKeyOf;

    private OperationBuilder(QuotaManager manager, Resource resource, Function<? super T, ?> consumerOf) {
        this.manager = manager;
        this.resource = resource;
        this.consumerOf = consumerOf;
        this.estimateOf = request -> resource.defaultUsage();
    }

    /**
     * How much to set aside before the work starts. Without this step, a request uses one item.
     *
     * <p>If you don't know the exact amount, estimate high. Then parallel requests can't pass the limit
     * together, and {@link ProtectedOperation#measure} corrects the count afterwards.
     */
    public OperationBuilder<T> reserve(Function<? super T, Usage> estimateOf) {
        this.estimateOf = Objects.requireNonNull(estimateOf, "estimateOf");
        return this;
    }

    /**
     * What makes a request unique, such as an order number. If the same request comes again, it is not
     * counted again.
     *
     * <p>This is an idempotency key for the count only. The work itself runs again.
     *
     * <p>Don't take the key from a client that you don't trust. With an old key, requests are free.
     */
    public OperationBuilder<T> requestKey(Function<? super T, ?> requestKeyOf) {
        this.requestKeyOf = Objects.requireNonNull(requestKeyOf, "requestKeyOf");
        return this;
    }

    /** The work itself. It runs only if all limits allow it. */
    public <R, X extends Exception> ProtectedOperation<T, R, X> action(Action<? super T, ? extends R, ? extends X> action) {
        return new ProtectedOperation<>(this::reserveFor, action, Settlement.keepEstimate());
    }

    /** The work itself, if it returns before it is done. Use this for asynchronous clients. */
    public <R> AsyncProtectedOperation<T, R> asyncAction(
            Function<? super T, ? extends CompletionStage<R>> action) {
        return new AsyncProtectedOperation<>(this::reserveFor, action, Settlement.keepEstimate());
    }

    private Reservation reserveFor(T request) {
        Object consumer = consumerOf.apply(request);
        Usage estimate = estimateOf.apply(request);
        return requestKeyOf == null
                ? manager.reserve(resource.name(), consumer, estimate)
                : manager.reserve(resource.name(), consumer, estimate, requestKeyOf.apply(request));
    }

    /**
     * Asks who uses the resource.
     *
     * @param <T> the type of the request
     */
    public static final class ConsumerStep<T> {

        private final QuotaManager manager;
        private final Resource resource;

        /** Used by {@link QuotaManager#protect}. */
        public ConsumerStep(QuotaManager manager, Resource resource) {
            this.manager = manager;
            this.resource = resource;
        }

        /**
         * @param consumerOf returns the ID of a user, a team, an API key or anything else that has its own
         *                   limits. It may be a String, a UUID, a number and so on
         */
        public OperationBuilder<T> forConsumer(Function<? super T, ?> consumerOf) {
            return new OperationBuilder<>(manager, resource, Objects.requireNonNull(consumerOf, "consumerOf"));
        }
    }
}
