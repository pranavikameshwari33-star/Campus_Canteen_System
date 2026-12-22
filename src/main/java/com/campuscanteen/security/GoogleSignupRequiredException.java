package com.campuscanteen.security;

import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;

/**
 * Thrown when a valid college Google account is not linked to any canteen account yet. The person is
 * NOT logged in; GoogleLoginFailureHandler keeps the verified identity in the session and sends them to
 * /register/complete.
 */
public class GoogleSignupRequiredException extends OAuth2AuthenticationException {

    public static final String ERROR_CODE = "registration_required";

    private final PendingGoogleSignup pending;

    public GoogleSignupRequiredException(PendingGoogleSignup pending) {
        super(new OAuth2Error(ERROR_CODE));
        this.pending = pending;
    }

    public PendingGoogleSignup getPending() {
        return pending;
    }
}
