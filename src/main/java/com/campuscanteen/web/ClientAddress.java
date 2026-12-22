package com.campuscanteen.web;

import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletRequestWrapper;

/**
 * The IP address of the device that is really connected to this server.
 *
 * Because the app runs behind Render's proxy, it trusts the proxy headers (X-Forwarded-For, Forwarded)
 * and request.getRemoteAddr() returns whatever address such a header claims. Anyone can send that
 * header, so for the "is this request from this computer?" check we look past those wrappers at the
 * original request, whose address comes from the network connection itself.
 */
public final class ClientAddress {

    private ClientAddress() {
    }

    public static String of(ServletRequest request) {
        ServletRequest original = request;
        while (original instanceof ServletRequestWrapper wrapper) {
            original = wrapper.getRequest();
        }
        return original.getRemoteAddr();
    }
}
