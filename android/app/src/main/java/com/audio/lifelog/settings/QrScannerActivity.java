package com.audio.lifelog.settings;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;

import com.audio.lifelog.R;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.NotFoundException;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.HybridBinarizer;

import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Built-in, 100% offline QR scanner powered by CameraX and ZXing core.
 *
 * <p>Eliminates untrusted external scanner intents and third-party Play Services. Requests
 * {@link Manifest.permission#CAMERA} on demand, returns the raw decoded text to
 * {@link SettingsActivity} (which validates it strictly via {@link PairingQrPayload#parse(String)}),
 * and never logs the scanned payload or pairing token.
 */
public final class QrScannerActivity extends AppCompatActivity {
    public static final String EXTRA_QR_PAYLOAD = "com.audio.lifelog.extra.QR_PAYLOAD";
    public static final String EXTRA_FALLBACK_PASTE = "com.audio.lifelog.extra.FALLBACK_PASTE";
    public static final String EXTRA_FALLBACK_REASON = "com.audio.lifelog.extra.FALLBACK_REASON";

    private final AtomicBoolean delivered = new AtomicBoolean(false);
    private final ExecutorService analyzerExecutor = Executors.newSingleThreadExecutor();
    private final MultiFormatReader reader = createQrReader();

    private PreviewView previewView;
    private TextView statusText;
    private ProcessCameraProvider cameraProvider;

    private final ActivityResultLauncher<String> cameraPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (granted) {
                    startCamera();
                } else {
                    returnFallbackPaste(getString(R.string.settings_qr_scanner_permission_denied));
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_qr_scanner);

        previewView = findViewById(R.id.qr_preview_view);
        statusText = findViewById(R.id.qr_scanner_status);

        View pasteButton = findViewById(R.id.qr_scanner_paste_button);
        pasteButton.setOnClickListener(v -> returnFallbackPaste(null));

        View cancelButton = findViewById(R.id.qr_scanner_cancel_button);
        cancelButton.setOnClickListener(v -> {
            if (!delivered.compareAndSet(false, true)) {
                return;
            }
            setResult(RESULT_CANCELED);
            finish();
        });

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            startCamera();
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA);
        }
    }

    private void startCamera() {
        ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(this);
        future.addListener(() -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            try {
                cameraProvider = future.get();
                bindUseCases(cameraProvider);
            } catch (ExecutionException | InterruptedException | IllegalStateException
                     | IllegalArgumentException e) {
                statusText.setText(R.string.settings_qr_scanner_camera_error);
                if (e instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
            }
        }, ContextCompat.getMainExecutor(this));
    }

    private void bindUseCases(@NonNull ProcessCameraProvider provider) {
        Preview preview = new Preview.Builder().build();
        preview.setSurfaceProvider(previewView.getSurfaceProvider());

        ImageAnalysis analysis = new ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build();
        analysis.setAnalyzer(analyzerExecutor, this::analyzeFrame);

        provider.unbindAll();
        provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis);
    }

    private void analyzeFrame(@NonNull ImageProxy image) {
        if (delivered.get()) {
            image.close();
            return;
        }
        try {
            String decoded = decodeQrFromImage(reader, image);
            if (decoded != null) {
                if (decoded.length() > PairingQrPayload.MAX_PAYLOAD_LENGTH) {
                    runOnUiThread(() -> {
                        if (!isFinishing() && !isDestroyed()) {
                            statusText.setText(R.string.settings_pairing_qr_invalid_title);
                        }
                    });
                    return;
                }
                if (delivered.compareAndSet(false, true)) {
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        Intent data = new Intent();
                        data.putExtra(EXTRA_QR_PAYLOAD, decoded);
                        setResult(RESULT_OK, data);
                        finish();
                    });
                }
            }
        } finally {
            image.close();
        }
    }

    static String decodeQrFromImage(@NonNull MultiFormatReader qrReader, @NonNull ImageProxy image) {
        ImageProxy.PlaneProxy[] planes = image.getPlanes();
        if (planes == null || planes.length == 0) {
            return null;
        }
        ImageProxy.PlaneProxy yPlane = planes[0];
        ByteBuffer buffer = yPlane.getBuffer();
        int width = image.getWidth();
        int height = image.getHeight();
        int rowStride = yPlane.getRowStride();
        int pixelStride = yPlane.getPixelStride();
        if (width <= 0 || height <= 0 || rowStride <= 0 || pixelStride <= 0) {
            return null;
        }

        byte[] luminance = new byte[width * height];
        byte[] rowData = new byte[rowStride];
        buffer.rewind();
        for (int row = 0; row < height; row++) {
            int remaining = buffer.remaining();
            int toRead = Math.min(rowStride, remaining);
            if (toRead <= 0) {
                break;
            }
            buffer.get(rowData, 0, toRead);
            int dstOffset = row * width;
            for (int col = 0; col < width; col++) {
                int srcIdx = col * pixelStride;
                if (srcIdx < toRead) {
                    luminance[dstOffset + col] = rowData[srcIdx];
                }
            }
        }

        PlanarYUVLuminanceSource source = new PlanarYUVLuminanceSource(
                luminance, width, height, 0, 0, width, height, false);
        BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(source));
        try {
            Result result = qrReader.decodeWithState(bitmap);
            return result == null ? null : result.getText();
        } catch (NotFoundException ignored) {
            return null;
        } finally {
            qrReader.reset();
        }
    }

    private void returnFallbackPaste(String reason) {
        if (!delivered.compareAndSet(false, true)) {
            return;
        }
        Intent data = new Intent();
        data.putExtra(EXTRA_FALLBACK_PASTE, true);
        if (reason != null) {
            data.putExtra(EXTRA_FALLBACK_REASON, reason);
        }
        setResult(RESULT_OK, data);
        finish();
    }

    private static MultiFormatReader createQrReader() {
        MultiFormatReader r = new MultiFormatReader();
        Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
        hints.put(DecodeHintType.POSSIBLE_FORMATS, Collections.singletonList(BarcodeFormat.QR_CODE));
        hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
        r.setHints(hints);
        return r;
    }

    @Override
    protected void onDestroy() {
        if (cameraProvider != null) {
            cameraProvider.unbindAll();
        }
        analyzerExecutor.shutdownNow();
        super.onDestroy();
    }
}
