package com.audio.lifelog.dashboard;

import android.app.Activity;
import android.app.AlertDialog;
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

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;

/**
 * In-app audit screen. It renders the controller's read model and forwards user gestures to it;
 * it never deletes a file itself and never chooses a codec from a filename.
 */
public class AuditDashboardActivity extends Activity implements DashboardUi {
    private DashboardController controller;
    private ArrayAdapter<FinalizedSession> adapter;
    private TextView emptyState;
    private TextView selectedLabel;
    private TextView selectedContext;
    private TextView positionLabel;
    private SeekBar scrub;
    private Button pauseButton;
    private UiHapticFeedback haptics;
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

        emptyState = findViewById(R.id.empty_state);
        selectedLabel = findViewById(R.id.selected_label);
        selectedContext = findViewById(R.id.selected_context);
        positionLabel = findViewById(R.id.position_label);
        scrub = findViewById(R.id.scrub_seek);
        pauseButton = findViewById(R.id.pause_button);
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
                ((TextView) row.findViewById(R.id.row_identity)).setText(session.identityLabel());
                ((TextView) row.findViewById(R.id.row_details)).setText(
                        session.timestampLabel() + "  •  " + session.durationLabel()
                                + "  •  " + session.sizeLabel() + "  •  " + session.codec());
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
        scrub.setEnabled(false);
        pauseButton.setEnabled(false);
        scrub.setProgress(0);
        positionLabel.setText(R.string.position_zero);
    }

    @Override
    public void showSelected(FinalizedSession session) {
        selectedLabel.setText(session.identityLabel() + "  •  " + session.codec());
        selectedContext.setText(contextLine(R.string.context_network, session.networkName())
                + "  •  " + contextLine(R.string.context_orientation, session.orientationMode())
                + "  •  " + contextLine(R.string.context_battery, session.batteryImpact()));
        scrub.setEnabled(false); // enabled only once play() prepares this part
        pauseButton.setEnabled(false);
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
        pauseButton.setEnabled(prepared);
        if (prepared) {
            ((TextView) findViewById(R.id.dashboard_status))
                    .setText(getString(R.string.codec_label) + codec
                            + "  (" + codec.containerLabel() + " container)");
        }
    }

    @Override
    public void showStatus(String message) {
        ((TextView) findViewById(R.id.dashboard_status)).setText(message);
    }

    @Override
    public void confirmDelete(FinalizedSession session, Runnable onConfirmed) {
        new AlertDialog.Builder(this)
                .setTitle(R.string.delete_title)
                .setMessage(getString(R.string.delete_message) + "\n" + session.identityLabel())
                .setPositiveButton(R.string.delete, (dialog, which) -> onConfirmed.run())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    @Override
    protected void onDestroy() {
        progressHandler.removeCallbacks(progressTick);
        if (controller != null) {
            controller.release();
        }
        super.onDestroy();
    }

    private static String formatPosition(int positionMs, int durationMs) {
        return (positionMs / 1000) + " s / " + (durationMs / 1000) + " s";
    }
}
