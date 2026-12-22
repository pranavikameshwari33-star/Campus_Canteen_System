package com.campuscanteen;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

import com.campuscanteen.config.SiteInfo;
import com.campuscanteen.model.Role;
import com.campuscanteen.security.CanteenUserDetails;
import com.jayway.jsonpath.JsonPath;

/** The files that make the website installable. All of them must load without logging in. */
@EnabledIfEnvironmentVariable(named = "MONGODB_URI", matches = ".+")
class InstallableAppTest extends IntegrationTestBase {

    @Autowired MockMvc mvc;
    @MockitoSpyBean SiteInfo site;

    @Test
    void manifestDescribesAnInstallableAppAndItsIconsExist() throws Exception {
        String manifest = mvc.perform(get("/manifest.webmanifest")).andExpect(status().isOk())
                .andExpect(content().contentType("application/manifest+json"))
                .andExpect(jsonPath("$.name").value(site.getName()))
                .andExpect(jsonPath("$.id").value("/"))
                .andExpect(jsonPath("$.start_url").value("/"))
                .andExpect(jsonPath("$.scope").value("/"))
                .andExpect(jsonPath("$.display").value("standalone"))
                .andExpect(jsonPath("$.theme_color").value("#396000"))
                .andReturn().getResponse().getContentAsString();
        String shortName = JsonPath.read(manifest, "$.short_name");
        assertTrue(shortName.length() <= 13, "Longer names are cut off under the icon: " + shortName);

        List<String> sizesAndPurposes = JsonPath.<List<java.util.Map<String, String>>>read(manifest, "$.icons").stream()
                .map(icon -> icon.get("sizes") + " " + icon.get("purpose")).toList();
        assertEquals(List.of("192x192 any", "512x512 any", "512x512 maskable"), sizesAndPurposes);
        for (java.util.Map<String, String> icon : JsonPath.<List<java.util.Map<String, String>>>read(manifest, "$.icons")) {
            byte[] png = mvc.perform(get(icon.get("src"))).andExpect(status().isOk())
                    .andExpect(content().contentType("image/png")).andReturn().getResponse().getContentAsByteArray();
            var image = ImageIO.read(new ByteArrayInputStream(png));
            assertEquals(icon.get("sizes"), image.getWidth() + "x" + image.getHeight(), icon.get("src"));
        }
    }

    @Test
    void nameComesFromTheSettingEverywhere() throws Exception {
        assertEquals("GNITS Canteen", new SiteInfo("", "", "", "").getShortName());
        assertEquals("Canteen", new SiteInfo("A Very Long Canteen Name", "", "", "").getShortName());
        when(site.getName()).thenReturn("Other Name");
        mvc.perform(get("/manifest.webmanifest")).andExpect(jsonPath("$.name").value("Other Name"))
                .andExpect(jsonPath("$.short_name").value("Other Name"));
        for (String path : List.of("/offline.html", "/", "/login", "/admin/login", "/register", "/forgot-password")) {
            String page = mvc.perform(get(path)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            assertTrue(page.contains("Other Name"), path);
            assertFalse(page.contains("Campus Canteen") || page.contains("GNITS Canteen"), path + " has a fixed name");
        }
    }

    @Test
    void offlinePageIsPublicAndWorksWithoutTheServer() throws Exception {
        String page = mvc.perform(get("/offline.html")).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/html"))
                .andExpect(content().string(containsString("Check your connection and try again.")))
                .andReturn().getResponse().getContentAsString();
        // Every file it needs is stored by the service worker.
        List<String> stored = offlineFiles();
        Matcher file = Pattern.compile("(?:<link rel=\"stylesheet\" href|<img class=\"logo\" src)=\"([^\"]+)\"").matcher(page);
        int found = 0;
        while (file.find()) {
            found++;
            assertTrue(stored.contains(file.group(1)), file.group(1) + " is missing in OFFLINE_FILES");
        }
        assertEquals(2, found);
    }

    @Test
    void serviceWorkerIsAlwaysCheckedForUpdatesAndStoresOnlyPublicFiles() throws Exception {
        mvc.perform(get("/sw.js")).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/javascript"))
                .andExpect(header().string("Cache-Control", containsString("no-cache")));

        List<String> stored = offlineFiles();
        assertTrue(stored.contains("/offline.html"));
        for (String file : stored) {
            // If one of them failed or redirected, the browser would refuse the whole service worker.
            mvc.perform(get(file)).andExpect(status().isOk());
            assertTrue(file.equals("/offline.html") || file.startsWith("/css/") || file.startsWith("/images/"),
                    file + " must not be stored on shared devices");
        }
        // cache.addAll with the list above is the only place that stores anything.
        assertEquals(1, serviceWorker().split("\\.addAll\\(|\\.put\\(|cache\\.add\\(", -1).length - 1);
    }

    @Test
    void everyPageHasTheAppTagsAndAHiddenInstallButton() throws Exception {
        CanteenUserDetails student = new CanteenUserDetails(customer(Role.STUDENT, "21CS980"));
        CanteenUserDetails admin = new CanteenUserDetails(admin("ADMIN1"));
        String login = mvc.perform(get("/login")).andReturn().getResponse().getContentAsString();
        String home = mvc.perform(get("/home").with(user(student))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String dashboard = mvc.perform(get("/admin").with(user(admin))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        for (String page : List.of(login, home, dashboard)) {
            for (String expected : List.of("rel=\"manifest\"", "rel=\"icon\"", "/images/gnitslogo.png", "rel=\"apple-touch-icon\"", "viewport-fit=cover",
                    "name=\"theme-color\"", "name=\"mobile-web-app-capable\"", "name=\"apple-mobile-web-app-capable\"",
                    "name=\"apple-mobile-web-app-title\"", "name=\"apple-mobile-web-app-status-bar-style\"",
                    "data-install hidden>Install app</button>")) {
                assertTrue(page.contains(expected), expected);
            }
        }
        // The card is only on the customer's home page, and hidden until js/install.js shows it.
        assertTrue(home.contains("aria-labelledby=\"install-title\" hidden>"));
        assertFalse(login.contains("install-card") || dashboard.contains("install-card"));
    }

    // ---------- helpers ----------

    private String serviceWorker() throws Exception {
        return mvc.perform(get("/sw.js")).andReturn().getResponse().getContentAsString();
    }

    /** The files in OFFLINE_FILES of sw.js. */
    private List<String> offlineFiles() throws Exception {
        Matcher list = Pattern.compile("OFFLINE_FILES = \\[OFFLINE_PAGE, ([^\\]]+)]").matcher(serviceWorker());
        assertTrue(list.find(), "OFFLINE_FILES not found in sw.js");
        List<String> files = new java.util.ArrayList<>(List.of("/offline.html"));
        for (String file : list.group(1).split(",")) {
            files.add(file.trim().replace("'", ""));
        }
        return files;
    }
}
