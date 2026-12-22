package com.campuscanteen.push;

import com.campuscanteen.model.PushSubscription;

/** Delivers one message to one browser. Tests replace it with a fake, so no test contacts a real push service. */
public interface PushSender {

    /**
     * @param message the text to show, as JSON (see static/sw.js)
     * @param topic   messages with the same topic replace each other while the phone is offline
     * @return the HTTP status the push service answered: 2xx = accepted, 404 or 410 = this browser is gone
     */
    int send(PushSubscription subscription, byte[] message, String topic) throws Exception;
}
