package com.campuscanteen.push;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.interfaces.ECPrivateKey;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.campuscanteen.config.PushProperties;
import com.campuscanteen.model.PushSubscription;

import tools.jackson.databind.json.JsonMapper;

/**
 * Sends an encrypted message to the push service of the customer's browser with Java's own HTTP client.
 * If push is switched on but a setting is missing or wrong, the application stops at startup with an explanation.
 */
@Component
public class HttpPushSender implements PushSender {

    /** A notification about food is useless later, so the push service gives up after one hour. */
    private static final String KEEP_SECONDS = "3600";

    private static final Duration RETRY_AFTER = Duration.ofSeconds(2);

    private final PushProperties settings;
    private final JsonMapper json;
    private final ECPrivateKey privateKey;
    private final HttpClient http;

    public HttpPushSender(PushProperties settings, JsonMapper json) {
        this.settings = settings;
        this.json = json;
        this.privateKey = settings.isEnabled() ? checkedPrivateKey(settings) : null;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    @Override
    public int send(PushSubscription subscription, byte[] message, String topic) throws Exception {
        URI endpoint = URI.create(subscription.getEndpoint());
        byte[] body = WebPushCrypto.encrypt(message, WebPushCrypto.fromBase64Url(subscription.getP256dh()),
                WebPushCrypto.fromBase64Url(subscription.getAuth()));
        HttpRequest request = HttpRequest.newBuilder(endpoint)
                .timeout(Duration.ofSeconds(10))
                .header("TTL", KEEP_SECONDS)
                .header("Urgency", "high")
                .header("Topic", topic)
                .header("Content-Encoding", "aes128gcm")
                .header("Content-Type", "application/octet-stream")
                .header("Authorization", authorization(endpoint, Instant.now()))
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .build();
        try {
            return post(request);
        } catch (IOException e) {
            // Connections sometimes stall for a moment; one more try saves most of those notifications.
            // Should both arrive after all, the phone shows only one (same tag, see sw.js).
            Thread.sleep(RETRY_AFTER);
            return post(request);
        }
    }

    private int post(HttpRequest request) throws IOException, InterruptedException {
        return http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    /** VAPID (RFC 8292): a short-lived signed note saying which website sends this and whom to contact about it. */
    String authorization(URI endpoint, Instant now) throws GeneralSecurityException {
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("aud", endpoint.getScheme() + "://" + endpoint.getAuthority());
        claims.put("exp", now.plus(Duration.ofHours(12)).getEpochSecond());
        claims.put("sub", settings.subject());
        String unsigned = encode("{\"typ\":\"JWT\",\"alg\":\"ES256\"}".getBytes(StandardCharsets.UTF_8))
                + "." + encode(json.writeValueAsBytes(claims));
        byte[] signature = WebPushCrypto.sign(unsigned.getBytes(StandardCharsets.US_ASCII), privateKey);
        return "vapid t=" + unsigned + "." + encode(signature) + ", k=" + settings.publicKey();
    }

    /** Reads the private key and checks that all three settings are present and the two keys belong together. */
    static ECPrivateKey checkedPrivateKey(PushProperties settings) {
        if (settings.publicKey().isEmpty() || settings.privateKey().isEmpty()) {
            throw new IllegalStateException("Notifications need both VAPID_PUBLIC_KEY and VAPID_PRIVATE_KEY, but one is "
                    + "empty. Set both, or remove both to switch notifications off.");
        }
        if (!settings.subject().matches("mailto:[^@\\s]+@[^@\\s]+")) {
            throw new IllegalStateException("Notifications are switched on (VAPID_PUBLIC_KEY is set), so VAPID_SUBJECT "
                    + "must be a contact address such as mailto:canteen@mycollege.edu.in.");
        }
        boolean matching = false;
        ECPrivateKey key = null;
        try {
            key = WebPushCrypto.privateKey(WebPushCrypto.fromBase64Url(settings.privateKey()));
            byte[] sample = {1, 2, 3};
            matching = WebPushCrypto.verify(sample, WebPushCrypto.sign(sample, key),
                    WebPushCrypto.publicKey(WebPushCrypto.fromBase64Url(settings.publicKey())));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            // Reported below. The original error is left out because it could contain part of the key.
        }
        if (!matching) {
            throw new IllegalStateException("VAPID_PUBLIC_KEY and VAPID_PRIVATE_KEY are not a valid pair. Copy both again "
                    + "from the same run of VapidKeyGenerator.");
        }
        return key;
    }

    private static String encode(byte[] bytes) {
        return WebPushCrypto.toBase64Url(bytes);
    }
}
