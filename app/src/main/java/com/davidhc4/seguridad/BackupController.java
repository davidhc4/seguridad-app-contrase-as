package com.davidhc4.seguridad;

import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Handles encrypted SAF backup files and side-effect-free restore previews. */
public final class BackupController {
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "seguridad-backup-worker");
        thread.setDaemon(true);
        return thread;
    });
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final int IO_BUFFER_BYTES = 8192;

    public interface Callback<T> {
        void onSuccess(T result);
        void onError(String userMessage);
    }

    /** Keeps imported secrets in memory only until the user confirms or cancels. */
    public static final class ImportPreview {
        public final int additions;
        public final int duplicates;
        public final int conflicts;
        private List<Vault.Entry> entries;
        private boolean consumed;

        private ImportPreview(List<Vault.Entry> entries, Vault.RestorePreview preview) {
            this.entries = new ArrayList<>(entries);
            this.additions = preview.additions;
            this.duplicates = preview.duplicates;
            this.conflicts = preview.conflicts;
        }

        private synchronized List<Vault.Entry> consume() {
            if (consumed || entries == null) return null;
            consumed = true;
            List<Vault.Entry> result = entries;
            entries = null;
            return result;
        }

        private synchronized void clear() {
            consumed = true;
            if (entries != null) entries.clear();
            entries = null;
        }
    }

    private final ContentResolver resolver;
    private final Vault vault;

    public BackupController(Context context, Vault vault) {
        if (context == null || vault == null) throw new IllegalArgumentException("context and vault are required");
        Context app = context.getApplicationContext();
        this.resolver = (app == null ? context : app).getContentResolver();
        this.vault = vault;
    }

    /** Exports the currently unlocked vault. The passphrase array is consumed and cleared. */
    public void export(Uri destination, char[] passphrase, Callback<Void> callback) {
        char[] workerPassword = copyAndClear(passphrase);
        if (destination == null) {
            clear(workerPassword);
            deliverError(callback, "No se seleccionó dónde guardar la copia.");
            return;
        }
        WORKER.execute(() -> {
            byte[] plaintext = null;
            byte[] encoded = null;
            String json = null;
            try {
                List<Vault.Entry> entries = vault.list();
                json = Vault.encodeEntries(entries);
                plaintext = json.getBytes(StandardCharsets.UTF_8);
                if (plaintext.length > BackupCodec.MAX_PLAINTEXT_BYTES)
                    throw new BackupCodec.BackupException("La bóveda supera el tamaño máximo de una copia.");
                encoded = BackupCodec.encrypt(plaintext, workerPassword);
                try (OutputStream output = resolver.openOutputStream(destination, "w")) {
                    if (output == null) throw new IOException("No output stream");
                    output.write(encoded);
                    output.flush();
                }
                deliverSuccess(callback, null);
            } catch (BackupCodec.BackupException e) {
                deliverError(callback, e.getMessage());
            } catch (Exception e) {
                deliverError(callback, "No se pudo guardar la copia cifrada.");
            } finally {
                clear(workerPassword);
                clear(plaintext);
                clear(encoded);
                json = null;
            }
        });
    }

    /** Reads and authenticates an encrypted backup, but never changes the vault. */
    public void readImport(Uri source, char[] passphrase, Callback<ImportPreview> callback) {
        char[] workerPassword = copyAndClear(passphrase);
        if (source == null) {
            clear(workerPassword);
            deliverError(callback, "No se seleccionó un archivo de copia.");
            return;
        }
        WORKER.execute(() -> {
            byte[] encoded = null;
            byte[] plaintext = null;
            try {
                encoded = readBounded(source);
                plaintext = BackupCodec.decrypt(encoded, workerPassword);
                String json = decodeUtf8(plaintext);
                List<Vault.Entry> imported = new ArrayList<>(Vault.decodeEntries(json));
                Vault.RestorePreview restorePreview = vault.previewRestore(imported);
                ImportPreview result = new ImportPreview(imported, restorePreview);
                imported.clear();
                deliverSuccess(callback, result);
            } catch (BackupCodec.BackupException e) {
                deliverError(callback, e.getMessage());
            } catch (CharacterCodingException | IllegalArgumentException e) {
                deliverError(callback, "La copia no contiene datos de Seguridad válidos.");
            } catch (Exception e) {
                deliverError(callback, "No se pudo leer la copia cifrada.");
            } finally {
                clear(workerPassword);
                clear(encoded);
                clear(plaintext);
            }
        });
    }

    /** Re-evaluates conflicts and atomically merges after the user has confirmed the preview. */
    public void applyImport(ImportPreview pending, Callback<Vault.RestorePreview> callback) {
        if (pending == null) {
            deliverError(callback, "La vista previa de la copia ya no está disponible.");
            return;
        }
        WORKER.execute(() -> {
            List<Vault.Entry> entries = pending.consume();
            if (entries == null) {
                deliverError(callback, "La vista previa de la copia ya se utilizó o se canceló.");
                return;
            }
            try {
                Vault.RestorePreview result = vault.applyRestore(entries);
                deliverSuccess(callback, result);
            } catch (Exception e) {
                deliverError(callback, "No se pudo combinar la copia con la bóveda.");
            } finally {
                entries.clear();
            }
        });
    }

    /** Drops references to imported entries when the preview is dismissed. */
    public void discardImport(ImportPreview pending) {
        if (pending != null) pending.clear();
    }

    private byte[] readBounded(Uri source) throws IOException, BackupCodec.BackupException {
        try (InputStream input = resolver.openInputStream(source)) {
            if (input == null) throw new IOException("No input stream");
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[IO_BUFFER_BYTES];
            int total = 0;
            int count;
            while ((count = input.read(buffer)) != -1) {
                total += count;
                if (total > BackupCodec.MAX_BACKUP_BYTES)
                    throw new BackupCodec.BackupException("El archivo de copia supera el tamaño máximo permitido.");
                output.write(buffer, 0, count);
            }
            Arrays.fill(buffer, (byte) 0);
            return output.toByteArray();
        }
    }

    private static String decodeUtf8(byte[] plaintext) throws CharacterCodingException {
        return StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(plaintext)).toString();
    }

    private static char[] copyAndClear(char[] supplied) {
        if (supplied == null) return null;
        char[] copy = Arrays.copyOf(supplied, supplied.length);
        Arrays.fill(supplied, '\0');
        return copy;
    }

    private static <T> void deliverSuccess(Callback<T> callback, T result) {
        if (callback != null) MAIN.post(() -> callback.onSuccess(result));
    }

    private static void deliverError(Callback<?> callback, String userMessage) {
        if (callback != null) MAIN.post(() -> callback.onError(userMessage));
    }

    private static void clear(char[] value) {
        if (value != null) Arrays.fill(value, '\0');
    }

    private static void clear(byte[] value) {
        if (value != null) Arrays.fill(value, (byte) 0);
    }
}
