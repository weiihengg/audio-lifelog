package com.audio.lifelog.permissions;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Behaviour of the "ask for battery-optimization exemption once" gate. */
public class FirstRunGateTest {

    /** Stub store; no Android framework involved (seam = OnboardingFlagStore). */
    private static final class FakeStore implements OnboardingFlagStore {
        private boolean shown;

        @Override
        public boolean isBatteryPromptShown() {
            return shown;
        }

        @Override
        public void markBatteryPromptShown() {
            shown = true;
        }

        @Override
        public void resetBatteryPromptShown() {
            shown = false;
        }
    }

    @Test
    public void freshInstall_showsBatteryPrompt() {
        FakeStore store = new FakeStore();

        assertTrue(new FirstRunGate(store).shouldShowBatteryPrompt());
    }

    @Test
    public void afterPromptIsMarkedShown_aNewGateDoesNotShowItAgain() {
        FakeStore store = new FakeStore();
        FirstRunGate gate = new FirstRunGate(store);

        assertTrue(gate.shouldShowBatteryPrompt());
        gate.markPromptShown();

        assertFalse(new FirstRunGate(store).shouldShowBatteryPrompt());
    }

    @Test
    public void existingUserWhoAlreadySawPrompt_isNeverPromptedAgain() {
        FakeStore store = new FakeStore();
        store.markBatteryPromptShown();

        assertFalse(new FirstRunGate(store).shouldShowBatteryPrompt());
    }

    @Test
    public void deferredResponse_doesNotConsumeTheOneTimePrompt() {
        FakeStore store = new FakeStore();
        FirstRunGate gate = new FirstRunGate(store);

        gate.recordBatteryPromptResponse(BatteryPromptResponse.DEFERRED);

        assertTrue("Later/back/outside is a deferral, not an acceptance",
                new FirstRunGate(store).shouldShowBatteryPrompt());
    }

    @Test
    public void acceptedResponse_consumesTheOneTimePrompt() {
        FakeStore store = new FakeStore();
        FirstRunGate gate = new FirstRunGate(store);

        gate.recordBatteryPromptResponse(BatteryPromptResponse.ACCEPTED);

        assertFalse(new FirstRunGate(store).shouldShowBatteryPrompt());
    }

    @Test
    public void declinedExemption_reopensTheOneTimePrompt() {
        FakeStore store = new FakeStore();
        FirstRunGate gate = new FirstRunGate(store);
        gate.recordBatteryPromptResponse(BatteryPromptResponse.ACCEPTED);
        assertFalse(gate.shouldShowBatteryPrompt());

        gate.recordExemptionDeclined();

        assertTrue("declining in Settings must re-offer the prompt",
                new FirstRunGate(store).shouldShowBatteryPrompt());
    }
}
