// Service worker: a small script the browser keeps, so notifications arrive even when the site is closed.
// It only handles notifications. It does not store pages, so customers always see the live website.
// The message is created in push/OrderNotifier.java.

self.addEventListener('push', function (event) {
    var message = {};
    try {
        message = event.data.json();
    } catch (e) {
        // Use the general text below: browsers require that every push shows something.
    }
    event.waitUntil(self.registration.showNotification(message.title || 'Campus Canteen', {
        body: message.body || 'Your order has been updated',
        icon: '/images/icons/icon-192.png',
        badge: '/images/icons/badge-96.png',
        tag: message.tag || 'order',      // a newer status replaces the older notification of the same order ...
        renotify: true,                   // ... but still makes a sound or vibrates
        vibrate: [200, 100, 200, 100, 200],
        data: { url: message.url || '/orders' }
    }));
});

// Tapping the notification opens that order, in a tab that already shows it if there is one.
self.addEventListener('notificationclick', function (event) {
    event.notification.close();
    var url = new URL(event.notification.data.url, self.location.origin).href;
    event.waitUntil(self.clients.matchAll({ type: 'window', includeUncontrolled: true }).then(function (tabs) {
        var open = tabs.find(function (tab) { return tab.url.split('#')[0] === url; });
        return open ? open.focus() : self.clients.openWindow(url);
    }));
});
