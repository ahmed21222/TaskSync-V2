package com.example.tasksyncprojectmanagementapp.data.local;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * One-way verifier used only while migrating legacy local-only accounts to Firebase.
 */
final class LegacyCredentialHasher {

    static final int ITERATIONS = 210_000;
    private static final int SALT_BYTES = 16;
    private static final int KEY_BITS = 256;
    /*
     * PBKDF2WithHmacSHA256 is only guaranteed by Android from API 26.
     * TaskSync supports API 24, so the temporary migration verifier uses the
     * platform-guaranteed PBKDF2WithHmacSHA1 implementation with a random salt
     * and a high work factor. Firebase remains the permanent credential store,
     * and this verifier is erased after migration.
     */
    private static final String ALGORITHM = "PBKDF2WithHmacSHA1";

    static final class Verifier {
        final byte[] hash;
        final byte[] salt;
        final int iterations;

        Verifier(byte[] hash, byte[] salt, int iterations) {
            this.hash = hash;
            this.salt = salt;
            this.iterations = iterations;
        }
    }

    private LegacyCredentialHasher() {
    }

    static Verifier create(char[] credential) throws GeneralSecurityException {
        if (credential == null) {
            throw new GeneralSecurityException("Missing credential");
        }
        byte[] salt = new byte[SALT_BYTES];
        new SecureRandom().nextBytes(salt);
        byte[] hash = derive(credential, salt, ITERATIONS);
        return new Verifier(hash, salt, ITERATIONS);
    }

    static boolean verify(char[] candidate, byte[] expectedHash, byte[] salt, int iterations)
            throws GeneralSecurityException {
        if (candidate == null || expectedHash == null || salt == null || iterations <= 0) {
            return false;
        }
        byte[] actualHash = derive(candidate, salt, iterations);
        try {
            return MessageDigest.isEqual(expectedHash, actualHash);
        } finally {
            Arrays.fill(actualHash, (byte) 0);
        }
    }

    private static byte[] derive(char[] credential, byte[] salt, int iterations)
            throws GeneralSecurityException {
        PBEKeySpec specification = new PBEKeySpec(credential, salt, iterations, KEY_BITS);
        try {
            return SecretKeyFactory.getInstance(ALGORITHM)
                    .generateSecret(specification)
                    .getEncoded();
        } finally {
            specification.clearPassword();
        }
    }
}
