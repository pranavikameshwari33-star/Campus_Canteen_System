package com.campuscanteen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.authenticated;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.unauthenticated;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.campuscanteen.model.Role;
import com.campuscanteen.model.User;
import com.campuscanteen.security.CanteenUserDetails;
import com.campuscanteen.service.PasswordService.TemporaryPassword;

/** Change password, forgot password and the reset by an administrator. Google logins: see GoogleSignInTest. */
@EnabledIfEnvironmentVariable(named = "MONGODB_URI", matches = ".+")
class PasswordTest extends IntegrationTestBase {

    private static final String OLD = "password123";   // set by IntegrationTestBase.customer
    private static final String NEW = "my-new-password";

    @Autowired MockMvc mvc;

    private ResultActions logIn(String collegeId, String password, MockHttpSession session) throws Exception {
        return mvc.perform(post("/login").session(session).with(csrf())
                .param("collegeId", collegeId).param("password", password));
    }

    private MockHttpSession loggedIn(String collegeId, String password) throws Exception {
        MockHttpSession session = new MockHttpSession();
        logIn(collegeId, password, session).andExpect(authenticated());
        return session;
    }

    private ResultActions change(MockHttpSession session, String current, String password, String confirm) throws Exception {
        return mvc.perform(post("/account/password").session(session).with(csrf())
                .param("currentPassword", current).param("newPassword", password).param("confirmPassword", confirm));
    }

    private String hashOf(User user) {
        return userRepository.findById(user.getId()).orElseThrow().getPasswordHash();
    }

    /** Presses "Reset password" as this administrator and returns the temporary password shown on the page. */
    private String reset(User target, User admin) throws Exception {
        TemporaryPassword temporary = (TemporaryPassword) mvc.perform(post("/admin/accounts/" + target.getId() + "/reset-password")
                        .with(user(new CanteenUserDetails(admin))).with(csrf()))
                .andExpect(redirectedUrl("/admin/accounts"))
                .andReturn().getFlashMap().get("temporaryPassword");
        assertFalse(temporary.toString().contains(temporary.password()));
        return temporary.password();
    }

    private void assertLoggedOut(MockHttpSession session, String page) throws Exception {
        mvc.perform(get(page).session(session)).andExpect(redirectedUrl("/login?password-changed"))
                .andExpect(unauthenticated());
        assertTrue(session.isInvalid());
    }

    @Test
    void changingThePasswordLogsOutOtherSessionsOnly() throws Exception {
        customer(Role.STUDENT, "21CS808");
        customer(Role.STUDENT, "21CS809");
        MockHttpSession laptop = loggedIn("21CS808", OLD);
        MockHttpSession phone = loggedIn("21CS808", OLD);
        MockHttpSession tablet = loggedIn("21CS808", OLD);
        MockHttpSession someoneElse = loggedIn("21CS809", OLD);

        change(laptop, "wrong-password", NEW, NEW).andExpect(status().isOk());
        mvc.perform(get("/home").session(phone)).andExpect(status().isOk());   // nothing changed yet

        change(laptop, OLD, NEW, NEW).andExpect(redirectedUrl("/account/password"));

        assertLoggedOut(phone, "/orders");
        mvc.perform(post("/cart/add").session(tablet).with(csrf()).param("menuItemId", "x"))
                .andExpect(redirectedUrl("/login?password-changed"));
        mvc.perform(get("/login?password-changed"))
                .andExpect(content().string(Matchers.containsString("you were logged out")));
        for (int i = 0; i < 2; i++) {
            mvc.perform(get("/home").session(laptop)).andExpect(status().isOk());
        }
        mvc.perform(get("/home").session(someoneElse)).andExpect(status().isOk());
        change(laptop, NEW, "a-third-password", "a-third-password").andExpect(redirectedUrl("/account/password"));
    }

    @Test
    void resettingAnAdministratorLogsOutTheirSessionsButNotYours() throws Exception {
        User other = admin("ADMIN2");
        admin("ADMIN1");
        MockHttpSession otherSession = loggedIn("ADMIN2", "adminpass123");
        MockHttpSession mine = loggedIn("ADMIN1", "adminpass123");
        mvc.perform(post("/admin/accounts/" + other.getId() + "/reset-password").session(mine).with(csrf()))
                .andExpect(redirectedUrl("/admin/accounts"));
        assertLoggedOut(otherSession, "/admin/queue");
        mvc.perform(get("/admin/queue").session(mine)).andExpect(status().isOk());
    }

    @Test
    void correctCurrentPasswordChangesThePassword() throws Exception {
        User student = customer(Role.STUDENT, "21CS801");
        MockHttpSession session = loggedIn("21CS801", OLD);
        String sessionIdBefore = session.getId();
        mvc.perform(get("/home").session(session))
                .andExpect(content().string(Matchers.containsString("href=\"/account/password\"")));

        change(session, OLD, NEW, NEW).andExpect(redirectedUrl("/account/password"))
                .andExpect(flash().attribute("success", "Password changed."));

        assertNotEquals(sessionIdBefore, session.getId(), "The session gets a new ID");
        mvc.perform(get("/home").session(session)).andExpect(status().isOk());   // still logged in
        User saved = userRepository.findById(student.getId()).orElseThrow();
        assertTrue(saved.getPasswordHash().startsWith("$2"));
        assertNotNull(saved.getPasswordChangedAt());
        logIn("21CS801", OLD, new MockHttpSession()).andExpect(unauthenticated());
        logIn("21CS801", NEW, new MockHttpSession()).andExpect(authenticated());
    }

    @Test
    void wrongInputChangesNothing() throws Exception {
        User student = customer(Role.STUDENT, "21CS802");
        String before = hashOf(student);
        MockHttpSession session = loggedIn("21CS802", OLD);

        change(session, "wrong-password", NEW, NEW).andExpect(status().isOk())
                .andExpect(content().string(Matchers.containsString("The current password is not correct.")))
                .andExpect(content().string(Matchers.not(Matchers.containsString(NEW))));
        change(session, "", NEW, NEW)
                .andExpect(content().string(Matchers.containsString("The current password is not correct.")));
        change(session, OLD, NEW, "something-else")
                .andExpect(content().string(Matchers.containsString("The two passwords do not match.")));
        change(session, OLD, "short", "short")
                .andExpect(content().string(Matchers.containsString("Password must be 8-64 characters.")));
        change(session, OLD, OLD, OLD)
                .andExpect(content().string(Matchers.containsString("must be different from the current one")));
        String tooManyBytes = "అ".repeat(30);   // 30 characters, but 90 bytes: more than BCrypt can use
        change(session, OLD, tooManyBytes, tooManyBytes)
                .andExpect(content().string(Matchers.containsString("This password is too long.")));
        mvc.perform(post("/account/password").session(session).param("currentPassword", OLD)
                .param("newPassword", NEW).param("confirmPassword", NEW)).andExpect(status().isForbidden());   // no CSRF token
        assertEquals(before, hashOf(student));
    }

    @Test
    void administratorsCanChangeTheirOwnPassword() throws Exception {
        admin("ADMIN1");
        MockHttpSession session = loggedIn("ADMIN1", "adminpass123");
        mvc.perform(get("/account/password").session(session)).andExpect(status().isOk())
                .andExpect(content().string(Matchers.containsString("name=\"currentPassword\"")));
        change(session, "adminpass123", NEW, NEW).andExpect(redirectedUrl("/account/password"));
        logIn("ADMIN1", NEW, new MockHttpSession()).andExpect(redirectedUrl("/admin"));
    }

    @Test
    void forgotPasswordPageIsPublicAndLinkedFromBothLoginPages() throws Exception {
        mvc.perform(get("/forgot-password")).andExpect(status().isOk())
                .andExpect(content().string(Matchers.containsString("college ID card")))
                .andExpect(content().string(Matchers.not(Matchers.containsString("Sign in with Google"))));   // off here
        for (String page : new String[] {"/login", "/admin/login"}) {
            mvc.perform(get(page)).andExpect(content().string(Matchers.containsString("href=\"/forgot-password\"")));
        }
        mvc.perform(get("/account/password")).andExpect(redirectedUrl("/login"));
    }

    @Test
    void resetByAnAdministratorForcesANewPassword() throws Exception {
        User student = customer(Role.STUDENT, "21CS803");
        User admin = admin("ADMIN1");
        MockHttpSession alreadyLoggedIn = loggedIn("21CS803", OLD);

        String temporary = reset(student, admin);
        assertTrue(temporary.matches("[A-HJ-NP-Za-hjkmnp-z2-9]{12}"), "12 characters without look-alikes");
        assertNotEquals(temporary, reset(student, admin), "Every reset gives a different password");
        temporary = reset(student, admin);

        User saved = userRepository.findById(student.getId()).orElseThrow();
        assertTrue(saved.isMustChangePassword());
        assertEquals("ADMIN1", saved.getPasswordResetBy());
        assertNotNull(saved.getPasswordResetAt());
        Document raw = mongo.getCollection("users").find(new Document("_id", new ObjectId(student.getId()))).first();
        assertFalse(raw.toJson().contains(temporary), "The temporary password is not stored");

        // A session from before the reset is logged out, even on the change-password page.
        assertLoggedOut(alreadyLoggedIn, "/account/password");

        logIn("21CS803", OLD, new MockHttpSession()).andExpect(unauthenticated());
        MockHttpSession session = loggedIn("21CS803", temporary);
        for (String page : new String[] {"/home", "/menu", "/cart", "/orders", "/no-such-page"}) {
            mvc.perform(get(page).session(session)).andExpect(redirectedUrl("/account/password"));
        }
        // "/" is a public page and is not checked itself; it only sends logged-in people on to /home, which is.
        mvc.perform(get("/").session(session)).andExpect(redirectedUrl("/home"));
        mvc.perform(post("/cart/add").session(session).with(csrf()).param("menuItemId", "x"))
                .andExpect(redirectedUrl("/account/password"));
        mvc.perform(get("/css/style.css").session(session)).andExpect(status().isOk());
        mvc.perform(get("/account/password").session(session)).andExpect(status().isOk())
                .andExpect(content().string(Matchers.containsString("Temporary password")));
        change(session, temporary, temporary, temporary)
                .andExpect(content().string(Matchers.containsString("must be different")));
        mvc.perform(get("/home").session(session)).andExpect(redirectedUrl("/account/password"));

        change(session, temporary, NEW, NEW).andExpect(flash().attribute("success", "Password changed."));
        assertFalse(userRepository.findById(student.getId()).orElseThrow().isMustChangePassword());
        mvc.perform(get("/home").session(session)).andExpect(status().isOk());
        logIn("21CS803", temporary, new MockHttpSession()).andExpect(unauthenticated());
    }

    @Test
    void loggingOutIsPossibleBeforeChangingTheTemporaryPassword() throws Exception {
        String temporary = reset(customer(Role.FACULTY, "FAC-804"), admin("ADMIN1"));
        MockHttpSession session = loggedIn("FAC-804", temporary);
        mvc.perform(post("/logout").session(session).with(csrf())).andExpect(redirectedUrl("/login?logout"))
                .andExpect(unauthenticated());
    }

    @Test
    void temporaryPasswordIsShownOnlyOnce() throws Exception {
        User student = customer(Role.STUDENT, "21CS805");
        admin("ADMIN1");
        MockHttpSession session = loggedIn("ADMIN1", "adminpass123");
        String temporary = ((TemporaryPassword) mvc.perform(post("/admin/accounts/" + student.getId() + "/reset-password")
                .session(session).with(csrf()).param("q", "21CS"))
                .andExpect(redirectedUrl("/admin/accounts?q=21CS"))
                .andReturn().getFlashMap().get("temporaryPassword")).password();
        mvc.perform(get("/admin/accounts?q=21CS").session(session))
                .andExpect(content().string(Matchers.containsString(temporary)));
        mvc.perform(get("/admin/accounts?q=21CS").session(session))
                .andExpect(content().string(Matchers.not(Matchers.containsString(temporary))));
    }

    @Test
    void customersCannotResetPasswords() throws Exception {
        User student = customer(Role.STUDENT, "21CS806");
        User other = customer(Role.FACULTY, "FAC-806");
        User admin = admin("ADMIN1");
        for (User target : new User[] {student, other, admin}) {
            String before = hashOf(target);
            mvc.perform(post("/admin/accounts/" + target.getId() + "/reset-password")
                    .with(user(new CanteenUserDetails(student))).with(csrf())).andExpect(status().isForbidden());
            assertEquals(before, hashOf(target));
        }
    }

    @Test
    void administratorsResetOthersButNeverThemselves() throws Exception {
        User first = admin("ADMIN1");
        User second = admin("ADMIN2");
        CanteenUserDetails me = new CanteenUserDetails(first);
        String before = hashOf(first);

        mvc.perform(post("/admin/accounts/" + first.getId() + "/reset-password").with(user(me)).with(csrf()))
                .andExpect(flash().attribute("error", Matchers.containsString("cannot reset your own password")));
        assertEquals(before, hashOf(first));
        mvc.perform(get("/admin/accounts").with(user(me))).andExpect(status().isOk())
                .andExpect(content().string(Matchers.containsString("/admin/accounts/" + second.getId() + "/reset-password")))
                .andExpect(content().string(Matchers.not(Matchers.containsString("/admin/accounts/" + first.getId() + "/reset-password"))));

        String temporary = reset(second, first);
        mvc.perform(get("/admin/queue").session(loggedIn("ADMIN2", temporary))).andExpect(redirectedUrl("/account/password"));

        // POST with a CSRF token only, and only for accounts that exist.
        mvc.perform(post("/admin/accounts/" + second.getId() + "/reset-password").with(user(me)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/admin/accounts/" + second.getId() + "/reset-password").with(user(me)))
                .andExpect(status().is4xxClientError());
        mvc.perform(post("/admin/accounts/" + new ObjectId() + "/reset-password").with(user(me)).with(csrf()))
                .andExpect(status().isNotFound());
    }

    @Test
    void accountsWithoutTheNewFieldsWorkAsBefore() throws Exception {
        User student = customer(Role.STUDENT, "21CS807");
        mongo.getCollection("users").updateOne(new Document("_id", new ObjectId(student.getId())), new Document("$unset",
                new Document("mustChangePassword", "").append("passwordResetBy", "").append("passwordResetAt", "")));
        mvc.perform(get("/home").session(loggedIn("21CS807", OLD))).andExpect(status().isOk());
        assertNull(userRepository.findById(student.getId()).orElseThrow().getPasswordResetBy());
    }
}
