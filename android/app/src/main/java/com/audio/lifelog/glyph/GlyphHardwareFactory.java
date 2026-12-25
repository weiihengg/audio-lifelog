package com.audio.lifelog.glyph;

import android.content.Context;
import android.os.Build;

import java.lang.reflect.Method;
import java.util.Locale;

/**
 * Safe runtime factory for {@link GlyphHardwareSink}. Never directly references
 * {@code com.nothing.ketchum.*} so builds and CI succeed cleanly without the proprietary AAR,
 * and Pixel/Samsung devices experience zero startup overhead or crashes.
 */
public final class GlyphHardwareFactory {
    private static final String MANAGER_CLASS = "com.nothing.ketchum.GlyphMatrixManager";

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

    public static GlyphHardwareSink create(Context context) {
        if (context == null || !isNothingDevice() || !isSdkPresent()) {
            return NoOpGlyphHardwareSink.INSTANCE;
        }
        try {
            Class<?> cls = Class.forName(MANAGER_CLASS);
            Method getInstance = cls.getMethod("getInstance", Context.class);
            Object manager = getInstance.invoke(null, context.getApplicationContext());
            if (manager == null) {
                return NoOpGlyphHardwareSink.INSTANCE;
            }
            return new ReflectiveGlyphHardwareSink(manager);
        } catch (ReflectiveOperationException | SecurityException ignored) {
            return NoOpGlyphHardwareSink.INSTANCE;
        }
    }

    /** Thin reflective adapter wrapping {@code GlyphMatrixManager.setMatrixFrame(int[])}. */
    private static final class ReflectiveGlyphHardwareSink implements GlyphHardwareSink {
        private final Object manager;
        private final Method setFrame;
        private final Method closeAppMatrix;

        private ReflectiveGlyphHardwareSink(Object manager) throws NoSuchMethodException {
            this.manager = manager;
            this.setFrame = manager.getClass().getMethod("setMatrixFrame", int[].class);
            this.closeAppMatrix = findOptionalMethod(manager.getClass(), "closeAppMatrix");
        }

        private static Method findOptionalMethod(Class<?> cls, String name) {
            try {
                return cls.getMethod(name);
            } catch (NoSuchMethodException ignored) {
                return null;
            }
        }

        @Override
        public boolean isSupported() {
            return true;
        }

        @Override
        public int matrixSize() {
            String model = Build.MODEL == null ? "" : Build.MODEL.toLowerCase(Locale.ROOT);
            // Phone (3) ships the 25x25 matrix; Phone (4a) Pro ships 13x13 (137 LEDs).
            return model.contains("phone (3)") || model.contains("a024")
                    ? GlyphMatrixRenderer.SIZE_PHONE_3
                    : GlyphMatrixRenderer.SIZE_PHONE_4A_PRO;
        }

        @Override
        public void showFrame(int[] pwmFrame, int size) {
            try {
                setFrame.invoke(manager, (Object) pwmFrame);
            } catch (ReflectiveOperationException | SecurityException ignored) {
                // Fail quiet on hardware proxy disconnection.
            }
        }

        @Override
        public void clear() {
            int size = matrixSize();
            showFrame(new int[size * size], size);
        }

        @Override
        public void close() {
            clear();
            if (closeAppMatrix != null) {
                try {
                    closeAppMatrix.invoke(manager);
                } catch (ReflectiveOperationException | SecurityException ignored) {
                    // Best-effort cleanup.
                }
            }
        }
    }
}
