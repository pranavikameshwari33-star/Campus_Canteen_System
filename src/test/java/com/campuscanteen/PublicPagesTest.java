package com.campuscanteen;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.authenticated;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

import com.campuscanteen.config.SiteInfo;
import com.campuscanteen.model.Role;
import com.campuscanteen.model.User;
import com.campuscanteen.security.CanteenUserDetails;

/** The home page, privacy policy and terms, which Google must be able to read without logging in. */
@EnabledIfEnvironmentVariable(named = "MONGODB_URI", matches = ".+")
class PublicPagesTest extends IntegrationTestBase {

    private static final String PRIVACY_LINK = "href=\"/privacy\"";
    private static final String TERMS_LINK = "href=\"/terms\"";

    @Autowired MockMvc mvc;
    @MockitoSpyBean SiteInfo site;

    @Test
    void publicPagesOpenWithoutLoggingInAndLinkToEachOther() throws Exception {
        for (String page : List.of("/", "/privacy", "/terms")) {
            mvc.perform(get(page)).andExpect(status().isOk())
                    .andExpect(content().string(containsString(PRIVACY_LINK)))
                    .andExpect(content().string(containsString(TERMS_LINK)))
                    .andExpect(content().string(containsString("/images/food/credits.html")));
        }
        // On the home page the links are in the text too, not only in the footer.
        String home = page("/");
        String text = home.substring(home.indexOf("<main"), home.indexOf("</main>"));
        assertTrue(text.contains(PRIVACY_LINK) && text.contains(TERMS_LINK));
        assertTrue(text.contains("collecting it with a token") && text.contains("college Google account"));
        assertTrue(page("/privacy").contains("How we use Google user data"));
    }

    @Test
    void footerLinksAppearOnLoggedInPages() throws Exception {
        CanteenUserDetails student = new CanteenUserDetails(customer(Role.STUDENT, "21CS970"));
        CanteenUserDetails admin = new CanteenUserDetails(admin("ADMIN1"));
        mvc.perform(get("/home").with(user(student))).andExpect(status().isOk())
                .andExpect(content().string(containsString(PRIVACY_LINK))).andExpect(content().string(containsString(TERMS_LINK)));
        mvc.perform(get("/admin").with(user(admin))).andExpect(status().isOk())
                .andExpect(content().string(containsString(PRIVACY_LINK))).andExpect(content().string(containsString(TERMS_LINK)));
        mvc.perform(get("/privacy").with(user(student))).andExpect(status().isOk());
    }

    @Test
    void disabledAccountsAndPeopleWhoMustChangeTheirPasswordCanStillReadThem() throws Exception {
        User disabled = customer(Role.STUDENT, "21CS971");
        User reset = customer(Role.FACULTY, "FAC971");
        MockHttpSession disabledSession = loggedIn("21CS971");
        MockHttpSession resetSession = loggedIn("FAC971");
        userService.setCustomerActive(disabled.getId(), false);
        mongo.updateFirst(new Query(Criteria.where("id").is(reset.getId())), new Update().set("mustChangePassword", true), User.class);

        for (MockHttpSession session : List.of(disabledSession, resetSession)) {
            mvc.perform(get("/privacy").session(session)).andExpect(status().isOk());
            mvc.perform(get("/terms").session(session)).andExpect(status().isOk());
            mvc.perform(get("/").session(session)).andExpect(redirectedUrl("/home"));
        }
        // Every other page is still protected.
        mvc.perform(get("/home").session(disabledSession)).andExpect(redirectedUrl("/login?disabled"));
        mvc.perform(get("/home").session(resetSession)).andExpect(redirectedUrl("/account/password"));
    }

    @Test
    void settingsAreShownAndTheEmailLineIsHiddenWhenThereIsNoEmail() throws Exception {
        when(site.getName()).thenReturn("Test Canteen App");
        when(site.getOperator()).thenReturn("Test College");
        when(site.getContactEmail()).thenReturn("canteen@example.com");
        when(site.getPolicyDate()).thenReturn("5 January 2027");
        assertTrue(page("/").contains("Test Canteen App"));
        for (String path : List.of("/privacy", "/terms")) {
            mvc.perform(get(path))
                    .andExpect(content().string(containsString("href=\"mailto:canteen@example.com\"")))
                    .andExpect(content().string(containsString("Test Canteen App")))
                    .andExpect(content().string(containsString("Test College")))
                    .andExpect(content().string(containsString("Effective from <span>5 January 2027</span>")));
        }
        when(site.getContactEmail()).thenReturn("");
        for (String path : List.of("/privacy", "/terms")) {
            mvc.perform(get(path)).andExpect(content().string(not(containsString("mailto:"))))
                    .andExpect(content().string(containsString("ask at the canteen counter")));
        }
    }

    @Test
    void emptySettingsUseTheDefaultsAndAWrongDateStopsTheStartup() {
        SiteInfo defaults = new SiteInfo("", " ", "", "");
        assertEquals("Campus Canteen", defaults.getName());
        assertEquals("Campus Canteen", defaults.getOperator());
        assertEquals("", defaults.getContactEmail());
        assertEquals("5 January 2027", new SiteInfo("", "", "", " 2027-01-05 ").getPolicyDate());
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> new SiteInfo("", "", "", "22/12/2026"));
        assertTrue(e.getMessage().contains("APP_POLICY_DATE"), e.getMessage());
    }

    private String page(String path) throws Exception {
        return mvc.perform(get(path)).andReturn().getResponse().getContentAsString();
    }

    private MockHttpSession loggedIn(String collegeId) throws Exception {
        MockHttpSession session = new MockHttpSession();
        mvc.perform(post("/login").session(session).with(csrf())
                .param("collegeId", collegeId).param("password", "password123")).andExpect(authenticated());
        return session;
    }
}
