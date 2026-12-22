// The customer's order page: live status and the "Notify me about this order" button.

// ---------- 1. Live status ----------
(function () {
    var SECONDS = 15;
    var live = document.getElementById('order-live');
    if (!live || live.dataset.finished === 'true') {
        return;
    }
    var statusUrl = live.dataset.statusUrl;
    var checking = false;
    var timer = setInterval(check, SECONDS * 1000);

    // Phones pause pages in the background, so also check when the customer comes back to this one.
    document.addEventListener('visibilitychange', function () {
        if (!document.hidden) {
            check();
        }
    });

    function check() {
        if (checking || !timer) {
            return;
        }
        checking = true;
        fetch(statusUrl, { headers: { 'Accept': 'application/json' } }).then(function (response) {
            if (response.redirected) {
                stop();
                showProblem('You have been logged out. Log in again to see your order.');
                return null;
            }
            return response.ok ? response.json() : null;
        }).then(function (now) {
            if (now && (now.status !== live.dataset.status || now.paymentStatus !== (live.dataset.payment || '')
                    || String(now.ordersAhead) !== live.dataset.ahead)) {
                return showChanges();
            }
        }).catch(function () {
            // No connection just now: the next check tries again.
        }).finally(function () {
            checking = false;
        });
    }

    // Fetch this page again in the background and replace only the parts marked data-live.
    function showChanges() {
        return fetch(window.location.pathname).then(function (response) {
            if (!response.ok || response.redirected) {
                throw new Error('page not available');
            }
            return response.text();
        }).then(function (html) {
            var fresh = new DOMParser().parseFromString(html, 'text/html');
            var before = live.dataset.status;
            document.querySelectorAll('[data-live]').forEach(function (part) {
                var newPart = fresh.getElementById(part.id);
                if (newPart) {
                    part.replaceWith(document.adoptNode(newPart));
                }
            });
            live = document.getElementById('order-live');
            var banner = document.getElementById('ready-banner');
            if (live.dataset.status === 'READY' && before !== 'READY') {
                banner.textContent = 'Token ' + live.dataset.token + ' is ready. Please collect your food at the counter.';
                banner.hidden = false;
                if (navigator.vibrate) {
                    navigator.vibrate([200, 100, 200, 100, 200]);
                }
            } else if (live.dataset.status !== 'READY') {
                banner.hidden = true;
            }
            if (live.dataset.finished === 'true') {
                stop();
                var notify = document.getElementById('notify');
                if (notify) {
                    notify.hidden = true;
                }
            }
        });
    }

    function stop() {
        clearInterval(timer);
        timer = null;
    }

    function showProblem(text) {
        var box = document.createElement('div');
        box.className = 'alert alert-error';
        box.setAttribute('role', 'alert');
        box.textContent = text;
        live.before(box);
    }
})();

// ---------- 2. Notifications ----------
(function () {
    var form = document.getElementById('notify');     // missing when notifications are switched off on the server
    if (!form) {
        return;
    }
    var onButton = document.getElementById('notify-on');
    var offButton = document.getElementById('notify-off');
    var text = document.getElementById('notify-text');
    form.hidden = false;

    if (!('serviceWorker' in navigator) || !('PushManager' in window) || !('Notification' in window)) {
        // iPhones only offer notifications to sites opened from the home screen.
        show('unsupported', /iPhone|iPad/.test(navigator.userAgent)
            ? 'To get notifications on an iPhone: tap Share, then "Add to Home Screen", and open the canteen from there.'
            : 'This browser cannot show notifications here. This page still updates by itself while it is open.');
        return;
    }

    // Only looks at the current state. Permission is never asked for here, only after a click.
    if (Notification.permission === 'denied') {
        showBlocked();
    } else {
        currentSubscription().then(function (subscription) {
            if (!subscription || Notification.permission !== 'granted' || !usesOurKey(subscription)) {
                return { on: false };
            }
            return post('/check', { endpoint: subscription.endpoint });
        }).then(function (answer) {
            show(answer.on ? 'on' : 'off');
        }).catch(function () {
            show('off');
        });
    }

    onButton.addEventListener('click', function () {
        onButton.disabled = true;
        Notification.requestPermission().then(function (permission) {
            if (permission === 'denied') {
                showBlocked();
                return;
            }
            if (permission !== 'granted') {
                show('off', 'Notifications were not allowed.');
                return;
            }
            return subscribe().then(function (subscription) {
                var keys = subscription.toJSON().keys;
                return post('', { endpoint: subscription.endpoint, p256dh: keys.p256dh, auth: keys.auth });
            }).then(function () {
                show('on');
            });
        }).catch(function () {
            show('off', 'Notifications could not be switched on. Please try again.');
        }).finally(function () {
            onButton.disabled = false;
        });
    });

    offButton.addEventListener('click', function () {
        currentSubscription().then(function (subscription) {
            if (!subscription) {
                return;
            }
            return post('/remove', { endpoint: subscription.endpoint }).then(function () {
                return subscription.unsubscribe();
            });
        }).then(function () {
            show('off');
        }).catch(function () {
            show('on', 'Notifications could not be switched off. Please try again.');
        });
    });

    function currentSubscription() {
        return navigator.serviceWorker.getRegistration(form.dataset.worker).then(function (registration) {
            return registration ? registration.pushManager.getSubscription() : null;
        });
    }

    function subscribe() {
        return navigator.serviceWorker.register(form.dataset.worker).then(function () {
            return navigator.serviceWorker.ready;
        }).then(function (registration) {
            return registration.pushManager.getSubscription().then(function (old) {
                if (old && usesOurKey(old)) {
                    return old;
                }
                // A subscription made with an older server key must be replaced.
                return (old ? old.unsubscribe() : Promise.resolve()).then(function () {
                    return registration.pushManager.subscribe({ userVisibleOnly: true, applicationServerKey: serverKey() });
                });
            });
        });
    }

    function serverKey() {
        var base64 = form.dataset.key.replace(/-/g, '+').replace(/_/g, '/');
        return Uint8Array.from(atob(base64), function (c) { return c.charCodeAt(0); });
    }

    function usesOurKey(subscription) {
        var used = subscription.options && subscription.options.applicationServerKey;
        if (!used) {
            return true;    // this browser does not tell
        }
        var ours = serverKey();
        used = new Uint8Array(used);
        return used.length === ours.length && used.every(function (b, i) { return b === ours[i]; });
    }

    function post(path, values) {
        var body = new URLSearchParams(new FormData(form));   // the hidden CSRF field
        Object.keys(values).forEach(function (name) { body.set(name, values[name]); });
        return fetch(form.action + path, { method: 'POST', body: body }).then(function (response) {
            if (!response.ok || response.redirected) {
                throw new Error('not saved');
            }
            return response.json();
        });
    }

    function showBlocked() {
        show('blocked', 'Notifications are blocked by your browser. Allow them for this site in the browser\'s site settings, then reload this page.');
    }

    function show(state, message) {
        onButton.hidden = state !== 'off';
        offButton.hidden = state !== 'on';
        text.textContent = message || (state === 'on'
            ? 'Notifications are on: this device tells you about your orders.' : '');
    }
})();
