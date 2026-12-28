package io.borrelguard.spring;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.aop.support.AopUtils;
import org.springframework.core.MethodClassKey;
import org.springframework.core.annotation.AnnotatedElementUtils;

final class BorrelLimitMethods {

    private final Map<MethodClassKey, BorrelLimitMethod> methods = new ConcurrentHashMap<>();

    BorrelLimitMethod get(Method method, Class<?> targetClass) {
        return methods.computeIfAbsent(new MethodClassKey(method, targetClass), key -> read(method, targetClass));
    }

    static boolean isAnnotated(Method method) {
        return AnnotatedElementUtils.hasAnnotation(method, BorrelLimit.class);
    }

    static Method implementationOf(Method method, Class<?> targetClass) {
        return Proxy.isProxyClass(targetClass) ? method : AopUtils.getMostSpecificMethod(method, targetClass);
    }

    private static BorrelLimitMethod read(Method method, Class<?> targetClass) {
        Method implementation = implementationOf(method, targetClass);
        Method annotated = isAnnotated(implementation) ? implementation : method;
        BorrelLimit limit = AnnotatedElementUtils.findMergedAnnotation(annotated, BorrelLimit.class);
        return BorrelLimitMethod.of(implementation, targetClass, limit);
    }
}
