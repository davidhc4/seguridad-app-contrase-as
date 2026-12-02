package com.davidhc4.seguridad;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.graphics.drawable.Drawable;
import android.os.Build;

import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Offline brand/service catalog. Brand marks are public-domain-tagged Commons resources. */
public final class BrandCatalog {
    public static final String CATEGORY_EMAIL = "email";
    public static final String CATEGORY_SOCIAL = "social";
    public static final String CATEGORY_ACCOUNT = "account";

    public static final class Item {
        public final String id;
        public final String name;
        /** First suggested web origin; a suggestion only, never overwrite a signed autofill origin. */
        public final String origin;
        public final String iconKey;
        public final String category;
        public final List<String> suggestedOrigins;
        public final List<String> packageNames;
        public final int logoDrawableRes;
        public final int drawableRes;

        private Item(String id, String name, String category, int logoDrawableRes, int drawableRes,
                     String[] origins, String[] packages) {
            this.id = id;
            this.name = name;
            this.category = category;
            this.iconKey = id;
            this.logoDrawableRes = logoDrawableRes;
            this.drawableRes = drawableRes;
            this.suggestedOrigins = Collections.unmodifiableList(Arrays.asList(origins.clone()));
            this.origin = origins.length == 0 ? "" : origins[0];
            this.packageNames = Collections.unmodifiableList(Arrays.asList(packages.clone()));
        }

        public Drawable drawable(Context context, int tint) {
            Drawable d = context.getDrawable(logoDrawableRes == 0 ? drawableRes : logoDrawableRes);
            if (d != null && logoDrawableRes == 0) d.setTint(tint);
            return d;
        }

        public Drawable genericDrawable(Context context, int tint) {
            Drawable d = context.getDrawable(drawableRes);
            if (d != null) d.setTint(tint);
            return d;
        }
    }

    private static final List<Item> ITEMS = Collections.unmodifiableList(Arrays.asList(
            item("gmail", "Gmail", CATEGORY_EMAIL, R.drawable.gmail, R.drawable.brand_generic_mail,
                    new String[]{"https://mail.google.com", "https://accounts.google.com", "https://gmail.com"},
                    new String[]{"com.google.android.gm"}),
            item("outlook", "Outlook", CATEGORY_EMAIL, R.drawable.outlook, R.drawable.brand_generic_mail,
                    new String[]{"https://outlook.live.com", "https://outlook.office.com", "https://outlook.com", "https://login.live.com"},
                    new String[]{"com.microsoft.office.outlook"}),
            item("yahoo_mail", "Yahoo Mail", CATEGORY_EMAIL, R.drawable.yahoo_mail, R.drawable.brand_generic_mail,
                    new String[]{"https://mail.yahoo.com", "https://login.yahoo.com"},
                    new String[]{"com.yahoo.mobile.client.android.mail"}),
            item("proton_mail", "Proton Mail", CATEGORY_EMAIL, R.drawable.proton_mail, R.drawable.brand_generic_secure_mail,
                    new String[]{"https://mail.proton.me", "https://account.proton.me", "https://proton.me"},
                    new String[]{"ch.protonmail.android"}),
            item("instagram", "Instagram", CATEGORY_SOCIAL, R.drawable.instagram, R.drawable.brand_generic_camera,
                    new String[]{"https://instagram.com"}, new String[]{"com.instagram.android"}),
            item("tiktok", "TikTok", CATEGORY_SOCIAL, R.drawable.tiktok, R.drawable.brand_generic_music,
                    new String[]{"https://tiktok.com"}, new String[]{"com.zhiliaoapp.musically"}),
            item("facebook", "Facebook", CATEGORY_SOCIAL, R.drawable.facebook, R.drawable.brand_generic_people,
                    new String[]{"https://facebook.com"}, new String[]{"com.facebook.katana"}),
            item("discord", "Discord", CATEGORY_SOCIAL, R.drawable.discord, R.drawable.brand_generic_chat,
                    new String[]{"https://discord.com"}, new String[]{"com.discord"}),
            item("microsoft", "Microsoft", CATEGORY_ACCOUNT, R.drawable.microsoft, R.drawable.brand_generic_window,
                    new String[]{"https://account.microsoft.com", "https://login.microsoftonline.com", "https://microsoft.com"},
                    new String[]{"com.microsoft.office.officehubrow", "com.microsoft.office.officehub"}),
            item("apple", "Apple", CATEGORY_ACCOUNT, R.drawable.apple, R.drawable.brand_generic_device,
                    new String[]{"https://account.apple.com", "https://appleid.apple.com"},
                    new String[]{"com.apple.android.music"})
    ));

    private static final List<Item> GENERIC_ITEMS = Collections.unmodifiableList(Arrays.asList(
            item("generic", "Otra clave", CATEGORY_ACCOUNT, 0, R.drawable.brand_generic_device, new String[0], new String[0]),
            item("generic_email", "Otro correo", CATEGORY_EMAIL, 0, R.drawable.brand_generic_mail, new String[0], new String[0]),
            item("generic_social", "Otra red", CATEGORY_SOCIAL, 0, R.drawable.brand_generic_people, new String[0], new String[0]),
            item("generic_account", "Otra cuenta", CATEGORY_ACCOUNT, 0, R.drawable.brand_generic_device, new String[0], new String[0])
    ));

    private BrandCatalog() {}

    public static List<Item> all() { return ITEMS; }

    public static Item byId(String id) {
        if (id == null) return null;
        for (Item item : ITEMS) if (item.id.equals(id)) return item;
        for (Item item : GENERIC_ITEMS) if (item.id.equals(id)) return item;
        return null;
    }

    /** Exact HTTPS host match only; no suffix/subdomain matching and no username inference. */
    public static Item matchWebOrigin(String origin) {
        String host = exactHttpsHost(origin);
        if (host == null) return null;
        for (Item item : ITEMS) for (String suggestion : item.suggestedOrigins) {
            if (host.equals(exactHttpsHost(suggestion))) return item;
        }
        return null;
    }

    /** Returns a native brand only when origin contains an approved package and matching signer. */
    public static Item matchOrigin(Context context, String origin) {
        Item web = matchWebOrigin(origin);
        if (web != null) return web;
        NativeOrigin nativeOrigin = parseNativeOrigin(origin);
        if (nativeOrigin == null || !hasCurrentSigner(context, nativeOrigin.packageName, nativeOrigin.signerSha256)) return null;
        for (Item item : ITEMS) if (item.packageNames.contains(nativeOrigin.packageName)) return item;
        return null;
    }

    /** Uses the installed app icon only after package and signer match the saved origin. */
    public static Drawable iconFor(Context context, String origin, String fallbackIconKey, int tint) {
        Item explicit = byId(fallbackIconKey);
        if (explicit != null) return explicit.drawable(context, tint);
        Item matched = matchOrigin(context, origin);
        if (matched != null) {
            NativeOrigin nativeOrigin = parseNativeOrigin(origin);
            if (nativeOrigin != null) {
                try { return context.getPackageManager().getApplicationIcon(nativeOrigin.packageName); }
                catch (PackageManager.NameNotFoundException ignored) { /* use bundled generic symbol */ }
            }
            return matched.drawable(context, tint);
        }
        NativeOrigin nativeOrigin = parseNativeOrigin(origin);
        if (nativeOrigin != null && hasCurrentSigner(context, nativeOrigin.packageName, nativeOrigin.signerSha256)) {
            try { return context.getPackageManager().getApplicationIcon(nativeOrigin.packageName); }
            catch (PackageManager.NameNotFoundException ignored) { /* use generic symbol */ }
        }
        return GENERIC_ITEMS.get(0).genericDrawable(context, tint);
    }

    public static boolean isKnownNativeOrigin(Context context, String origin) {
        NativeOrigin parsed = parseNativeOrigin(origin);
        if (parsed == null || !hasCurrentSigner(context, parsed.packageName, parsed.signerSha256)) return false;
        for (Item item : ITEMS) if (item.packageNames.contains(parsed.packageName)) return true;
        return false;
    }

    private static Item item(String id, String name, String category, int logoDrawableRes, int drawableRes,
                             String[] origins, String[] packages) {
        return new Item(id, name, category, logoDrawableRes, drawableRes, origins, packages);
    }

    private static String exactHttpsHost(String value) {
        if (value == null || value.isEmpty()) return null;
        try {
            URI uri = URI.create(value);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                    || uri.getRawUserInfo() != null || uri.getPort() != -1
                    || (uri.getRawPath() != null && !uri.getRawPath().isEmpty() && !"/".equals(uri.getRawPath()))
                    || uri.getRawQuery() != null || uri.getRawFragment() != null) return null;
            return uri.getHost().toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException e) { return null; }
    }

    private static NativeOrigin parseNativeOrigin(String origin) {
        if (origin == null || !origin.startsWith("androidapp://")) return null;
        String authority = origin.substring("androidapp://".length());
        int at = authority.lastIndexOf('@');
        if (at <= 0 || at == authority.length() - 1) return null;
        String pkg = authority.substring(0, at);
        String hash = authority.substring(at + 1);
        if (!pkg.matches("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+") || !hash.matches("[0-9a-fA-F]{64}")) return null;
        return new NativeOrigin(pkg, hash.toLowerCase(Locale.ROOT));
    }

    private static boolean hasCurrentSigner(Context context, String packageName, String expectedHash) {
        if (context == null) return false;
        try {
            PackageManager pm = context.getPackageManager();
            int flags = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
            PackageInfo info = pm.getPackageInfo(packageName, flags);
            Signature[] signatures = Build.VERSION.SDK_INT >= 28 && info.signingInfo != null
                    ? info.signingInfo.getApkContentsSigners() : info.signatures;
            if (signatures == null || signatures.length != 1) return false;
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(signatures[0].toByteArray());
            StringBuilder hex = new StringBuilder(64);
            for (byte b : digest) hex.append(String.format(Locale.ROOT, "%02x", b & 0xff));
            return MessageDigest.isEqual(hex.toString().getBytes(java.nio.charset.StandardCharsets.US_ASCII),
                    expectedHash.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        } catch (PackageManager.NameNotFoundException | NoSuchAlgorithmException e) { return false; }
    }

    private static final class NativeOrigin {
        final String packageName, signerSha256;
        NativeOrigin(String packageName, String signerSha256) { this.packageName=packageName; this.signerSha256=signerSha256; }
    }
}
