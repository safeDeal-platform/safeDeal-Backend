package com.safedeal.global.util;

import java.security.SecureRandom;

public final class PublicId {

    private static final char[] ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ".toCharArray();

    private static final int TIMESTAMP_CHARS = 10;
    private static final int RANDOM_HALF_CHARS = 8;
    private static final long FORTY_BIT_MASK = 0xFF_FFFF_FFFFL;
    private static final int FIVE_BIT_MASK = 0x1F;

    public static final int LENGTH = 26;

    private static final SecureRandom RANDOM = new SecureRandom();

    private PublicId() {
    }

    public static String generate() {
        char[] out = new char[LENGTH];
        writeBase32(out, 0, System.currentTimeMillis(), TIMESTAMP_CHARS);
        writeBase32(out, TIMESTAMP_CHARS, RANDOM.nextLong() & FORTY_BIT_MASK, RANDOM_HALF_CHARS);
        writeBase32(out, TIMESTAMP_CHARS + RANDOM_HALF_CHARS, RANDOM.nextLong() & FORTY_BIT_MASK, RANDOM_HALF_CHARS);
        return new String(out);
    }

    private static void writeBase32(char[] out, int offset, long value, int chars) {
        for (int i = chars - 1; i >= 0; i--) {
            out[offset + i] = ALPHABET[(int) (value & FIVE_BIT_MASK)];
            value >>>= 5;
        }
    }
}
