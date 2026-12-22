package com.campuscanteen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;

import com.campuscanteen.config.GoogleLoginConfig;
import com.campuscanteen.config.GoogleLoginProperties;
import com.campuscanteen.security.CollegeOidcUserService;

/** Google sign-in settings are checked at startup. No database needed. */
class GoogleLoginSettingsTest {

    @Test
    void missingOrWrongSettingsStopTheStartupWithAClearMessage() {
        IllegalStateException noDomain = assertThrows(IllegalStateException.class,
                () -> GoogleLoginConfig.googleRegistration(new GoogleLoginProperties("client-id", "secret", "")));
        assertTrue(noDomain.getMessage().contains("ALLOWED_EMAIL_DOMAIN is empty"), noDomain.getMessage());

        IllegalStateException noSecret = assertThrows(IllegalStateException.class,
                () -> GoogleLoginConfig.googleRegistration(new GoogleLoginProperties("client-id", " ", "mycollege.edu.in")));
        assertTrue(noSecret.getMessage().contains("GOOGLE_CLIENT_SECRET is empty"), noSecret.getMessage());

        for (String bad : new String[] {"*", "mycollege", "my college.edu.in", "a@b.edu.in", ".edu.in"}) {
            assertThrows(IllegalStateException.class,
                    () -> GoogleLoginConfig.googleRegistration(new GoogleLoginProperties("client-id", "secret", bad)), bad);
        }
    }

    @Test
    void googleRegistrationAsksOnlyForTheSignInBasics() {
        var registration = GoogleLoginConfig.googleRegistration(
                new GoogleLoginProperties(" client-id ", "secret", " @MyCollege.EDU.in "));
        assertEquals(Set.of("openid", "email", "profile"), registration.getScopes());
        assertEquals("client-id", registration.getClientId());
        assertEquals("{baseUrl}/{action}/oauth2/code/{registrationId}", registration.getRedirectUri());
        assertEquals("https://accounts.google.com", registration.getProviderDetails().getIssuerUri());
        assertEquals("mycollege.edu.in", new GoogleLoginProperties("id", "s", " @MyCollege.EDU.in ").allowedDomain());
        assertFalse(new GoogleLoginProperties("id", "secret-value", "x.in").toString().contains("secret-value"));
        assertFalse(new GoogleLoginProperties("", "", "").isEnabled());
    }

    /** Even if the startup check were bypassed, an empty domain never means "every domain". */
    @Test
    void emptyDomainAcceptsNobody() {
        var registration = GoogleLoginConfig.googleRegistration(new GoogleLoginProperties("id", "s", "gmail.com"));
        var service = new CollegeOidcUserService(null, new GoogleLoginProperties("id", "s", ""), Clock.systemUTC());
        OidcIdToken token = OidcIdToken.withTokenValue("t").subject("sub-1").claim("email", "x@gmail.com")
                .claim("email_verified", true).claim("hd", "").issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60)).build();
        OidcUserRequest request = new OidcUserRequest(registration,
                new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "a", Instant.now(), Instant.now().plusSeconds(60)),
                token);
        OAuth2AuthenticationException e = assertThrows(OAuth2AuthenticationException.class, () -> service.loadUser(request));
        assertEquals(CollegeOidcUserService.NOT_COLLEGE_ACCOUNT, e.getError().getErrorCode());
    }
}
