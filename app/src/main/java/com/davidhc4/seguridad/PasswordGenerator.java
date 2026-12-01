package com.davidhc4.seguridad;

import java.security.SecureRandom;

/** Generates passwords from an unambiguous, mixed-case alphabet with digits and symbols. */
public final class PasswordGenerator {
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789!@#$%&*+-_=.?";
    private static final SecureRandom RANDOM = new SecureRandom();

    private PasswordGenerator() { }

    /**
     * Generates a uniformly selected password. Length must be between 1 and 256 characters.
     */
    public static String generate(int length) {
        if (length < 1 || length > 256) throw new IllegalArgumentException("length must be between 1 and 256");
        StringBuilder result = new StringBuilder(length);
        int bound = ALPHABET.length();
        while (result.length() < length) result.append(ALPHABET.charAt(RANDOM.nextInt(bound)));
        return result.toString();
    }
}
