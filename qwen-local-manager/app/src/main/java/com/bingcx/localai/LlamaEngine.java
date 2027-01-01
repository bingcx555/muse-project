package com.bingcx.localai;

import android.content.Context;

/** Thin Java wrapper over the llama.cpp JNI bridge. All calls are blocking;
 *  call them from a background thread. */
public final class LlamaEngine {
    public interface TokenCallback { void onToken(byte[] utf8Piece); }

    private static boolean libLoaded = false;

    public static synchronized void init(Context ctx) {
        if (libLoaded) return;
        System.loadLibrary("localai_jni");
        nativeInit(ctx.getApplicationInfo().nativeLibraryDir);
        libLoaded = true;
    }

    private static native void nativeInit(String nativeLibDir);
    /** @return null on success, error message otherwise */
    public static native String nativeLoad(String path, int nCtx, int nThreads);
    public static native void nativeUnload();
    public static native void nativeStop();
    public static native boolean nativeIsLoaded();
    public static native String nativeInfo();
    /** @return formatted prompt, or null if the model has no usable template */
    public static native String nativeApplyTemplate(String[] roles, String[] contents);
    /** @return generated token count, or a negative error code */
    public static native int nativeGenerate(String prompt, int maxTokens, float temp,
                                            float topP, TokenCallback callback);
}
