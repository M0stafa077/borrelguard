package io.borrelguard.spring;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import org.springframework.core.GenericTypeResolver;
import org.springframework.core.ReactiveAdapterRegistry;
import org.springframework.util.ClassUtils;

record BorrelLimitMethod(
        Method method,
        String resource,
        boolean isAsynchronous,
        BorrelLimitExpression consumer,
        BorrelLimitExpression reserve,
        BorrelLimitExpression measure,
        BorrelLimitExpression measureFailure,
        BorrelLimitExpression requestKey) {

    private static final List<String> OTHER_ASYNCHRONOUS_TYPES = List.of(
            "java.util.concurrent.Future",
            "java.util.concurrent.Callable",
            "java.util.concurrent.Flow$Publisher",
            "org.reactivestreams.Publisher",
            "org.springframework.web.context.request.async.DeferredResult",
            "org.springframework.web.context.request.async.WebAsyncTask",
            "org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter",
            "org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody");

    static BorrelLimitMethod of(Method method, Class<?> targetClass, BorrelLimit limit) {
        requireInterceptable(method, targetClass);
        return new BorrelLimitMethod(
                method,
                limit.resource(),
                isAsynchronous(method, targetClass),
                new BorrelLimitExpression(method, "consumer", limit.consumer(), null),
                optional(method, "reserve", limit.reserve(), null),
                optional(method, "measure", limit.measure(), "result"),
                optional(method, "measureFailure", limit.measureFailure(), "failure"),
                optional(method, "requestKey", limit.requestKey(), null));
    }

    static boolean isFinal(Class<?> type) {
        return Modifier.isFinal(type.getModifiers()) && !Proxy.isProxyClass(type) && !ClassUtils.isLambdaClass(type);
    }

    static String nameOf(Method method) {
        return ClassUtils.getQualifiedMethodName(method);
    }

    static IllegalStateException mistake(Method method, String problem, Throwable cause) {
        return new IllegalStateException("@BorrelLimit on " + nameOf(method) + " can't work: " + problem, cause);
    }

    private static BorrelLimitExpression optional(Method method, String attribute, String text, String outcome) {
        return text.isEmpty() ? null : new BorrelLimitExpression(method, attribute, text, outcome);
    }

    private static void requireInterceptable(Method method, Class<?> targetClass) {
        int modifiers = method.getModifiers();
        String obstacle = Modifier.isPrivate(modifiers) ? "the method is private"
                : Modifier.isStatic(modifiers) ? "the method is static"
                : Modifier.isFinal(modifiers) ? "the method is final"
                : isFinal(targetClass) ? "the class is final"
                : null;
        if (obstacle != null) {
            throw mistake(method, obstacle + ", so Spring can't intercept the call. Use a public method that is not"
                    + " static or final, in a class that is not final", null);
        }
    }

    private static boolean isAsynchronous(Method method, Class<?> targetClass) {
        Class<?> type = GenericTypeResolver.resolveReturnType(method, targetClass);
        if (type == CompletionStage.class || type == CompletableFuture.class) {
            return true;
        }
        if (ReactiveAdapterRegistry.getSharedInstance().getAdapter(type) != null
                || OTHER_ASYNCHRONOUS_TYPES.stream().anyMatch(name -> isA(name, type))) {
            throw mistake(method, "it returns " + type.getName() + ", so the count would finish before the work does."
                    + " Return a CompletionStage or a CompletableFuture, or use QuotaManager.reserve", null);
        }
        return false;
    }

    private static boolean isA(String parentName, Class<?> type) {
        ClassLoader loader = type.getClassLoader();
        return ClassUtils.isPresent(parentName, loader)
                && ClassUtils.resolveClassName(parentName, loader).isAssignableFrom(type);
    }
}
