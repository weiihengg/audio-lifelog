use crate::storage::{is_safe_segment, PhoneRecordingView};
use serde::{Deserialize, Serialize};
use std::collections::{HashMap, HashSet};

const MAX_ERROR_LEN: usize = 240;
pub const DEFAULT_ITEM_IDLE_TIMEOUT_MS: u64 = 5 * 60 * 1000;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum SyncJobState {
    Idle,
    WaitingForPhone,
    Syncing,
    Cancelling,
    Completed,
    Partial,
    Failed,
}

impl SyncJobState {
    pub fn is_active(self) -> bool {
        matches!(
            self,
            SyncJobState::WaitingForPhone | SyncJobState::Syncing | SyncJobState::Cancelling
        )
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum SyncItemStatus {
    Queued,
    Downloading,
    Completed,
    Failed,
    Cancelled,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct SyncQueueItem {
    pub session_id: String,
    pub display_name: String,
    pub recorded_at_ms: u64,
    pub size_bytes: u64,
    pub bytes_received: u64,
    pub status: SyncItemStatus,
    pub error: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct SyncCommand {
    pub action: String,
    pub session_ids: Vec<String>,
}

impl SyncCommand {
    pub fn none() -> Self {
        Self {
            action: "none".to_string(),
            session_ids: Vec::new(),
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct SyncProgressSnapshot {
    pub state: SyncJobState,
    pub completed_count: usize,
    pub failed_count: usize,
    pub cancelled_count: usize,
    pub total_count: usize,
    pub bytes_received: u64,
    pub total_bytes: u64,
    pub speed_bps: u64,
    pub eta_secs: Option<u64>,
    pub percent: u8,
    pub current_session_id: Option<String>,
    pub error: Option<String>,
    pub started_at_ms: Option<u64>,
    pub updated_at_ms: u64,
    pub items: Vec<SyncQueueItem>,
}

#[derive(Debug, Clone)]
pub struct SyncQueue {
    state: SyncJobState,
    items: Vec<SyncQueueItem>,
    downloading_since_ms: HashMap<String, u64>,
    started_at_ms: Option<u64>,
    updated_at_ms: u64,
    error: Option<String>,
}

impl Default for SyncQueue {
    fn default() -> Self {
        Self::new()
    }
}

fn truncate_error(msg: impl Into<String>) -> String {
    let raw = msg.into();
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return "Transfer failed.".to_string();
    }
    trimmed.chars().take(MAX_ERROR_LEN).collect()
}

impl SyncQueue {
    pub fn new() -> Self {
        Self {
            state: SyncJobState::Idle,
            items: Vec::new(),
            downloading_since_ms: HashMap::new(),
            started_at_ms: None,
            updated_at_ms: 0,
            error: None,
        }
    }

    pub fn state(&self) -> SyncJobState {
        self.state
    }

    pub fn start(
        &mut self,
        merged_phone_recordings: &[PhoneRecordingView],
        requested_session_ids: Option<&[String]>,
        now_ms: u64,
    ) -> Result<SyncProgressSnapshot, String> {
        if self.state.is_active() {
            return Err("A phone sync is already in progress.".to_string());
        }

        let requested_filter: Option<HashSet<String>> = match requested_session_ids {
            None => None,
            Some(ids) => {
                let mut set = HashSet::new();
                for raw in ids {
                    let id = raw.trim();
                    if id.is_empty() {
                        continue;
                    }
                    if !is_safe_segment(id) {
                        return Err(format!("Invalid session ID '{id}'."));
                    }
                    set.insert(id.to_string());
                }
                if set.is_empty() {
                    return Err("Select at least one recording to import.".to_string());
                }
                Some(set)
            }
        };

        let mut seen = HashSet::new();
        let mut selected: Vec<SyncQueueItem> = Vec::new();
        for rec in merged_phone_recordings {
            if rec.sync_status != "on_phone" {
                continue;
            }
            if !is_safe_segment(&rec.session_id) {
                continue;
            }
            if let Some(filter) = &requested_filter {
                if !filter.contains(&rec.session_id) {
                    continue;
                }
            }
            if !seen.insert(rec.session_id.clone()) {
                continue;
            }
            selected.push(SyncQueueItem {
                session_id: rec.session_id.clone(),
                display_name: rec.display_name.clone(),
                recorded_at_ms: rec.recorded_at_ms,
                size_bytes: rec.size_bytes,
                bytes_received: 0,
                status: SyncItemStatus::Queued,
                error: None,
            });
        }

        if selected.is_empty() {
            return Err(match requested_filter {
                Some(_) => {
                    "The selected recording is already imported or no longer available on your phone."
                        .to_string()
                }
                None => "All phone recordings are already imported.".to_string(),
            });
        }

        // Order newest-first by recorded_at_ms, then session_id descending for deterministic order.
        selected.sort_by(|a, b| {
            b.recorded_at_ms
                .cmp(&a.recorded_at_ms)
                .then_with(|| b.session_id.cmp(&a.session_id))
        });

        self.state = SyncJobState::WaitingForPhone;
        self.items = selected;
        self.downloading_since_ms.clear();
        self.started_at_ms = Some(now_ms);
        self.updated_at_ms = now_ms;
        self.error = None;

        Ok(self.snapshot(now_ms))
    }

    /// Authoritative upload-boundary check for the "finish in-flight, reject cancelled" policy.
    /// Returns `Err` if the session was cancelled or a cancellation is draining and this session
    /// is not the active in-flight transfer.
    pub fn check_upload_allowed(&self, session_id: &str) -> Result<(), &'static str> {
        if let Some(item) = self.items.iter().find(|i| i.session_id == session_id) {
            if item.status == SyncItemStatus::Cancelled {
                return Err("Upload rejected: recording was cancelled by desktop user.");
            }
            if self.state == SyncJobState::Cancelling && item.status != SyncItemStatus::Downloading {
                return Err("Upload rejected: sync is cancelling.");
            }
        } else if self.state == SyncJobState::Cancelling {
            return Err("Upload rejected: sync is cancelling.");
        }
        Ok(())
    }

    pub fn pending_command(&self) -> SyncCommand {
        match self.state {
            SyncJobState::WaitingForPhone | SyncJobState::Syncing => {
                let session_ids: Vec<String> = self
                    .items
                    .iter()
                    .filter(|item| {
                        matches!(
                            item.status,
                            SyncItemStatus::Queued | SyncItemStatus::Downloading
                        )
                    })
                    .map(|item| item.session_id.clone())
                    .collect();
                if session_ids.is_empty() {
                    SyncCommand::none()
                } else {
                    SyncCommand {
                        action: "upload".to_string(),
                        session_ids,
                    }
                }
            }
            SyncJobState::Cancelling => SyncCommand {
                action: "cancel".to_string(),
                session_ids: Vec::new(),
            },
            SyncJobState::Idle
            | SyncJobState::Completed
            | SyncJobState::Partial
            | SyncJobState::Failed => SyncCommand::none(),
        }
    }

    pub fn mark_item_started(&mut self, session_id: &str, now_ms: u64) -> bool {
        if !matches!(
            self.state,
            SyncJobState::WaitingForPhone | SyncJobState::Syncing
        ) {
            return false;
        }
        let Some(item) = self.items.iter_mut().find(|i| i.session_id == session_id) else {
            return false;
        };
        if item.status != SyncItemStatus::Queued {
            return false;
        }
        item.status = SyncItemStatus::Downloading;
        self.downloading_since_ms
            .insert(session_id.to_string(), now_ms);
        self.state = SyncJobState::Syncing;
        self.updated_at_ms = now_ms.max(self.updated_at_ms);
        true
    }

    pub fn mark_item_completed(
        &mut self,
        session_id: &str,
        bytes_received: u64,
        now_ms: u64,
    ) -> bool {
        if !self.state.is_active() {
            return false;
        }
        let Some(item) = self.items.iter_mut().find(|i| i.session_id == session_id) else {
            return false;
        };
        if item.status == SyncItemStatus::Completed {
            return false;
        }
        self.downloading_since_ms.remove(session_id);
        if item.size_bytes > 0 && bytes_received != item.size_bytes {
            let expected = item.size_bytes;
            item.bytes_received = bytes_received;
            item.status = SyncItemStatus::Failed;
            item.error = Some(truncate_error(format!(
                "Size mismatch: received {bytes_received} bytes, expected {expected} bytes."
            )));
            if self.state == SyncJobState::WaitingForPhone {
                self.state = SyncJobState::Syncing;
            }
            self.updated_at_ms = now_ms.max(self.updated_at_ms);
            self.finalize_if_done();
            return true;
        }
        item.bytes_received = bytes_received;
        item.status = SyncItemStatus::Completed;
        item.error = None;
        if self.state == SyncJobState::WaitingForPhone {
            self.state = SyncJobState::Syncing;
        }
        self.updated_at_ms = now_ms.max(self.updated_at_ms);
        self.finalize_if_done();
        true
    }

    pub fn mark_item_failed(&mut self, session_id: &str, error: String, now_ms: u64) -> bool {
        if !self.state.is_active() {
            return false;
        }
        let Some(item) = self.items.iter_mut().find(|i| i.session_id == session_id) else {
            return false;
        };
        if item.status == SyncItemStatus::Completed {
            return false;
        }
        self.downloading_since_ms.remove(session_id);
        item.status = SyncItemStatus::Failed;
        item.error = Some(truncate_error(error));
        if self.state == SyncJobState::WaitingForPhone {
            self.state = SyncJobState::Syncing;
        }
        self.updated_at_ms = now_ms.max(self.updated_at_ms);
        self.finalize_if_done();
        true
    }

    /// Watchdog that fails any `Downloading` item that has been idle beyond `idle_timeout_ms`
    /// so a dropped client or hung transport cannot wedge the queue in `Cancelling` forever.
    pub fn expire_stale_downloads(
        &mut self,
        now_ms: u64,
        idle_timeout_ms: u64,
    ) -> Option<SyncProgressSnapshot> {
        if !self.state.is_active() {
            return None;
        }
        let stale_ids: Vec<(String, u64)> = self
            .items
            .iter()
            .filter(|i| i.status == SyncItemStatus::Downloading)
            .filter_map(|i| {
                let started = *self.downloading_since_ms.get(&i.session_id)?;
                let elapsed = now_ms.saturating_sub(started);
                if elapsed >= idle_timeout_ms {
                    Some((i.session_id.clone(), elapsed))
                } else {
                    None
                }
            })
            .collect();
        if stale_ids.is_empty() {
            return None;
        }
        for (session_id, elapsed_ms) in stale_ids {
            eprintln!(
                "sync_queue_watchdog: expiring stale download session_id={session_id} elapsed_ms={elapsed_ms} timeout_ms={idle_timeout_ms}"
            );
            self.mark_item_failed(
                &session_id,
                "Transfer timed out before completion.".to_string(),
                now_ms,
            );
        }
        Some(self.snapshot(now_ms))
    }

    pub fn cancel(&mut self, now_ms: u64) -> SyncProgressSnapshot {
        if !matches!(
            self.state,
            SyncJobState::WaitingForPhone | SyncJobState::Syncing
        ) {
            return self.snapshot(now_ms);
        }

        self.updated_at_ms = now_ms.max(self.updated_at_ms);
        for item in &mut self.items {
            if item.status == SyncItemStatus::Queued {
                item.status = SyncItemStatus::Cancelled;
            }
        }
        self.state = SyncJobState::Cancelling;
        self.finalize_if_done();
        self.snapshot(now_ms)
    }

    fn finalize_if_done(&mut self) {
        let has_downloading = self
            .items
            .iter()
            .any(|i| i.status == SyncItemStatus::Downloading);
        let has_queued = self.items.iter().any(|i| i.status == SyncItemStatus::Queued);

        if self.state == SyncJobState::Cancelling {
            if has_downloading {
                return;
            }
            for item in &mut self.items {
                if item.status == SyncItemStatus::Queued {
                    item.status = SyncItemStatus::Cancelled;
                }
            }
            let completed = self
                .items
                .iter()
                .filter(|i| i.status == SyncItemStatus::Completed)
                .count();
            let failed = self
                .items
                .iter()
                .filter(|i| i.status == SyncItemStatus::Failed)
                .count();
            if completed > 0 {
                self.state = SyncJobState::Partial;
                self.error = Some("Sync cancelled. Imported recordings were kept.".to_string());
            } else if failed > 0 {
                self.state = SyncJobState::Failed;
                self.error = Some("Sync cancelled after a transfer error.".to_string());
            } else {
                self.state = SyncJobState::Idle;
                self.error = Some("Sync cancelled.".to_string());
            }
            return;
        }

        if has_downloading || has_queued {
            return;
        }

        let completed = self
            .items
            .iter()
            .filter(|i| i.status == SyncItemStatus::Completed)
            .count();
        let failed = self
            .items
            .iter()
            .filter(|i| i.status == SyncItemStatus::Failed)
            .count();

        if failed == 0 {
            self.state = SyncJobState::Completed;
            self.error = None;
        } else if completed > 0 {
            self.state = SyncJobState::Partial;
            self.error = Some(format!(
                "{failed} recording{} could not be imported.",
                if failed == 1 { "" } else { "s" }
            ));
        } else {
            self.state = SyncJobState::Failed;
            self.error = self
                .items
                .iter()
                .find_map(|i| i.error.clone())
                .or_else(|| Some("Could not import recordings from your phone.".to_string()));
        }
    }

    pub fn snapshot(&self, now_ms: u64) -> SyncProgressSnapshot {
        let total_count = self.items.len();
        let completed_count = self
            .items
            .iter()
            .filter(|i| i.status == SyncItemStatus::Completed)
            .count();
        let failed_count = self
            .items
            .iter()
            .filter(|i| i.status == SyncItemStatus::Failed)
            .count();
        let cancelled_count = self
            .items
            .iter()
            .filter(|i| i.status == SyncItemStatus::Cancelled)
            .count();

        let total_bytes: u64 = self
            .items
            .iter()
            .filter(|i| i.status != SyncItemStatus::Cancelled)
            .map(|i| i.size_bytes)
            .sum();
        let bytes_received: u64 = self
            .items
            .iter()
            .filter(|i| i.status != SyncItemStatus::Cancelled)
            .map(|i| i.bytes_received)
            .sum();

        let effective_now = now_ms.max(self.updated_at_ms);
        let elapsed_ms = self
            .started_at_ms
            .map(|s| effective_now.saturating_sub(s))
            .unwrap_or(0);
        let speed_bps = if elapsed_ms >= 200 && bytes_received > 0 {
            bytes_received
                .saturating_mul(1000)
                .checked_div(elapsed_ms)
                .unwrap_or(0)
        } else {
            0
        };

        let eta_secs = if self.state.is_active() && speed_bps > 0 {
            let remaining = total_bytes.saturating_sub(bytes_received);
            if remaining == 0 {
                Some(0)
            } else {
                Some(remaining.saturating_add(speed_bps - 1) / speed_bps)
            }
        } else {
            None
        };

        let raw_percent = if total_bytes > 0 {
            let clamped = bytes_received.min(total_bytes);
            clamped
                .saturating_mul(100)
                .checked_div(total_bytes)
                .unwrap_or(0)
                .min(100) as u8
        } else if total_count > 0 {
            let done = completed_count as u64;
            done.saturating_mul(100)
                .checked_div(total_count as u64)
                .unwrap_or(0)
                .min(100) as u8
        } else {
            0
        };
        // Never report 100% while the job is still active or cancelling.
        let percent = if self.state.is_active() {
            raw_percent.min(99)
        } else {
            raw_percent
        };

        let current_session_id = self
            .items
            .iter()
            .find(|i| i.status == SyncItemStatus::Downloading)
            .or_else(|| self.items.iter().find(|i| i.status == SyncItemStatus::Queued))
            .map(|i| i.session_id.clone());

        SyncProgressSnapshot {
            state: self.state,
            completed_count,
            failed_count,
            cancelled_count,
            total_count,
            bytes_received,
            total_bytes,
            speed_bps,
            eta_secs,
            percent,
            current_session_id,
            error: self.error.clone(),
            started_at_ms: self.started_at_ms,
            updated_at_ms: self.updated_at_ms,
            items: self.items.clone(),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn phone_item(id: &str, recorded_at_ms: u64, size_bytes: u64, status: &str) -> PhoneRecordingView {
        PhoneRecordingView {
            session_id: id.to_string(),
            display_name: format!("Name {id}"),
            recorded_at_ms,
            duration_ms: Some(60_000),
            size_bytes,
            sha256: None,
            device_id: None,
            sync_status: status.to_string(),
            stage: if status == "imported" {
                Some("Incoming".to_string())
            } else {
                None
            },
        }
    }

    #[test]
    fn start_orders_newest_first_skips_imported_and_tracks_progress_to_completion() {
        let mut q = SyncQueue::new();
        assert_eq!(q.state(), SyncJobState::Idle);
        assert_eq!(q.pending_command(), SyncCommand::none());

        let manifest = vec![
            phone_item("old", 1_000, 1_000, "on_phone"),
            phone_item("already", 3_000, 999, "imported"),
            phone_item("newest", 2_000, 3_000, "on_phone"),
        ];

        let snap = q.start(&manifest, None, 10_000).unwrap();
        assert_eq!(snap.state, SyncJobState::WaitingForPhone);
        assert_eq!(snap.total_count, 2);
        assert_eq!(snap.total_bytes, 4_000);
        assert_eq!(snap.completed_count, 0);
        assert_eq!(snap.percent, 0);
        assert_eq!(snap.eta_secs, None);
        assert_eq!(snap.items[0].session_id, "newest");
        assert_eq!(snap.items[1].session_id, "old");
        assert_eq!(
            q.pending_command(),
            SyncCommand {
                action: "upload".to_string(),
                session_ids: vec!["newest".to_string(), "old".to_string()],
            }
        );

        // Duplicate start while active fails cleanly.
        assert!(q.start(&manifest, None, 10_100).is_err());

        // Start & complete newest (3000 bytes over 1000ms => 3000 B/s, 1000 bytes left => ETA 1s).
        assert!(q.mark_item_started("newest", 10_200));
        assert_eq!(q.state(), SyncJobState::Syncing);
        assert!(q.mark_item_completed("newest", 3_000, 11_000));
        let mid = q.snapshot(11_000);
        assert_eq!(mid.state, SyncJobState::Syncing);
        assert_eq!(mid.completed_count, 1);
        assert_eq!(mid.bytes_received, 3_000);
        assert_eq!(mid.percent, 75);
        assert_eq!(mid.speed_bps, 3_000);
        assert_eq!(mid.eta_secs, Some(1));
        assert_eq!(
            q.pending_command(),
            SyncCommand {
                action: "upload".to_string(),
                session_ids: vec!["old".to_string()],
            }
        );

        // Complete old item.
        assert!(q.mark_item_completed("old", 1_000, 12_000));
        let done = q.snapshot(12_000);
        assert_eq!(done.state, SyncJobState::Completed);
        assert_eq!(done.completed_count, 2);
        assert_eq!(done.percent, 100);
        assert_eq!(done.eta_secs, None);
        assert_eq!(q.pending_command(), SyncCommand::none());
    }

    #[test]
    fn start_with_single_session_id_filters_to_requested_item() {
        let mut q = SyncQueue::new();
        let manifest = vec![
            phone_item("a", 1_000, 500, "on_phone"),
            phone_item("b", 2_000, 700, "on_phone"),
        ];
        let snap = q
            .start(&manifest, Some(&["a".to_string()]), 5_000)
            .unwrap();
        assert_eq!(snap.total_count, 1);
        assert_eq!(snap.items[0].session_id, "a");
        assert_eq!(snap.total_bytes, 500);
    }

    #[test]
    fn cancel_waits_for_in_flight_item_and_preserves_completed_as_partial() {
        let mut q = SyncQueue::new();
        let manifest = vec![
            phone_item("first", 3_000, 1_000, "on_phone"),
            phone_item("second", 2_000, 1_000, "on_phone"),
            phone_item("third", 1_000, 1_000, "on_phone"),
        ];
        q.start(&manifest, None, 1_000).unwrap();
        q.mark_item_started("first", 1_100);
        q.mark_item_completed("first", 1_000, 1_500);
        q.mark_item_started("second", 1_600);

        let cancelling = q.cancel(1_700);
        assert_eq!(cancelling.state, SyncJobState::Cancelling);
        assert_eq!(
            q.pending_command(),
            SyncCommand {
                action: "cancel".to_string(),
                session_ids: vec![],
            }
        );
        assert_eq!(cancelling.items[0].status, SyncItemStatus::Completed);
        assert_eq!(cancelling.items[1].status, SyncItemStatus::Downloading);
        assert_eq!(cancelling.items[2].status, SyncItemStatus::Cancelled);

        q.mark_item_completed("second", 1_000, 2_000);
        let final_snap = q.snapshot(2_000);
        assert_eq!(final_snap.state, SyncJobState::Partial);
        assert_eq!(final_snap.completed_count, 2);
        assert_eq!(final_snap.cancelled_count, 1);
        assert_eq!(q.pending_command(), SyncCommand::none());
    }

    #[test]
    fn cancel_while_waiting_for_phone_returns_cleanly_to_idle() {
        let mut q = SyncQueue::new();
        let manifest = vec![phone_item("only", 1_000, 1_000, "on_phone")];
        q.start(&manifest, None, 1_000).unwrap();
        let cancelled = q.cancel(1_200);
        assert_eq!(cancelled.state, SyncJobState::Idle);
        assert_eq!(cancelled.cancelled_count, 1);
        assert_eq!(q.pending_command(), SyncCommand::none());
    }

    #[test]
    fn failures_transition_to_failed_or_partial_and_zero_sizes_are_safe() {
        let mut q = SyncQueue::new();
        let manifest = vec![
            phone_item("ok", 2_000, 0, "on_phone"),
            phone_item("bad", 1_000, 0, "on_phone"),
        ];
        q.start(&manifest, None, 100).unwrap();
        q.mark_item_completed("ok", 0, 100);
        let mid = q.snapshot(100);
        assert_eq!(mid.percent, 50);
        assert_eq!(mid.speed_bps, 0);
        assert_eq!(mid.eta_secs, None);

        q.mark_item_failed("bad", "SHA-256 mismatch".to_string(), 150);
        let partial = q.snapshot(150);
        assert_eq!(partial.state, SyncJobState::Partial);
        assert_eq!(partial.completed_count, 1);
        assert_eq!(partial.failed_count, 1);

        // All failed -> Failed.
        let mut q2 = SyncQueue::new();
        q2.start(&[phone_item("only", 1_000, 100, "on_phone")], None, 100)
            .unwrap();
        q2.mark_item_failed("only", "Disk full".to_string(), 200);
        assert_eq!(q2.snapshot(200).state, SyncJobState::Failed);
    }

    #[test]
    fn start_rejects_empty_already_imported_or_traversal_ids() {
        let mut q = SyncQueue::new();
        let imported = vec![phone_item("done", 1_000, 100, "imported")];
        assert!(q.start(&imported, None, 100).is_err());
        assert!(q
            .start(&[phone_item("ok", 1_000, 100, "on_phone")], Some(&["../x".to_string()]), 100)
            .is_err());
    }

    #[test]
    fn size_mismatch_fails_item_instead_of_raising_size_bytes() {
        let mut q = SyncQueue::new();
        q.start(&[phone_item("rec", 1_000, 100, "on_phone")], None, 100)
            .unwrap();
        q.mark_item_started("rec", 110);
        assert!(q.mark_item_completed("rec", 140, 200));
        let snap = q.snapshot(200);
        assert_eq!(snap.state, SyncJobState::Failed);
        assert_eq!(snap.failed_count, 1);
        assert_eq!(snap.items[0].size_bytes, 100);
        assert!(snap.items[0].error.as_deref().unwrap_or("").contains("Size mismatch"));
    }

    #[test]
    fn watchdog_expires_stale_downloading_item_and_finalizes_cancelling() {
        let mut q = SyncQueue::new();
        q.start(&[phone_item("stuck", 1_000, 500, "on_phone")], None, 1_000)
            .unwrap();
        q.mark_item_started("stuck", 1_500);
        let cancelling = q.cancel(2_000);
        assert_eq!(cancelling.state, SyncJobState::Cancelling);

        // Before timeout, nothing expires.
        assert!(q.expire_stale_downloads(2_500, 10_000).is_none());
        assert_eq!(q.state(), SyncJobState::Cancelling);

        // At timeout, item fails and queue leaves Cancelling.
        let expired = q.expire_stale_downloads(11_500, 10_000).unwrap();
        assert_eq!(expired.state, SyncJobState::Failed);
        assert_eq!(expired.failed_count, 1);
    }

    #[test]
    fn cancel_sets_cancelled_message_and_active_percent_caps_below_100() {
        let mut q = SyncQueue::new();
        let manifest = vec![
            phone_item("a", 2_000, 1_000, "on_phone"),
            phone_item("b", 1_000, 1_000, "on_phone"),
        ];
        q.start(&manifest, None, 100).unwrap();
        q.mark_item_started("a", 150);
        let cancelled_while_waiting = {
            let mut q2 = SyncQueue::new();
            q2.start(&[phone_item("only", 1_000, 100, "on_phone")], None, 100)
                .unwrap();
            q2.cancel(200)
        };
        assert_eq!(cancelled_while_waiting.state, SyncJobState::Idle);
        assert_eq!(cancelled_while_waiting.cancelled_count, 1);
        assert_eq!(
            cancelled_while_waiting.error.as_deref(),
            Some("Sync cancelled.")
        );

        // Even if bytes_received hits total_bytes while another item is still active, cap at 99.
        q.mark_item_completed("a", 1_000, 300);
        let mid = q.snapshot(300);
        assert_eq!(mid.state, SyncJobState::Syncing);
        assert!(mid.percent <= 99);
    }
}
