package com.campuscanteen.security;

import java.io.IOException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.stereotype.Component;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

/**
 * Where to go when a Google sign-in does not end in a login:
 * - a college account without a canteen account yet: keep the verified identity in the session and open
 *   /register/complete;
 * - everything else: back to /login with a message (see templates/auth/login.html).
 */
@Component
public class GoogleLoginFailureHandler implements AuthenticationFailureHandler {

    private static final Logger log = LoggerFactory.getLogger(GoogleLoginFailureHandler.class);

    @Override
    public void onAuthenticationFailure(HttpServletRequest request, HttpServletResponse response,
                                        AuthenticationException exception) throws IOException {
        if (exception instanceof GoogleSignupRequiredException signup) {
            request.getSession().setAttribute(PendingGoogleSignup.SESSION_ATTRIBUTE, signup.getPending());
            response.sendRedirect(request.getContextPath() + "/register/complete");
            return;
        }
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.removeAttribute(PendingGoogleSignup.SESSION_ATTRIBUTE);
        }
        String code = exception instanceof OAuth2AuthenticationException oauth ? oauth.getError().getErrorCode() : "";
        // Only the short error code is logged (e.g. "access_denied" when the person pressed Cancel at Google).
        log.info("Google sign-in did not log anybody in: {}", code);
        response.sendRedirect(request.getContextPath() + "/login?" + loginPageMessage(code));
    }

    /** The query parameter that selects the message on the login page. */
    static String loginPageMessage(String errorCode) {
        return switch (errorCode) {
            case CollegeOidcUserService.NOT_COLLEGE_ACCOUNT -> "google-domain";
            case CollegeOidcUserService.ADMIN_NOT_ALLOWED -> "google-admin";
            case CollegeOidcUserService.ACCOUNT_DISABLED -> "error";          // same message as the password login
            case CollegeOidcUserService.DATABASE_UNAVAILABLE -> "unavailable";
            default -> "google-failed";
        };
    }
}
