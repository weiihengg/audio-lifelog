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

import java.util.function.Consumer;

/**
 * Nothing OS Glyph Toy Service contract ({@code com.nothing.glyph.action.TOY}).
 * Lets Audio-Lifelog appear inside Settings → Glyph Interface → Glyph Toys and
 * Flip to Glyph → Always-on Glyph Toy on Nothing Phone (3) and Phone (4a) Pro.
 *
 * Strictly delegates rear-button presses to {@link LifelogCommands} so API 34+
 * microphone foreground-service permissions are always respected.
 */
public final class LifelogGlyphToyService extends Service {
    public static final int MSG_GLYPH_TOY = 1;
    public static final String KEY_DATA = "data";

    private HandlerThread workerThread;
    private Handler workerHandler;
    private Messenger messenger;
    private LifelogGlyphToyController controller;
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
                if (msg.what != MSG_GLYPH_TOY) {
                    super.handleMessage(msg);
                    return;
                }
                Bundle bundle = msg.getData();
                String event = bundle == null ? null : bundle.getString(KEY_DATA);
                controller.onGlyphEvent(event, phaseSeconds());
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
