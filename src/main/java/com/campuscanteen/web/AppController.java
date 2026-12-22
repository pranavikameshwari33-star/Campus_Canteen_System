package com.campuscanteen.web;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

import com.campuscanteen.config.SiteInfo;

/**
 * Two public files of the installable app that contain the app's name. They are created here instead of being plain
 * files, so that they always use the same name as the rest of the website (APP_NAME, see SiteInfo).
 */
@Controller
public class AppController {

    private final SiteInfo site;

    public AppController(SiteInfo site) {
        this.site = site;
    }

    /** Tells phones and browsers how to install the website: name, icons and colours. */
    @GetMapping(value = "/manifest.webmanifest", produces = "application/manifest+json")
    public ResponseEntity<Map<String, Object>> manifest() {
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("id", "/");
        manifest.put("lang", "en");
        manifest.put("name", site.getName());
        manifest.put("short_name", site.getShortName());
        manifest.put("description", "Pre-order canteen food and collect it with a token");
        manifest.put("start_url", "/");
        manifest.put("scope", "/");
        manifest.put("display", "standalone");
        manifest.put("orientation", "portrait");
        manifest.put("background_color", "#fbf8f1");
        manifest.put("theme_color", "#396000");
        manifest.put("icons", List.of(
                icon("logo-192.png", "192x192", "any"),
                icon("logo-512.png", "512x512", "any"),
                // Android cuts this one into a circle or another shape, so the logo has more space around it.
                icon("logo-maskable-512.png", "512x512", "maskable")));
        manifest.put("shortcuts", List.of(
                Map.of("name", "Menu", "url", "/menu"),
                Map.of("name", "My orders", "url", "/orders")));
        return ResponseEntity.ok(manifest);
    }

    /** Stored on the device by static/sw.js and shown when there is no connection. The same for everybody. */
    @GetMapping("/offline.html")
    public String offline() {
        return "offline";
    }

    private static Map<String, String> icon(String file, String sizes, String purpose) {
        return Map.of("src", "/images/icons/" + file, "sizes", sizes, "type", "image/png", "purpose", purpose);
    }
}
