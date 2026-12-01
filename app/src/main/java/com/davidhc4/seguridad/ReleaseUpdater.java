package com.davidhc4.seguridad;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Secure, synchronous release lookup and APK verification. Call from a worker thread. */
public final class ReleaseUpdater {
    private static final String REPOSITORY = "davidhc4/seguridad-app-contrase-as";
    private static final String RELEASE_API = "https://api.github.com/repos/" + REPOSITORY + "/releases/latest";
    private static final String USER_AGENT = "Seguridad-Android-Updater";
    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int READ_TIMEOUT_MS = 30_000;
    private static final int MAX_METADATA_BYTES = 512 * 1024;
    private static final long MAX_APK_BYTES = 150L * 1024L * 1024L;
    private static final int MAX_REDIRECTS = 5;
    private static final Pattern RELEASE_TAG = Pattern.compile("^v(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)$");
    private static final Pattern INSTALLED_VERSION = Pattern.compile("^(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)(?:\\.(0|[1-9][0-9]*))?$");
    private static final Pattern SHA256 = Pattern.compile("^sha256:([0-9a-fA-F]{64})$");
    private static final Set<String> ASSET_HOSTS;

    static {
        Set<String> hosts = new HashSet<>();
        hosts.add("github.com");
        hosts.add("release-assets.githubusercontent.com");
        hosts.add("objects.githubusercontent.com");
        ASSET_HOSTS = Collections.unmodifiableSet(hosts);
    }

    private final Context context;
    private final PackageManager packageManager;

    public ReleaseUpdater(Context context) {
        if (context == null) throw new IllegalArgumentException("context is required");
        this.context = context.getApplicationContext();
        this.packageManager = this.context.getPackageManager();
    }

    /** A release whose metadata passed strict tag, asset-name, and digest validation. */
    public static final class Release {
        public final String versionName;
        public final String tag;
        public final String assetName;
        /** Parsed from the verified APK during download; -1 until then. */
        private final String digestHex;
        private final String assetUrl;
        private final long assetSize;
        private final long versionMajor, versionMinor, versionPatch;

        private Release(String versionName, String tag, String assetName, String digestHex,
                        String assetUrl, long assetSize, long major, long minor, long patch) {
            this.versionName = versionName;
            this.tag = tag;
            this.assetName = assetName;
            this.digestHex = digestHex;
            this.assetUrl = assetUrl;
            this.assetSize = assetSize;
            this.versionMajor = major;
            this.versionMinor = minor;
            this.versionPatch = patch;
        }
    }

    /** Returns the latest stable version only when its strict SemVer tag is newer than installed. */
    public Release checkForUpdate() throws IOException {
        HttpURLConnection connection = openFollowing(RELEASE_API, false);
        try {
            int status = connection.getResponseCode();
            if (status == HttpURLConnection.HTTP_NOT_FOUND) return null;
            if (status != HttpURLConnection.HTTP_OK) throw new IOException("Release service returned HTTP " + status);
            String json = new String(readBounded(connection.getInputStream(), MAX_METADATA_BYTES), java.nio.charset.StandardCharsets.UTF_8);
            JSONObject release = new JSONObject(json);
            if (release.optBoolean("draft", true) || release.optBoolean("prerelease", true)) return null;
            String tag = release.optString("tag_name", "");
            Version parsed = parseReleaseTag(tag);
            if (parsed == null) return null;
            Version installed = parseInstalledVersion(installedPackageInfo().versionName);
            if (installed == null) throw new IOException("Installed app version is not supported");
            if (parsed.compareTo(installed) <= 0) return null;

            String expectedName = "seguridad-" + tag + ".apk";
            JSONArray assets = release.optJSONArray("assets");
            if (assets == null) throw new IOException("Release has no APK assets");
            String digest = null;
            long assetSize = -1;
            for (int i = 0; i < assets.length(); i++) {
                JSONObject asset = assets.optJSONObject(i);
                if (asset != null && expectedName.equals(asset.optString("name", null))) {
                    if (digest != null) throw new IOException("Release has duplicate canonical APK assets");
                    Matcher matcher = SHA256.matcher(asset.optString("digest", ""));
                    if (!matcher.matches()) throw new IOException("Release APK has no valid SHA-256 digest");
                    digest = matcher.group(1).toLowerCase(Locale.ROOT);
                    assetSize = asset.optLong("size", -1);
                    if (assetSize <= 0 || assetSize > MAX_APK_BYTES) throw new IOException("Release APK size is invalid");
                }
            }
            if (digest == null) throw new IOException("Release does not contain its canonical APK asset");
            String encodedTag = encodePathSegment(tag);
            String encodedName = encodePathSegment(expectedName);
            String url = "https://github.com/" + REPOSITORY + "/releases/download/" + encodedTag + "/" + encodedName;
            return new Release(tag.substring(1), tag, expectedName, digest, url, assetSize,
                    parsed.major, parsed.minor, parsed.patch);
        } catch (org.json.JSONException e) {
            throw new IOException("Release metadata is invalid", e);
        } finally {
            connection.disconnect();
        }
    }

    /** Downloads to app-private cache and returns only the fully verified final APK file. */
    public File download(Release release) throws IOException {
        if (release == null) throw new IllegalArgumentException("release is required");
        Version current = parseInstalledVersion(installedPackageInfo().versionName);
        if (current == null || compare(release, current) <= 0) throw new IOException("Release is not newer than installed version");

        File updates = new File(context.getCacheDir(), "updates");
        if ((!updates.isDirectory() && !updates.mkdirs()) || !updates.isDirectory())
            throw new IOException("Could not create private update cache");
        File temp = File.createTempFile(".seguridad-update-", ".apk", updates);
        File finalFile = new File(updates, release.assetName);
        HttpURLConnection connection = null;
        try {
            connection = openFollowing(release.assetUrl, true);
            int status = connection.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK) throw new IOException("APK server returned HTTP " + status);
            long contentLength = connection.getContentLengthLong();
            if (contentLength > MAX_APK_BYTES || (contentLength >= 0 && contentLength != release.assetSize))
                throw new IOException("APK size does not match release metadata");
            MessageDigest sha = sha256();
            long bytes = 0;
            try (InputStream in = new BufferedInputStream(connection.getInputStream());
                 FileOutputStream out = new FileOutputStream(temp)) {
                byte[] buffer = new byte[32 * 1024];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    bytes += read;
                    if (bytes > MAX_APK_BYTES) throw new IOException("APK exceeds size limit");
                    sha.update(buffer, 0, read);
                    out.write(buffer, 0, read);
                }
                out.getFD().sync();
            }
            if (bytes == 0 || bytes != release.assetSize || (contentLength >= 0 && bytes != contentLength))
                throw new IOException("APK download was incomplete");
            if (!MessageDigest.isEqual(sha.digest(), fromHex(release.digestHex))) throw new IOException("APK digest does not match release metadata");

            PackageInfo archive = getArchivePackageInfo(temp);
            if (archive == null || !context.getPackageName().equals(archive.packageName))
                throw new IOException("APK package identifier does not match this app");
            if (!release.versionName.equals(archive.versionName)) throw new IOException("APK version name does not match release tag");
            long apkVersionCode = versionCode(archive);
            long installedCode = versionCode(installedPackageInfo());
            if (apkVersionCode <= installedCode) throw new IOException("APK version code is not newer than installed app");
            if (!sameInstalledSigner(archive)) throw new IOException("APK signer does not match installed app");

            Files.move(temp.toPath(), finalFile.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            return finalFile;
        } catch (SecurityException e) {
            throw new IOException("Downloaded APK failed identity verification", e);
        } finally {
            if (connection != null) connection.disconnect();
            if (temp.exists()) temp.delete();
        }
    }

    private HttpURLConnection openFollowing(String initialUrl, boolean asset) throws IOException {
        URL current = new URL(initialUrl);
        for (int redirects = 0; redirects <= MAX_REDIRECTS; redirects++) {
            if (!"https".equalsIgnoreCase(current.getProtocol())) throw new IOException("Refusing non-HTTPS update URL");
            if (current.getPort() != -1 && current.getPort() != 443) throw new IOException("Refusing nonstandard update port");
            if (current.getUserInfo() != null) throw new IOException("Refusing URL with user information");
            if (asset && !ASSET_HOSTS.contains(current.getHost().toLowerCase(Locale.ROOT)))
                throw new IOException("Refusing untrusted APK host");
            if (!asset && !"api.github.com".equalsIgnoreCase(current.getHost()))
                throw new IOException("Refusing untrusted release metadata host");
            HttpURLConnection c = (HttpURLConnection) current.openConnection();
            c.setConnectTimeout(CONNECT_TIMEOUT_MS);
            c.setReadTimeout(READ_TIMEOUT_MS);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent", USER_AGENT);
            if (!asset) c.setRequestProperty("Accept", "application/vnd.github+json");
            int status;
            try { status = c.getResponseCode(); }
            catch (IOException e) { c.disconnect(); throw e; }
            if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                String location = c.getHeaderField("Location");
                c.disconnect();
                if (location == null || redirects == MAX_REDIRECTS) throw new IOException("Too many or invalid update redirects");
                current = new URL(current, location);
                continue;
            }
            return c;
        }
        throw new IOException("Too many update redirects");
    }

    private byte[] readBounded(InputStream stream, int limit) throws IOException {
        try (InputStream in = stream; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192]; int read; int count = 0;
            while ((read = in.read(buffer)) != -1) {
                count += read;
                if (count > limit) throw new IOException("Release metadata exceeds size limit");
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        }
    }

    private PackageInfo installedPackageInfo() throws IOException {
        try {
            int flags = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
            return packageManager.getPackageInfo(context.getPackageName(), flags);
        } catch (PackageManager.NameNotFoundException e) { throw new IOException("Installed app package is unavailable", e); }
    }

    private PackageInfo getArchivePackageInfo(File apk) {
        int flags = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
        return packageManager.getPackageArchiveInfo(apk.getAbsolutePath(), flags);
    }

    private boolean sameInstalledSigner(PackageInfo candidate) throws IOException {
        PackageInfo installed = installedPackageInfo();
        Set<String> a = signerSet(candidate), b = signerSet(installed);
        return !a.isEmpty() && a.equals(b);
    }

    private static Set<String> signerSet(PackageInfo info) {
        Signature[] signatures;
        if (Build.VERSION.SDK_INT >= 28 && info.signingInfo != null) signatures = info.signingInfo.getApkContentsSigners();
        else signatures = info.signatures;
        if (signatures == null || signatures.length == 0) return Collections.emptySet();
        Set<String> result = new HashSet<>();
        try { for (Signature signature : signatures) result.add(toHex(sha256().digest(signature.toByteArray()))); }
        catch (RuntimeException e) { return Collections.emptySet(); }
        return result;
    }

    private static long versionCode(PackageInfo info) {
        return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
    }

    private static Version parseReleaseTag(String tag) {
        Matcher m = RELEASE_TAG.matcher(tag);
        if (!m.matches()) return null;
        try { return new Version(Long.parseLong(m.group(1)), Long.parseLong(m.group(2)), Long.parseLong(m.group(3))); }
        catch (NumberFormatException e) { return null; }
    }

    private static Version parseInstalledVersion(String name) {
        if (name == null) return null;
        Matcher m = INSTALLED_VERSION.matcher(name);
        if (!m.matches()) return null;
        try { return new Version(Long.parseLong(m.group(1)), Long.parseLong(m.group(2)), m.group(3) == null ? 0 : Long.parseLong(m.group(3))); }
        catch (NumberFormatException e) { return null; }
    }

    private static int compare(Release r, Version v) { return new Version(r.versionMajor, r.versionMinor, r.versionPatch).compareTo(v); }
    private static String encodePathSegment(String s) throws IOException {
        try { return java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20"); }
        catch (java.io.UnsupportedEncodingException e) { throw new IOException(e); }
    }
    private static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException("SHA-256 unavailable", e); }
    }
    private static String toHex(byte[] data) {
        StringBuilder out = new StringBuilder(data.length * 2);
        for (byte b : data) out.append(String.format(Locale.ROOT, "%02x", b & 255));
        return out.toString();
    }
    private static byte[] fromHex(String value) {
        byte[] result = new byte[value.length() / 2];
        for (int i = 0; i < result.length; i++) result[i] = (byte) Integer.parseInt(value.substring(i * 2, i * 2 + 2), 16);
        return result;
    }

    private static final class Version implements Comparable<Version> {
        final long major, minor, patch;
        Version(long major, long minor, long patch) { this.major=major; this.minor=minor; this.patch=patch; }
        @Override public int compareTo(Version o) {
            int c = Long.compare(major, o.major); if (c != 0) return c;
            c = Long.compare(minor, o.minor); return c != 0 ? c : Long.compare(patch, o.patch);
        }
    }
}
