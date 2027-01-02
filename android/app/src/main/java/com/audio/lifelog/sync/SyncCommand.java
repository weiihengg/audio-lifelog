package com.audio.lifelog.sync;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Pure-Java representation of a Desktop Workstation sync command returned by
 * {@code GET /api/v1/phone/sync-command}.
 */
public final class SyncCommand {
    public static final String ACTION_UPLOAD = "upload";
    public static final String ACTION_CANCEL = "cancel";
    public static final String ACTION_NONE = "none";

    public static final SyncCommand NONE = new SyncCommand(ACTION_NONE, Collections.emptyList());

    private final String action;
    private final List<String> sessionIds;

    public SyncCommand(String action, List<String> sessionIds) {
        String safeAction = Objects.requireNonNull(action, "action").trim().toLowerCase(java.util.Locale.US);
        if (!ACTION_UPLOAD.equals(safeAction)
                && !ACTION_CANCEL.equals(safeAction)
                && !ACTION_NONE.equals(safeAction)) {
            throw new IllegalArgumentException("Unsupported sync command action: " + action);
        }
        this.action = safeAction;
        if (sessionIds == null || sessionIds.isEmpty()) {
            this.sessionIds = Collections.emptyList();
        } else {
            List<String> copy = new ArrayList<>(sessionIds.size());
            for (String id : sessionIds) {
                if (id == null) {
                    throw new IllegalArgumentException("session_ids must not contain null");
                }
                copy.add(id);
            }
            this.sessionIds = Collections.unmodifiableList(copy);
        }
    }

    public String action() {
        return action;
    }

    public List<String> sessionIds() {
        return sessionIds;
    }

    public boolean isUpload() {
        return ACTION_UPLOAD.equals(action);
    }

    public boolean isCancel() {
        return ACTION_CANCEL.equals(action);
    }

    public boolean isNone() {
        return ACTION_NONE.equals(action);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof SyncCommand)) return false;
        SyncCommand that = (SyncCommand) o;
        return action.equals(that.action) && sessionIds.equals(that.sessionIds);
    }

    @Override
    public int hashCode() {
        return Objects.hash(action, sessionIds);
    }

    @Override
    public String toString() {
        return "SyncCommand{action='" + action + "', sessionIds=" + sessionIds + '}';
    }
}
