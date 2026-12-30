package com.safedeal.global.util;

import java.security.SecureRandom;
import java.util.Base64;

public final class SecureToken {

    private static final int BYTES = 32;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();

    private SecureToken() {
    }

    public static String generate() {
        byte[] buffer = new byte[BYTES];
        RANDOM.nextBytes(buffer);
        return ENCODER.encodeToString(buffer);
    }
}
