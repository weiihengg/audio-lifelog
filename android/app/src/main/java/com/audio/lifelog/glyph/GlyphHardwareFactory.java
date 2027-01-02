package com.audio.lifelog.glyph;

import android.content.Context;
import android.os.Build;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Locale;

/**
 * Safe runtime factory for {@link GlyphHardwareSink}. Never directly references
 * {@code com.nothing.ketchum.*} so builds and CI succeed cleanly without the proprietary AAR,
 * and Pixel/Samsung devices experience zero startup overhead or crashes.
 */
public final class GlyphHardwareFactory {
    private static final String TAG = "GlyphHardwareFactory";
    private static final String MANAGER_CLASS = "com.nothing.ketchum.GlyphMatrixManager";
    private static final String CALLBACK_CLASS = "com.nothing.ketchum.GlyphMatrixManager$Callback";
    private static final String COMMON_CLASS = "com.nothing.ketchum.Common";
    private static final String GLYPH_CONSTANTS_CLASS = "com.nothing.ketchum.Glyph";
    private static final String FALLBACK_DEVICE_PHONE_3 = "23112";
    private static final String FALLBACK_DEVICE_PHONE_4A_PRO = "25111p";

    private GlyphHardwareFactory() {
    }

    public static boolean isNothingDevice() {
        String manufacturer = Build.MANUFACTURER;
        return manufacturer != null && manufacturer.toLowerCase(Locale.ROOT).contains("nothing");
    }

    public static boolean isSdkPresent() {
        try {
            Class.forName(MANAGER_CLASS, false, GlyphHardwareFactory.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException ignored) {
            return false;
        }
    }

    static int resolveMatrixSizeFromSdk(Class<?> commonClass) {
        if (commonClass == null) {
            return -1;
        }
        try {
            Method getLength = commonClass.getMethod("getDeviceMatrixLength");
            Object val = getLength.invoke(null);
            if (val instanceof Number) {
                int len = ((Number) val).intValue();
                if (len == GlyphMatrixRenderer.SIZE_PHONE_3
                        || len == GlyphMatrixRenderer.SIZE_PHONE_4A_PRO) {
                    return len;
                }
            }
        } catch (ReflectiveOperationException | SecurityException ignored) {
            // Fall through to Build.MODEL check when Common.getDeviceMatrixLength() is unavailable.
        }
        return -1;
    }

    static int resolveMatrixSize(String model) {
        String normalized = model == null ? "" : model.toLowerCase(Locale.ROOT);
        // Phone (3) ships the 25x25 matrix; Phone (4a) Pro ships 13x13 (137 LEDs).
        if (normalized.contains("phone (3)") || normalized.contains("a024")) {
            return GlyphMatrixRenderer.SIZE_PHONE_3;
        }
        if (normalized.contains("phone (4a) pro") || normalized.contains("25111p")) {
            return GlyphMatrixRenderer.SIZE_PHONE_4A_PRO;
        }
        return -1;
    }

    static String resolveDeviceId(int matrixSize) {
        boolean isPhone3 = matrixSize == GlyphMatrixRenderer.SIZE_PHONE_3;
        String fieldName = isPhone3 ? "DEVICE_23112" : "DEVICE_25111p";
        String fallback = isPhone3 ? FALLBACK_DEVICE_PHONE_3 : FALLBACK_DEVICE_PHONE_4A_PRO;
        try {
            Class<?> glyphCls = Class.forName(
                    GLYPH_CONSTANTS_CLASS, false, GlyphHardwareFactory.class.getClassLoader());
            Field field = glyphCls.getField(fieldName);
            Object val = field.get(null);
            if (val != null) {
                return String.valueOf(val);
            }
        } catch (ReflectiveOperationException | SecurityException ignored) {
            // Fall back to documented device identifier when the proprietary AAR is absent.
        }
        return fallback;
    }

    public static GlyphHardwareSink create(Context context) {
        if (context == null || !isNothingDevice() || !isSdkPresent()) {
            return NoOpGlyphHardwareSink.INSTANCE;
        }
        try {
            Class<?> cls = Class.forName(MANAGER_CLASS);
            Class<?> callbackCls = Class.forName(CALLBACK_CLASS);
            Method getInstance = cls.getMethod("getInstance", Context.class);
            Object manager = getInstance.invoke(null, context.getApplicationContext());
            if (manager == null) {
                Log.w(TAG, "GlyphMatrixManager.getInstance returned null; falling back to NoOp");
                return NoOpGlyphHardwareSink.INSTANCE;
            }
            int size = -1;
            try {
                Class<?> commonCls = Class.forName(
                        COMMON_CLASS, false, GlyphHardwareFactory.class.getClassLoader());
                size = resolveMatrixSizeFromSdk(commonCls);
            } catch (ClassNotFoundException ignored) {
                // Fall back to model check if Common class is absent.
            }
            if (size == -1) {
                size = resolveMatrixSize(Build.MODEL);
            }
            if (size != GlyphMatrixRenderer.SIZE_PHONE_3
                    && size != GlyphMatrixRenderer.SIZE_PHONE_4A_PRO) {
                Log.w(TAG, "Unsupported or unrecognized Nothing Glyph Matrix device ("
                        + Build.MODEL + "); falling back to NoOp");
                return NoOpGlyphHardwareSink.INSTANCE;
            }
            String deviceId = resolveDeviceId(size);
            return createReflectiveSink(manager, deviceId, size, callbackCls);
        } catch (ReflectiveOperationException | SecurityException err) {
            Log.w(TAG, "Failed to initialize GlyphMatrixManager; falling back to NoOp", err);
            return NoOpGlyphHardwareSink.INSTANCE;
        }
    }

    /**
     * Package-private seam allowing unit tests to exercise the full GDK lifecycle handshake
     * ({@code init} → {@code onServiceConnected} → {@code register} → frame flush →
     * {@code onServiceDisconnected} → {@code turnOff}/{@code unInit}) without the proprietary AAR.
     */
    static GlyphHardwareSink createReflectiveSink(
            Object manager, String deviceId, int matrixSize, Class<?> callbackInterface)
            throws ReflectiveOperationException {
        return new ReflectiveGlyphHardwareSink(manager, deviceId, matrixSize, callbackInterface);
    }

    /**
     * Reflective adapter implementing the official Nothing GDK lifecycle:
     * buffers frames while disconnected, registers only inside {@code onServiceConnected},
     * prefers {@code setAppMatrixFrame(int[])} over {@code setMatrixFrame(int[])},
     * and cleans up via {@code turnOff()} + {@code unInit()}.
     */
    private static final class ReflectiveGlyphHardwareSink implements GlyphHardwareSink {
        private final Object lock = new Object();
        private final Object manager;
        private final String deviceId;
        private final int size;
        private final Method register;
        private final Method setFrame;
        private final Method turnOff;
        private final Method closeAppMatrix;
        private final Method unInit;

        private boolean connected;
        private boolean closed;
        private boolean pendingClear;
        private int[] pendingFrame;

        private ReflectiveGlyphHardwareSink(
                Object manager, String deviceId, int size, Class<?> callbackInterface)
                throws ReflectiveOperationException {
            this.manager = manager;
            this.deviceId = deviceId;
            this.size = size;
            Class<?> cls = manager.getClass();
            Method init = cls.getMethod("init", callbackInterface);
            this.register = findOptionalMethod(cls, "register", String.class);
            Method appFrame = findOptionalMethod(cls, "setAppMatrixFrame", int[].class);
            this.setFrame = appFrame != null ? appFrame : cls.getMethod("setMatrixFrame", int[].class);
            this.turnOff = findOptionalMethod(cls, "turnOff");
            this.closeAppMatrix = findOptionalMethod(cls, "closeAppMatrix");
            this.unInit = findOptionalMethod(cls, "unInit");

            Object callbackProxy = Proxy.newProxyInstance(
                    callbackInterface.getClassLoader(),
                    new Class<?>[]{callbackInterface},
                    (proxy, method, args) -> {
                        if (method.getDeclaringClass() == Object.class) {
                            String objMethod = method.getName();
                            if ("equals".equals(objMethod)) {
                                return args != null && args.length == 1 && proxy == args[0];
                            }
                            if ("hashCode".equals(objMethod)) {
                                return System.identityHashCode(proxy);
                            }
                            if ("toString".equals(objMethod)) {
                                return "GlyphMatrixCallbackProxy@"
                                        + Integer.toHexString(System.identityHashCode(proxy));
                            }
                        }
                        String name = method.getName();
                        if ("onServiceConnected".equals(name)) {
                            handleConnected();
                        } else if ("onServiceDisconnected".equals(name)) {
                            handleDisconnected();
                        }
                        return null;
                    });
            init.invoke(manager, callbackProxy);
        }

        private static Method findOptionalMethod(Class<?> cls, String name, Class<?>... params) {
            try {
                return cls.getMethod(name, params);
            } catch (NoSuchMethodException ignored) {
                return null;
            }
        }

        private void handleConnected() {
            synchronized (lock) {
                if (closed) {
                    return;
                }
                if (register != null) {
                    try {
                        register.invoke(manager, deviceId);
                    } catch (ReflectiveOperationException | SecurityException err) {
                        Log.w(TAG, "Failed to register Glyph device " + deviceId, err);
                        return;
                    }
                }
                connected = true;
                if (pendingClear) {
                    pendingClear = false;
                    pendingFrame = null;
                    invokeTurnOffLocked();
                    return;
                }
                int[] toFlush = pendingFrame;
                pendingFrame = null;
                if (toFlush != null) {
                    invokeSetFrame(toFlush);
                }
            }
        }

        private void handleDisconnected() {
            synchronized (lock) {
                connected = false;
            }
        }

        private static void safeWarn(String message) {
            try {
                Log.w(TAG, message);
            } catch (RuntimeException ignored) {
                // Unit tests run on pure JVM where android.util.Log is unmocked.
            }
        }

        private void invokeTurnOffLocked() {
            if (turnOff != null) {
                try {
                    turnOff.invoke(manager);
                    return;
                } catch (ReflectiveOperationException | SecurityException err) {
                    Log.w(TAG, "Failed to turn off Glyph matrix; sending zero frame", err);
                }
            }
            invokeSetFrame(new int[size * size]);
        }

        private void invokeSetFrame(int[] frame) {
            try {
                setFrame.invoke(manager, (Object) frame);
            } catch (ReflectiveOperationException | SecurityException err) {
                Log.w(TAG, "Failed to push Glyph matrix frame (size=" + size + ")", err);
            }
        }

        @Override
        public boolean isSupported() {
            return true;
        }

        @Override
        public int matrixSize() {
            return size;
        }

        @Override
        public void showFrame(int[] pwmFrame, int frameSize) {
            if (pwmFrame == null) {
                return;
            }
            int expectedLength = size * size;
            if (frameSize != size || pwmFrame.length != expectedLength) {
                safeWarn("Ignoring mismatched Glyph frame (expected " + size + "x" + size
                        + " [" + expectedLength + "], got frameSize=" + frameSize
                        + ", len=" + pwmFrame.length + ")");
                return;
            }
            synchronized (lock) {
                if (closed) {
                    return;
                }
                pendingClear = false;
                if (!connected) {
                    pendingFrame = pwmFrame.clone();
                    return;
                }
                invokeSetFrame(pwmFrame);
            }
        }

        @Override
        public void clear() {
            synchronized (lock) {
                if (closed) {
                    return;
                }
                pendingFrame = null;
                if (!connected) {
                    pendingClear = true;
                    return;
                }
                pendingClear = false;
                invokeTurnOffLocked();
            }
        }

        @Override
        public void close() {
            synchronized (lock) {
                if (closed) {
                    return;
                }
                boolean wasConnected = connected;
                closed = true;
                connected = false;
                pendingClear = false;
                pendingFrame = null;
                if (wasConnected) {
                    if (turnOff != null) {
                        try {
                            turnOff.invoke(manager);
                        } catch (ReflectiveOperationException | SecurityException err) {
                            Log.w(TAG, "Failed to turn off Glyph matrix on close", err);
                        }
                    } else {
                        invokeSetFrame(new int[size * size]);
                    }
                    if (closeAppMatrix != null) {
                        try {
                            closeAppMatrix.invoke(manager);
                        } catch (ReflectiveOperationException | SecurityException err) {
                            Log.w(TAG, "Failed to close Glyph app matrix", err);
                        }
                    }
                }
                if (unInit != null) {
                    try {
                        unInit.invoke(manager);
                    } catch (ReflectiveOperationException | SecurityException err) {
                        Log.w(TAG, "Failed to unInit GlyphMatrixManager", err);
                    }
                }
            }
        }
    }
}
