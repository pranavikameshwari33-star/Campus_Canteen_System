// Service worker: a small script the browser keeps even when the site is closed. It does two things:
// 1. Notifications about orders. The message is created in push/OrderNotifier.java.
// 2. The offline page. Only the files in OFFLINE_FILES are stored on the device. Pages, orders, payment screenshots
//    and answers from the server are NEVER stored, because phones and lab computers are shared.

// ---------- 1. Notifications ----------

self.addEventListener('push', function (event) {
    var message = {};
    try {
        message = event.data.json();
    } catch (e) {
        // Use the general text below: browsers require that every push shows something.
    }
    event.waitUntil(self.registration.showNotification(message.title || 'Canteen', {
        body: message.body || 'Your order has been updated',
        icon: '/images/icons/logo-192.png',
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

// ---------- 2. Offline page ----------

// Increase the number when offline.html, the app name, the logo or the list below changes. Phones then store the new files and delete the old.
var CACHE_PREFIX = 'canteen-offline-';
var CACHE_NAME = CACHE_PREFIX + 'v2';
var OFFLINE_PAGE = '/offline.html';
var OFFLINE_FILES = [OFFLINE_PAGE, '/css/style.css', '/images/gnitslogo.png'];

self.addEventListener('install', function (event) {
    event.waitUntil(caches.open(CACHE_NAME).then(function (cache) {
        return cache.addAll(OFFLINE_FILES.map(function (file) {
            // Without cookies the server does not know who is asking, so nothing personal can come back.
            // A redirect (for example to the login page) counts as an error and is not stored.
            return new Request(file, { cache: 'reload', credentials: 'omit', redirect: 'error' });
        }));
    }).then(function () {
        return self.skipWaiting();      // use the new version at once, not only after all tabs are closed
    }));
});

self.addEventListener('activate', function (event) {
    event.waitUntil(caches.keys().then(function (names) {
        return Promise.all(names.filter(function (name) {
            return name.startsWith(CACHE_PREFIX) && name !== CACHE_NAME;
        }).map(function (name) { return caches.delete(name); }));
    }).then(function () {
        return self.clients.claim();
    }));
});

// The network always comes first. Requests that are not answered here go to the server as if this file did not exist.
self.addEventListener('fetch', function (event) {
    var request = event.request;
    var url = new URL(request.url);
    if (request.method !== 'GET' || url.origin !== self.location.origin) {
        return;
    }
    // Google sign-in: never touched.
    if (url.pathname.startsWith('/oauth2/') || url.pathname.startsWith('/login/oauth2/')) {
        return;
    }
    if (request.mode === 'navigate') {
        event.respondWith(fetch(request).catch(function () {
            return stored(OFFLINE_PAGE);
        }));
    } else if (OFFLINE_FILES.includes(url.pathname)) {
        event.respondWith(fetch(request).catch(function () {
            return stored(url.pathname);
        }));
    }
});

function stored(file) {
    return caches.open(CACHE_NAME).then(function (cache) {
        return cache.match(file);
    }).then(function (response) {
        return response || Response.error();
    });
}
