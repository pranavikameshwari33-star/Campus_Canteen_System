package com.campuscanteen.push;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import com.campuscanteen.config.PushProperties;
import com.campuscanteen.model.PushSubscription;
import com.campuscanteen.repository.PushSubscriptionRepository;
import com.campuscanteen.service.BusinessException;

/** Remembers which browsers want notifications, and for which customer. */
@Service
public class PushSubscriptionService {

    /** More browsers than anyone needs; the oldest ones are forgotten. */
    static final int MAX_PER_USER = 10;

    /**
     * The push services of Chrome/Edge/Samsung/Brave on Android, Firefox, Safari and Windows. The browser tells us
     * the address and our server later sends to it, so without this list somebody could make the server
     * contact any address they like.
     */
    private static final List<String> PUSH_SERVICES = List.of(
            "fcm.googleapis.com", ".google.com", ".push.services.mozilla.com", ".push.apple.com", ".notify.windows.com");

    private final PushSubscriptionRepository repository;
    private final MongoTemplate mongo;
    private final PushProperties settings;
    private final Clock clock;

    public PushSubscriptionService(PushSubscriptionRepository repository, MongoTemplate mongo,
                                   PushProperties settings, Clock clock) {
        this.repository = repository;
        this.mongo = mongo;
        this.settings = settings;
        this.clock = clock;
    }

    /** Switches notifications on for this browser. Saving the same browser again updates it. */
    public void save(String userId, String endpoint, String p256dh, String auth) {
        if (!settings.isEnabled()) {
            throw new BusinessException("Notifications are not available.");
        }
        if (!isPushService(endpoint) || !hasBytes(p256dh, WebPushCrypto.PUBLIC_KEY_BYTES)
                || !hasBytes(auth, WebPushCrypto.AUTH_SECRET_BYTES)) {
            throw new BusinessException("This browser's notification service is not supported.");
        }
        Query sameBrowser = new Query(Criteria.where("endpoint").is(endpoint));
        Update values = new Update().set("userId", userId).set("p256dh", p256dh).set("auth", auth)
                .set("createdAt", Instant.now(clock));
        try {
            mongo.upsert(sameBrowser, values, PushSubscription.class);
        } catch (DuplicateKeyException e) {
            // Two clicks at the same moment: the other one created it, so now it can be updated.
            mongo.updateFirst(sameBrowser, values, PushSubscription.class);
        }
        repository.findByUserIdOrderByCreatedAtDesc(userId).stream().skip(MAX_PER_USER)
                .forEach(old -> repository.deleteById(old.getId()));
    }

    /** True if this browser currently gets this customer's notifications. */
    public boolean isOn(String userId, String endpoint) {
        return repository.existsByEndpointAndUserId(endpoint, userId);
    }

    /** Switches notifications off for this browser (only if it belongs to this customer). */
    public void remove(String userId, String endpoint) {
        repository.deleteByEndpointAndUserId(endpoint, userId);
    }

    static boolean isPushService(String endpoint) {
        if (endpoint == null || endpoint.length() > 2000) {
            return false;
        }
        try {
            URI uri = URI.create(endpoint);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
                    || (uri.getPort() != -1 && uri.getPort() != 443)) {
                return false;
            }
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            return PUSH_SERVICES.stream().anyMatch(name -> name.startsWith(".") ? host.endsWith(name) : host.equals(name));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static boolean hasBytes(String base64Url, int length) {
        try {
            return base64Url != null && WebPushCrypto.fromBase64Url(base64Url).length == length;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
