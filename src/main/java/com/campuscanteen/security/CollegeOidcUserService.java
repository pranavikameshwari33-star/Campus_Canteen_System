package com.campuscanteen.security;

import java.time.Clock;
import java.time.Instant;
import java.util.Locale;

import org.springframework.dao.DataAccessException;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.stereotype.Service;

import com.campuscanteen.config.GoogleLoginProperties;
import com.campuscanteen.model.Role;
import com.campuscanteen.model.User;
import com.campuscanteen.repository.UserRepository;

/**
 * Decides who may log in after Google has answered. This is the real protection for "college accounts only":
 * the hd=... hint sent to Google only pre-selects the right account and can be removed by anyone.
 *
 * When this runs, Spring Security has already checked the ID token (Google's signature, that it was issued
 * for our client ID, not expired, and the nonce). Everything below is read from that ID token:
 * 1. email_verified must be true, the hd (Google Workspace domain) claim must equal ALLOWED_EMAIL_DOMAIN and the
 *    email must end with "@" + that domain (all compared in lower case). Otherwise: "college_account_required".
 * 2. The canteen account is found by Google's permanent ID (sub), never by name, email or college ID.
 *    - none yet: GoogleSignupRequiredException (the person finishes registration on /register/complete);
 *    - administrator: refused ("admin_not_allowed"); administrators use the password login only;
 *    - disabled: refused ("account_disabled"), shown with the same message as the password login.
 */
@Service
public class CollegeOidcUserService implements OAuth2UserService<OidcUserRequest, OidcUser> {

    public static final String NOT_COLLEGE_ACCOUNT = "college_account_required";
    public static final String ADMIN_NOT_ALLOWED = "admin_not_allowed";
    public static final String ACCOUNT_DISABLED = "account_disabled";
    public static final String DATABASE_UNAVAILABLE = "database_unavailable";

    private static final int MAX_NAME_LENGTH = 80;

    private final UserRepository userRepository;
    private final GoogleLoginProperties google;
    private final Clock clock;

    public CollegeOidcUserService(UserRepository userRepository, GoogleLoginProperties google, Clock clock) {
        this.userRepository = userRepository;
        this.google = google;
        this.clock = clock;
    }

    @Override
    public OidcUser loadUser(OidcUserRequest request) {
        OidcIdToken idToken = request.getIdToken();
        String email = checkCollegeAccount(idToken);

        User user;
        try {
            user = userRepository.findByGoogleSubject(idToken.getSubject()).orElse(null);
        } catch (DataAccessException e) {
            throw refuse(DATABASE_UNAVAILABLE);
        }
        if (user == null) {
            throw new GoogleSignupRequiredException(
                    new PendingGoogleSignup(idToken.getSubject(), email, displayName(idToken, email), idToken,
                            Instant.now(clock)));
        }
        if (user.getRole() == Role.CANTEEN_ADMIN) {
            throw refuse(ADMIN_NOT_ALLOWED);
        }
        if (!user.isActive()) {
            throw refuse(ACCOUNT_DISABLED);
        }
        return new CanteenOidcUser(user, idToken, Instant.now(clock));
    }

    /** Returns the email in lower case if the ID token belongs to a verified college account; refuses otherwise. */
    String checkCollegeAccount(OidcIdToken idToken) {
        String domain = google.allowedDomain();
        String email = lowerCase(idToken.getEmail());
        String hostedDomain = lowerCase(idToken.getClaimAsString("hd"));
        boolean verified = Boolean.TRUE.equals(idToken.getEmailVerified());
        if (domain.isEmpty()                                   // never "every domain" by accident
                || !verified
                || !domain.equals(hostedDomain)
                || email == null || !email.endsWith(google.requiredEmailEnding())
                || idToken.getSubject() == null || idToken.getSubject().isBlank()) {
            throw refuse(NOT_COLLEGE_ACCOUNT);
        }
        return email;
    }

    private static String displayName(OidcIdToken idToken, String email) {
        String name = idToken.getFullName();
        if (name == null || name.isBlank()) {
            name = email.substring(0, email.indexOf('@'));
        }
        name = name.trim();
        return name.length() > MAX_NAME_LENGTH ? name.substring(0, MAX_NAME_LENGTH) : name;
    }

    private static String lowerCase(String value) {
        return value == null ? null : value.trim().toLowerCase(Locale.ROOT);
    }

    private static OAuth2AuthenticationException refuse(String code) {
        return new OAuth2AuthenticationException(new OAuth2Error(code));
    }
}
