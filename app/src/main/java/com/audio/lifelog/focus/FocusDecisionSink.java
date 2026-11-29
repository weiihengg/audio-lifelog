package com.audio.lifelog.focus;

import com.audio.lifelog.debounce.AudioFocusEvent;

/**
 * The decision boundary between the focus adapter and the one live runtime. The runtime applies
 * the debounce tick and the focus event through the same state machine it already owns and
 * returns only a derived outcome; a consumed domain transition never crosses this seam.
 */
@FunctionalInterface
public interface FocusDecisionSink {
    /**
     * @param event the focus change that arrived
     * @param nowSeconds the injected clock reading in whole seconds, used by the existing timer
     * @return what the existing pause/resume/finalize decisions did
     */
    FocusOutcome dispatchFocus(AudioFocusEvent event, long nowSeconds);
}
