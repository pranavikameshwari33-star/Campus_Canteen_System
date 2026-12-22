package com.campuscanteen.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings for notifications on the customer's phone (app.push.* in application.properties, filled from the
 * VAPID_PUBLIC_KEY, VAPID_PRIVATE_KEY and VAPID_SUBJECT environment variables).
 * tools/VapidKeyGenerator creates the two keys.
 */
@ConfigurationProperties(prefix = "app.push")
public record PushProperties(String publicKey, String privateKey, String subject) {

    public PushProperties {
        publicKey = publicKey == null ? "" : publicKey.trim();
        privateKey = privateKey == null ? "" : privateKey.trim();
        subject = subject == null ? "" : subject.trim();
    }

    /** Switched off while both keys are empty. HttpPushSender checks at startup that the settings are complete. */
    public boolean isEnabled() {
        return !publicKey.isEmpty() || !privateKey.isEmpty();
    }

    /** Never print the private key by accident (records print all fields in toString otherwise). */
    @Override
    public String toString() {
        return "PushProperties[enabled=" + isEnabled() + "]";
    }
}
