package io.github.electroheavenvn.zaloxposed.hooks.functional;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.res.AssetManager;

import org.luckypray.dexkit.DexKitBridge;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import io.github.electroheavenvn.zaloxposed.hooks.BaseHook;
import io.github.electroheavenvn.zaloxposed.utilities.CustomFont;
import io.github.electroheavenvn.zaloxposed.utilities.Logger;
import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModuleInterface;

/**
 * Applies the ARM64 instruction fixes to the host app's native library before
 * that library is loaded.
 *
 * <p>Two library layouts are recognised: the older build documented by
 * {@code tools/patch_native_utils.py} and the 26.11.01 build described by the
 * reference patches. A profile is selected by its config-call instruction, then
 * every site is verified before any byte is written. The signer-failure site is
 * located by its instruction pattern instead of a fixed offset, so it works for
 * both layouts.</p>
 *
 * <p>Everything here is best-effort: unknown layouts, missing instructions and
 * unwritable files all fall back to loading the original library unchanged.</p>
 */
public class NativeLibraryPatchHook extends BaseHook
{
    private static final String LIB_NAME = "native_utils";
    private static final String FILE_NAME = "lib" + LIB_NAME + ".so";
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
    private File patchedFile;
    private boolean prepared;
    private boolean usable;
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
        try
        {
            install(System.class.getMethod("loadLibrary", String.class));
            install(System.class.getMethod("load", String.class));
            install(Runtime.class.getMethod("loadLibrary", String.class));
            install(Runtime.class.getMethod("load", String.class));
            Logger.i("Native library patch hook installed");
        }
        catch (Throwable t)
        {
            Logger.e("Cannot install native library patch hook: " + t.getMessage());
        }
    }

    private void install(Method method)
    {
        module.hook(method).intercept(chain ->
        {
            Object argument = chain.getArg(0);
            if (argument instanceof String value)
            {
                if (LIB_NAME.equals(value))
                    return redirectName(chain);
                if (value.endsWith(FILE_NAME))
                    return redirectPath(chain, value);
            }
            return chain.proceed();
        });
    }

    private Object redirectName(XposedInterface.Chain chain) throws Throwable
    {
        if (inPlace)
            return chain.proceed();
        File patched = prepare(null);
        if (inPlace || patched == null)
            return chain.proceed();
        try
        {
            System.load(patched.getAbsolutePath());
            return null;
        }
        catch (Throwable t)
        {
            Logger.e("Patched native library failed to load: " + t.getMessage());
            return chain.proceed();
        }
    }

    private Object redirectPath(XposedInterface.Chain chain, String path) throws Throwable
    {
        if (inPlace)
            return chain.proceed();
        File patched = prepare(path);
        if (inPlace || patched == null || patched.getAbsolutePath().equals(path))
            return chain.proceed();
        try
        {
            System.load(patched.getAbsolutePath());
            return null;
        }
        catch (Throwable t)
        {
            Logger.e("Patched native library failed to load: " + t.getMessage());
            return chain.proceed();
        }
    }

    /** Prepares the patched copy once. Returns null whenever the patch cannot be applied. */
    private synchronized File prepare(String knownPath)
    {
        if (prepared)
            return usable ? patchedFile : null;
        prepared = true;

        try
        {
            File source = null;
            if (knownPath != null && knownPath.endsWith(FILE_NAME))
            {
                File known = new File(knownPath);
                if (known.isFile())
                    source = known;
            }
            if (source == null)
            {
                for (File directory : candidateDirectories())
                {
                    File candidate = new File(directory, FILE_NAME);
                    if (candidate.isFile())
                    {
                        source = candidate;
                        break;
                    }
                }
            }
            if (source == null)
            {
                Logger.i("Native patch skipped: " + FILE_NAME + " not found");
                return null;
            }
            Logger.i("Native patch source: " + source.getAbsolutePath());

            byte[] original = read(source);
            String digest = sha256(original);
            if (!KNOWN_SHA256.equals(digest))
                Logger.i("Native patch: library hash is " + digest + ", matching by instruction pattern");

            byte[] patchedBytes = apply(original);
            if (patchedBytes == null)
                return null;

            // Best case: the extracted library is writable, so no load interception is needed.
            if (source.canWrite())
            {
                File temporary = new File(source.getParentFile(), FILE_NAME + ".zx-tmp");
                if (write(temporary, patchedBytes) && temporary.renameTo(source))
                {
                    patchedFile = source;
                    usable = true;
                    inPlace = true;
                    Logger.i("Native patch applied in place: " + source.getAbsolutePath());
                    return patchedFile;
                }
                temporary.delete();
            }

            // Otherwise keep a patched copy in app-owned storage and redirect loadLibrary to it.
            Context context = CustomFont.getAppContext();
            if (context == null)
            {
                Logger.i("Native patch skipped: no app context for the patched copy");
                return null;
            }
            File directory = new File(context.getFilesDir(), "zx-native");
            if (!directory.isDirectory() && !directory.mkdirs())
            {
                Logger.i("Native patch skipped: cannot create " + directory);
                return null;
            }
            File copy = new File(directory, FILE_NAME);
            if (!write(copy, patchedBytes))
            {
                Logger.i("Native patch skipped: cannot write " + copy);
                return null;
            }
            patchedFile = copy;
            usable = true;
            Logger.i("Native patch prepared: " + copy.getAbsolutePath());
            return patchedFile;
        }
        catch (Throwable t)
        {
            Logger.e("Native patch failed: " + t.getMessage());
            return null;
        }
    }

    /**
     * Zalo extracts its libraries to app_native_lib_v2 on some builds, so the
     * platform's nativeLibraryDir alone is not enough to find the target.
     */
    private List<File> candidateDirectories()
    {
        List<File> result = new ArrayList<>();
        if (applicationInfo != null)
        {
            if (applicationInfo.nativeLibraryDir != null)
                result.add(new File(applicationInfo.nativeLibraryDir));
            if (applicationInfo.dataDir != null)
                result.add(new File(applicationInfo.dataDir, "app_native_lib_v2"));
        }
        Context context = CustomFont.getAppContext();
        if (context != null)
        {
            String packageName = context.getPackageName();
            result.add(new File("/data/user/0/" + packageName + "/app_native_lib_v2"));
            result.add(new File("/data/data/" + packageName + "/app_native_lib_v2"));
        }
        return result;
    }

    /** Selects a profile, verifies all of its sites, then writes the three fixes. */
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

    /**
     * Locates the unique {@code mov w0, wzr} failure return that follows a signer
     * check, using the same instruction shape as the reference patches.
     */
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
