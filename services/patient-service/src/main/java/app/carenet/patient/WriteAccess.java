package app.carenet.patient;

import app.carenet.common.Caller;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.Set;

/**
 * Every POST/PUT/PATCH/DELETE under /patients needs a role that can write. Checking it here, before the request
 * body is bound and validated, means a viewer gets 403 (and a missing login 401) rather than a list of field
 * errors. The controllers still check too, and removing a patient additionally needs an administrator.
 */
@Configuration
class WriteAccess implements WebMvcConfigurer {
    private static final Set<String> WRITES = Set.of("POST", "PUT", "PATCH", "DELETE");

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler) {
                if (WRITES.contains(req.getMethod())) Caller.from(req).requireWrite();
                return true;
            }
        }).addPathPatterns("/patients", "/patients/**");
    }
}
