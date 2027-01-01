package com.audio.lifelog.glyph;

import android.app.Service;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Message;
import android.os.Messenger;

import com.audio.lifelog.debounce.State;
import com.audio.lifelog.integration.LifelogStatusBus;
import com.audio.lifelog.integration.LifelogStatusSnapshot;
import com.audio.lifelog.service.LifelogCommands;
import com.audio.lifelog.settings.SharedPreferencesSettingsRepository;

import java.lang.reflect.Field;
import java.util.function.Consumer;

/**
 * Nothing OS Glyph Toy Service contract ({@code com.nothing.glyph.TOY}).
 * Lets Audio-Lifelog appear inside Settings → Glyph Interface → Glyph Toys and
 * Flip to Glyph → Always-on Glyph Toy on Nothing Phone (3) and Phone (4a) Pro.
 *
 * Resolves {@code com.nothing.ketchum.GlyphToy} constants reflectively when the
 * proprietary AAR is linked at runtime, falling back to documented defaults in CI.
 * Strictly delegates rear-button presses to {@link LifelogCommands} so API 34+
 * microphone foreground-service permissions are always respected.
 */
public final class LifelogGlyphToyService extends Service {
    public static final int MSG_GLYPH_TOY = 1;
    public static final String KEY_DATA = "data";
    private static final String GLYPH_TOY_CLASS = "com.nothing.ketchum.GlyphToy";

    static final class Protocol {
        final int msgGlyphToy;
        final String keyData;
        final String eventChange;
        final String eventActionDown;
        final String eventAod;

        Protocol(
                int msgGlyphToy,
                String keyData,
                String eventChange,
                String eventActionDown,
                String eventAod) {
            this.msgGlyphToy = msgGlyphToy;
            this.keyData = keyData;
            this.eventChange = eventChange;
            this.eventActionDown = eventActionDown;
            this.eventAod = eventAod;
        }

        String normalizeEvent(String rawEvent) {
            if (rawEvent == null) {
                return null;
            }
            if (eventChange.equals(rawEvent)) {
                return LifelogGlyphToyController.EVENT_CHANGE;
            }
            if (eventActionDown.equals(rawEvent)) {
                return LifelogGlyphToyController.EVENT_ACTION_DOWN;
            }
            if (eventAod.equals(rawEvent)) {
                return LifelogGlyphToyController.EVENT_AOD;
            }
            return rawEvent;
        }
    }

    static Protocol resolveProtocol(Class<?> glyphToyClass) {
        if (glyphToyClass == null) {
            return new Protocol(
                    MSG_GLYPH_TOY,
                    KEY_DATA,
                    LifelogGlyphToyController.EVENT_CHANGE,
                    LifelogGlyphToyController.EVENT_ACTION_DOWN,
                    LifelogGlyphToyController.EVENT_AOD);
        }
        int msg = readIntField(glyphToyClass, "MSG_GLYPH_TOY", MSG_GLYPH_TOY);
        String key = readStringField(glyphToyClass, "MSG_GLYPH_TOY_DATA", KEY_DATA);
        String change = readStringField(
                glyphToyClass, "EVENT_CHANGE", LifelogGlyphToyController.EVENT_CHANGE);
        String down = readStringField(
                glyphToyClass, "EVENT_ACTION_DOWN", LifelogGlyphToyController.EVENT_ACTION_DOWN);
        String aod = readStringField(
                glyphToyClass, "EVENT_AOD", LifelogGlyphToyController.EVENT_AOD);
        return new Protocol(msg, key, change, down, aod);
    }

    private static Class<?> loadGlyphToyClass() {
        try {
            return Class.forName(
                    GLYPH_TOY_CLASS, false, LifelogGlyphToyService.class.getClassLoader());
        } catch (ClassNotFoundException ignored) {
            return null;
        }
    }

    private static int readIntField(Class<?> cls, String name, int fallback) {
        try {
            Field f = cls.getField(name);
            return f.getInt(null);
        } catch (ReflectiveOperationException | SecurityException ignored) {
            return fallback;
        }
    }

    private static String readStringField(Class<?> cls, String name, String fallback) {
        try {
            Field f = cls.getField(name);
            Object value = f.get(null);
            return value == null ? fallback : String.valueOf(value);
        } catch (ReflectiveOperationException | SecurityException ignored) {
            return fallback;
        }
    }

    private static final long SNAKE_TICK_MS = Math.round(GlyphMatrixRenderer.SNAKE_STEP_SECONDS * 1000.0);
    private static final int RIPPLE_STEPS = 6;
    private static final long RIPPLE_STEP_MS = 100L;

    private HandlerThread workerThread;
    private volatile Handler workerHandler;
    private Messenger messenger;
    private volatile LifelogGlyphToyController controller;
    private volatile boolean bound;
    private Protocol protocol;
    private long startMs;

    private final Runnable snakeTickRunnable = new Runnable() {
        @Override
        public void run() {
            Handler h = workerHandler;
            LifelogGlyphToyController c = controller;
            if (!bound || h == null || c == null || c.isAodMode() || c.currentState() != State.RECORDING) {
                return;
            }
            c.setBrightnessPercent(readBrightnessPercent());
            c.onTick(phaseSeconds());
            h.postDelayed(this, SNAKE_TICK_MS);
        }
    };

    private final Consumer<LifelogStatusSnapshot> statusListener = snapshot -> {
        Handler h = workerHandler;
        LifelogGlyphToyController c = controller;
        if (h != null && c != null) {
            h.post(() -> handleSnapshot(h, c, snapshot));
        }
    };

    private void handleSnapshot(
            Handler h, LifelogGlyphToyController c, LifelogStatusSnapshot snapshot) {
        c.setBrightnessPercent(readBrightnessPercent());
        LifelogGlyphToyController.TransitionKind transition = c.onSnapshot(snapshot, phaseSeconds());
        h.removeCallbacks(snakeTickRunnable);
        if (transition != LifelogGlyphToyController.TransitionKind.NONE) {
            boolean outward = transition == LifelogGlyphToyController.TransitionKind.WATER_DROP_START;
            playRipple(h, c, outward, 1);
            return;
        }
        if (bound && !c.isAodMode() && c.currentState() == State.RECORDING) {
            h.postDelayed(snakeTickRunnable, SNAKE_TICK_MS);
        }
    }

    private void playRipple(
            Handler h, LifelogGlyphToyController c, boolean outward, int step) {
        if (!bound) {
            return;
        }
        if (step <= RIPPLE_STEPS) {
            double progress = (double) step / (RIPPLE_STEPS + 1);
            c.onTransitionFrame(progress, outward);
            h.postDelayed(() -> playRipple(h, c, outward, step + 1), RIPPLE_STEP_MS);
            return;
        }
        // Settle cleanly into the active state (outer snake if RECORDING outside AOD, dark/anchor otherwise).
        c.onTick(phaseSeconds());
        if (!c.isAodMode() && c.currentState() == State.RECORDING) {
            h.postDelayed(snakeTickRunnable, SNAKE_TICK_MS);
        }
    }

    private int readBrightnessPercent() {
        try {
            return new SharedPreferencesSettingsRepository(this).load().glyphBrightnessPercent();
        } catch (RuntimeException ignored) {
            return GlyphMatrixRenderer.DEFAULT_BRIGHTNESS_PERCENT;
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        startMs = System.currentTimeMillis();
        protocol = resolveProtocol(loadGlyphToyClass());
        workerThread = new HandlerThread("lifelog-glyph-toy");
        workerThread.start();
        GlyphHardwareSink sink = GlyphHardwareFactory.create(this);
        controller = new LifelogGlyphToyController(sink, new LifelogGlyphToyController.ArmDisarmPort() {
            @Override
            public void arm() {
                LifelogCommands.arm(LifelogGlyphToyService.this);
            }

            @Override
            public void disarm() {
                LifelogCommands.disarm(LifelogGlyphToyService.this);
            }
        });
        workerHandler = new Handler(workerThread.getLooper()) {
            @Override
            public void handleMessage(Message msg) {
                if (msg.what != protocol.msgGlyphToy) {
                    super.handleMessage(msg);
                    return;
                }
                Bundle bundle = msg.getData();
                String event = bundle == null ? null : bundle.getString(protocol.keyData);
                String normalized = protocol.normalizeEvent(event);
                if (LifelogGlyphToyController.EVENT_AOD.equals(normalized)) {
                    // Phone (4a) Pro AOD toys update only on EVENT_AOD (~once/min), not on a 3s timer.
                    removeCallbacks(snakeTickRunnable);
                }
                controller.onGlyphEvent(normalized, phaseSeconds());
            }
        };
        messenger = new Messenger(workerHandler);
    }

    @Override
    public IBinder onBind(Intent intent) {
        bound = true;
        LifelogStatusBus.addListener(statusListener);
        statusListener.accept(LifelogStatusBus.current());
        return messenger.getBinder();
    }

    @Override
    public boolean onUnbind(Intent intent) {
        bound = false;
        LifelogStatusBus.removeListener(statusListener);
        Handler h = workerHandler;
        LifelogGlyphToyController c = controller;
        if (h != null && c != null) {
            h.removeCallbacksAndMessages(null);
            // Clear LEDs without permanently closing the sink so future rebinds succeed.
            h.post(c::clearDisplay);
        }
        return false;
    }

    @Override
    public void onDestroy() {
        bound = false;
        LifelogStatusBus.removeListener(statusListener);
        Handler h = workerHandler;
        LifelogGlyphToyController c = controller;
        if (h != null && c != null) {
            h.removeCallbacksAndMessages(null);
            h.post(c::release);
        }
        if (workerThread != null) {
            workerThread.quitSafely();
        }
        super.onDestroy();
    }

    private double phaseSeconds() {
        return (System.currentTimeMillis() - startMs) / 1000.0;
    }
}
