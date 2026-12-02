package com.davidhc4.seguridad;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/** Password-encrypted, versioned file format for exported vault data. */
public final class BackupCodec {
    private static final byte[] MAGIC = new byte[] {'S', 'G', 'B', 'K', 'B', 'K', 'U', 'P'};
    private static final int VERSION = 1;
    private static final int ITERATIONS = 600_000;
    private static final int MIN_ITERATIONS = 200_000;
    private static final int MAX_ITERATIONS = 750_000;
    private static final int KEY_BITS = 256;
    private static final int SALT_BYTES = 16;
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BYTES = 16;
    private static final int HEADER_BYTES = MAGIC.length + 1 + 4 + SALT_BYTES + NONCE_BYTES + 4;
    public static final int MAX_PLAINTEXT_BYTES = 4 * 1024 * 1024;
    public static final int MAX_BACKUP_BYTES = HEADER_BYTES + MAX_PLAINTEXT_BYTES + TAG_BYTES;
    public static final int MIN_PASSPHRASE_LENGTH = 12;
    public static final int MAX_PASSPHRASE_LENGTH = 128;

    private BackupCodec() { }

    /** Consumes the caller's passphrase array by clearing it before returning. */
    public static byte[] encrypt(byte[] plaintext, char[] passphrase) throws BackupException {
        char[] secret = takePassword(passphrase);
        byte[] salt = null;
        byte[] nonce = null;
        byte[] rawKey = null;
        try {
            if (plaintext == null || plaintext.length > MAX_PLAINTEXT_BYTES)
                throw new BackupException("La bóveda supera el tamaño máximo de una copia.");
            salt = new byte[SALT_BYTES];
            nonce = new byte[NONCE_BYTES];
            SecureRandom random = new SecureRandom();
            random.nextBytes(salt);
            random.nextBytes(nonce);

            int ciphertextLength = plaintext.length + TAG_BYTES;
            byte[] header = makeHeader(ITERATIONS, salt, nonce, ciphertextLength);
            rawKey = deriveKey(secret, salt, ITERATIONS);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(rawKey, "AES"),
                    new GCMParameterSpec(TAG_BYTES * 8, nonce));
            cipher.updateAAD(header);
            byte[] ciphertext = cipher.doFinal(plaintext);
            if (ciphertext.length != ciphertextLength)
                throw new BackupException("No se pudo cifrar la copia.");

            ByteBuffer output = ByteBuffer.allocate(HEADER_BYTES + ciphertext.length).order(ByteOrder.BIG_ENDIAN);
            output.put(header);
            output.put(ciphertext);
            Arrays.fill(ciphertext, (byte) 0);
            return output.array();
        } catch (BackupException e) {
            throw e;
        } catch (GeneralSecurityException e) {
            throw new BackupException("No se pudo cifrar la copia.", e);
        } finally {
            clear(secret);
            clear(rawKey);
            clear(salt);
            clear(nonce);
        }
    }

    /** Authenticates the complete header and payload before returning plaintext. */
    public static byte[] decrypt(byte[] encoded, char[] passphrase) throws BackupException {
        char[] secret = takePassword(passphrase);
        byte[] salt = null;
        byte[] nonce = null;
        byte[] rawKey = null;
        byte[] ciphertext = null;
        try {
            if (encoded == null || encoded.length < HEADER_BYTES + TAG_BYTES || encoded.length > MAX_BACKUP_BYTES)
                throw invalidBackup();

            ByteBuffer input = ByteBuffer.wrap(encoded).order(ByteOrder.BIG_ENDIAN);
            byte[] magic = new byte[MAGIC.length];
            input.get(magic);
            if (!Arrays.equals(MAGIC, magic)) throw invalidBackup();
            int version = input.get() & 0xff;
            if (version != VERSION) throw invalidBackup();
            int iterations = input.getInt();
            if (iterations < MIN_ITERATIONS || iterations > MAX_ITERATIONS) throw invalidBackup();
            salt = new byte[SALT_BYTES];
            input.get(salt);
            nonce = new byte[NONCE_BYTES];
            input.get(nonce);
            int ciphertextLength = input.getInt();
            int remaining = encoded.length - HEADER_BYTES;
            if (ciphertextLength < TAG_BYTES || ciphertextLength > MAX_PLAINTEXT_BYTES + TAG_BYTES ||
                    ciphertextLength != remaining) throw invalidBackup();

            byte[] header = Arrays.copyOf(encoded, HEADER_BYTES);
            ciphertext = Arrays.copyOfRange(encoded, HEADER_BYTES, encoded.length);
            rawKey = deriveKey(secret, salt, iterations);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(rawKey, "AES"),
                    new GCMParameterSpec(TAG_BYTES * 8, nonce));
            cipher.updateAAD(header);
            byte[] plaintext = cipher.doFinal(ciphertext);
            if (plaintext.length > MAX_PLAINTEXT_BYTES) {
                clear(plaintext);
                throw invalidBackup();
            }
            return plaintext;
        } catch (BackupException e) {
            throw e;
        } catch (AEADBadTagException e) {
            throw invalidBackup();
        } catch (GeneralSecurityException | RuntimeException e) {
            throw invalidBackup();
        } finally {
            clear(secret);
            clear(rawKey);
            clear(salt);
            clear(nonce);
            clear(ciphertext);
        }
    }

    private static byte[] makeHeader(int iterations, byte[] salt, byte[] nonce, int ciphertextLength) {
        ByteBuffer header = ByteBuffer.allocate(HEADER_BYTES).order(ByteOrder.BIG_ENDIAN);
        header.put(MAGIC);
        header.put((byte) VERSION);
        header.putInt(iterations);
        header.put(salt);
        header.put(nonce);
        header.putInt(ciphertextLength);
        return header.array();
    }

    private static char[] takePassword(char[] supplied) throws BackupException {
        if (supplied == null) throw new BackupException("La contraseña debe tener al menos 12 caracteres.");
        char[] secret = Arrays.copyOf(supplied, supplied.length);
        clear(supplied);
        if (secret.length < MIN_PASSPHRASE_LENGTH || secret.length > MAX_PASSPHRASE_LENGTH) {
            clear(secret);
            throw new BackupException("La contraseña debe tener entre 12 y 128 caracteres.");
        }
        return secret;
    }

    private static byte[] deriveKey(char[] password, byte[] salt, int iterations) throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(password, salt, iterations, KEY_BITS);
        byte[] encoded = null;
        try {
            encoded = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            return Arrays.copyOf(encoded, encoded.length);
        } finally {
            spec.clearPassword();
            clear(encoded);
        }
    }

    private static BackupException invalidBackup() {
        return new BackupException("La contraseña no coincide o el archivo está dañado o no es compatible.");
    }

    private static void clear(char[] value) {
        if (value != null) Arrays.fill(value, '\0');
    }

    private static void clear(byte[] value) {
        if (value != null) Arrays.fill(value, (byte) 0);
    }

    public static final class BackupException extends Exception {
        public BackupException(String message) { super(message); }
        public BackupException(String message, Throwable cause) { super(message, cause); }
    }
}
