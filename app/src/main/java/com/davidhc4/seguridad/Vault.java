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
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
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
        public final String icon;
        public final String category;
        public final boolean favorite;
        /** Unix epoch milliseconds, or zero when the historical value is unknown. */
        public final long passwordChangedAt;
        private final boolean metadataSpecified;

        public Entry(String id, String label, String origin, String username, String password) {
            this(id, label, origin, username, password, "", "", false, 0L, false);
        }

        public Entry(String id, String label, String origin, String username, String password,
                     String icon, String category, boolean favorite, long passwordChangedAt) {
            this(id, label, origin, username, password, icon, category, favorite, passwordChangedAt, true);
        }

        private Entry(String id, String label, String origin, String username, String password,
                      String icon, String category, boolean favorite, long passwordChangedAt,
                      boolean metadataSpecified) {
            this.id = safe(id);
            this.label = safe(label);
            this.origin = safe(origin);
            this.username = safe(username);
            this.password = safe(password);
            this.icon = safe(icon);
            this.category = safe(category);
            this.favorite = favorite;
            this.passwordChangedAt = Math.max(0L, passwordChangedAt);
            this.metadataSpecified = metadataSpecified;
        }
    }

    /** A side-effect-free restore summary. Entries have no storage IDs until applied. */
    public static final class RestorePreview {
        public final int additions;
        public final int duplicates;
        public final int conflicts;
        public final List<Entry> entriesToAdd;

        private RestorePreview(int additions, int duplicates, int conflicts, List<Entry> entriesToAdd) {
            this.additions = additions;
            this.duplicates = duplicates;
            this.conflicts = conflicts;
            this.entriesToAdd = Collections.unmodifiableList(new ArrayList<>(entriesToAdd));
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
            int found = indexOf(entries, id);
            Entry saved;
            if (entry.id.isEmpty()) {
                saved = new Entry(id, entry.label, entry.origin, entry.username, entry.password,
                        entry.icon, entry.category, entry.favorite,
                        entry.passwordChangedAt == 0L ? System.currentTimeMillis() : entry.passwordChangedAt,
                        entry.metadataSpecified);
                entries.add(saved);
            } else if (found >= 0) {
                Entry previous = entries.get(found);
                boolean passwordChanged = !previous.password.equals(entry.password);
                String icon = entry.metadataSpecified ? entry.icon : previous.icon;
                String category = entry.metadataSpecified ? entry.category : previous.category;
                boolean favorite = entry.metadataSpecified ? entry.favorite : previous.favorite;
                long changedAt = passwordChanged ? System.currentTimeMillis() : previous.passwordChangedAt;
                saved = new Entry(id, entry.label, entry.origin, entry.username, entry.password,
                        icon, category, favorite, changedAt, true);
                entries.set(found, saved);
            } else throw new IllegalStateException("Credential no longer exists");
            writeState(entries);
            return saved;
        }
    }

    /** Saves an edit only if the password has not changed since the editing form was opened. */
    public Entry saveEdited(Entry entry, String expectedPassword) {
        if (entry == null || entry.id.isEmpty()) throw new IllegalArgumentException("existing entry is required");
        synchronized (LOCK) {
            Entry current = findById(readState(), entry.id);
            if (current == null) throw new IllegalStateException("Credential no longer exists");
            if (!current.password.equals(safe(expectedPassword)))
                throw new IllegalStateException("Credential password changed while editing");
            Entry merged = new Entry(entry.id, entry.label, entry.origin, entry.username, entry.password,
                    entry.icon, entry.category, current.favorite, entry.passwordChangedAt);
            return save(merged);
        }
    }

    /** Flips a favorite flag atomically from the current persisted entry, preserving all other fields. */
    public Entry toggleFavorite(String id) {
        if (id == null || id.isEmpty()) return null;
        synchronized (LOCK) {
            List<Entry> entries = readState();
            int found = indexOf(entries, id);
            if (found < 0) return null;
            Entry current = entries.get(found);
            Entry updated = new Entry(current.id, current.label, current.origin, current.username,
                    current.password, current.icon, current.category, !current.favorite,
                    current.passwordChangedAt);
            entries.set(found, updated);
            writeState(entries);
            return updated;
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
                    long changedAt = existing.password.equals(password)
                            ? existing.passwordChangedAt : System.currentTimeMillis();
                    Entry updated = new Entry(existing.id, existing.label, origin, user, password,
                            existing.icon, existing.category, existing.favorite, changedAt);
                    entries.set(i, updated);
                    writeState(entries);
                    return updated;
                }
            }
            Entry created = new Entry(java.util.UUID.randomUUID().toString(), label, origin, user, password,
                    "", "", false, System.currentTimeMillis());
            entries.add(created);
            writeState(entries);
            return created;
        }
    }

    /** Returns an import summary without changing the vault or assigning storage IDs. */
    public RestorePreview previewRestore(List<Entry> imported) {
        List<Entry> candidates = copyAndValidate(imported);
        synchronized (LOCK) {
            return planRestore(readState(), candidates, false);
        }
    }

    /** Rechecks conflicts under the storage lock, assigns fresh IDs, and atomically adds safe entries. */
    public RestorePreview applyRestore(List<Entry> imported) {
        List<Entry> candidates = copyAndValidate(imported);
        synchronized (LOCK) {
            List<Entry> current = readState();
            RestorePreview plan = planRestore(current, candidates, true);
            if (plan.additions == 0) return plan;
            current.addAll(plan.entriesToAdd);
            writeState(current);
            return plan;
        }
    }

    /** Serializes credential records as JSON. Callers creating backups must encrypt this output. */
    public static String encodeEntries(List<Entry> entries) {
        if (entries == null) throw new IllegalArgumentException("entries are required");
        try {
            JSONArray array = new JSONArray();
            Map<String, Boolean> ids = new HashMap<>();
            for (Entry entry : entries) {
                validateEntry(entry, true);
                if (ids.put(entry.id, Boolean.TRUE) != null)
                    throw new IllegalArgumentException("Credential identifiers must be unique");
                JSONObject obj = new JSONObject();
                obj.put("id", entry.id);
                obj.put("label", entry.label);
                obj.put("origin", entry.origin);
                obj.put("username", entry.username);
                obj.put("password", entry.password);
                obj.put("icon", entry.icon);
                obj.put("category", entry.category);
                obj.put("favorite", entry.favorite);
                obj.put("passwordChangedAt", entry.passwordChangedAt);
                array.put(obj);
            }
            return array.toString();
        } catch (Exception e) {
            throw new IllegalArgumentException("Unable to encode credential entries", e);
        }
    }

    /** Parses and validates JSON from an already authenticated/decrypted backup. */
    public static List<Entry> decodeEntries(String json) {
        if (json == null) throw new IllegalArgumentException("json is required");
        try {
            JSONArray array = new JSONArray(json);
            List<Entry> result = new ArrayList<>(array.length());
            Set<String> ids = new HashSet<>();
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.getJSONObject(i);
                long changedAt = optionalLong(obj, "passwordChangedAt", 0L);
                if (changedAt < 0L) throw new IllegalArgumentException("Password date is invalid");
                // Optional fields keep version 1 vaults/backups readable.
                Entry entry = new Entry(requiredString(obj, "id"), requiredString(obj, "label"),
                        requiredString(obj, "origin"), requiredString(obj, "username"), requiredString(obj, "password"),
                        optionalString(obj, "icon", ""), optionalString(obj, "category", ""),
                        optionalBoolean(obj, "favorite", false), changedAt);
                validateEntry(entry, true);
                if (!ids.add(entry.id))
                    throw new IllegalArgumentException("Credential identifiers must be unique");
                result.add(entry);
            }
            return Collections.unmodifiableList(result);
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid credential data", e);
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
            return new ArrayList<>(decodeEntries(new String(plaintext, StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw storageError("Unable to read credential vault", e);
        }
    }

    private void writeState(List<Entry> entries) {
        File parent = file.getParentFile();
        File temp = new File(parent, FILE_NAME + ".tmp");
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, getKey(true));
            byte[] iv = cipher.getIV();
            byte[] ciphertext = cipher.doFinal(encodeEntries(entries).getBytes(StandardCharsets.UTF_8));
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

    private static List<Entry> copyAndValidate(List<Entry> entries) {
        if (entries == null) throw new IllegalArgumentException("entries are required");
        List<Entry> copy = new ArrayList<>(entries.size());
        Map<String, Boolean> ids = new HashMap<>();
        for (Entry entry : entries) {
            validateEntry(entry, true);
            if (ids.put(entry.id, Boolean.TRUE) != null)
                throw new IllegalArgumentException("Credential identifiers must be unique");
            copy.add(new Entry(entry.id, entry.label, entry.origin, entry.username, entry.password,
                    entry.icon, entry.category, entry.favorite, entry.passwordChangedAt));
        }
        return copy;
    }

    private static RestorePreview planRestore(List<Entry> current, List<Entry> imported, boolean assignIds) {
        Map<String, String> accounts = new HashMap<>();
        for (Entry entry : current) accounts.putIfAbsent(accountKey(entry), entry.password);

        List<Entry> additions = new ArrayList<>();
        int duplicates = 0;
        int conflicts = 0;
        for (Entry candidate : imported) {
            String key = accountKey(candidate);
            String existingPassword = accounts.get(key);
            if (existingPassword != null) {
                if (existingPassword.equals(candidate.password)) duplicates++;
                else conflicts++;
                continue;
            }
            accounts.put(key, candidate.password);
            String id = assignIds ? java.util.UUID.randomUUID().toString() : "";
            additions.add(new Entry(id, candidate.label, candidate.origin, candidate.username, candidate.password,
                    candidate.icon, candidate.category, candidate.favorite, candidate.passwordChangedAt));
        }
        return new RestorePreview(additions.size(), duplicates, conflicts, additions);
    }

    private static String accountKey(Entry entry) {
        if (!entry.origin.isEmpty()) {
            return "o" + entry.origin.length() + ":" + entry.origin
                    + entry.username.length() + ":" + entry.username;
        }
        String brand = entry.icon.trim().toLowerCase(Locale.ROOT);
        boolean concreteBrand = !brand.isEmpty()
                && !"generic".equals(brand)
                && !brand.startsWith("generic_")
                && BrandCatalog.byId(brand) != null;
        if (concreteBrand)
            return "b" + brand.length() + ":" + brand + entry.username.length() + ":" + entry.username;
        String label = entry.label.trim().toLowerCase(Locale.ROOT);
        return "m" + label.length() + ":" + label + entry.username.length() + ":" + entry.username;
    }

    private static String requiredString(JSONObject object, String key) throws Exception {
        Object value = object.get(key);
        if (!(value instanceof String)) throw new IllegalArgumentException(key + " must be a string");
        return (String) value;
    }

    private static String optionalString(JSONObject object, String key, String fallback) throws Exception {
        return object.has(key) ? requiredString(object, key) : fallback;
    }

    private static boolean optionalBoolean(JSONObject object, String key, boolean fallback) throws Exception {
        if (!object.has(key)) return fallback;
        Object value = object.get(key);
        if (!(value instanceof Boolean)) throw new IllegalArgumentException(key + " must be a boolean");
        return (Boolean) value;
    }

    private static long optionalLong(JSONObject object, String key, long fallback) throws Exception {
        if (!object.has(key)) return fallback;
        Object value = object.get(key);
        if (!(value instanceof Number)) throw new IllegalArgumentException(key + " must be an integer");
        Number number = (Number) value;
        double asDouble = number.doubleValue();
        long asLong = number.longValue();
        if (asDouble != (double) asLong) throw new IllegalArgumentException(key + " must be an integer");
        return asLong;
    }

    private static void validateEntry(Entry entry, boolean requireId) {
        if (entry == null) throw new IllegalArgumentException("entry is required");
        if (requireId && entry.id.isEmpty()) throw new IllegalArgumentException("credential id is required");
        requirePassword(entry.password);
        if (entry.passwordChangedAt < 0L) throw new IllegalArgumentException("password date is invalid");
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

    private static Entry findById(List<Entry> entries, String id) {
        int index = indexOf(entries, id);
        return index < 0 ? null : entries.get(index);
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
