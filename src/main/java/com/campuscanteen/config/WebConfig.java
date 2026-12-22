package com.campuscanteen.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import com.campuscanteen.web.PasswordCheckInterceptor;

/**
 * Switches on PasswordCheckInterceptor for everything except static files, the error page and the public
 * information pages (anyone may read those; "/" only sends logged-in people on to a page that is checked).
 * Logging out is not listed because Spring Security handles it earlier.
 */
@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final PasswordCheckInterceptor passwordCheck;

    public WebConfig(PasswordCheckInterceptor passwordCheck) {
        this.passwordCheck = passwordCheck;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(passwordCheck)
                .excludePathPatterns("/css/**", "/js/**", "/images/**", "/error",
                        "/sw.js", "/manifest.webmanifest", "/offline.html", "/", "/privacy", "/terms");
    }
}
