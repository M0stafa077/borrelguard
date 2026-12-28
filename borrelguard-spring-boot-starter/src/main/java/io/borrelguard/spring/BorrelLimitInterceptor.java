package io.borrelguard.spring;

import io.borrelguard.QuotaManager;
import io.borrelguard.limit.Resource;
import io.borrelguard.operation.AsyncProtectedOperation;
import io.borrelguard.operation.OperationBuilder;
import io.borrelguard.operation.ProtectedOperation;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.function.Supplier;
import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.springframework.aop.support.AopUtils;

final class BorrelLimitInterceptor implements MethodInterceptor {

    private final Supplier<QuotaManager> manager;
    private final BorrelLimitMethods methods;

    BorrelLimitInterceptor(Supplier<QuotaManager> manager, BorrelLimitMethods methods) {
        this.manager = manager;
        this.methods = methods;
    }

    @Override
    public Object invoke(MethodInvocation invocation) throws Throwable {
        Object target = invocation.getThis();
        Class<?> targetClass = target == null
                ? invocation.getMethod().getDeclaringClass()
                : AopUtils.getTargetClass(target);
        BorrelLimitMethod method = methods.get(invocation.getMethod(), targetClass);
        return method.isAsynchronous() ? start(method, invocation) : run(method, invocation);
    }

    private Object run(BorrelLimitMethod method, MethodInvocation invocation) throws Exception {
        Resource resource = manager.get().resource(method.resource());
        Object[] arguments = invocation.getArguments();

        ProtectedOperation<Object[], Object, Exception> operation =
                describe(method, resource).action(request -> proceed(invocation));
        if (method.measure() != null) {
            operation = operation.measure(result -> method.measure().evaluateUsage(arguments, result, resource));
        }
        if (method.measureFailure() != null) {
            operation = operation.measureFailure((request, failure) ->
                    method.measureFailure().evaluateUsage(request, failure, resource));
        }
        return operation.execute(arguments);
    }

    private CompletableFuture<Object> start(BorrelLimitMethod method, MethodInvocation invocation) {
        Resource resource = manager.get().resource(method.resource());
        Object[] arguments = invocation.getArguments();

        AsyncProtectedOperation<Object[], Object> operation =
                describe(method, resource).asyncAction(request -> proceedAsync(invocation));
        if (method.measure() != null) {
            operation = operation.measure(result -> method.measure().evaluateUsage(arguments, result, resource));
        }
        if (method.measureFailure() != null) {
            operation = operation.measureFailure((request, failure) ->
                    method.measureFailure().evaluateUsage(request, failure, resource));
        }
        return withoutWrapper(operation.execute(arguments));
    }

    private OperationBuilder<Object[]> describe(BorrelLimitMethod method, Resource resource) {
        OperationBuilder<Object[]> operation = manager.get().protect(resource.name(), Object[].class)
                .forConsumer(arguments -> method.consumer().evaluate(arguments, null));
        if (method.reserve() != null) {
            operation.reserve(arguments -> method.reserve().evaluateUsage(arguments, null, resource));
        }
        if (method.requestKey() != null) {
            operation.requestKey(arguments -> method.requestKey().evaluate(arguments, null));
        }
        return operation;
    }

    @SuppressWarnings("unchecked")
    private static <X extends Throwable> Object proceed(MethodInvocation invocation) throws X {
        try {
            return invocation.proceed();
        } catch (Throwable failure) {
            throw (X) failure;
        }
    }

    @SuppressWarnings("unchecked")
    private static CompletionStage<Object> proceedAsync(MethodInvocation invocation) {
        try {
            return (CompletionStage<Object>) invocation.proceed();
        } catch (Throwable failure) {
            return CompletableFuture.failedFuture(failure);
        }
    }

    private static CompletableFuture<Object> withoutWrapper(CompletableFuture<Object> future) {
        CompletableFuture<Object> answer = new CompletableFuture<>();
        future.whenComplete((result, failure) -> {
            if (failure == null) {
                answer.complete(result);
            } else {
                boolean wrapped = failure instanceof CompletionException && failure.getCause() != null;
                answer.completeExceptionally(wrapped ? failure.getCause() : failure);
            }
        });
        return answer;
    }
}
