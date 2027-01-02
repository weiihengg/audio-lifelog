package com.audio.lifelog.dashboard;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.ListView;
import android.widget.SeekBar;
import android.widget.TextView;

import com.audio.lifelog.R;
import com.audio.lifelog.audiocapture.RecordingCodec;
import com.audio.lifelog.audiocapture.RecordingStore;
import com.audio.lifelog.haptics.UiHapticFeedback;
import com.audio.lifelog.offload.WorkManagerOffloadScheduler;
import com.audio.lifelog.offload.WorkManagerSyncNowCommand;
import com.audio.lifelog.offload.WorkManagerWorkCompletionWatcher;
import com.audio.lifelog.retention.RetentionPruner;
import com.audio.lifelog.settings.SharedPreferencesSettingsRepository;
import com.audio.lifelog.sync.SharedPreferencesSyncStateStore;
import com.audio.lifelog.ui.LifelogDialogs;
import com.audio.lifelog.ui.WaveformScrubView;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * In-app audit screen. It renders the controller's read model and forwards user gestures to it;
 * it never deletes a file itself and never chooses a codec from a filename.
 */
public class AuditDashboardActivity extends Activity implements DashboardUi {
    private DashboardController controller;
    private ArrayAdapter<FinalizedSession> adapter;
    private TextView dashboardStatus;
    private TextView emptyState;
    private TextView selectedLabel;
    private TextView selectedContext;
    private TextView positionLabel;
    private View playbackStateDot;
    private TextView playbackStateLabel;
    private TextView playbackCodecLabel;
    private WaveformScrubView scrub;
    private Button playButton;
    private Button pauseButton;
    private UiHapticFeedback haptics;
    private AudioWaveformDecoder waveformDecoder;
    private Executor waveformExecutor;
    private ExecutorService ownedWaveformExecutor;
    private final AtomicInteger waveformRequestId = new AtomicInteger();
    private PlaybackState currentPlaybackState = PlaybackState.IDLE;
    private boolean statusIsError;
    private boolean destroyed;
    private int lastScrubTickStep = -1;
    private final Handler progressHandler = new Handler(Looper.getMainLooper());
    private final Runnable progressTick = new Runnable() {
        @Override
        public void run() {
            if (controller == null) {
                return;
            }
            controller.onProgressTick();
            if (controller.isPlaying()) {
                progressHandler.postDelayed(this, 500);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        haptics = UiHapticFeedback.from(this);
        setContentView(R.layout.activity_dashboard);
        android.view.View backButton = findViewById(R.id.back_button);
        if (backButton != null) {
            backButton.setOnClickListener(v -> {
                if (haptics != null) {
                    haptics.performClick();
                }
                finish();
            });
        }

        dashboardStatus = findViewById(R.id.dashboard_status);
        emptyState = findViewById(R.id.empty_state);
        selectedLabel = findViewById(R.id.selected_label);
        selectedContext = findViewById(R.id.selected_context);
        positionLabel = findViewById(R.id.position_label);
        playbackStateDot = findViewById(R.id.playback_state_dot);
        playbackStateLabel = findViewById(R.id.playback_state_label);
        playbackCodecLabel = findViewById(R.id.playback_codec_label);
        scrub = findViewById(R.id.scrub_seek);
        playButton = findViewById(R.id.play_button);
        pauseButton = findViewById(R.id.pause_button);
        waveformDecoder = createWaveformDecoder();
        waveformExecutor = createWaveformExecutor();
        scrub.setEnabled(false);
        pauseButton.setEnabled(false);

        RecordingStore store = new RecordingStore(getFilesDir());
        controller = new DashboardController(store,
                new AuditPlayer(new AndroidMediaPlayerControl(), store),
                new SessionDeleter(store), this,
                new SharedPreferencesSyncStateStore(this), createSyncNowCommand(),
                createRetentionPruner(store),
                new SharedPreferencesSettingsRepository(this));

        adapter = new ArrayAdapter<FinalizedSession>(this, R.layout.session_row,
                R.id.row_details, new ArrayList<>()) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                View row = super.getView(position, convertView, parent);
                FinalizedSession session = getItem(position);
                if (session == null) {
                    return row;
                }
                ((TextView) row.findViewById(R.id.row_identity)).setText(session.identityLabel());
                ((TextView) row.findViewById(R.id.row_details)).setText(
                        session.timestampLabel() + " · " + session.durationLabel()
                                + " · " + session.sizeLabel() + " · " + session.codec());
                SyncBadge badge = controller.badgeFor(session);
                TextView badgeView = row.findViewById(R.id.row_sync_badge);
                badgeView.setText(badge.text());
                badgeView.setContentDescription(badge.contentDescription());
                return row;
            }
        };
        ListView list = findViewById(R.id.session_list);
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id) -> {
            if (haptics != null) {
                haptics.performTick();
            }
            controller.select(adapter.getItem(position));
        });

        scrub.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) {
                    int step = progress / 5000;
                    if (step != lastScrubTickStep) {
                        lastScrubTickStep = step;
                        if (haptics != null) {
                            haptics.performTick();
                        }
                    }
                    onUserScrub(progress);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
                lastScrubTickStep = -1;
                progressHandler.removeCallbacks(progressTick);
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                if (controller.isPlaying()) {
                    progressHandler.post(progressTick);
                }
            }
        });

        findViewById(R.id.play_button).setOnClickListener(v -> {
            if (haptics != null) {
                haptics.performClick();
            }
            controller.playSelected();
            if (controller.isPlaying()) {
                progressHandler.removeCallbacks(progressTick);
                progressHandler.post(progressTick);
            }
        });
        findViewById(R.id.pause_button).setOnClickListener(v -> {
            if (haptics != null) {
                haptics.performClick();
            }
            progressHandler.removeCallbacks(progressTick);
            controller.pause();
        });
        findViewById(R.id.delete_button).setOnClickListener(v -> {
            if (haptics != null) {
                haptics.performDestructiveWarning();
            }
            controller.requestDelete();
        });
        findViewById(R.id.sync_now_button).setOnClickListener(v -> {
            if (haptics != null) {
                haptics.performClick();
            }
            controller.syncNow();
        });
        findViewById(R.id.cleanup_now_button).setOnClickListener(v -> {
            if (haptics != null) {
                haptics.performDestructiveWarning();
            }
            controller.cleanUpNow();
        });

        controller.refresh();
    }

    /** Protected so a Robolectric subclass can supply an offload seam; production uses WorkManager. */
    protected SyncNowCommand createSyncNowCommand() {
        return new WorkManagerSyncNowCommand(new WorkManagerOffloadScheduler(this),
                new WorkManagerWorkCompletionWatcher(this));
    }

    /** The one pruning module, wired with the device clock in production and a fake in tests. */
    protected RetentionPruner createRetentionPruner(RecordingStore store) {
        return new RetentionPruner(Clock.systemUTC(), store);
    }

    /** Protected seam so tests can supply deterministic decoded peaks without MediaCodec hardware. */
    protected AudioWaveformDecoder createWaveformDecoder() {
        return new MediaCodecWaveformDecoder();
    }

    /** Protected seam so JVM tests can execute waveform decoding synchronously without flakiness. */
    protected Executor createWaveformExecutor() {
        ownedWaveformExecutor = Executors.newSingleThreadExecutor();
        return ownedWaveformExecutor;
    }

    /** Public seam for a user scrub; the SeekBar listener is the only production caller. */
    public void onUserScrub(int progressMs) {
        if (!scrub.isEnabled()) {
            return; // no prepared part to seek in
        }
        int duration = controller.durationMs();
        int applied = controller.seekTo(progressMs);
        positionLabel.setText(formatPosition(applied, duration));
        scrub.setProgress(applied);
    }

    @Override
    public void showSessions(List<FinalizedSession> sessions) {
        adapter.clear();
        adapter.addAll(sessions);
        adapter.notifyDataSetChanged();
        emptyState.setVisibility(View.GONE);
    }

    @Override
    public void showEmptyState() {
        adapter.clear();
        adapter.notifyDataSetChanged();
        emptyState.setVisibility(View.VISIBLE);
        selectedLabel.setText(R.string.select_prompt);
        selectedContext.setText("");
        waveformRequestId.incrementAndGet();
        scrub.setEnabled(false);
        scrub.setPlaying(false);
        scrub.setWaveform(WaveformEnvelope.empty());
        scrub.setProgress(0);
        pauseButton.setEnabled(false);
        playButton.setText(R.string.play);
        positionLabel.setText(R.string.position_zero);
        playbackCodecLabel.setText("");
        applyPlaybackIndicator(PlaybackState.IDLE, null);
    }

    @Override
    public void showSelected(FinalizedSession session) {
        selectedLabel.setText(session.identityLabel());
        selectedContext.setText(contextLine(R.string.context_network, session.networkName())
                + " · " + contextLine(R.string.context_orientation, session.orientationMode())
                + " · " + contextLine(R.string.context_battery, session.batteryImpact()));
        playbackCodecLabel.setText(formatCodecSummary(session.codec()));
        scrub.setEnabled(false); // enabled only once play() prepares this part
        scrub.setPlaying(false);
        scrub.setProgress(0);
        scrub.setWaveform(WaveformEnvelope.empty());
        pauseButton.setEnabled(false);
        playButton.setText(R.string.play);
        positionLabel.setText(formatPosition(0, (int) Math.min(Integer.MAX_VALUE,
                Math.max(0L, session.durationSeconds() * 1000L))));
        loadWaveformAsync(session);
    }

    private void loadWaveformAsync(FinalizedSession session) {
        int requestId = waveformRequestId.incrementAndGet();
        if (session.audioPruned() || waveformDecoder == null || waveformExecutor == null) {
            return;
        }
        java.io.File partFile = session.partFile();
        waveformExecutor.execute(() -> {
            WaveformEnvelope envelope = waveformDecoder.decode(
                    partFile, WaveformEnvelope.DEFAULT_BAR_COUNT);
            progressHandler.post(() -> {
                if (destroyed || waveformRequestId.get() != requestId) {
                    return;
                }
                scrub.setWaveform(envelope);
            });
        });
    }

    private String contextLine(int labelRes, String value) {
        String shown = value == null || value.isEmpty()
                ? getString(R.string.context_not_captured) : value;
        return getString(labelRes) + ": " + shown;
    }

    @Override
    public void showPlayback(int positionMs, int durationMs, RecordingCodec codec) {
        int duration = Math.max(0, durationMs);
        scrub.setMax(Math.max(1, duration));
        scrub.setProgress(Math.max(0, Math.min(positionMs, duration)));
        positionLabel.setText(formatPosition(positionMs, duration));
        boolean prepared = codec != null;
        scrub.setEnabled(prepared);
        pauseButton.setEnabled(prepared && currentPlaybackState == PlaybackState.PLAYING);
        if (prepared) {
            playbackCodecLabel.setText(formatCodecSummary(codec));
        }
    }

    @Override
    public void showPlaybackState(PlaybackState state, String detail) {
        applyPlaybackIndicator(state, detail);
    }

    private void applyPlaybackIndicator(PlaybackState state, String detail) {
        PlaybackState effective = state == null ? PlaybackState.IDLE : state;
        currentPlaybackState = effective;
        switch (effective) {
            case PLAYING:
                if (statusIsError) {
                    dashboardStatus.setText(R.string.audit_title);
                    dashboardStatus.setTextColor(getColor(R.color.lifelog_ink_primary));
                    statusIsError = false;
                }
                playbackStateDot.setBackgroundTintList(
                        ColorStateList.valueOf(getColor(R.color.lifelog_accent_recording)));
                playbackStateLabel.setText(detail != null ? detail : getString(R.string.playback_state_playing));
                playbackStateLabel.setTextColor(getColor(R.color.lifelog_accent_recording));
                scrub.setPlaying(true);
                playButton.setText(R.string.playing);
                pauseButton.setEnabled(true);
                break;
            case PAUSED:
                playbackStateDot.setBackgroundTintList(
                        ColorStateList.valueOf(getColor(R.color.lifelog_accent_armed)));
                playbackStateLabel.setText(detail != null ? detail : getString(R.string.playback_state_paused));
                playbackStateLabel.setTextColor(getColor(R.color.lifelog_accent_armed));
                scrub.setPlaying(false);
                playButton.setText(R.string.play);
                pauseButton.setEnabled(false);
                break;
            case ERROR:
                playbackStateDot.setBackgroundTintList(
                        ColorStateList.valueOf(getColor(R.color.lifelog_accent_recording)));
                playbackStateLabel.setText(detail != null ? detail : getString(R.string.playback_state_error));
                playbackStateLabel.setTextColor(getColor(R.color.lifelog_accent_recording));
                scrub.setPlaying(false);
                playButton.setText(R.string.play);
                pauseButton.setEnabled(false);
                break;
            case IDLE:
            default:
                playbackStateDot.setBackgroundTintList(
                        ColorStateList.valueOf(getColor(R.color.lifelog_accent_disarmed)));
                playbackStateLabel.setText(detail != null ? detail : getString(R.string.playback_state_idle));
                playbackStateLabel.setTextColor(getColor(R.color.lifelog_ink_secondary));
                scrub.setPlaying(false);
                playButton.setText(R.string.play);
                pauseButton.setEnabled(false);
                break;
        }
    }

    @Override
    public void showStatus(String message) {
        statusIsError = false;
        dashboardStatus.setTextColor(getColor(R.color.lifelog_ink_primary));
        dashboardStatus.setText(message);
    }

    @Override
    public void showError(String message) {
        statusIsError = true;
        dashboardStatus.setTextColor(getColor(R.color.lifelog_accent_recording));
        dashboardStatus.setText(message);
    }

    @Override
    public void confirmDelete(FinalizedSession session, Runnable onConfirmed) {
        LifelogDialogs.builder(this)
                .setTitle(R.string.delete_title)
                .setMessage(getString(R.string.delete_message) + "\n" + session.identityLabel())
                .setPositiveButton(R.string.delete, (dialog, which) -> onConfirmed.run())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        waveformRequestId.incrementAndGet();
        progressHandler.removeCallbacks(progressTick);
        if (ownedWaveformExecutor != null) {
            ownedWaveformExecutor.shutdownNow();
        }
        if (controller != null) {
            controller.release();
        }
        super.onDestroy();
    }

    private static String formatCodecSummary(RecordingCodec codec) {
        return codec == null ? "" : codec + " · " + codec.containerLabel();
    }

    static String formatPosition(int positionMs, int durationMs) {
        return formatTime(positionMs) + " / " + formatTime(durationMs);
    }

    private static String formatTime(int ms) {
        int totalSeconds = Math.max(0, ms / 1000);
        int hours = totalSeconds / 3600;
        int minutes = (totalSeconds % 3600) / 60;
        int seconds = totalSeconds % 60;
        if (hours > 0) {
            return String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds);
        }
        return String.format(Locale.US, "%d:%02d", minutes, seconds);
    }
}
