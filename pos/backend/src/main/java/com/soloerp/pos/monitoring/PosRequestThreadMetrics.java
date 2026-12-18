package com.soloerp.pos.monitoring;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
@Profile("pos-thread-probe")
class PosRequestThreadMetrics implements WebMvcConfigurer {
    private final Counter platform;
    private final Counter virtual;

    PosRequestThreadMetrics(MeterRegistry registry) {
        platform = registry.counter("pos.inventory.request.threads", "kind", "platform");
        virtual = registry.counter("pos.inventory.request.threads", "kind", "virtual");
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // 부하 검수에서 URL 값이나 직원 정보를 태그로 남기지 않고 실제 MVC 실행 스레드를 집계한다.
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                (Thread.currentThread().isVirtual() ? virtual : platform).increment();
                return true;
            }
        }).addPathPatterns("/api/v1/inventories/{skuId}");
    }
}