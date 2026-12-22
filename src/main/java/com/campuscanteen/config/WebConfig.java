package com.campuscanteen.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import com.campuscanteen.web.MustChangePasswordInterceptor;
import com.campuscanteen.web.PasswordController;

/**
 * Switches on MustChangePasswordInterceptor for everything except the change-password page itself, static
 * files and the error page. Logging out is not listed because Spring Security handles it earlier.
 */
@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final MustChangePasswordInterceptor mustChangePassword;

    public WebConfig(MustChangePasswordInterceptor mustChangePassword) {
        this.mustChangePassword = mustChangePassword;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(mustChangePassword)
                .excludePathPatterns(PasswordController.CHANGE_PASSWORD, "/css/**", "/js/**", "/images/**", "/error");
    }
}
