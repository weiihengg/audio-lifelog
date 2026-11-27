package com.audio.lifelog.updates;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.concurrent.Executor;

/** Pure JVM test of the off-main-path and UI-dispatch seams; executors are captured, not run. */
public class UpdateCheckRunnerTest {

    private static final class CapturingExecutor implements Executor {
        Runnable pending;
        int submissions;

        @Override
        public void execute(Runnable command) {
            pending = command;
            submissions++;
        }
    }

    private static final class RecordingSink implements UpdateMessageSink {
        int shows;
        int offers;

        @Override
        public void show(String title, String message) {
            shows++;
        }

        @Override
        public void offerInstall(CheckResult result, String title, String message) {
            offers++;
            shows++;
        }
    }

    private static final class CountingChecker extends UpdateChecker {
        int calls;

        CountingChecker() {
            super(ReleaseFixtures.contract(), 41,
                    new FakeReleaseFeed()
                            .releaseJson(ReleaseFixtures.releaseJson())
                            .manifestJson(ReleaseFixtures.manifest(42,
                                    ReleaseFixtures.sha256(ReleaseFixtures.apk()),
                                    "lifelog-release.apk"))
                            .apk(ReleaseFixtures.apk()));
        }

        @Override
        public CheckResult check() {
            calls++;
            return CheckResult.available(42, "lifelog-release.apk");
        }
    }

    @Test
    public void checkIsSubmittedToBackgroundExecutor_notRunOnCallingThread() {
        CapturingExecutor background = new CapturingExecutor();
        CapturingExecutor ui = new CapturingExecutor();
        CountingChecker checker = new CountingChecker();
        RecordingSink sink = new RecordingSink();
        UpdateCheckRunner runner = new UpdateCheckRunner(checker, sink, background, ui);

        runner.check(false);

        assertEquals(1, background.submissions);
        assertEquals("no work happens on the caller thread", 0, checker.calls);
        assertEquals(0, sink.shows);

        background.pending.run();
        assertEquals("the check ran on the worker", 1, checker.calls);
        assertEquals("the message was not delivered on the worker thread", 0, sink.shows);
        assertEquals(1, ui.submissions);

        ui.pending.run();
        assertEquals(1, sink.shows);
        assertEquals("a verified result is offered, not just shown", 1, sink.offers);
    }

    @Test
    public void manualFlagReachesTheNotificationPolicyThroughBothExecutors() {
        CapturingExecutor background = new CapturingExecutor();
        Executor directUi = Runnable::run;
        RecordingSink sink = new RecordingSink();
        CountingChecker checker = new CountingChecker();
        UpdateCheckRunner runner = new UpdateCheckRunner(checker, sink, background, directUi);

        runner.check(true);
        assertEquals("submitted but not yet run", 0, checker.calls);
        background.pending.run();
        assertEquals(1, sink.shows);

        runner.check(false);
        background.pending.run();
        assertEquals("launch check with an update still offers it", 2, sink.shows);
        assertEquals("exactly one check per submitted runnable", 2, checker.calls);
        assertEquals(2, background.submissions);
    }
}
