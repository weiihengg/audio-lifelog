package com.audio.lifelog.glyph;

import android.app.Service;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Message;
import android.os.Messenger;

import com.audio.lifelog.integration.LifelogStatusBus;
import com.audio.lifelog.integration.LifelogStatusSnapshot;
import com.audio.lifelog.service.LifelogCommands;

import java.lang.reflect.Field;
import java.util.function.Consumer;

/**
 * Nothing OS Glyph Toy Service contract ({@code com.nothing.glyph.action.TOY}).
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

    private HandlerThread workerThread;
    private volatile Handler workerHandler;
    private Messenger messenger;
    private volatile LifelogGlyphToyController controller;
    private Protocol protocol;
    private long startMs;

    private final Consumer<LifelogStatusSnapshot> statusListener = snapshot -> {
        if (workerHandler != null && controller != null) {
            workerHandler.post(() -> controller.onSnapshot(snapshot, phaseSeconds()));
        }
    };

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
                controller.onGlyphEvent(protocol.normalizeEvent(event), phaseSeconds());
            }
        };
        messenger = new Messenger(workerHandler);
    }

    @Override
    public IBinder onBind(Intent intent) {
        LifelogStatusBus.addListener(statusListener);
        statusListener.accept(LifelogStatusBus.current());
        return messenger.getBinder();
    }

    @Override
    public boolean onUnbind(Intent intent) {
        LifelogStatusBus.removeListener(statusListener);
        if (workerHandler != null && controller != null) {
            workerHandler.post(controller::release);
        }
        return false;
    }

    @Override
    public void onDestroy() {
        LifelogStatusBus.removeListener(statusListener);
        if (workerHandler != null && controller != null) {
            workerHandler.post(controller::release);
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
