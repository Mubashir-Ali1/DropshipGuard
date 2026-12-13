package org.example.config;

import lombok.RequiredArgsConstructor;
import org.example.Util.URIs;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@RequiredArgsConstructor
public class WebConfig implements WebMvcConfigurer {

    private final AuthInterceptor authInterceptor;
    private final AdminKeyInterceptor adminKeyInterceptor;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // Sign-in first (who is calling), then the admin key on /admin.
        registry.addInterceptor(authInterceptor).addPathPatterns("/" + URIs.BASE + "/**").order(0);
        registry.addInterceptor(adminKeyInterceptor).addPathPatterns("/" + URIs.BASE + "/admin/**").order(1);
    }
}
