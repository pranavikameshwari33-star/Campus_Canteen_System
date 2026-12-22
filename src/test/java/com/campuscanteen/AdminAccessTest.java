package com.campuscanteen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.authenticated;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.unauthenticated;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.bson.Document;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.campuscanteen.model.AdminInvite;
import com.campuscanteen.model.Role;
import com.campuscanteen.model.User;
import com.campuscanteen.service.AdminAccessService;
import com.campuscanteen.service.AdminRegistrationService;
import com.campuscanteen.service.BusinessException;
import com.campuscanteen.service.NotFoundException;
import com.campuscanteen.web.form.AdminRegistrationForm;

/** Deactivating and reactivating administrators. */
@EnabledIfEnvironmentVariable(named = "MONGODB_URI", matches = ".+")
class AdminAccessTest extends IntegrationTestBase {

    private static final String PASSWORD = "adminpass123";   // set by IntegrationTestBase.admin

    @Autowired MockMvc mvc;
    @Autowired AdminAccessService adminAccess;
    @Autowired AdminRegistrationService registration;

    private User admin1;
    private User admin2;

    @BeforeEach
    void twoAdmins() {
        admin1 = admin("ADMIN1");
        admin2 = admin("ADMIN2");
    }

    @Test
    void deactivatedAdminIsBlockedOnTheNextRequestAndCannotLogIn() throws Exception {
        MockHttpSession mine = loggedIn("ADMIN1", PASSWORD);
        MockHttpSession theirs = loggedIn("ADMIN2", PASSWORD);
        MockHttpSession theirPhone = loggedIn("ADMIN2", PASSWORD);
        mvc.perform(get("/admin/queue").session(theirs)).andExpect(status().isOk());
        mvc.perform(get("/admin/accounts").session(mine)).andExpect(content().string(Matchers.containsString(
                "Deactivate admin ADMIN2? They will be logged out and can no longer manage the canteen.")))
                .andExpect(content().string(Matchers.not(Matchers.containsString("Deactivate admin ADMIN1?"))));

        press("deactivate-admin", admin2, mine).andExpect(redirectedUrl("/admin/accounts"))
                .andExpect(flash().attributeExists("success"));

        User saved = reload(admin2);
        assertFalse(saved.isActive());
        assertEquals("ADMIN1", saved.getDeactivatedBy());
        assertNotNull(saved.getDeactivatedAt());

        // Reading and changing are both blocked, in every open session, and the session is gone.
        mvc.perform(get("/admin/queue").session(theirs)).andExpect(redirectedUrl("/admin/login?deactivated"))
                .andExpect(unauthenticated());
        assertTrue(theirs.isInvalid());
        press("deactivate-admin", admin1, theirPhone).andExpect(redirectedUrl("/admin/login?deactivated"));
        assertTrue(reload(admin1).isActive());
        mvc.perform(get("/admin/login?deactivated"))
                .andExpect(content().string(Matchers.containsString("has been deactivated")));

        // Logging in fails like a wrong password, with the wording a disabled customer sees.
        logIn("ADMIN2", PASSWORD, new MockHttpSession()).andExpect(unauthenticated()).andExpect(redirectedUrl("/admin/login?error"));
        for (String page : List.of("/login?error", "/admin/login?error")) {
            mvc.perform(get(page)).andExpect(content().string(
                    Matchers.containsString("or the account has been disabled by the canteen")));
        }

        // The administrator who did it carries on, and the page shows who and when.
        mvc.perform(get("/admin/accounts").session(mine)).andExpect(status().isOk())
                .andExpect(content().string(Matchers.containsString("by ADMIN1, ")))
                .andExpect(content().string(Matchers.containsString("Reactivate admin ADMIN2?")));
    }

    @Test
    void reactivatingRestoresAccessWithTheSamePassword() throws Exception {
        MockHttpSession mine = loggedIn("ADMIN1", PASSWORD);
        press("deactivate-admin", admin2, mine);
        press("reactivate-admin", admin2, mine).andExpect(flash().attributeExists("success"));

        User saved = reload(admin2);
        assertTrue(saved.isActive());
        assertNull(saved.getDeactivatedBy());
        assertNull(saved.getDeactivatedAt());
        assertEquals(admin2.getPasswordHash(), saved.getPasswordHash());
        mvc.perform(get("/admin/queue").session(loggedIn("ADMIN2", PASSWORD))).andExpect(status().isOk());
    }

    @Test
    void youCannotDeactivateYourself() throws Exception {
        MockHttpSession mine = loggedIn("ADMIN1", PASSWORD);
        press("deactivate-admin", admin1, mine)
                .andExpect(flash().attribute("error", Matchers.containsString("your own account")));
        assertTrue(reload(admin1).isActive());
        mvc.perform(get("/admin").session(mine)).andExpect(status().isOk());
    }

    @Test
    void theLastActiveAdminCannotBeDeactivated() {
        adminAccess.deactivate(admin2.getId(), admin1.getId());
        // Whoever asks: ADMIN1 is the only one left. (ADMIN2's request could still be on its way.)
        BusinessException e = assertThrows(BusinessException.class,
                () -> adminAccess.deactivate(admin1.getId(), admin2.getId()));
        assertTrue(e.getMessage().contains("last active administrator"), e.getMessage());
        assertTrue(reload(admin1).isActive());

        // With another active administrator around, a deactivated one still cannot act.
        admin("ADMIN3");
        assertThrows(BusinessException.class, () -> adminAccess.deactivate(admin1.getId(), admin2.getId()));
        assertThrows(BusinessException.class, () -> adminAccess.reactivate(admin2.getId(), admin2.getId()));
        assertTrue(reload(admin1).isActive());
        assertFalse(reload(admin2).isActive());
    }

    @Test
    void adminsDeactivatingEachOtherAtTheSameMomentLeaveExactlyOne() throws Exception {
        List<User> admins = List.of(admin1, admin2, admin("ADMIN3"), admin("ADMIN4"));
        ExecutorService pool = Executors.newFixedThreadPool(12);
        try {
            for (int round = 0; round < 15; round++) {
                // First only two administrators against each other, then all four against all others.
                List<User> group = round < 10 ? admins.subList(0, 2) : admins;
                for (User admin : admins) {
                    mongo.getCollection("users").updateOne(new Document("collegeId", admin.getCollegeId()),
                            new Document("$set", new Document("isActive", group.contains(admin))));
                }
                CountDownLatch start = new CountDownLatch(1);
                List<Future<Boolean>> results = new ArrayList<>();
                for (User acting : group) {
                    for (User target : group) {
                        if (acting != target) {
                            results.add(pool.submit(() -> {
                                start.await();
                                try {
                                    adminAccess.deactivate(target.getId(), acting.getId());
                                    return true;
                                } catch (BusinessException e) {
                                    return false;
                                }
                            }));
                        }
                    }
                }
                start.countDown();
                int succeeded = 0;
                for (Future<Boolean> result : results) {
                    succeeded += result.get() ? 1 : 0;
                }
                assertEquals(1, admins.stream().filter(a -> reload(a).isActive()).count(), "Round " + round);
                assertEquals(group.size() - 1, succeeded, "Round " + round);
            }
        } finally {
            pool.shutdownNow();
        }
        assertEquals(0, mongo.getCollection("locks").countDocuments(), "The lock is always given back");
    }

    @Test
    void aLockLeftBehindByACrashIsIgnoredOnceItHasExpired() {
        mongo.getCollection("locks").insertOne(new Document("_id", "admin-access").append("owner", "crashed")
                .append("validUntil", Date.from(Instant.now().plusSeconds(1))));
        adminAccess.deactivate(admin2.getId(), admin1.getId());   // waits about a second, then goes ahead
        assertFalse(reload(admin2).isActive());
    }

    /** Takes the real lock and never gives it back, like a website that crashes in the middle of a change. */
    @Test
    void theRealLockExpiresByItselfAfter30Seconds() {
        Instant before = Instant.now();
        ReflectionTestUtils.invokeMethod(adminAccess, "lock");
        Document lock = mongo.getCollection("locks").find().first();
        Instant validUntil = lock.getDate("validUntil").toInstant();
        assertFalse(validUntil.isBefore(before.plusSeconds(30).minusMillis(1)), "Valid until " + validUntil);
        assertFalse(validUntil.isAfter(Instant.now().plusSeconds(30)), "Valid until " + validUntil);

        // While it is valid, others get a clear message instead of waiting forever, and nothing changes.
        BusinessException e = assertThrows(BusinessException.class,
                () -> adminAccess.deactivate(admin2.getId(), admin1.getId()));
        assertTrue(e.getMessage().contains("try again"), e.getMessage());
        assertTrue(reload(admin2).isActive());

        // 30 seconds later (the test moves the lock's time back instead of waiting) everything works again.
        mongo.getCollection("locks").updateOne(new Document("_id", lock.get("_id")),
                new Document("$set", new Document("validUntil", Date.from(validUntil.minusSeconds(30)))));
        adminAccess.deactivate(admin2.getId(), admin1.getId());
        assertFalse(reload(admin2).isActive());
        assertEquals(0, mongo.getCollection("locks").countDocuments());
    }

    @Test
    void onlyAdministratorsMayUseItAndOnlyWithPostAndCsrf() throws Exception {
        User student = customer(Role.STUDENT, "21CS950");
        MockHttpSession customer = loggedIn("21CS950", "password123");
        MockHttpSession mine = loggedIn("ADMIN1", PASSWORD);
        for (String action : List.of("deactivate-admin", "reactivate-admin")) {
            press(action, admin2, customer).andExpect(status().isForbidden());
            press(action, admin2, new MockHttpSession()).andExpect(status().is3xxRedirection());
            mvc.perform(post("/admin/accounts/" + admin2.getId() + "/" + action).session(mine)).andExpect(status().isForbidden());
            mvc.perform(get("/admin/accounts/" + admin2.getId() + "/" + action).session(mine))
                    .andExpect(status().isMethodNotAllowed());
            // Customers are disabled with their own button, not with this one.
            press(action, student, mine).andExpect(status().isNotFound());
        }
        assertTrue(reload(admin2).isActive());
        assertTrue(reload(student).isActive());
        assertThrows(NotFoundException.class, () -> adminAccess.deactivate(admin2.getId(), student.getId()));
    }

    @Test
    void unusedInvitationCodesOfTheDeactivatedAdminAreCancelled() throws Exception {
        String used = registration.createInvite("ADMIN2").code();
        registration.register(form("ADMIN3", used));
        String unused1 = registration.createInvite("ADMIN2").code();
        String unused2 = registration.createInvite("ADMIN2").code();
        String fromAdmin1 = registration.createInvite("ADMIN1").code();

        adminAccess.deactivate(admin2.getId(), admin1.getId());

        for (String code : List.of(unused1, unused2)) {
            assertThrows(BusinessException.class, () -> registration.register(form("INTRUDER", code)));
        }
        registration.register(form("ADMIN4", fromAdmin1));   // other people's codes still work
        assertTrue(userRepository.findByCollegeId("ADMIN3").orElseThrow().isActive(), "Invited administrators keep their access");
        List<AdminInvite> theirs = registration.listInvites().stream().filter(i -> i.getCreatedBy().equals("ADMIN2")).toList();
        assertEquals(3, theirs.size());
        assertEquals(2, theirs.stream().filter(i -> i.getCancelledAt() != null).count());
        assertEquals(1, theirs.stream().filter(i -> i.getUsedAt() != null && i.getCancelledAt() == null).count());
        mvc.perform(get("/admin/accounts").session(loggedIn("ADMIN1", PASSWORD)))
                .andExpect(content().string(Matchers.containsString("Cancelled on ")));

        // A request that was already running when the account was deactivated leaves no valid code behind.
        assertThrows(BusinessException.class, () -> registration.createInvite("ADMIN2"));
        // Reactivating does not bring old codes back.
        adminAccess.reactivate(admin2.getId(), admin1.getId());
        assertThrows(BusinessException.class, () -> registration.register(form("INTRUDER", unused1)));
        assertTrue(registration.listInvites().stream().filter(i -> i.getCreatedBy().equals("ADMIN2"))
                .noneMatch(i -> i.isOpenAt(Instant.now(clock))));
    }

    // ---------- helpers ----------

    private User reload(User user) {
        return userRepository.findById(user.getId()).orElseThrow();
    }

    private ResultActions press(String action, User target, MockHttpSession session) throws Exception {
        return mvc.perform(post("/admin/accounts/" + target.getId() + "/" + action).session(session).with(csrf()));
    }

    private ResultActions logIn(String id, String password, MockHttpSession session) throws Exception {
        return mvc.perform(post("/login").session(session).with(csrf())
                .param("source", "admin").param("collegeId", id).param("password", password));
    }

    private MockHttpSession loggedIn(String id, String password) throws Exception {
        MockHttpSession session = new MockHttpSession();
        logIn(id, password, session).andExpect(authenticated());
        return session;
    }

    private static AdminRegistrationForm form(String id, String code) {
        AdminRegistrationForm form = new AdminRegistrationForm();
        form.setCollegeId(id);
        form.setName("New Admin");
        form.setPassword("admin-pass-1");
        form.setConfirmPassword("admin-pass-1");
        form.setCode(code);
        return form;
    }
}
