package com.campuscanteen.config;

import java.util.Locale;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * "Sign in with Google" settings (app.google.* in application.properties, filled from the
 * GOOGLE_CLIENT_ID, GOOGLE_CLIENT_SECRET and ALLOWED_EMAIL_DOMAIN environment variables).
 *
 * allowedDomain is stored in lower case without a leading "@", e.g. "mycollege.edu.in".
 */
@ConfigurationProperties(prefix = "app.google")
public record GoogleLoginProperties(String clientId, String clientSecret, String allowedDomain) {

    public GoogleLoginProperties {
        clientId = clientId == null ? "" : clientId.trim();
        clientSecret = clientSecret == null ? "" : clientSecret.trim();
        allowedDomain = allowedDomain == null ? "" : allowedDomain.trim().toLowerCase(Locale.ROOT);
        if (allowedDomain.startsWith("@")) {
            allowedDomain = allowedDomain.substring(1);
        }
    }

    /** Google sign-in is switched on only when a client ID is configured. */
    public boolean isEnabled() {
        return !clientId.isEmpty();
    }

    /** The end every allowed email address must have, e.g. "@mycollege.edu.in". */
    public String requiredEmailEnding() {
        return "@" + allowedDomain;
    }

    /** Never print the secret by accident (records print all fields in toString otherwise). */
    @Override
    public String toString() {
        return "GoogleLoginProperties[enabled=" + isEnabled() + ", allowedDomain=" + allowedDomain + "]";
    }
}
