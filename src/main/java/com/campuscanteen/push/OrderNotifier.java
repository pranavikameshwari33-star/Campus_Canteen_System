package com.campuscanteen.push;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.campuscanteen.config.PushProperties;
import com.campuscanteen.config.SiteInfo;
import com.campuscanteen.model.Order;
import com.campuscanteen.model.OrderStatus;
import com.campuscanteen.model.PushSubscription;
import com.campuscanteen.repository.OrderRepository;
import com.campuscanteen.repository.PushSubscriptionRepository;

import jakarta.annotation.PreDestroy;
import tools.jackson.databind.json.JsonMapper;

/**
 * Tells a customer's phone that their order changed. QueueService and PaymentService call statusChanged()
 * AFTER the new status is saved. The sending happens on separate background threads and every failure is only
 * logged, so a slow or broken push service can never delay or undo the administrator's action.
 */
@Service
public class OrderNotifier {

    private static final Logger log = LoggerFactory.getLogger(OrderNotifier.class);

    private final PushProperties settings;
    private final OrderRepository orders;
    private final PushSubscriptionRepository subscriptions;
    private final PushSender sender;
    private final SiteInfo site;
    private final JsonMapper json;
    /** At most 4 sends at a time and 1000 waiting. */
    private final ThreadPoolExecutor background = new ThreadPoolExecutor(4, 4, 30, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(1000), Thread.ofPlatform().name("push-", 1).daemon().factory());

    public OrderNotifier(PushProperties settings, OrderRepository orders, PushSubscriptionRepository subscriptions,
                         PushSender sender, SiteInfo site, JsonMapper json) {
        this.settings = settings;
        this.orders = orders;
        this.subscriptions = subscriptions;
        this.sender = sender;
        this.site = site;
        this.json = json;
        background.allowCoreThreadTimeOut(true);
    }

    /** Returns at once and never throws. Statuses without a notification (such as COMPLETED) are ignored. */
    public void statusChanged(String orderId, OrderStatus status) {
        if (!settings.isEnabled() || textFor(status, "") == null) {
            return;
        }
        try {
            background.execute(() -> notifyCustomer(orderId, status));
        } catch (RuntimeException e) {
            log.warn("Notification skipped: too many are waiting.");
        }
    }

    private void notifyCustomer(String orderId, OrderStatus status) {
        try {
            Order order = orders.findById(orderId).orElse(null);
            if (order == null || order.getOrderStatus() != status) {
                return;   // The status has already moved on; that change sends its own notification.
            }
            byte[] message = message(order);
            for (PushSubscription subscription : subscriptions.findByUserIdOrderByCreatedAtDesc(order.getUserId())) {
                sendTo(subscription, message, orderId);
            }
        } catch (Exception e) {
            log.warn("Notification for an order could not be prepared ({}).", e.getClass().getSimpleName());
        }
    }

    /** One browser failing must not stop the customer's other browsers. */
    private void sendTo(PushSubscription subscription, byte[] message, String orderId) {
        try {
            int answer = sender.send(subscription, message, orderId);
            if (answer == 404 || answer == 410) {
                subscriptions.deleteByEndpoint(subscription.getEndpoint());
                log.info("Removed a browser that no longer accepts notifications ({}).", serviceName(subscription));
            } else if (answer < 200 || answer > 299) {
                log.warn("Push service {} refused a notification (HTTP {}).", serviceName(subscription), answer);
            }
        } catch (Exception e) {
            // Only the type of error: its message could contain the full endpoint.
            log.warn("Notification could not be sent to {} ({}).", serviceName(subscription), e.getClass().getSimpleName());
        }
    }

    /** What static/sw.js shows. Deliberately minimal: token and status only, no names, food or prices. */
    private byte[] message(Order order) {
        Map<String, String> message = new LinkedHashMap<>();
        message.put("title", site.getName());
        message.put("body", textFor(order.getOrderStatus(), order.getTokenDisplay()));
        message.put("url", "/orders/" + order.getId());
        message.put("tag", "order-" + order.getId());
        return json.writeValueAsBytes(message);
    }

    private static String textFor(OrderStatus status, String token) {
        return switch (status) {
            case PREPARING -> "Your order #" + token + " is being prepared";
            case READY -> "Your order #" + token + " is ready for pickup";
            case CANCELLED -> "Your order #" + token + " was cancelled. Tap to see why.";
            case REJECTED -> "Your order #" + token + " was rejected: the payment could not be verified. Tap for details.";
            default -> null;
        };
    }

    /** Only the host, e.g. fcm.googleapis.com. The rest of the endpoint is private to that browser. */
    private static String serviceName(PushSubscription subscription) {
        try {
            return URI.create(subscription.getEndpoint()).getHost();
        } catch (RuntimeException e) {
            return "unknown push service";
        }
    }

    @PreDestroy
    void stop() {
        background.shutdown();
    }
}
