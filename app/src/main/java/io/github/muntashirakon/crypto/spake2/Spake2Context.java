// SPDX-License-Identifier: MIT
package io.github.muntashirakon.crypto.spake2;

import javax.security.auth.Destroyable;

/** libadb-compatible binding to the Android BoringSSL SPAKE2 implementation. */
public final class Spake2Context implements Destroyable {
    static { System.loadLibrary("ocspake"); }
    public static final int MAX_MSG_SIZE = 32;
    public static final int MAX_KEY_SIZE = 64;
    private long context;
    private byte[] message;
    private boolean processed;

    public Spake2Context(Spake2Role role, byte[] myName, byte[] theirName) {
        if (role == null || myName == null || theirName == null || myName.length > 1024 || theirName.length > 1024) throw new IllegalArgumentException("Invalid SPAKE2 identity");
        context = nativeCreate(role.ordinal(), myName, theirName);
        if (context == 0) throw new IllegalStateException("SPAKE2 allocation failed");
    }
    public synchronized byte[] generateMessage(byte[] password) {
        if (context == 0 || message != null) throw new IllegalStateException("SPAKE2 state");
        if (password == null || password.length > 4096) throw new IllegalArgumentException("Invalid SPAKE2 password");
        message = nativeGenerate(context, password);
        if (message == null || message.length != MAX_MSG_SIZE) throw new IllegalStateException("SPAKE2 generation failed");
        return message.clone();
    }
    public synchronized byte[] processMessage(byte[] peer) {
        if (context == 0 || message == null || processed) throw new IllegalStateException("SPAKE2 state");
        if (peer == null || peer.length != MAX_MSG_SIZE) throw new IllegalArgumentException("Invalid SPAKE2 message");
        processed = true;
        byte[] key = nativeProcess(context, peer);
        if (key == null) throw new IllegalArgumentException("SPAKE2 exchange failed");
        return key;
    }
    public synchronized byte[] getMyMsg() { return message == null ? new byte[MAX_MSG_SIZE] : message.clone(); }
    public synchronized boolean isDestroyed() { return context == 0; }
    @Override public synchronized void destroy() {
        if (context != 0) { nativeDestroy(context); context = 0; }
        if (message != null) java.util.Arrays.fill(message, (byte)0);
    }
    private static native long nativeCreate(int role, byte[] mine, byte[] peer);
    private static native byte[] nativeGenerate(long context, byte[] password);
    private static native byte[] nativeProcess(long context, byte[] message);
    private static native void nativeDestroy(long context);
}
