package com.audio.lifelog.eventlog;

/**
 * One read-only row of the on-screen event log. Every field is already plain language; the
 * activity renders these strings without re-interpreting event types or enum names.
 */
public final class EventRow {
    private final String timestampLabel;
    private final String typeLabel;
    private final String stateChangeLabel;
    private final String reasonLabel;
    private final String detailLabel;

    public EventRow(String timestampLabel, String typeLabel, String stateChangeLabel,
            String reasonLabel, String detailLabel) {
        this.timestampLabel = timestampLabel;
        this.typeLabel = typeLabel;
        this.stateChangeLabel = stateChangeLabel;
        this.reasonLabel = reasonLabel;
        this.detailLabel = detailLabel;
    }

    public String timestampLabel() {
        return timestampLabel;
    }

    public String typeLabel() {
        return typeLabel;
    }

    public String stateChangeLabel() {
        return stateChangeLabel;
    }

    public String reasonLabel() {
        return reasonLabel;
    }

    public String detailLabel() {
        return detailLabel;
    }
}
