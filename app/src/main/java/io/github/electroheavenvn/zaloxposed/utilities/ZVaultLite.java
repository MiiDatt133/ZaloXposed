package io.github.electroheavenvn.zaloxposed.utilities;

import android.content.Context;
import android.util.Base64;

import org.json.JSONObject;

import java.io.File;
import java.io.FileWriter;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * ZVault Lite - LOCAL-ONLY encrypted key/value store.
 *
 * <p>This is the runtime-feasible subset of the Nezumi ZVault patch: a 256-bit AES key kept
 * in the app-private files directory and records encrypted with AES/GCM/NoPadding (random
 * 12-byte IV, 128-bit tag). There is deliberately <b>no S3 upload, no Argon2id KDF, no remote
 * sync and no backup service</b> - those parts need build-time native code / network
 * infrastructure and are not ported here.</p>
 *
 * <p>Default OFF, fail-open: when disabled or when crypto/storage is unavailable every read
 * returns {@code null} and every write returns {@code false}, with a {@link Logger#e} entry.</p>
 */
public final class ZVaultLite
{
    private ZVaultLite() { }

    private static final String MASTER_KEY = "khoa_du_nhat";
    private static final String KEY = "enable_zvault_lite";
    private static final String KEY_FILE = "vault.key";
    private static final String STORE_FILE = "vault.json";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private static final Object LOCK = new Object();
    private static volatile SecretKey cachedKey;

    public static boolean enabled()
    {
        try
        {
            return Boolean.TRUE.equals(Config.get(KEY, false));
        }
        catch (Throwable t)
        {
            Logger.e(t);
            return false;
        }
    }

    /** Stores one UTF-8 value encrypted with a fresh IV. */
    public static boolean put(String key, String value)
    {
        try
        {
            if (!enabled() || key == null || value == null)
                return false;
            synchronized (LOCK)
            {
                JSONObject store = readStore();
                byte[] iv = new byte[IV_BYTES];
                new SecureRandom().nextBytes(iv);
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.ENCRYPT_MODE, key(), new GCMParameterSpec(TAG_BITS, iv));
                byte[] secret = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
                byte[] packed = new byte[iv.length + secret.length];
                System.arraycopy(iv, 0, packed, 0, iv.length);
                System.arraycopy(secret, 0, packed, iv.length, secret.length);
                store.put(key, Base64.encodeToString(packed, Base64.NO_WRAP));
                return writeStore(store);
            }
        }
        catch (Throwable t)
        {
            Logger.e(t);
            return false;
        }
    }

    /** Reads and decrypts one value, or {@code null} when absent/unavailable. */
    public static String get(String key)
    {
        try
        {
            if (!enabled() || key == null)
                return null;
            synchronized (LOCK)
            {
                String encoded = readStore().optString(key, null);
                if (encoded == null)
                    return null;
                byte[] packed = Base64.decode(encoded, Base64.NO_WRAP);
                if (packed.length <= IV_BYTES)
                    return null;
                byte[] iv = new byte[IV_BYTES];
                byte[] secret = new byte[packed.length - IV_BYTES];
                System.arraycopy(packed, 0, iv, 0, IV_BYTES);
                System.arraycopy(packed, IV_BYTES, secret, 0, secret.length);
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(TAG_BITS, iv));
                return new String(cipher.doFinal(secret), StandardCharsets.UTF_8);
            }
        }
        catch (Throwable t)
        {
            Logger.e(t);
            return null;
        }
    }

    public static boolean remove(String key)
    {
        try
        {
            if (!enabled() || key == null)
                return false;
            synchronized (LOCK)
            {
                JSONObject store = readStore();
                if (!store.has(key))
                    return true;
                store.remove(key);
                return writeStore(store);
            }
        }
        catch (Throwable t)
        {
            Logger.e(t);
            return false;
        }
    }

    public static List<String> list()
    {
        List<String> result = new ArrayList<>();
        try
        {
            if (!enabled())
                return result;
            synchronized (LOCK)
            {
                Iterator<String> keys = readStore().keys();
                while (keys.hasNext())
                    result.add(keys.next());
            }
        }
        catch (Throwable t)
        {
            Logger.e(t);
        }
        return result;
    }

    public static boolean clear()
    {
        try
        {
            if (!enabled())
                return false;
            synchronized (LOCK)
            {
                return writeStore(new JSONObject());
            }
        }
        catch (Throwable t)
        {
            Logger.e(t);
            return false;
        }
    }

    private static File baseDir()
    {
        File dir;
        try
        {
            Context context = HookUtils.currentApplication();
            dir = context != null
                ? new File(context.getFilesDir(), "ZaloXposed/vault")
                : new File(Utils.GetZaloXposedDir(), "vault");
        }
        catch (Throwable t)
        {
            Logger.e(t);
            dir = new File(Utils.GetZaloXposedDir(), "vault");
        }
        if (!dir.exists())
            dir.mkdirs();
        return dir;
    }

    private static SecretKey key() throws Exception
    {
        SecretKey result = cachedKey;
        if (result != null)
            return result;
        File file = new File(baseDir(), KEY_FILE);
        byte[] raw;
        if (file.exists())
        {
            raw = readBytes(file);
        }
        else
        {
            KeyGenerator generator = KeyGenerator.getInstance("AES");
            generator.init(256);
            raw = generator.generateKey().getEncoded();
            writeBytes(file, raw);
        }
        result = new SecretKeySpec(raw, "AES");
        cachedKey = result;
        return result;
    }

    private static JSONObject readStore()
    {
        try
        {
            File file = new File(baseDir(), STORE_FILE);
            if (!file.exists())
                return new JSONObject();
            return new JSONObject(new String(readBytes(file), StandardCharsets.UTF_8));
        }
        catch (Throwable t)
        {
            Logger.e(t);
            return new JSONObject();
        }
    }

    @SuppressWarnings("ResultOfMethodCallIgnored")
    private static boolean writeStore(JSONObject store)
    {
        try
        {
            File dir = baseDir();
            if (!dir.exists() && !dir.mkdirs())
                return false;
            File file = new File(dir, STORE_FILE);
            try (FileWriter fw = new FileWriter(file, false))
            {
                fw.write(store.toString());
            }
            return true;
        }
        catch (Throwable t)
        {
            Logger.e(t);
            return false;
        }
    }

    @SuppressWarnings("ResultOfMethodCallIgnored")
    private static void writeBytes(File file, byte[] bytes) throws Exception
    {
        File parent = file.getParentFile();
        if (parent != null && !parent.exists())
            parent.mkdirs();
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(file, false))
        {
            out.write(bytes);
        }
    }

    private static byte[] readBytes(File file) throws Exception
    {
        try (java.io.FileInputStream in = new java.io.FileInputStream(file))
        {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = in.read(buffer)) != -1)
                out.write(buffer, 0, read);
            return out.toByteArray();
        }
    }
}
