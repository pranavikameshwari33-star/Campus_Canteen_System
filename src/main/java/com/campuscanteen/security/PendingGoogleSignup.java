package com.campuscanteen.security;

import java.io.Serializable;
import java.time.Duration;
import java.time.Instant;

import org.springframework.security.oauth2.core.oidc.OidcIdToken;

/**
 * A verified college Google account that has no canteen account yet. Kept in the browser session (never in
 * the database) between the Google sign-in and the /register/complete page, so no half-filled user is created.
 *
 * subject: Google's permanent account ID ("sub"); email: lower case; idToken: used to log the person in
 * once the registration is complete.
 */
public record PendingGoogleSignup(String subject, String email, String name, OidcIdToken idToken, Instant createdAt)
        implements Serializable {

    /** Session attribute name. */
    public static final String SESSION_ATTRIBUTE = "pendingGoogleSignup";

    /** The person has this long to fill in /register/complete before they must sign in with Google again. */
    public static final Duration VALID_FOR = Duration.ofMinutes(15);

    public boolean isExpired(Instant now) {
        return now.isAfter(createdAt.plus(VALID_FOR));
    }
}
