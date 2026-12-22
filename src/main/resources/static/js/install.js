// The installable app: registers sw.js and shows "Install app" (footer of every page, card on the customer's home page).
// Everything is hidden in the HTML and only shown here when installing is really possible.
(function () {
    var CARD_CLOSED = 'installCardClosed';
    var installed = window.matchMedia('(display-mode: standalone)').matches || navigator.standalone === true;
    // iPads say they are a Mac, but no Mac has a touch screen.
    var isApple = /iPhone|iPad|iPod/.test(navigator.userAgent)
        || (navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1);
    var chromePrompt = null;       // Chrome and Edge: the event that can open the browser's install window

    // Needed for the offline page. order.js registers the same file for notifications; twice does no harm.
    if ('serviceWorker' in navigator) {
        window.addEventListener('load', function () {
            navigator.serviceWorker.register('/sw.js').catch(function () {
                // The website works without it.
            });
        });
    }

    // Chrome and Edge send this when the site can be installed and is not installed yet.
    window.addEventListener('beforeinstallprompt', function (event) {
        event.preventDefault();    // no automatic banner; our button opens it
        chromePrompt = event;
        ready(update);
    });
    window.addEventListener('appinstalled', function () {
        chromePrompt = null;
        rememberClosed();
        update();
    });

    ready(function () {
        update();
        document.querySelectorAll('[data-install]').forEach(function (button) {
            button.addEventListener('click', install);
        });
        var close = document.getElementById('install-close');
        if (close) {
            close.addEventListener('click', function () {
                rememberClosed();
                update();
            });
        }
        if (installed) {
            document.addEventListener('click', openImageInside);
        }
    });

    function update() {
        var possible = !installed && (chromePrompt !== null || isApple);
        document.querySelectorAll('.footer-links [data-install]').forEach(function (button) {
            button.hidden = !possible;
        });
        var card = document.getElementById('install-card');
        if (card) {
            card.hidden = !possible || wasClosed();
            // An iPhone has no install window, so the card shows the instructions instead of a button.
            card.querySelector('[data-install]').hidden = isApple;
            card.querySelector('.install-apple').hidden = !isApple;
        }
    }

    function install() {
        if (isApple) {
            var help = document.getElementById('install-help');
            help.hidden = !help.hidden;
            return;
        }
        if (chromePrompt) {
            var prompt = chromePrompt;
            chromePrompt = null;   // each event works only once; Chrome sends a new one on the next page
            prompt.prompt();
            update();
        }
    }

    // The installed app has no Back button, so a picture on its own (a payment screenshot) would be a dead end.
    // Links that open a new tab in the browser show the picture above the page here, with a Close button.
    function openImageInside(event) {
        var link = event.target.closest('a[target="_blank"][href^="/files/"]');
        if (!link || typeof HTMLDialogElement !== 'function') {
            return;
        }
        event.preventDefault();
        var dialog = document.createElement('dialog');
        dialog.className = 'image-dialog';
        var close = document.createElement('button');
        close.type = 'button';
        close.className = 'btn';
        close.textContent = 'Close';
        close.addEventListener('click', function () { dialog.close(); });
        var image = document.createElement('img');
        image.src = link.href;
        image.alt = 'Payment screenshot';
        dialog.append(close, image);
        dialog.addEventListener('close', function () { dialog.remove(); });
        document.body.append(dialog);
        dialog.showModal();
    }

    // Private windows can refuse localStorage; then the card simply appears again next time.
    function wasClosed() {
        try {
            return localStorage.getItem(CARD_CLOSED) === 'yes';
        } catch (e) {
            return false;
        }
    }

    function rememberClosed() {
        try {
            localStorage.setItem(CARD_CLOSED, 'yes');
        } catch (e) {
            // See wasClosed().
        }
    }

    function ready(action) {
        if (document.readyState === 'loading') {
            document.addEventListener('DOMContentLoaded', action);
        } else {
            action();
        }
    }
})();
