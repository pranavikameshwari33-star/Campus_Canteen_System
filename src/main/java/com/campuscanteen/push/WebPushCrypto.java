package com.campuscanteen.push;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPrivateKeySpec;
import java.security.spec.ECPublicKeySpec;
import java.util.Arrays;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * The cryptography of Web Push, using only what is built into Java:
 *
 * - encrypt(): locks a message so that only the customer's browser can read it (RFC 8291). The push
 *   service in between (Google, Mozilla, Apple, Microsoft) only sees scrambled bytes.
 * - sign(): the signature that proves a push comes from this website (VAPID, RFC 8292).
 *
 * WebPushCryptoTest checks encrypt() against the example published in RFC 8291.
 */
public final class WebPushCrypto {

    /** Length of a public key: one marker byte (4), then the x and y coordinates of 32 bytes each. */
    public static final int PUBLIC_KEY_BYTES = 65;
    public static final int AUTH_SECRET_BYTES = 16;

    private static final int RECORD_SIZE = 4096;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final ECParameterSpec P256 = p256();

    private WebPushCrypto() {
    }

    // ---------- Keys ----------

    public static KeyPair newKeyPair() throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"), RANDOM);
        return generator.generateKeyPair();
    }

    public static ECPublicKey publicKey(byte[] raw) throws GeneralSecurityException {
        if (raw.length != PUBLIC_KEY_BYTES || raw[0] != 4) {
            throw new GeneralSecurityException("Not a P-256 public key");
        }
        ECPoint point = new ECPoint(new BigInteger(1, Arrays.copyOfRange(raw, 1, 33)),
                new BigInteger(1, Arrays.copyOfRange(raw, 33, 65)));
        return (ECPublicKey) KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(point, P256));
    }

    public static ECPrivateKey privateKey(byte[] raw) throws GeneralSecurityException {
        if (raw.length != 32) {
            throw new GeneralSecurityException("Not a P-256 private key");
        }
        return (ECPrivateKey) KeyFactory.getInstance("EC").generatePrivate(new ECPrivateKeySpec(new BigInteger(1, raw), P256));
    }

    public static byte[] rawBytes(ECPublicKey key) {
        return concat(new byte[] {4}, fixed32(key.getW().getAffineX()), fixed32(key.getW().getAffineY()));
    }

    public static byte[] rawBytes(ECPrivateKey key) {
        return fixed32(key.getS());
    }

    // ---------- Encryption (RFC 8291) ----------

    /** Encrypts a message for one browser, with a new key pair and salt each time. */
    public static byte[] encrypt(byte[] message, byte[] browserPublicKey, byte[] authSecret) throws GeneralSecurityException {
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        return encrypt(message, browserPublicKey, authSecret, newKeyPair(), salt);
    }

    /** Package-private so the test can use the fixed key pair and salt from the RFC. */
    static byte[] encrypt(byte[] message, byte[] browserPublicKey, byte[] authSecret, KeyPair ours, byte[] salt)
            throws GeneralSecurityException {
        byte[] ourPublicKey = rawBytes((ECPublicKey) ours.getPublic());

        // 1. Both sides can calculate this shared secret; nobody else can.
        KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
        agreement.init(ours.getPrivate());
        agreement.doPhase(publicKey(browserPublicKey), true);
        byte[] sharedSecret = agreement.generateSecret();

        // 2. Mix in the browser's auth secret and the salt to get the AES key and nonce.
        byte[] keyInfo = concat(ascii("WebPush: info\0"), browserPublicKey, ourPublicKey);
        byte[] inputKey = derive(hmac(authSecret, sharedSecret), keyInfo, 32);
        byte[] mixed = hmac(salt, inputKey);
        byte[] aesKey = derive(mixed, ascii("Content-Encoding: aes128gcm\0"), 16);
        byte[] nonce = derive(mixed, ascii("Content-Encoding: nonce\0"), 12);

        // 3. Encrypt. The byte 2 marks the end of the message.
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(aesKey, "AES"), new GCMParameterSpec(128, nonce));
        byte[] encrypted = cipher.doFinal(concat(message, new byte[] {2}));

        // 4. The browser needs the salt and our public key to unlock it, so they go in front.
        byte[] recordSize = ByteBuffer.allocate(4).putInt(RECORD_SIZE).array();
        return concat(salt, recordSize, new byte[] {(byte) ourPublicKey.length}, ourPublicKey, encrypted);
    }

    // ---------- Signature (ES256) ----------

    public static byte[] sign(byte[] data, ECPrivateKey key) throws GeneralSecurityException {
        Signature signature = Signature.getInstance("SHA256withECDSAinP1363Format");
        signature.initSign(key, RANDOM);
        signature.update(data);
        return signature.sign();
    }

    public static boolean verify(byte[] data, byte[] signatureBytes, ECPublicKey key) throws GeneralSecurityException {
        Signature signature = Signature.getInstance("SHA256withECDSAinP1363Format");
        signature.initVerify(key);
        signature.update(data);
        return signature.verify(signatureBytes);
    }

    // ---------- Text form of keys ----------

    public static String toBase64Url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** Throws IllegalArgumentException if the text is not base64url. */
    public static byte[] fromBase64Url(String text) {
        return Base64.getUrlDecoder().decode(text);
    }

    // ---------- Small helpers ----------

    /** The second half of HKDF (RFC 5869) for results of up to 32 bytes. */
    private static byte[] derive(byte[] key, byte[] info, int length) throws GeneralSecurityException {
        return Arrays.copyOf(hmac(key, concat(info, new byte[] {1})), length);
    }

    private static byte[] hmac(byte[] key, byte[] data) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data);
    }

    private static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }

    /** A number as exactly 32 bytes (BigInteger may give one more or fewer). */
    private static byte[] fixed32(BigInteger number) {
        byte[] bytes = number.toByteArray();
        byte[] result = new byte[32];
        int length = Math.min(bytes.length, 32);
        System.arraycopy(bytes, bytes.length - length, result, 32 - length, length);
        return result;
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            out.writeBytes(part);
        }
        return out.toByteArray();
    }

    private static ECParameterSpec p256() {
        try {
            AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
            parameters.init(new ECGenParameterSpec("secp256r1"));
            return parameters.getParameterSpec(ECParameterSpec.class);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("This Java version does not support P-256 keys", e);
        }
    }
}
