package com.audio.lifelog.updates;

import java.util.Objects;
import java.util.concurrent.Executor;

/**
 * Runs the check on an injected background executor and delivers the message on an injected UI
 * executor, so neither I/O nor dialogs ever run on the wrong thread. Both executors are seams:
 * tests pass direct executors; production passes a worker thread and Context.getMainExecutor().
 */
public class UpdateCheckRunner {
    private final UpdateChecker checker;
    private final UpdateMessageSink sink;
    private final Executor backgroundExecutor;
    private final Executor uiExecutor;

    public UpdateCheckRunner(UpdateChecker checker, UpdateMessageSink sink,
            Executor backgroundExecutor, Executor uiExecutor) {
        this.checker = checker;
        this.sink = sink;
        this.backgroundExecutor = Objects.requireNonNull(backgroundExecutor, "backgroundExecutor");
        this.uiExecutor = Objects.requireNonNull(uiExecutor, "uiExecutor");
    }

    public void check(boolean manual) {
        backgroundExecutor.execute(() -> {
            CheckResult result = checker.check();
            uiExecutor.execute(() -> new UpdateNotifier(sink).notify(result, manual));
        });
    }
}
