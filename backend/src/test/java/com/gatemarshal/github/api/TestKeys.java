package com.gatemarshal.github.api;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;

/** An RSA key generated per test run, so no private key is ever committed. */
final class TestKeys {

    static final KeyPair PAIR = generate();

    private TestKeys() {
    }

    private static KeyPair generate() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static byte[] pkcs8() {
        return PAIR.getPrivate().getEncoded();
    }

    /** A 2048-bit PKCS#8 RSA key is a 26-byte header followed by the PKCS#1 key, like GitHub's .pem. */
    static byte[] pkcs1() {
        byte[] pkcs8 = pkcs8();
        return Arrays.copyOfRange(pkcs8, 26, pkcs8.length);
    }

    static String pem(String type, byte[] der) {
        return "-----BEGIN " + type + "-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(der)
                + "\n-----END " + type + "-----\n";
    }
}
