package com.campuscanteen.security;

import java.util.Map;

import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.OidcUserInfo;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

import com.campuscanteen.model.User;

/**
 * The logged-in user after "Sign in with Google".
 *
 * It IS a CanteenUserDetails (same id, college ID, name, role and ROLE_... authority as after a password
 * login), so every controller that uses @AuthenticationPrincipal CanteenUserDetails, the navigation bar
 * and the role-based redirect after login work unchanged. It is also an OidcUser, which is what Spring
 * Security expects after a Google login; that part only carries Google's verified ID token.
 *
 * Note: getName() comes from CanteenUserDetails and returns the person's display name, as the pages expect.
 */
public class CanteenOidcUser extends CanteenUserDetails implements OidcUser {

    private final OidcIdToken idToken;

    public CanteenOidcUser(User user, OidcIdToken idToken) {
        super(user);
        this.idToken = idToken;
    }

    @Override
    public Map<String, Object> getClaims() {
        return idToken.getClaims();
    }

    /** Not used: everything needed is in the ID token, so Google's userinfo address is never called. */
    @Override
    public OidcUserInfo getUserInfo() {
        return null;
    }

    @Override
    public OidcIdToken getIdToken() {
        return idToken;
    }

    @Override
    public Map<String, Object> getAttributes() {
        return idToken.getClaims();
    }
}
