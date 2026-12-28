package io.borrelguard.spring;

import io.borrelguard.QuotaManager;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.Set;
import java.util.function.Supplier;
import org.springframework.aop.SpringProxy;
import org.springframework.aop.framework.autoproxy.AutoProxyUtils;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.core.MethodIntrospector;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.util.ClassUtils;

final class BorrelLimitStartupCheck implements SmartInitializingSingleton {

    private final ConfigurableListableBeanFactory beans;
    private final Supplier<QuotaManager> manager;
    private final BorrelLimitMethods methods;

    BorrelLimitStartupCheck(
            ConfigurableListableBeanFactory beans, Supplier<QuotaManager> manager, BorrelLimitMethods methods) {
        this.beans = beans;
        this.manager = manager;
        this.methods = methods;
    }

    @Override
    public void afterSingletonsInstantiated() {
        for (String beanName : beans.getBeanNamesForType(Object.class)) {
            Class<?> targetClass = targetClassOf(beanName);
            if (targetClass != null) {
                annotatedMethodsOf(targetClass).forEach(method -> check(method, targetClass, beanName));
            }
        }
    }

    private void check(Method method, Class<?> targetClass, String beanName) {
        BorrelLimitMethod limited = methods.get(method, targetClass);
        try {
            manager.get().resource(limited.resource());
        } catch (IllegalArgumentException e) {
            throw BorrelLimitMethod.mistake(method, e.getMessage() + ". Define a Resource bean with this name", e);
        }
        if (isHiddenByProxy(method, targetClass, beans.getType(beanName))) {
            throw BorrelLimitMethod.mistake(method, "other beans see only the interfaces of the class, and the method"
                    + " is not part of one. Add it to an interface, or remove the setting"
                    + " spring.aop.proxy-target-class=false", null);
        }
    }

    private Class<?> targetClassOf(String beanName) {
        try {
            Class<?> type = AutoProxyUtils.determineTargetClass(beans, beanName);
            return type == null ? null : ClassUtils.getUserClass(type);
        } catch (RuntimeException | LinkageError e) {
            return null;
        }
    }

    private static Set<Method> annotatedMethodsOf(Class<?> type) {
        if (!AnnotationUtils.isCandidateClass(type, BorrelLimit.class)) {
            return Set.of();
        }
        try {
            return MethodIntrospector.selectMethods(type, BorrelLimitMethods::isAnnotated);
        } catch (LinkageError e) {
            return Set.of();
        }
    }

    private static boolean isHiddenByProxy(Method method, Class<?> targetClass, Class<?> proxy) {
        if (proxy == null || !Proxy.isProxyClass(proxy) || !SpringProxy.class.isAssignableFrom(proxy)) {
            return false;
        }
        return Arrays.stream(proxy.getInterfaces())
                .flatMap(type -> Arrays.stream(type.getMethods()))
                .noneMatch(visible -> BorrelLimitMethods.implementationOf(visible, targetClass).equals(method));
    }
}
