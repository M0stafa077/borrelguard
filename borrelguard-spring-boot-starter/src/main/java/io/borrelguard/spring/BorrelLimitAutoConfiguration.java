package io.borrelguard.spring;

import io.borrelguard.QuotaManager;
import org.springframework.aop.Advisor;
import org.springframework.aop.ClassFilter;
import org.springframework.aop.Pointcut;
import org.springframework.aop.config.AopConfigUtils;
import org.springframework.aop.support.ComposablePointcut;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.aop.support.annotation.AnnotationMatchingPointcut;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.ImportBeanDefinitionRegistrar;
import org.springframework.context.annotation.Role;
import org.springframework.core.Ordered;
import org.springframework.core.type.AnnotationMetadata;
import org.springframework.util.function.SingletonSupplier;

/** Checks the limits of every bean method that has {@link BorrelLimit}. */
@AutoConfiguration(after = BorrelguardAutoConfiguration.class)
@Import(BorrelLimitAutoConfiguration.ProxyCreatorRegistrar.class)
@Role(BeanDefinition.ROLE_INFRASTRUCTURE)
public class BorrelLimitAutoConfiguration {

    private static final int ORDER = Ordered.LOWEST_PRECEDENCE - 100;

    @Bean
    @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
    static BorrelLimitMethods borrelLimitMethods() {
        return new BorrelLimitMethods();
    }

    @Bean
    @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
    static Advisor borrelLimitAdvisor(ObjectProvider<QuotaManager> manager, BorrelLimitMethods methods) {
        ClassFilter canHaveProxy = type -> !BorrelLimitMethod.isFinal(type);
        Pointcut annotated = new AnnotationMatchingPointcut(null, BorrelLimit.class, true);
        var advisor = new DefaultPointcutAdvisor(
                new ComposablePointcut(annotated).intersection(canHaveProxy),
                new BorrelLimitInterceptor(SingletonSupplier.of(manager::getObject), methods));
        advisor.setOrder(ORDER);
        return advisor;
    }

    @Bean
    @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
    static BorrelLimitStartupCheck borrelLimitStartupCheck(
            ConfigurableListableBeanFactory beans,
            ObjectProvider<QuotaManager> manager,
            BorrelLimitMethods methods) {
        return new BorrelLimitStartupCheck(beans, manager::getObject, methods);
    }

    static class ProxyCreatorRegistrar implements ImportBeanDefinitionRegistrar {

        @Override
        public void registerBeanDefinitions(AnnotationMetadata metadata, BeanDefinitionRegistry registry) {
            AopConfigUtils.registerAutoProxyCreatorIfNecessary(registry);
        }
    }
}
