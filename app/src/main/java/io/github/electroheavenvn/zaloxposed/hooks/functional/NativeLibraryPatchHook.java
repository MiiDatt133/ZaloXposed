package io.github.electroheavenvn.zaloxposed.hooks.functional;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.res.AssetManager;

import org.luckypray.dexkit.DexKitBridge;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import io.github.electroheavenvn.zaloxposed.hooks.BaseHook;
import io.github.electroheavenvn.zaloxposed.utilities.CustomFont;
import io.github.electroheavenvn.zaloxposed.utilities.Logger;
import io.github.libxposed.api.XposedModuleInterface;

/**
 * Patches the host app's ARM64 native library on disk before Zalo loads it.
 *
 * <p>The library file is modified directly, so no System.load/Runtime hook is
 * installed. Hooking those methods would route every library load - including
 * unrelated ones such as leveldb - through the module class loader and break
 * their JNI registration.</p>
 *
 * <p>Two library layouts are recognised: the older build documented by
 * {@code tools/patch_native_utils.py} and the 26.11.01 build described by the
 * reference patches. The signer-failure site is found by its instruction
 * pattern instead of a fixed offset, so it works for both layouts.</p>
 */
public class NativeLibraryPatchHook extends BaseHook
{
    private static final String FILE_NAME = "libnative_utils.so";
    private static final String KNOWN_SHA256 =
        "dd8f1601ebd5c34c18a8c5993e703916e51cf17ae9fa87caf0445c37283bbbeb";

    private static final int ARM64_NOP = 0xd503201f;
    private static final int MOV_W0_WZR = 0x2a1f03e0;
    private static final int MOV_W0_ONE = 0x52800020;
    private static final int ORIGINAL_INIT_BRANCH = 0x36000100;
    private static final int ORIGINAL_EXIT_CALL = 0xd63f0100;

    /** Config call is only verified, never patched: it identifies the library layout. */
    private static final Profile[] PROFILES =
    {
        new Profile("26.08.01", 0x28160, 0x940010a9, 0x2812c, 0x2c4ec, 0x2bc98),
        new Profile("26.11.01", 0x26998, 0x94001072, 0x26964, 0x2ac48, -1)
    };

    private ApplicationInfo applicationInfo;
    private boolean prepared;
    private boolean inPlace;

    private static final class Profile
    {
        final String name;
        final int configOffset;
        final int configCall;
        final int initOffset;
        final int exitOffset;
        final int signerOffset;

        Profile(String name, int configOffset, int configCall, int initOffset, int exitOffset, int signerOffset)
        {
            this.name = name;
            this.configOffset = configOffset;
            this.configCall = configCall;
            this.initOffset = initOffset;
            this.exitOffset = exitOffset;
            this.signerOffset = signerOffset;
        }
    }

    @Override
    public void Init(DexKitBridge bridge, XposedModuleInterface.PackageReadyParam param, AssetManager assetManager)
    {
        super.Init(bridge, param, assetManager);
        applicationInfo = param.getApplicationInfo();
    }

    @Override
    public void hook()
    {
        // Native libraries may still be extracted while hooks are installed.
        new Thread(() ->
        {
            for (int attempt = 0; attempt < 100; attempt++)
            {
                if (prepare() != null)
                    return;
                try
                {
                    Thread.sleep(100L);
                }
                catch (InterruptedException e)
                {
                    return;
                }
            }
        }, "zx-native-patch").start();
    }

    /** Finds the library and patches it in place. Returns null on any mismatch. */
    private synchronized File prepare()
    {
        if (prepared)
            return inPlace ? patchedSource : null;
        try
        {
            File source = findSource();
            if (source == null)
                return null; // not extracted yet, caller will retry
            prepared = true;

            byte[] original = read(source);
            String digest = sha256(original);
            if (!KNOWN_SHA256.equals(digest))
                Logger.i("Native patch: library hash is " + digest + ", matching by instruction pattern");

            byte[] patchedBytes = apply(original);
            if (patchedBytes == null)
                return null;

            if (!source.canWrite())
            {
                Logger.i("Native patch skipped: library file is read-only: " + source.getAbsolutePath());
                return null;
            }
            File temporary = new File(source.getParentFile(), FILE_NAME + ".zx-tmp");
            if (!write(temporary, patchedBytes) || !temporary.renameTo(source))
            {
                temporary.delete();
                Logger.i("Native patch skipped: cannot replace " + source.getAbsolutePath());
                return null;
            }
            patchedSource = source;
            inPlace = true;
            Logger.i("Native patch applied in place: " + source.getAbsolutePath());
            return patchedSource;
        }
        catch (Throwable t)
        {
            prepared = true;
            Logger.e("Native patch failed: " + t.getMessage());
            return null;
        }
    }

    private File patchedSource;

    /** Zalo uses app_native_lib_v2 on some builds, not just nativeLibraryDir. */
    private File findSource()
    {
        List<File> directories = new ArrayList<>();
        if (applicationInfo != null)
        {
            if (applicationInfo.nativeLibraryDir != null)
                directories.add(new File(applicationInfo.nativeLibraryDir));
            if (applicationInfo.dataDir != null)
                directories.add(new File(applicationInfo.dataDir, "app_native_lib_v2"));
        }
        Context context = CustomFont.getAppContext();
        if (context != null)
        {
            String packageName = context.getPackageName();
            directories.add(new File("/data/user/0/" + packageName + "/app_native_lib_v2"));
            directories.add(new File("/data/data/" + packageName + "/app_native_lib_v2"));
        }
        for (File directory : directories)
        {
            File candidate = new File(directory, FILE_NAME);
            if (candidate.isFile())
                return candidate;
        }
        return null;
    }

    /** Selects a profile, verifies its sites, then prepares the three fixes. */
    private static byte[] apply(byte[] data)
    {
        if (!isArm64Elf(data))
        {
            Logger.i("Native patch skipped: not an ARM64 ELF library");
            return null;
        }
        for (Profile profile : PROFILES)
        {
            if (!matches(data, profile.configOffset, profile.configCall))
                continue;
            if (!matches(data, profile.initOffset, ORIGINAL_INIT_BRANCH)
                || !matches(data, profile.exitOffset, ORIGINAL_EXIT_CALL))
            {
                Logger.i("Native patch skipped: instruction layout of " + profile.name + " changed");
                return null;
            }
            int signer = findSignerFailureOffset(data);
            if (signer < 0 && profile.signerOffset >= 0
                && matches(data, profile.signerOffset, MOV_W0_WZR))
                signer = profile.signerOffset;
            if (signer < 0)
                return null;

            byte[] result = data.clone();
            writeU32(result, profile.initOffset, ARM64_NOP);
            writeU32(result, profile.exitOffset, ARM64_NOP);
            writeU32(result, signer, MOV_W0_ONE);
            Logger.i("Native patch " + profile.name + ": init 0x" + hexOffset(profile.initOffset)
                + ", exit 0x" + hexOffset(profile.exitOffset)
                + ", signer 0x" + hexOffset(signer));
            return result;
        }
        Logger.i("Native patch skipped: unknown library layout");
        return null;
    }

    private static boolean matches(byte[] data, int offset, int expected)
    {
        return offset >= 0 && offset + 4 <= data.length && readU32(data, offset) == expected;
    }

    private static boolean isArm64Elf(byte[] data)
    {
        if (data.length < 0x40)
            return false;
        return (data[0] & 0xff) == 0x7f && data[1] == 'E' && data[2] == 'L' && data[3] == 'F'
            && (data[4] & 0xff) == 2 && (data[5] & 0xff) == 1
            && (data[18] & 0xff) == 0xb7;
    }

    private static int findSignerFailureOffset(byte[] data)
    {
        List<Integer> matches = new ArrayList<>();
        for (int offset = 0; offset <= data.length - 16; offset += 4)
        {
            int call = readU32(data, offset);
            int checkResult = readU32(data, offset + 4);
            int failureReturn = readU32(data, offset + 8);
            int exit = readU32(data, offset + 12);
            long checkTarget = branchTarget(offset + 4, checkResult >>> 5, 19);
            long exitTarget = branchTarget(offset + 12, exit, 26);

            if ((call & 0xfc000000) == 0x94000000
                && (checkResult & 0xff00001f) == 0x34000000
                && failureReturn == MOV_W0_WZR
                && (exit & 0xfc000000) == 0x14000000
                && checkTarget == offset + 16
                && exitTarget > offset + 12
                && exitTarget < data.length
                && (exitTarget & 3) == 0)
                matches.add(offset + 8);
        }
        if (matches.size() != 1)
        {
            Logger.i("Native patch skipped: found " + matches.size() + " signer failure sites");
            return -1;
        }
        return matches.get(0);
    }

    private static long branchTarget(int offset, int instruction, int immediateBits)
    {
        int immediate = instruction & ((1 << immediateBits) - 1);
        int shift = 32 - immediateBits;
        int signed = (immediate << shift) >> shift;
        return (long)offset + ((long)signed << 2);
    }

    private static int readU32(byte[] data, int offset)
    {
        return (data[offset] & 0xff)
            | ((data[offset + 1] & 0xff) << 8)
            | ((data[offset + 2] & 0xff) << 16)
            | ((data[offset + 3] & 0xff) << 24);
    }

    private static void writeU32(byte[] data, int offset, int value)
    {
        data[offset] = (byte)value;
        data[offset + 1] = (byte)(value >>> 8);
        data[offset + 2] = (byte)(value >>> 16);
        data[offset + 3] = (byte)(value >>> 24);
    }

    private static byte[] read(File file) throws Exception
    {
        try (InputStream input = new java.io.FileInputStream(file))
        {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[16384];
            int count;
            while ((count = input.read(buffer)) != -1)
                output.write(buffer, 0, count);
            return output.toByteArray();
        }
    }

    private static boolean write(File file, byte[] bytes)
    {
        try
        {
            try (FileOutputStream output = new FileOutputStream(file, false))
            {
                output.write(bytes);
            }
            return true;
        }
        catch (Throwable t)
        {
            return false;
        }
    }

    private static String sha256(byte[] bytes) throws Exception
    {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
        StringBuilder builder = new StringBuilder(digest.length * 2);
        for (byte value : digest)
            builder.append(String.format(Locale.ROOT, "%02x", value));
        return builder.toString();
    }

    private static String hexOffset(int value)
    {
        return Integer.toHexString(value);
    }
}
