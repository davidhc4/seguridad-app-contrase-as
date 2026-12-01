package com.davidhc4.seguridad;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Encrypted, app-private credential storage. Biometric policy belongs to the caller. */
public final class Vault {
    private static final String KEY_ALIAS = "seguridad.vault.key.v1";
    private static final String FILE_NAME = "credentials.vault";
    private static final byte FORMAT_VERSION = 1;
    private static final int IV_LENGTH = 12;
    private static final int TAG_BITS = 128;
    private static final Object LOCK = new Object();

    private final File file;

    public static final class Entry {
        public final String id;
        public final String label;
        /** Empty for a manually created credential; otherwise the platform supplied origin. */
        public final String origin;
        public final String username;
        public final String password;

        public Entry(String id, String label, String origin, String username, String password) {
            this.id = safe(id);
            this.label = safe(label);
            this.origin = safe(origin);
            this.username = safe(username);
            this.password = safe(password);
        }
    }

    public Vault(Context context) {
        if (context == null) throw new IllegalArgumentException("context is required");
        File dir = context.getApplicationContext().getNoBackupFilesDir();
        if (dir == null) throw new IllegalStateException("No private storage available");
        this.file = new File(dir, FILE_NAME);
    }

    public List<Entry> list() {
        synchronized (LOCK) {
            return Collections.unmodifiableList(new ArrayList<>(readState()));
        }
    }

    public Entry get(String id) {
        if (id == null) return null;
        synchronized (LOCK) {
            for (Entry entry : readState()) if (id.equals(entry.id)) return entry;
            return null;
        }
    }

    /** Creates an entry when id is null or empty, otherwise replaces the matching entry. */
    public Entry save(Entry entry) {
        if (entry == null) throw new IllegalArgumentException("entry is required");
        requirePassword(entry.password);
        synchronized (LOCK) {
            List<Entry> entries = readState();
            String id = entry.id.isEmpty() ? java.util.UUID.randomUUID().toString() : entry.id;
            Entry saved = new Entry(id, entry.label, entry.origin, entry.username, entry.password);
            int found = indexOf(entries, id);
            if (entry.id.isEmpty()) entries.add(saved);
            else if (found >= 0) entries.set(found, saved);
            else throw new IllegalStateException("Credential no longer exists");
            writeState(entries);
            return saved;
        }
    }

    public void delete(String id) {
        if (id == null || id.isEmpty()) return;
        synchronized (LOCK) {
            List<Entry> entries = readState();
            int index = indexOf(entries, id);
            if (index >= 0) {
                entries.remove(index);
                writeState(entries);
            }
        }
    }

    /** Adds or updates the credential submitted by Android Autofill for a canonical origin. */
    public Entry upsertFromAutofill(String label, String origin, String username, String password) {
        if (origin == null || origin.trim().isEmpty())
            throw new IllegalArgumentException("origin is required for autofill credentials");
        requirePassword(password);
        synchronized (LOCK) {
            List<Entry> entries = readState();
            String user = safe(username);
            for (int i = 0; i < entries.size(); i++) {
                Entry existing = entries.get(i);
                if (origin.equals(existing.origin) && user.equals(existing.username)) {
                    Entry updated = new Entry(existing.id, existing.label, origin, user, password);
                    entries.set(i, updated);
                    writeState(entries);
                    return updated;
                }
            }
            Entry created = new Entry(java.util.UUID.randomUUID().toString(), label, origin, user, password);
            entries.add(created);
            writeState(entries);
            return created;
        }
    }

    private List<Entry> readState() {
        if (!file.exists()) return new ArrayList<>();
        try (FileInputStream in = new FileInputStream(file);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] chunk = new byte[4096];
            int count;
            while ((count = in.read(chunk)) != -1) out.write(chunk, 0, count);
            byte[] sealed = out.toByteArray();
            if (sealed.length < 1 + IV_LENGTH + 1 || sealed[0] != FORMAT_VERSION)
                throw new IllegalStateException("Vault data has an unsupported or invalid format");
            byte[] iv = new byte[IV_LENGTH];
            System.arraycopy(sealed, 1, iv, 0, IV_LENGTH);
            byte[] ciphertext = new byte[sealed.length - 1 - IV_LENGTH];
            System.arraycopy(sealed, 1 + IV_LENGTH, ciphertext, 0, ciphertext.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, getKey(false), new GCMParameterSpec(TAG_BITS, iv));
            byte[] plaintext = cipher.doFinal(ciphertext);
            JSONArray array = new JSONArray(new String(plaintext, StandardCharsets.UTF_8));
            List<Entry> result = new ArrayList<>(array.length());
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.getJSONObject(i);
                Entry entry = new Entry(obj.getString("id"), obj.getString("label"),
                        obj.getString("origin"), obj.getString("username"), obj.getString("password"));
                requirePassword(entry.password);
                if (entry.id.isEmpty() || indexOf(result, entry.id) >= 0)
                    throw new IllegalStateException("Vault contains invalid credential identifiers");
                result.add(entry);
            }
            return result;
        } catch (Exception e) {
            throw storageError("Unable to read credential vault", e);
        }
    }

    private void writeState(List<Entry> entries) {
        File parent = file.getParentFile();
        File temp = new File(parent, FILE_NAME + ".tmp");
        try {
            JSONArray array = new JSONArray();
            for (Entry entry : entries) {
                JSONObject obj = new JSONObject();
                obj.put("id", entry.id);
                obj.put("label", entry.label);
                obj.put("origin", entry.origin);
                obj.put("username", entry.username);
                obj.put("password", entry.password);
                array.put(obj);
            }
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, getKey(true));
            byte[] iv = cipher.getIV();
            byte[] ciphertext = cipher.doFinal(array.toString().getBytes(StandardCharsets.UTF_8));
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(FORMAT_VERSION);
                out.write(iv);
                out.write(ciphertext);
                out.getFD().sync();
            }
            if (!temp.renameTo(file)) throw new IllegalStateException("Could not atomically replace vault data");
        } catch (Exception e) {
            // Keep the previous complete file if writing failed; never reinterpret failure as an empty vault.
            // A stale temp file is harmless and is overwritten by the next successful write.
            throw storageError("Unable to write credential vault", e);
        }
    }

    private static SecretKey getKey(boolean createIfMissing) throws GeneralSecurityException {
        KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
        try {
            keyStore.load(null);
            java.security.Key existing = keyStore.getKey(KEY_ALIAS, null);
            if (existing instanceof SecretKey) return (SecretKey) existing;
            if (!createIfMissing) throw new GeneralSecurityException("Vault encryption key is missing");
            KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build());
            return generator.generateKey();
        } catch (java.io.IOException e) {
            throw new GeneralSecurityException("Could not access Android Keystore", e);
        }
    }

    private static int indexOf(List<Entry> entries, String id) {
        for (int i = 0; i < entries.size(); i++) if (id.equals(entries.get(i).id)) return i;
        return -1;
    }

    private static String safe(String value) { return value == null ? "" : value; }

    private static void requirePassword(String password) {
        if (password == null || password.isEmpty())
            throw new IllegalArgumentException("password must not be empty");
    }

    private static RuntimeException storageError(String message, Exception cause) {
        return new IllegalStateException(message, cause);
    }
}
