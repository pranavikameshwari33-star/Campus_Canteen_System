package com.campuscanteen.config;

import java.util.regex.Pattern;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.security.config.oauth2.client.CommonOAuth2Provider;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;

/**
 * Registers Google as a login provider, but only when GOOGLE_CLIENT_ID is set.
 * Without it there is no ClientRegistrationRepository bean, SecurityConfig skips Google login and the
 * login page shows no Google button.
 *
 * Google's addresses (authorization, token, keys, issuer) come from Spring Security's built-in
 * CommonOAuth2Provider.GOOGLE preset. The redirect URI is {baseUrl}/login/oauth2/code/google.
 */
@Configuration
public class GoogleLoginConfig {

    public static final String REGISTRATION_ID = "google";

    /** A plain domain name such as mycollege.edu.in (no "@", no spaces, at least one dot). */
    private static final Pattern DOMAIN = Pattern.compile("^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$");

    @Bean
    @Conditional(GoogleLoginConfigured.class)
    public ClientRegistrationRepository clientRegistrationRepository(GoogleLoginProperties google) {
        return new InMemoryClientRegistrationRepository(googleRegistration(google));
    }

    /** Checks the settings (so a mistake stops the startup with a clear message) and builds the registration. */
    public static ClientRegistration googleRegistration(GoogleLoginProperties google) {
        if (google.clientSecret().isEmpty()) {
            throw new IllegalStateException("Google sign-in is switched on (GOOGLE_CLIENT_ID is set) but "
                    + "GOOGLE_CLIENT_SECRET is empty. Set GOOGLE_CLIENT_SECRET, or remove GOOGLE_CLIENT_ID to switch "
                    + "Google sign-in off.");
        }
        if (google.allowedDomain().isEmpty()) {
            throw new IllegalStateException("Google sign-in is switched on (GOOGLE_CLIENT_ID is set) but "
                    + "ALLOWED_EMAIL_DOMAIN is empty. Set it to your college's email domain, for example "
                    + "mycollege.edu.in, so that only college accounts can sign in.");
        }
        if (!DOMAIN.matcher(google.allowedDomain()).matches()) {
            throw new IllegalStateException("ALLOWED_EMAIL_DOMAIN must be a plain domain such as mycollege.edu.in, "
                    + "but it is '" + google.allowedDomain() + "'.");
        }
        return CommonOAuth2Provider.GOOGLE.getBuilder(REGISTRATION_ID)
                .clientId(google.clientId())
                .clientSecret(google.clientSecret())
                // Only the sign-in basics: a stable ID, the email address and the name. No other Google data.
                .scope("openid", "email", "profile")
                .build();
    }

    /** True when app.google.client-id (GOOGLE_CLIENT_ID) is not empty. */
    static class GoogleLoginConfigured implements Condition {
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            String clientId = context.getEnvironment().getProperty("app.google.client-id", "");
            return !clientId.isBlank();
        }
    }
}
