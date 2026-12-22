package com.campuscanteen.push;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.time.Instant;

import org.junit.jupiter.api.Test;

import com.campuscanteen.config.PushProperties;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Encryption, signature, settings and address checks of the notifications. No database or internet needed. */
class WebPushTest {

    private final JsonMapper json = JsonMapper.builder().build();

    /** The complete example from RFC 8291, section 5. The same input must give exactly the same bytes. */
    @Test
    void encryptionMatchesTheExampleInTheStandard() throws Exception {
        byte[] browserKey = bytes("BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4");
        byte[] auth = bytes("BTBZMqHH6r4Tts7J_aSIgg");
        KeyPair sender = new KeyPair(
                WebPushCrypto.publicKey(bytes("BP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8")),
                WebPushCrypto.privateKey(bytes("yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw")));

        byte[] body = WebPushCrypto.encrypt("When I grow up, I want to be a watermelon".getBytes(StandardCharsets.US_ASCII),
                browserKey, auth, sender, bytes("DGv6ra1nlYgDCS1FRnbzlw"));

        assertEquals("DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK"
                + "6PBru3jl7A_yl95bQpu6cVPTpK4Mqgkf1CXztLVBSt2Ks3oZwbuwXPXLWyouBWLVWGNWQexSgSxsj_Qulcy4a-fN",
                WebPushCrypto.toBase64Url(body));
    }

    @Test
    void keysSurviveBeingWrittenAsText() throws Exception {
        for (int i = 0; i < 50; i++) {   // often enough to meet keys that start with a zero byte or a high bit
            KeyPair pair = WebPushCrypto.newKeyPair();
            byte[] publicKey = WebPushCrypto.rawBytes((ECPublicKey) pair.getPublic());
            byte[] privateKey = WebPushCrypto.rawBytes((ECPrivateKey) pair.getPrivate());
            assertEquals(65, publicKey.length);
            assertEquals(32, privateKey.length);
            assertArrayEquals(publicKey, WebPushCrypto.rawBytes(WebPushCrypto.publicKey(publicKey)));
            assertArrayEquals(privateKey, WebPushCrypto.rawBytes(WebPushCrypto.privateKey(privateKey)));
        }
    }

    @Test
    void authorizationHeaderIsSignedForThatPushServiceOnly() throws Exception {
        PushProperties settings = settings(WebPushCrypto.newKeyPair(), "mailto:canteen@example.org");
        Instant now = Instant.parse("2026-12-22T06:00:00Z");
        String header = new HttpPushSender(settings, json)
                .authorization(URI.create("https://fcm.googleapis.com/fcm/send/private-part"), now);

        assertTrue(header.startsWith("vapid t=") && header.endsWith(", k=" + settings.publicKey()), header);
        String[] token = header.substring("vapid t=".length(), header.indexOf(", k=")).split("\\.");
        JsonNode claims = json.readTree(bytes(token[1]));
        assertEquals("https://fcm.googleapis.com", claims.get("aud").asString());
        assertEquals("mailto:canteen@example.org", claims.get("sub").asString());
        assertEquals(now.plusSeconds(12 * 3600).getEpochSecond(), claims.get("exp").asLong());
        assertTrue(WebPushCrypto.verify((token[0] + "." + token[1]).getBytes(StandardCharsets.US_ASCII), bytes(token[2]),
                WebPushCrypto.publicKey(bytes(settings.publicKey()))));
    }

    @Test
    void incompleteOrWrongSettingsStopTheStartupWithoutShowingTheKey() throws Exception {
        PushProperties good = settings(WebPushCrypto.newKeyPair(), "mailto:canteen@example.org");
        PushProperties other = settings(WebPushCrypto.newKeyPair(), "mailto:canteen@example.org");
        PushProperties[] wrong = {
                new PushProperties(good.publicKey(), "", good.subject()),
                new PushProperties("", good.privateKey(), good.subject()),
                new PushProperties(good.publicKey(), good.privateKey(), ""),
                new PushProperties(good.publicKey(), good.privateKey(), "canteen@example.org"),
                new PushProperties(good.publicKey(), other.privateKey(), good.subject()),
                new PushProperties("not a key", good.privateKey(), good.subject())
        };
        for (PushProperties settings : wrong) {
            IllegalStateException e = assertThrows(IllegalStateException.class, () -> new HttpPushSender(settings, json));
            assertTrue(e.getMessage().contains("VAPID_"), e.getMessage());
            assertFalse(e.getMessage().contains(good.privateKey()) || e.getMessage().contains(other.privateKey()));
        }
        assertFalse(good.toString().contains(good.privateKey()));

        // Nothing set (or only the contact address): switched off, no error.
        assertFalse(new PushProperties(null, "", "mailto:canteen@example.org").isEnabled());
        new HttpPushSender(new PushProperties(null, "", ""), json);
    }

    @Test
    void onlyRealPushServicesAreContacted() {
        for (String good : new String[] {
                "https://fcm.googleapis.com/fcm/send/abc:def", "https://updates.push.services.mozilla.com/wpush/v2/abc",
                "https://web.push.apple.com/abc", "https://wns2-pn1p.notify.windows.com/w/?token=abc"}) {
            assertTrue(PushSubscriptionService.isPushService(good), good);
        }
        for (String bad : new String[] {
                null, "", "not an address", "http://fcm.googleapis.com/x", "https://localhost/x", "https://127.0.0.1/x",
                "https://169.254.169.254/latest", "https://fcm.googleapis.com.evil.example/x", "https://evilgoogle.com/x",
                "https://fcm.googleapis.com@evil.example/x", "https://fcm.googleapis.com:8443/x"}) {
            assertFalse(PushSubscriptionService.isPushService(bad), String.valueOf(bad));
        }
    }

    private static PushProperties settings(KeyPair pair, String subject) {
        return new PushProperties(WebPushCrypto.toBase64Url(WebPushCrypto.rawBytes((ECPublicKey) pair.getPublic())),
                WebPushCrypto.toBase64Url(WebPushCrypto.rawBytes((ECPrivateKey) pair.getPrivate())), subject);
    }

    private static byte[] bytes(String base64Url) {
        return WebPushCrypto.fromBase64Url(base64Url);
    }
}
