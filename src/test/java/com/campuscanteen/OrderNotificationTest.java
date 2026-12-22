package com.campuscanteen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import com.campuscanteen.model.DailyMenu;
import com.campuscanteen.model.MenuItem;
import com.campuscanteen.model.Order;
import com.campuscanteen.model.OrderStatus;
import com.campuscanteen.model.PaymentMethod;
import com.campuscanteen.model.PushSubscription;
import com.campuscanteen.model.Role;
import com.campuscanteen.model.User;
import com.campuscanteen.push.OrderNotifier;
import com.campuscanteen.push.PushSender;
import com.campuscanteen.push.PushSubscriptionService;
import com.campuscanteen.push.WebPushCrypto;
import com.campuscanteen.repository.PushSubscriptionRepository;
import com.campuscanteen.security.CanteenUserDetails;
import com.campuscanteen.service.PaymentService;
import com.campuscanteen.service.QueueService;

/** Order notifications with a fake sender (nothing leaves this computer). The keys are created for each run. */
@EnabledIfEnvironmentVariable(named = "MONGODB_URI", matches = ".+")
@Import(OrderNotificationTest.FakeSenderConfig.class)
class OrderNotificationTest extends IntegrationTestBase {

    private static final String ENDPOINT = "https://fcm.googleapis.com/fcm/send/";
    private static final String AUTH = WebPushCrypto.toBase64Url(new byte[16]);
    private static final KeyPair KEYS = newKeys();
    private static final String PUBLIC_KEY = WebPushCrypto.toBase64Url(WebPushCrypto.rawBytes((ECPublicKey) KEYS.getPublic()));

    @DynamicPropertySource
    static void switchPushOn(DynamicPropertyRegistry registry) {
        registry.add("app.push.public-key", () -> PUBLIC_KEY);
        registry.add("app.push.private-key",
                () -> WebPushCrypto.toBase64Url(WebPushCrypto.rawBytes((ECPrivateKey) KEYS.getPrivate())));
        registry.add("app.push.subject", () -> "mailto:canteen@example.org");
    }

    @TestConfiguration
    static class FakeSenderConfig {
        @Bean
        @Primary
        FakeSender fakeSender() {
            return new FakeSender();
        }
    }

    record Sent(String endpoint, String message) {
    }

    /** Remembers what would have been sent, and can answer with any HTTP status, fail or hang. */
    static class FakeSender implements PushSender {
        final List<Sent> sent = new CopyOnWriteArrayList<>();
        volatile int answer = 201;
        volatile boolean broken;
        volatile CountDownLatch waitFor;

        @Override
        public int send(PushSubscription subscription, byte[] message, String topic) throws Exception {
            if (waitFor != null) {
                waitFor.await(20, TimeUnit.SECONDS);
            }
            sent.add(new Sent(subscription.getEndpoint(), new String(message, StandardCharsets.UTF_8)));
            if (broken) {
                throw new java.io.IOException("push service unreachable");
            }
            return answer;
        }
    }

    @Autowired MockMvc mvc;
    @Autowired FakeSender sender;
    @Autowired OrderNotifier notifier;
    @Autowired QueueService queueService;
    @Autowired PaymentService paymentService;
    @Autowired PushSubscriptionService subscriptionService;
    @Autowired PushSubscriptionRepository subscriptions;

    private MenuItem dosa;
    private DailyMenu menu;
    private User asha;
    private User ravi;

    @BeforeEach
    void setUp() throws Exception {
        waitUntilSent();
        sender.sent.clear();
        sender.answer = 201;
        sender.broken = false;
        sender.waitFor = null;
        dosa = menuItem("Dosa", "40");
        menu = publishMenu(lunch(), dosa);
        asha = customer(Role.STUDENT, "21CS101");
        ravi = customer(Role.FACULTY, "FAC-102");
        subscribe(asha, "asha-phone");
        subscribe(ravi, "ravi-phone");
    }

    @Test
    void eachStatusChangeSendsExactlyOnePushToThatCustomerOnly() throws Exception {
        Order order = placeOrder(asha, menu, Map.of(dosa, 2));
        waitUntilSent();
        assertTrue(sender.sent.isEmpty(), "Placing an order sends nothing");

        queueService.updateStatus(order.getId(), OrderStatus.PREPARING, "ADMIN1");
        waitUntilSent();
        assertEquals(1, sender.sent.size());
        assertEquals(ENDPOINT + "asha-phone", sender.sent.get(0).endpoint());
        String message = sender.sent.get(0).message();
        assertTrue(message.contains("Your order #001 is being prepared"), message);
        assertTrue(message.contains("\"/orders/" + order.getId() + "\""), message);
        for (String personal : List.of("40", "80", "Dosa", "21CS101", asha.getName())) {
            assertFalse(message.replace(order.getId(), "").contains(personal), "Must not contain " + personal);
        }

        queueService.updateStatus(order.getId(), OrderStatus.READY, "ADMIN1");
        waitUntilSent();
        assertEquals(2, sender.sent.size());
        assertTrue(sender.sent.get(1).message().contains("Your order #001 is ready for pickup"));

        // Recording the cash and handing over the food are not announced.
        paymentService.recordCash(order.getId(), "ADMIN1");
        queueService.updateStatus(order.getId(), OrderStatus.COMPLETED, "ADMIN1");
        waitUntilSent();
        assertEquals(2, sender.sent.size());
    }

    @Test
    void cancelledAndRejectedOrdersAreAnnounced() throws Exception {
        Order cancelled = placeOrder(asha, menu, Map.of(dosa, 1));
        queueService.cancel(cancelled.getId(), "ADMIN1", "Customer request");
        waitUntilSent();
        Order rejected = placeOrder(ravi, menu, Map.of(dosa, 1), PaymentMethod.QR);
        paymentService.rejectQr(rejected.getId(), "ADMIN1", "Not received");
        waitUntilSent();

        assertEquals(List.of(ENDPOINT + "asha-phone", ENDPOINT + "ravi-phone"),
                sender.sent.stream().map(Sent::endpoint).toList());
        assertTrue(sender.sent.get(0).message().contains("Your order #001 was cancelled"));
        assertTrue(sender.sent.get(1).message().contains("Your order #002 was rejected"));
    }

    @Test
    void aFailingPushDoesNotStopTheStatusChangeOrTheOtherBrowsers() throws Exception {
        subscribe(asha, "asha-laptop");
        sender.broken = true;
        Order order = placeOrder(asha, menu, Map.of(dosa, 1));
        queueService.updateStatus(order.getId(), OrderStatus.READY, "ADMIN1");
        waitUntilSent();

        assertEquals(OrderStatus.READY, orderService.get(order.getId()).getOrderStatus());
        assertEquals(2, sender.sent.size(), "Both browsers were tried");
        assertEquals(3, subscriptions.count(), "A temporary failure does not delete anything");
    }

    @Test
    void aSlowPushServiceDoesNotDelayTheStatusChange() throws Exception {
        sender.waitFor = new CountDownLatch(1);
        Order order = placeOrder(asha, menu, Map.of(dosa, 1));
        queueService.updateStatus(order.getId(), OrderStatus.PREPARING, "ADMIN1");

        // The push is still hanging, but the change is already saved.
        assertEquals(OrderStatus.PREPARING, orderService.get(order.getId()).getOrderStatus());
        assertTrue(sender.sent.isEmpty());
        sender.waitFor.countDown();
        waitUntilSent();
        assertEquals(1, sender.sent.size());
    }

    @Test
    void browsersThatAreGoneAreForgotten() throws Exception {
        for (int gone : new int[] {404, 410}) {
            subscribe(asha, "asha-phone");
            sender.answer = gone;
            Order order = placeOrder(asha, menu, Map.of(dosa, 1));
            queueService.updateStatus(order.getId(), OrderStatus.READY, "ADMIN1");
            waitUntilSent();
            assertFalse(subscriptionService.isOn(asha.getId(), ENDPOINT + "asha-phone"), "HTTP " + gone);
        }
        assertTrue(subscriptionService.isOn(ravi.getId(), ENDPOINT + "ravi-phone"));

        sender.answer = 500;   // a problem at the push service is not the browser's fault
        Order order = placeOrder(ravi, menu, Map.of(dosa, 1));
        queueService.updateStatus(order.getId(), OrderStatus.READY, "ADMIN1");
        waitUntilSent();
        assertTrue(subscriptionService.isOn(ravi.getId(), ENDPOINT + "ravi-phone"));
    }

    @Test
    void statusAddressOnlyAnswersForTheCustomersOwnOrder() throws Exception {
        Order order = placeOrder(asha, menu, Map.of(dosa, 1));
        String url = "/orders/" + order.getId() + "/status";
        mvc.perform(get(url).with(user(new CanteenUserDetails(asha)))).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.paymentStatus").value("CASH_DUE"))
                .andExpect(jsonPath("$.ordersAhead").value(0))
                .andExpect(jsonPath("$.finished").value(false))
                .andExpect(jsonPath("$.length()").value(4));
        mvc.perform(get(url).with(user(new CanteenUserDetails(ravi)))).andExpect(status().isNotFound());
        mvc.perform(get(url).with(user(new CanteenUserDetails(admin("ADMIN1"))))).andExpect(status().isForbidden());
        mvc.perform(get(url)).andExpect(status().is3xxRedirection());

        queueService.cancel(order.getId(), "ADMIN1", "Customer request");
        mvc.perform(get(url).with(user(new CanteenUserDetails(asha))))
                .andExpect(jsonPath("$.status").value("CANCELLED")).andExpect(jsonPath("$.finished").value(true));
    }

    @Test
    void customersSwitchTheirOwnBrowserOnAndOff() throws Exception {
        CanteenUserDetails student = new CanteenUserDetails(asha);
        String endpoint = ENDPOINT + "new-phone";
        mvc.perform(post("/push/subscriptions").with(user(student)).with(csrf())
                .param("endpoint", endpoint).param("p256dh", PUBLIC_KEY).param("auth", AUTH))
                .andExpect(status().isOk()).andExpect(jsonPath("$.on").value(true));
        assertTrue(subscriptionService.isOn(asha.getId(), endpoint));

        // Another customer sees it as off and cannot remove it.
        CanteenUserDetails other = new CanteenUserDetails(ravi);
        mvc.perform(post("/push/subscriptions/check").with(user(other)).with(csrf()).param("endpoint", endpoint))
                .andExpect(jsonPath("$.on").value(false));
        mvc.perform(post("/push/subscriptions/remove").with(user(other)).with(csrf()).param("endpoint", endpoint));
        mvc.perform(post("/push/subscriptions/check").with(user(student)).with(csrf()).param("endpoint", endpoint))
                .andExpect(jsonPath("$.on").value(true));

        mvc.perform(post("/push/subscriptions/remove").with(user(student)).with(csrf()).param("endpoint", endpoint))
                .andExpect(status().isOk());
        assertFalse(subscriptionService.isOn(asha.getId(), endpoint));

        // Refused: an address that is no push service, no CSRF token, an administrator, not logged in.
        mvc.perform(post("/push/subscriptions").with(user(student)).with(csrf())
                .param("endpoint", "https://localhost/x").param("p256dh", PUBLIC_KEY).param("auth", AUTH))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/push/subscriptions").with(user(student))
                .param("endpoint", endpoint).param("p256dh", PUBLIC_KEY).param("auth", AUTH)).andExpect(status().isForbidden());
        mvc.perform(post("/push/subscriptions/check").with(user(new CanteenUserDetails(admin("ADMIN1")))).with(csrf())
                .param("endpoint", endpoint)).andExpect(status().isForbidden());
        mvc.perform(post("/push/subscriptions/check").with(csrf()).param("endpoint", endpoint))
                .andExpect(status().is3xxRedirection());
    }

    @Test
    void aSharedBrowserBelongsToWhoeverSwitchedItOnLastAndOldOnesAreForgotten() {
        subscribe(ravi, "asha-phone");
        assertFalse(subscriptionService.isOn(asha.getId(), ENDPOINT + "asha-phone"));
        assertEquals(2, subscriptions.count());

        for (int i = 0; i < 12; i++) {
            subscribe(asha, "device-" + i);
        }
        assertEquals(10, subscriptions.findByUserIdOrderByCreatedAtDesc(asha.getId()).size());
    }

    @Test
    void orderPageAndPhoneFilesAreReady() throws Exception {
        CanteenUserDetails student = new CanteenUserDetails(asha);
        Order order = placeOrder(asha, menu, Map.of(dosa, 1));
        mvc.perform(get("/orders/" + order.getId()).with(user(student))).andExpect(status().isOk())
                .andExpect(content().string(Matchers.allOf(
                        Matchers.containsString("Notify me about this order"),
                        Matchers.containsString("data-key=\"" + PUBLIC_KEY + "\""),
                        Matchers.containsString("data-status-url=\"/orders/" + order.getId() + "/status\""),
                        Matchers.containsString("data-finished=\"false\""),
                        Matchers.containsString("name=\"_csrf\""))));
        queueService.cancel(order.getId(), "ADMIN1", "Customer request");
        mvc.perform(get("/orders/" + order.getId()).with(user(student))).andExpect(status().isOk())
                .andExpect(content().string(Matchers.containsString("data-finished=\"true\"")))
                .andExpect(content().string(Matchers.not(Matchers.containsString("Notify me about this order"))));

        // The browser fetches these without a login.
        mvc.perform(get("/sw.js")).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/javascript"));
        mvc.perform(get("/manifest.webmanifest")).andExpect(status().isOk())
                .andExpect(jsonPath("$.display").value("standalone"));
        for (String icon : List.of("logo-192.png", "apple-touch-icon.png", "favicon.png", "badge-96.png")) {
            mvc.perform(get("/images/icons/" + icon)).andExpect(status().isOk());
        }
    }

    // ---------- helpers ----------

    private void subscribe(User user, String device) {
        subscriptionService.save(user.getId(), ENDPOINT + device, PUBLIC_KEY, AUTH);
    }

    /**
     * Waits until all earlier notifications are finished: every background thread must be free to meet at the
     * barrier at the same moment. (The pool's own task counters are only approximate, so they are not used.)
     */
    private void waitUntilSent() throws Exception {
        ThreadPoolExecutor background = (ThreadPoolExecutor) ReflectionTestUtils.getField(notifier, "background");
        int threads = background.getMaximumPoolSize();
        CyclicBarrier allFree = new CyclicBarrier(threads + 1);
        for (int i = 0; i < threads; i++) {
            background.submit(() -> allFree.await(20, TimeUnit.SECONDS));
        }
        allFree.await(20, TimeUnit.SECONDS);
    }

    private static KeyPair newKeys() {
        try {
            return WebPushCrypto.newKeyPair();
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
