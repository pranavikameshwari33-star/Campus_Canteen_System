package com.campuscanteen.tools;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;

import com.campuscanteen.push.WebPushCrypto;

/**
 * Run this once on your own computer to create the key pair for notifications (README.md, "Order notifications").
 * In IntelliJ: open this file and click the green arrow next to main. It is not part of the website.
 *
 * It only prints the keys; nothing is saved. Copy them into the environment variables and into no file.
 * Use a new pair only if the private key leaks: customers must then switch notifications on again.
 */
public final class VapidKeyGenerator {

    private VapidKeyGenerator() {
    }

    public static void main(String[] args) throws GeneralSecurityException {
        KeyPair pair = WebPushCrypto.newKeyPair();
        System.out.println("VAPID_PUBLIC_KEY=" + WebPushCrypto.toBase64Url(WebPushCrypto.rawBytes((ECPublicKey) pair.getPublic())));
        System.out.println("VAPID_PRIVATE_KEY=" + WebPushCrypto.toBase64Url(WebPushCrypto.rawBytes((ECPrivateKey) pair.getPrivate())));
        System.out.println();
        System.out.println("Keep VAPID_PRIVATE_KEY secret. Also set VAPID_SUBJECT, for example mailto:canteen@mycollege.edu.in");
    }
}
