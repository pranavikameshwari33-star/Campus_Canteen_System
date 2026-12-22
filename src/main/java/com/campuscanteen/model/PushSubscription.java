package com.campuscanteen.model;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * One browser that may receive notifications ("pushSubscriptions" collection). A customer who switches
 * notifications on in two browsers has two of these.
 *
 * The browser creates all three values: the endpoint is its private address at the push service, and the two
 * keys are used to encrypt messages for it. Treat the endpoint like a secret: never log it in full.
 */
@Document("pushSubscriptions")
public class PushSubscription {

    @Id
    private String id;
    private String userId;
    /** Unique: a browser belongs to the customer who switched notifications on last. */
    private String endpoint;
    private String p256dh;
    private String auth;
    private Instant createdAt;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }

    public String getEndpoint() { return endpoint; }
    public void setEndpoint(String endpoint) { this.endpoint = endpoint; }

    public String getP256dh() { return p256dh; }
    public void setP256dh(String p256dh) { this.p256dh = p256dh; }

    public String getAuth() { return auth; }
    public void setAuth(String auth) { this.auth = auth; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
