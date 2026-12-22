package com.campuscanteen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oidcLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.authenticated;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.unauthenticated;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalTime;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.oauth2.client.endpoint.OAuth2AccessTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.OAuth2AuthorizationCodeGrantRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.endpoint.OAuth2AccessTokenResponse;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.endpoint.OidcParameterNames;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoderFactory;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.util.UriComponents;
import org.springframework.web.util.UriComponentsBuilder;

import com.campuscanteen.model.Role;
import com.campuscanteen.model.User;
import com.campuscanteen.security.CanteenOidcUser;
import com.campuscanteen.security.CanteenUserDetails;

/**
 * "Sign in with Google" for college accounts.
 *
 * The full login runs through Spring Security's real Google login filter. Only Google itself is replaced:
 * the token endpoint and the ID-token decoder below answer with ID tokens that each test makes up
 * (in the real application Spring checks Google's signature on them).
 */
@EnabledIfEnvironmentVariable(named = "MONGODB_URI", matches = ".+")
@TestPropertySource(properties = {
        "app.google.client-id=test-client-id.apps.googleusercontent.com",
        "app.google.client-secret=not-a-real-secret",
        "app.google.allowed-domain=MyCollege.edu.in"     // stored in lower case
})
@Import({IntegrationTestBase.TestClockConfig.class, GoogleSignInTest.FakeGoogle.class})
class GoogleSignInTest extends IntegrationTestBase {

    private static final String DOMAIN = "mycollege.edu.in";

    /** ID tokens "issued" by the fake Google, by authorization code. */
    static final Map<String, Jwt> ID_TOKENS = new ConcurrentHashMap<>();

    @TestConfiguration
    static class FakeGoogle {
        /** Google's token endpoint: answers with an access token and the ID token prepared for this code. */
        @Bean
        OAuth2AccessTokenResponseClient<OAuth2AuthorizationCodeGrantRequest> fakeGoogleTokenEndpoint() {
            return request -> OAuth2AccessTokenResponse.withToken("fake-access-token")
                    .tokenType(OAuth2AccessToken.TokenType.BEARER)
                    .expiresIn(3600)
                    .additionalParameters(Map.of(OidcParameterNames.ID_TOKEN,
                            request.getAuthorizationExchange().getAuthorizationResponse().getCode()))
                    .build();
        }

        /** Instead of checking Google's signature, look up the ID token the test prepared. */
        @Bean
        JwtDecoderFactory<ClientRegistration> fakeGoogleIdTokenDecoder() {
            return registration -> ID_TOKENS::get;
        }
    }

    @Autowired MockMvc mvc;

    // ---------- helpers ----------

    /** Claims of a verified college Google account. */
    private static Map<String, Object> collegeAccount(String subject, String email) {
        Map<String, Object> claims = new HashMap<>();
        claims.put("iss", "https://accounts.google.com");
        claims.put("aud", "test-client-id.apps.googleusercontent.com");
        claims.put("sub", subject);
        claims.put("email", email);
        claims.put("email_verified", true);
        claims.put("hd", DOMAIN);
        claims.put("name", "Asha Rao");
        return claims;
    }

    /**
     * Runs a whole Google sign-in in the given browser session: press "Sign in with Google", Google answers
     * with an ID token holding these claims, the app handles the answer. Returns the app's final answer.
     */
    private ResultActions signInWithGoogle(MockHttpSession session, Map<String, Object> claims) throws Exception {
        MvcResult start = mvc.perform(get("/oauth2/authorization/google").session(session))
                .andExpect(status().is3xxRedirection()).andReturn();
        UriComponents toGoogle = UriComponentsBuilder.fromUriString(start.getResponse().getRedirectedUrl()).build();
        String state = URLDecoder.decode(toGoogle.getQueryParams().getFirst("state"), StandardCharsets.UTF_8);
        String nonce = URLDecoder.decode(toGoogle.getQueryParams().getFirst("nonce"), StandardCharsets.UTF_8);

        String code = "code-" + UUID.randomUUID();
        Instant now = Instant.now();
        ID_TOKENS.put(code, Jwt.withTokenValue(code).header("alg", "RS256")
                .claims(c -> c.putAll(claims)).claim("nonce", nonce)
                .issuedAt(now).expiresAt(now.plusSeconds(3600)).build());
        return mvc.perform(get("/login/oauth2/code/google").session(session).param("code", code).param("state", state));
    }

    private ResultActions signInWithGoogle(MockHttpSession session, String subject, String email,
                                           Consumer<Map<String, Object>> change) throws Exception {
        Map<String, Object> claims = collegeAccount(subject, email);
        change.accept(claims);
        return signInWithGoogle(session, claims);
    }

    private static CanteenUserDetails loggedInUser(MockHttpSession session) {
        Object context = session.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
        return context == null ? null : (CanteenUserDetails) ((SecurityContext) context).getAuthentication().getPrincipal();
    }

    private void linkGoogle(User user, String subject, String email) {
        mongo.updateFirst(new Query(Criteria.where("_id").is(user.getId())),
                new Update().set("googleSubject", subject).set("email", email), User.class);
    }

    private ResultActions completeRegistration(MockHttpSession session, String collegeId, String currentPassword)
            throws Exception {
        var request = post("/register/complete").session(session).with(csrf())
                .param("role", "STUDENT").param("collegeId", collegeId).param("department", "CSE")
                .param("year", "2").param("phone", "9876543210");
        if (currentPassword != null) {
            request.param("currentPassword", currentPassword);
        }
        return mvc.perform(request);
    }

    // ---------- tests ----------

    @Test
    void loginPageOffersGoogleAndTheRequestToGoogleHintsTheCollegeDomain() throws Exception {
        mvc.perform(get("/login")).andExpect(status().isOk())
                .andExpect(content().string(Matchers.containsString("/oauth2/authorization/google")))
                .andExpect(content().string(Matchers.containsString("Sign in with Google")))
                .andExpect(content().string(Matchers.containsString("name=\"collegeId\"")));   // password form kept

        String toGoogle = mvc.perform(get("/oauth2/authorization/google"))
                .andExpect(status().is3xxRedirection()).andReturn().getResponse().getRedirectedUrl();
        assertTrue(toGoogle.startsWith("https://accounts.google.com/o/oauth2/v2/auth?"), toGoogle);
        assertTrue(toGoogle.contains("hd=" + DOMAIN), toGoogle);
        assertTrue(toGoogle.contains("scope=openid%20email%20profile"), toGoogle);
        assertTrue(toGoogle.contains("client_id=test-client-id.apps.googleusercontent.com"), toGoogle);
        assertTrue(toGoogle.contains("redirect_uri=http://localhost/login/oauth2/code/google"), toGoogle);
        assertFalse(toGoogle.contains("not-a-real-secret"), "The client secret is never sent to the browser");

        // Behind Render's HTTPS proxy the redirect URI uses the public https:// address.
        String onRender = mvc.perform(get("/oauth2/authorization/google")
                        .header("X-Forwarded-Proto", "https")
                        .header("X-Forwarded-Host", "campus-canteen-system-f96r.onrender.com")
                        .header("X-Forwarded-Port", "443"))
                .andReturn().getResponse().getRedirectedUrl();
        assertTrue(onRender.contains("redirect_uri=https://campus-canteen-system-f96r.onrender.com/login/oauth2/code/google"),
                onRender);
    }

    @Test
    void collegeAccountLogsInAsItsLinkedStudentAccount() throws Exception {
        User student = customer(Role.STUDENT, "21CS101");
        linkGoogle(student, "google-sub-1", "asha@" + DOMAIN);

        MockHttpSession session = new MockHttpSession();
        // Upper-case letters in the email or domain do not matter.
        signInWithGoogle(session, "google-sub-1", "Asha@MyCollege.EDU.in", c -> c.put("hd", "MyCollege.edu.in"))
                .andExpect(redirectedUrl("/home"))
                .andExpect(authenticated().withRoles("STUDENT"));

        CanteenUserDetails principal = loggedInUser(session);
        assertInstanceOf(CanteenOidcUser.class, principal);
        assertEquals(student.getId(), principal.getId());
        assertEquals("21CS101", principal.getCollegeId());
        // Existing pages that use @AuthenticationPrincipal CanteenUserDetails work unchanged.
        mvc.perform(get("/home").session(session)).andExpect(status().isOk())
                .andExpect(content().string(Matchers.containsString("Test 21CS101 (21CS101)")));
        mvc.perform(get("/orders").session(session)).andExpect(status().isOk());
        mvc.perform(get("/admin/queue").session(session)).andExpect(status().isForbidden());
    }

    @Test
    void accountsOutsideTheCollegeDomainAreRejected() throws Exception {
        User student = customer(Role.STUDENT, "21CS102");
        linkGoogle(student, "google-sub-2", "asha@" + DOMAIN);

        Map<String, Consumer<Map<String, Object>>> wrong = Map.of(
                "personal Gmail account", c -> { c.put("email", "asha@gmail.com"); c.remove("hd"); },
                "other college", c -> { c.put("email", "asha@othercollege.edu.in"); c.put("hd", "othercollege.edu.in"); },
                "college email but no hd claim", c -> c.remove("hd"),
                "hd claim of another domain", c -> c.put("hd", "othercollege.edu.in"),
                "email of another domain", c -> c.put("email", "asha@othercollege.edu.in"),
                "sub-domain email", c -> c.put("email", "asha@cse." + DOMAIN),
                "look-alike domain", c -> { c.put("email", "asha@not" + DOMAIN); c.put("hd", "not" + DOMAIN); });
        for (var test : wrong.entrySet()) {
            MockHttpSession session = new MockHttpSession();
            signInWithGoogle(session, "google-sub-2", "asha@" + DOMAIN, test.getValue())
                    .andExpect(redirectedUrl("/login?google-domain"))
                    .andExpect(unauthenticated());
            assertNull(loggedInUser(session), test.getKey());
            assertNull(session.getAttribute("pendingGoogleSignup"), test.getKey());
        }
        mvc.perform(get("/login?google-domain"))
                .andExpect(content().string(Matchers.containsString("Please sign in with your college Google account.")));
        assertEquals(1, userRepository.count());
    }

    @Test
    void unverifiedEmailIsRejected() throws Exception {
        User student = customer(Role.STUDENT, "21CS103");
        linkGoogle(student, "google-sub-3", "asha@" + DOMAIN);
        for (Object notVerified : new Object[] {false, "false"}) {
            MockHttpSession session = new MockHttpSession();
            signInWithGoogle(session, "google-sub-3", "asha@" + DOMAIN, c -> c.put("email_verified", notVerified))
                    .andExpect(redirectedUrl("/login?google-domain"))
                    .andExpect(unauthenticated());
        }
        MockHttpSession session = new MockHttpSession();
        signInWithGoogle(session, "google-sub-3", "asha@" + DOMAIN, c -> c.remove("email_verified"))
                .andExpect(redirectedUrl("/login?google-domain"));
    }

    @Test
    void newCollegeAccountFinishesRegistrationBeforeItIsLoggedIn() throws Exception {
        MockHttpSession session = new MockHttpSession();
        signInWithGoogle(session, "google-sub-new", "Ravi.K@" + DOMAIN, c -> c.put("name", "Ravi Kumar"))
                .andExpect(redirectedUrl("/register/complete"))
                .andExpect(unauthenticated());
        assertEquals(0, userRepository.count(), "No half-filled account is created");
        assertNull(loggedInUser(session));
        mvc.perform(get("/home").session(session)).andExpect(redirectedUrl("/login"));

        mvc.perform(get("/register/complete").session(session)).andExpect(status().isOk())
                .andExpect(content().string(Matchers.containsString("ravi.k@" + DOMAIN)))
                .andExpect(content().string(Matchers.containsString("Ravi Kumar")))
                .andExpect(content().string(Matchers.not(Matchers.containsString("name=\"password\""))));

        // Same validation rules as the normal registration page.
        mvc.perform(post("/register/complete").session(session).with(csrf())
                        .param("role", "STUDENT").param("collegeId", "a b").param("department", "")
                        .param("phone", "123"))
                .andExpect(status().isOk())
                .andExpect(content().string(Matchers.containsString("College ID must be 3-30 characters")))
                .andExpect(content().string(Matchers.containsString("Enter your department.")))
                .andExpect(content().string(Matchers.containsString("Phone number must be 10 digits.")));
        mvc.perform(post("/register/complete").session(session).with(csrf())
                        .param("role", "STUDENT").param("collegeId", "25CS001").param("department", "CSE"))
                .andExpect(content().string(Matchers.containsString("Students must select their year of study.")));
        mvc.perform(post("/register/complete").session(session).with(csrf())
                        .param("role", "CANTEEN_ADMIN").param("collegeId", "25CS001").param("department", "CSE"))
                .andExpect(content().string(Matchers.containsString("Choose Student or Faculty.")));
        assertEquals(0, userRepository.count());

        completeRegistration(session, "25cs001", null).andExpect(redirectedUrl("/home"));

        User saved = userRepository.findByCollegeId("25CS001").orElseThrow();
        assertEquals(Role.STUDENT, saved.getRole());
        assertEquals("Ravi Kumar", saved.getName());
        assertEquals("ravi.k@" + DOMAIN, saved.getEmail());
        assertEquals("google-sub-new", saved.getGoogleSubject());
        assertNull(saved.getPasswordHash(), "Google accounts have no password");
        assertEquals(2, saved.getYear());
        assertEquals("9876543210", saved.getPhone());

        // Logged in now, and the pending sign-in is used up.
        assertEquals(saved.getId(), loggedInUser(session).getId());
        mvc.perform(get("/home").session(session)).andExpect(status().isOk());
        mvc.perform(get("/register/complete").session(session)).andExpect(redirectedUrl("/"));

        // Next time: straight in with Google. The password form cannot be used for this account.
        signInWithGoogle(new MockHttpSession(), "google-sub-new", "ravi.k@" + DOMAIN, c -> { })
                .andExpect(redirectedUrl("/home"));
        for (String password : new String[] {"", "null", "password123"}) {
            mvc.perform(formLogin("/login").userParameter("collegeId").user("25CS001").password(password))
                    .andExpect(unauthenticated());
        }
    }

    @Test
    void registerCompleteNeedsAFreshGoogleSignIn() throws Exception {
        mvc.perform(get("/register/complete")).andExpect(redirectedUrl("/login?google-failed"));
        completeRegistration(new MockHttpSession(), "25CS002", null).andExpect(redirectedUrl("/login?google-failed"));
        assertEquals(0, userRepository.count());

        MockHttpSession session = new MockHttpSession();
        signInWithGoogle(session, "google-sub-late", "late@" + DOMAIN, c -> { })
                .andExpect(redirectedUrl("/register/complete"));
        clock.setTime(LocalTime.NOON.plusMinutes(16));   // after more than 15 minutes
        completeRegistration(session, "25CS002", null).andExpect(redirectedUrl("/login?google-failed"));
        assertEquals(0, userRepository.count());
        mvc.perform(get("/login?google-failed"))
                .andExpect(content().string(Matchers.containsString("Google sign-in did not finish")));
    }

    @Test
    void existingPasswordAccountIsLinkedOnlyWithItsCurrentPassword() throws Exception {
        User student = customer(Role.STUDENT, "21CS104");   // password: password123
        MockHttpSession session = new MockHttpSession();
        signInWithGoogle(session, "google-sub-4", "asha@" + DOMAIN, c -> { })
                .andExpect(redirectedUrl("/register/complete"));

        // The college ID alone is not enough: the page asks for that account's password.
        completeRegistration(session, "21cs104", null).andExpect(status().isOk())
                .andExpect(content().string(Matchers.containsString("already exists")))
                .andExpect(content().string(Matchers.containsString("name=\"currentPassword\"")));
        completeRegistration(session, "21CS104", "wrong-password").andExpect(status().isOk())
                .andExpect(content().string(Matchers.containsString("The password is not correct")));
        assertNull(userRepository.findByCollegeId("21CS104").orElseThrow().getGoogleSubject());
        assertNull(loggedInUser(session));

        // Linking needs only the ID and the password (the other fields are not shown again).
        mvc.perform(post("/register/complete").session(session).with(csrf())
                        .param("collegeId", "21CS104").param("currentPassword", "password123"))
                .andExpect(redirectedUrl("/home"));
        User linked = userRepository.findByCollegeId("21CS104").orElseThrow();
        assertEquals("google-sub-4", linked.getGoogleSubject());
        assertEquals("asha@" + DOMAIN, linked.getEmail());
        assertEquals(student.getName(), linked.getName());               // other details unchanged
        assertEquals(student.getPasswordHash(), linked.getPasswordHash());
        assertEquals(student.getId(), loggedInUser(session).getId());
        assertEquals(1, userRepository.count());

        // Both ways to log in work now.
        mvc.perform(formLogin("/login").userParameter("collegeId").user("21CS104").password("password123"))
                .andExpect(authenticated().withRoles("STUDENT")).andExpect(redirectedUrl("/home"));
        signInWithGoogle(new MockHttpSession(), "google-sub-4", "asha@" + DOMAIN, c -> { })
                .andExpect(redirectedUrl("/home"));

        // A second Google account cannot take over the already linked college ID.
        MockHttpSession other = new MockHttpSession();
        signInWithGoogle(other, "google-sub-5", "someone@" + DOMAIN, c -> { })
                .andExpect(redirectedUrl("/register/complete"));
        completeRegistration(other, "21CS104", "password123")
                .andExpect(content().string(Matchers.containsString("already linked to a Google account")));
        assertEquals("google-sub-4", userRepository.findByCollegeId("21CS104").orElseThrow().getGoogleSubject());
    }

    @Test
    void administratorsCannotUseGoogleSignIn() throws Exception {
        User admin = admin("CANTEENADMIN01");   // password: adminpass123

        // Even if an administrator account were linked to Google somehow, Google login is refused.
        linkGoogle(admin, "google-sub-admin", "canteen@" + DOMAIN);
        MockHttpSession session = new MockHttpSession();
        signInWithGoogle(session, "google-sub-admin", "canteen@" + DOMAIN, c -> { })
                .andExpect(redirectedUrl("/login?google-admin"))
                .andExpect(unauthenticated());
        assertNull(loggedInUser(session));

        // A college Google account cannot be linked to an administrator's college ID, even with the right password.
        mongo.updateFirst(new Query(Criteria.where("_id").is(admin.getId())),
                new Update().unset("googleSubject").unset("email"), User.class);
        MockHttpSession other = new MockHttpSession();
        signInWithGoogle(other, "google-sub-6", "someone@" + DOMAIN, c -> { })
                .andExpect(redirectedUrl("/register/complete"));
        completeRegistration(other, "CANTEENADMIN01", "adminpass123")
                .andExpect(content().string(Matchers.containsString("Administrators log in on the administrator login page")));
        User after = userRepository.findByCollegeId("CANTEENADMIN01").orElseThrow();
        assertNull(after.getGoogleSubject());
        assertEquals(Role.CANTEEN_ADMIN, after.getRole());
        assertNull(loggedInUser(other));

        // The administrator password login is unchanged.
        mvc.perform(formLogin("/login").userParameter("collegeId").user("CANTEENADMIN01").password("adminpass123"))
                .andExpect(authenticated().withRoles("CANTEEN_ADMIN")).andExpect(redirectedUrl("/admin"));
        mvc.perform(get("/admin/login")).andExpect(status().isOk())
                .andExpect(content().string(Matchers.not(Matchers.containsString("oauth2/authorization/google"))));
    }

    @Test
    void disabledAccountsAreRejectedWithThePasswordLoginMessage() throws Exception {
        User student = customer(Role.STUDENT, "21CS105");
        linkGoogle(student, "google-sub-7", "asha@" + DOMAIN);
        userService.setCustomerActive(student.getId(), false);

        MockHttpSession session = new MockHttpSession();
        signInWithGoogle(session, "google-sub-7", "asha@" + DOMAIN, c -> { })
                .andExpect(redirectedUrl("/login?error"))
                .andExpect(unauthenticated());
        assertNull(loggedInUser(session));
    }

    /** Spring Security's oidcLogin() test support: a Google principal works on the existing pages. */
    @Test
    void googlePrincipalWorksWithExistingPagesAndRules() throws Exception {
        User faculty = customer(Role.FACULTY, "FAC-200");
        OidcIdToken idToken = OidcIdToken.withTokenValue("id-token")
                .claims(c -> c.putAll(collegeAccount("google-sub-8", "fac200@" + DOMAIN)))
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(3600)).build();
        CanteenOidcUser principal = new CanteenOidcUser(faculty, idToken, Instant.now(clock));
        assertEquals("Test FAC-200", principal.getName());     // display name, as the navigation bar expects
        assertEquals("ROLE_FACULTY", principal.getAuthorities().iterator().next().getAuthority());

        mvc.perform(get("/home").with(oidcLogin().oidcUser(principal))).andExpect(status().isOk())
                .andExpect(content().string(Matchers.containsString("Test FAC-200 (FAC-200)")));
        mvc.perform(get("/menu").with(oidcLogin().oidcUser(principal))).andExpect(status().isOk());
        mvc.perform(get("/admin").with(oidcLogin().oidcUser(principal))).andExpect(status().isForbidden());
        mvc.perform(get("/").with(oidcLogin().oidcUser(principal))).andExpect(redirectedUrl("/home"));
    }

    @Test
    void cancellingAtGoogleReturnsToTheLoginPage() throws Exception {
        MockHttpSession session = new MockHttpSession();
        MvcResult start = mvc.perform(get("/oauth2/authorization/google").session(session)).andReturn();
        String state = URLDecoder.decode(UriComponentsBuilder.fromUriString(start.getResponse().getRedirectedUrl())
                .build().getQueryParams().getFirst("state"), StandardCharsets.UTF_8);
        mvc.perform(get("/login/oauth2/code/google").session(session).param("error", "access_denied").param("state", state))
                .andExpect(redirectedUrl("/login?google-failed"))
                .andExpect(unauthenticated());
    }

    // ---------- Canteen password of a Google user ----------

    private ResultActions setPassword(MockHttpSession session, String password) throws Exception {
        return mvc.perform(post("/account/password").session(session).with(csrf())
                .param("newPassword", password).param("confirmPassword", password));
    }

    @Test
    void googleOnlyUserCanSetAPassword() throws Exception {
        MockHttpSession session = new MockHttpSession();
        signInWithGoogle(session, "google-sub-pw", "pw@" + DOMAIN, c -> { });
        completeRegistration(session, "25CS301", null).andExpect(redirectedUrl("/home"));

        mvc.perform(get("/account/password").session(session)).andExpect(status().isOk())
                .andExpect(content().string(Matchers.containsString("Set a password (optional)")))
                .andExpect(content().string(Matchers.not(Matchers.containsString("name=\"currentPassword\""))));
        setPassword(session, "first-password").andExpect(redirectedUrl("/account/password"));

        mvc.perform(formLogin("/login").userParameter("collegeId").user("25CS301").password("first-password"))
                .andExpect(authenticated().withRoles("STUDENT"));
        signInWithGoogle(new MockHttpSession(), "google-sub-pw", "pw@" + DOMAIN, c -> { })
                .andExpect(redirectedUrl("/home"));   // Google still works
    }

    @Test
    void passwordCannotBeSetWithoutAGoogleLogin() throws Exception {
        User user = customer(Role.STUDENT, "25CS302");
        linkGoogle(user, "google-sub-302", "x302@" + DOMAIN);
        mongo.updateFirst(new Query(Criteria.where("_id").is(user.getId())), new Update().unset("passwordHash"), User.class);
        user = userRepository.findById(user.getId()).orElseThrow();

        mvc.perform(post("/account/password").with(user(new CanteenUserDetails(user))).with(csrf())
                        .param("newPassword", "first-password").param("confirmPassword", "first-password"))
                .andExpect(status().isOk())
                .andExpect(content().string(Matchers.containsString("Sign in with Google again first")));
        assertNull(userRepository.findById(user.getId()).orElseThrow().getPasswordHash());
    }

    /** The "Forgot password?" way for linked accounts: Google login, then a new password without the old one. */
    @Test
    void linkedUserWhoForgotThePasswordSetsANewOneAfterAGoogleLogin() throws Exception {
        User user = customer(Role.STUDENT, "25CS303");
        linkGoogle(user, "google-sub-303", "x303@" + DOMAIN);
        mvc.perform(get("/forgot-password")).andExpect(content().string(Matchers.containsString("Sign in with Google")));

        MockHttpSession session = new MockHttpSession();
        signInWithGoogle(session, "google-sub-303", "x303@" + DOMAIN, c -> { }).andExpect(redirectedUrl("/home"));
        setPassword(session, "brand-new-pass").andExpect(redirectedUrl("/account/password"));
        mvc.perform(formLogin("/login").userParameter("collegeId").user("25CS303").password("brand-new-pass"))
                .andExpect(authenticated());

        // With a password login the current password is always needed.
        MockHttpSession passwordLogin = new MockHttpSession();
        mvc.perform(post("/login").session(passwordLogin).with(csrf())
                .param("collegeId", "25CS303").param("password", "brand-new-pass")).andExpect(authenticated());
        setPassword(passwordLogin, "another-pass").andExpect(status().isOk())
                .andExpect(content().string(Matchers.containsString("The current password is not correct.")));
    }

    @Test
    void settingAPasswordNeedsAGoogleSignInFromTheLastTenMinutes() throws Exception {
        MockHttpSession session = new MockHttpSession();
        signInWithGoogle(session, "google-sub-304", "x304@" + DOMAIN, c -> { });
        completeRegistration(session, "25CS304", null).andExpect(redirectedUrl("/home"));
        String userId = loggedInUser(session).getId();

        clock.setTime(LocalTime.NOON.plusMinutes(11));
        mvc.perform(get("/account/password").session(session)).andExpect(status().isOk())
                .andExpect(content().string(Matchers.containsString("Sign in with Google again")))
                .andExpect(content().string(Matchers.not(Matchers.containsString("name=\"newPassword\""))));
        setPassword(session, "first-password").andExpect(status().isOk())
                .andExpect(content().string(Matchers.containsString("Sign in with Google again first")));
        assertNull(userRepository.findById(userId).orElseThrow().getPasswordHash());

        // Signing in again (in the same browser) opens a new 10-minute window.
        signInWithGoogle(session, "google-sub-304", "x304@" + DOMAIN, c -> { }).andExpect(redirectedUrl("/home"));
        clock.setTime(LocalTime.NOON.plusMinutes(20));
        setPassword(session, "first-password").andExpect(redirectedUrl("/account/password"));
        mvc.perform(get("/home").session(session)).andExpect(status().isOk());   // still logged in

        // Changing the password did not extend the window.
        clock.setTime(LocalTime.NOON.plusMinutes(22));
        setPassword(session, "second-password").andExpect(status().isOk())
                .andExpect(content().string(Matchers.containsString("Enter your current password, or sign in with Google again")));
        // With an old Google sign-in the current password still works.
        mvc.perform(post("/account/password").session(session).with(csrf()).param("currentPassword", "first-password")
                        .param("newPassword", "second-password").param("confirmPassword", "second-password"))
                .andExpect(redirectedUrl("/account/password"));
    }

    @Test
    void passwordChangeLogsOutOtherGoogleSessions() throws Exception {
        User user = customer(Role.STUDENT, "25CS305");
        linkGoogle(user, "google-sub-305", "x305@" + DOMAIN);
        MockHttpSession phone = new MockHttpSession();
        MockHttpSession laptop = new MockHttpSession();
        signInWithGoogle(phone, "google-sub-305", "x305@" + DOMAIN, c -> { });
        signInWithGoogle(laptop, "google-sub-305", "x305@" + DOMAIN, c -> { });

        setPassword(laptop, "brand-new-pass").andExpect(redirectedUrl("/account/password"));

        mvc.perform(get("/home").session(phone)).andExpect(redirectedUrl("/login?password-changed"));
        mvc.perform(get("/home").session(laptop)).andExpect(status().isOk());
        assertInstanceOf(CanteenOidcUser.class, loggedInUser(laptop));
    }
}
