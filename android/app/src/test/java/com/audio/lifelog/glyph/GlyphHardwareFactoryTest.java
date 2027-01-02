package com.audio.lifelog.glyph;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.content.ComponentName;

import org.junit.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class GlyphHardwareFactoryTest {
    public interface FakeCallback {
        void onServiceConnected(ComponentName componentName);

        void onServiceDisconnected(ComponentName componentName);
    }

    public static final class FakeGlyphMatrixManager {
        final List<String> calls = new ArrayList<>();
        FakeCallback callback;
        String registeredDevice;
        int[] lastAppFrame;
        int[] lastMatrixFrame;
        boolean preferAppFrame;

        FakeGlyphMatrixManager(boolean preferAppFrame) {
            this.preferAppFrame = preferAppFrame;
        }

        public void init(FakeCallback callback) {
            calls.add("init");
            this.callback = callback;
        }

        public void register(String deviceId) {
            calls.add("register:" + deviceId);
            this.registeredDevice = deviceId;
        }

        public void setAppMatrixFrame(int[] frame) {
            calls.add("setAppMatrixFrame");
            this.lastAppFrame = frame.clone();
        }

        public void setMatrixFrame(int[] frame) {
            calls.add("setMatrixFrame");
            this.lastMatrixFrame = frame.clone();
        }

        public void turnOff() {
            calls.add("turnOff");
        }

        public void unInit() {
            calls.add("unInit");
        }
    }

    public static final class FakeLegacyGlyphMatrixManager {
        final List<String> calls = new ArrayList<>();
        FakeCallback callback;
        int[] lastMatrixFrame;

        public void init(FakeCallback callback) {
            calls.add("init");
            this.callback = callback;
        }

        public void register(String deviceId) {
            calls.add("register:" + deviceId);
        }

        public void setMatrixFrame(int[] frame) {
            calls.add("setMatrixFrame");
            this.lastMatrixFrame = frame.clone();
        }

        public void unInit() {
            calls.add("unInit");
        }
    }

    public static final class FakeCommonPhone4aPro {
        public static int getDeviceMatrixLength() {
            return GlyphMatrixRenderer.SIZE_PHONE_4A_PRO;
        }
    }

    public static final class FakeCommonUnsupported {
        public static int getDeviceMatrixLength() {
            return 0;
        }
    }

    public static final class FakeGlyphToyConstants {
        public static final int MSG_GLYPH_TOY = 42;
        public static final String MSG_GLYPH_TOY_DATA = "toy_event_data";
        public static final String EVENT_CHANGE = "sdk_change";
        public static final String EVENT_ACTION_DOWN = "sdk_down";
        public static final String EVENT_AOD = "sdk_aod";
    }

    @Test
    public void createWithNullContextFallsBackToNoOpSink() {
        assertSame(NoOpGlyphHardwareSink.INSTANCE, GlyphHardwareFactory.create(null));
    }

    @Test
    public void resolveMatrixSizeMatchesKnownModelsAndRejectsUnknown() {
        assertEquals(
                GlyphMatrixRenderer.SIZE_PHONE_3,
                GlyphHardwareFactory.resolveMatrixSize("Nothing Phone (3)"));
        assertEquals(
                GlyphMatrixRenderer.SIZE_PHONE_3,
                GlyphHardwareFactory.resolveMatrixSize("A024"));
        assertEquals(
                GlyphMatrixRenderer.SIZE_PHONE_4A_PRO,
                GlyphHardwareFactory.resolveMatrixSize("Nothing Phone (4a) Pro"));
        assertEquals(
                -1,
                GlyphHardwareFactory.resolveMatrixSize("Nothing Phone (4a)"));
        assertEquals(
                -1,
                GlyphHardwareFactory.resolveMatrixSize(null));
    }

    @Test
    public void resolveMatrixSizeFromSdkUsesCommonGetDeviceMatrixLength() {
        assertEquals(
                GlyphMatrixRenderer.SIZE_PHONE_4A_PRO,
                GlyphHardwareFactory.resolveMatrixSizeFromSdk(FakeCommonPhone4aPro.class));
        assertEquals(
                -1,
                GlyphHardwareFactory.resolveMatrixSizeFromSdk(FakeCommonUnsupported.class));
        assertEquals(
                -1,
                GlyphHardwareFactory.resolveMatrixSizeFromSdk(null));
    }

    @Test
    public void reflectiveSinkRunsInitConnectRegisterFlushAndTeardownHandshake() throws Exception {
        FakeGlyphMatrixManager manager = new FakeGlyphMatrixManager(true);
        GlyphHardwareSink sink = GlyphHardwareFactory.createReflectiveSink(
                manager, "DEVICE_23112", GlyphMatrixRenderer.SIZE_PHONE_3, FakeCallback.class);

        assertTrue(sink.isSupported());
        assertEquals(GlyphMatrixRenderer.SIZE_PHONE_3, sink.matrixSize());
        assertEquals(List.of("init"), manager.calls);
        assertNotNull(manager.callback);

        // Frames sent before onServiceConnected are buffered rather than pushed prematurely.
        int[] firstFrame = new int[GlyphMatrixRenderer.SIZE_PHONE_3 * GlyphMatrixRenderer.SIZE_PHONE_3];
        firstFrame[0] = 1;
        int[] latestFrame = new int[GlyphMatrixRenderer.SIZE_PHONE_3 * GlyphMatrixRenderer.SIZE_PHONE_3];
        latestFrame[0] = 4;
        sink.showFrame(firstFrame, GlyphMatrixRenderer.SIZE_PHONE_3);
        sink.showFrame(latestFrame, GlyphMatrixRenderer.SIZE_PHONE_3);
        assertEquals(List.of("init"), manager.calls);

        // Connecting registers the device and flushes only the latest buffered frame via setAppMatrixFrame.
        manager.callback.onServiceConnected(null);
        assertEquals("DEVICE_23112", manager.registeredDevice);
        assertArrayEquals(latestFrame, manager.lastAppFrame);
        assertEquals(List.of("init", "register:DEVICE_23112", "setAppMatrixFrame"), manager.calls);

        // Disconnecting pauses direct frame pushes and re-buffers until reconnect.
        manager.callback.onServiceDisconnected(null);
        int[] afterDisconnect = new int[GlyphMatrixRenderer.SIZE_PHONE_3 * GlyphMatrixRenderer.SIZE_PHONE_3];
        afterDisconnect[0] = 7;
        sink.showFrame(afterDisconnect, GlyphMatrixRenderer.SIZE_PHONE_3);
        assertEquals(3, manager.calls.size());

        // After disconnect, close() skips turnOff() and calls unInit(). Second close() and clear() are safe no-ops.
        sink.close();
        sink.close();
        sink.clear();
        assertEquals(
                List.of("init", "register:DEVICE_23112", "setAppMatrixFrame", "unInit"),
                manager.calls);
    }

    @Test
    public void closeWhileConnectedTurnsOffBeforeUnInit() throws Exception {
        FakeGlyphMatrixManager manager = new FakeGlyphMatrixManager(true);
        GlyphHardwareSink sink = GlyphHardwareFactory.createReflectiveSink(
                manager, "DEVICE_23112", GlyphMatrixRenderer.SIZE_PHONE_3, FakeCallback.class);

        manager.callback.onServiceConnected(null);
        sink.clear();
        sink.close();
        sink.close();
        assertEquals(
                List.of("init", "register:DEVICE_23112", "turnOff", "turnOff", "unInit"),
                manager.calls);
    }

    @Test
    public void callbackProxySupportsObjectMethodsAndCloseBeforeConnectOnlyUnInits() throws Exception {
        FakeGlyphMatrixManager manager = new FakeGlyphMatrixManager(true);
        GlyphHardwareSink sink = GlyphHardwareFactory.createReflectiveSink(
                manager, "DEVICE_23112", GlyphMatrixRenderer.SIZE_PHONE_3, FakeCallback.class);

        Set<FakeCallback> callbacks = new HashSet<>();
        assertTrue(callbacks.add(manager.callback));
        assertTrue(callbacks.contains(manager.callback));
        assertNotNull(manager.callback.toString());

        // Closing before onServiceConnected must only call unInit() (no turnOff/setMatrixFrame).
        sink.clear();
        sink.close();
        assertEquals(List.of("init", "unInit"), manager.calls);
    }

    @Test
    public void reflectiveSinkFallsBackToSetMatrixFrameWhenAppMethodAbsent() throws Exception {
        FakeLegacyGlyphMatrixManager manager = new FakeLegacyGlyphMatrixManager();
        GlyphHardwareSink sink = GlyphHardwareFactory.createReflectiveSink(
                manager, "DEVICE_25111p", GlyphMatrixRenderer.SIZE_PHONE_4A_PRO, FakeCallback.class);

        int[] frame = new int[GlyphMatrixRenderer.SIZE_PHONE_4A_PRO * GlyphMatrixRenderer.SIZE_PHONE_4A_PRO];
        frame[0] = 10;
        manager.callback.onServiceConnected(null);
        sink.showFrame(frame, GlyphMatrixRenderer.SIZE_PHONE_4A_PRO);
        assertArrayEquals(frame, manager.lastMatrixFrame);

        sink.close();
        assertEquals(
                List.of("init", "register:DEVICE_25111p", "setMatrixFrame", "setMatrixFrame", "unInit"),
                manager.calls);
    }

    @Test
    public void glyphToyProtocolResolvesSdkConstantsAndFallsBackSafely() {
        LifelogGlyphToyService.Protocol fromSdk =
                LifelogGlyphToyService.resolveProtocol(FakeGlyphToyConstants.class);
        assertEquals(42, fromSdk.msgGlyphToy);
        assertEquals("toy_event_data", fromSdk.keyData);
        assertEquals("sdk_change", fromSdk.eventChange);
        assertEquals("sdk_down", fromSdk.eventActionDown);
        assertEquals("sdk_aod", fromSdk.eventAod);

        LifelogGlyphToyService.Protocol fallback = LifelogGlyphToyService.resolveProtocol(null);
        assertEquals(LifelogGlyphToyService.MSG_GLYPH_TOY, fallback.msgGlyphToy);
        assertEquals(LifelogGlyphToyService.KEY_DATA, fallback.keyData);
        assertEquals(LifelogGlyphToyController.EVENT_CHANGE, fallback.eventChange);
        assertEquals(LifelogGlyphToyController.EVENT_ACTION_DOWN, fallback.eventActionDown);
        assertEquals(LifelogGlyphToyController.EVENT_AOD, fallback.eventAod);
    }

    @Test
    public void clearWhileDisconnectedFlushesTurnOffOnConnectAndRejectsBadFrameLength() throws Exception {
        FakeGlyphMatrixManager manager = new FakeGlyphMatrixManager(true);
        GlyphHardwareSink sink = GlyphHardwareFactory.createReflectiveSink(
                manager, "DEVICE_25111p", GlyphMatrixRenderer.SIZE_PHONE_4A_PRO, FakeCallback.class);

        // Queue a frame, then clear while still disconnected -> clear must win on reconnect.
        int[] valid = new int[GlyphMatrixRenderer.SIZE_PHONE_4A_PRO * GlyphMatrixRenderer.SIZE_PHONE_4A_PRO];
        valid[0] = 120;
        sink.showFrame(valid, GlyphMatrixRenderer.SIZE_PHONE_4A_PRO);
        sink.clear();
        manager.callback.onServiceConnected(null);
        assertEquals(List.of("init", "register:DEVICE_25111p", "turnOff"), manager.calls);

        // Mismatched length must be dropped safely without invoking the manager.
        sink.showFrame(new int[]{1, 2, 3}, GlyphMatrixRenderer.SIZE_PHONE_4A_PRO);
        assertEquals(List.of("init", "register:DEVICE_25111p", "turnOff"), manager.calls);
    }
}
