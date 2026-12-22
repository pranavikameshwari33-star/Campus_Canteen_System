package com.campuscanteen.web;

import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.campuscanteen.push.PushSubscriptionService;
import com.campuscanteen.security.CanteenUserDetails;
import com.campuscanteen.service.BusinessException;

/**
 * Called by static/js/order.js when a customer switches notifications on or off (customers only, CSRF on).
 * The customer is always the logged-in user; the browser cannot name somebody else.
 */
@RestController
@RequestMapping("/push/subscriptions")
public class PushController {

    private final PushSubscriptionService subscriptions;

    public PushController(PushSubscriptionService subscriptions) {
        this.subscriptions = subscriptions;
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> save(@AuthenticationPrincipal CanteenUserDetails user,
                                                    @RequestParam String endpoint, @RequestParam String p256dh,
                                                    @RequestParam String auth) {
        try {
            subscriptions.save(user.getId(), endpoint, p256dh, auth);
            return ResponseEntity.ok(Map.of("on", true));
        } catch (BusinessException e) {
            return ResponseEntity.badRequest().body(Map.of("on", false, "error", e.getMessage()));
        }
    }

    /** POST, not GET, so that the private endpoint never ends up in an address or a server log. */
    @PostMapping("/check")
    public Map<String, Object> check(@AuthenticationPrincipal CanteenUserDetails user, @RequestParam String endpoint) {
        return Map.of("on", subscriptions.isOn(user.getId(), endpoint));
    }

    @PostMapping("/remove")
    public Map<String, Object> remove(@AuthenticationPrincipal CanteenUserDetails user, @RequestParam String endpoint) {
        subscriptions.remove(user.getId(), endpoint);
        return Map.of("on", false);
    }
}
