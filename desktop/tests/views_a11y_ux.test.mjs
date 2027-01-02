import { describe, it } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { createStore } from "../src/core/store.js";
import { FakeElement, installFakeDom } from "./helpers/fake_dom.mjs";

const sampleStatus = {
  version: "0.0.8",
  port: 8787,
  token: "abcdef1234567890",
  cert_sha256: "a".repeat(64),
  storage_root: "/Users/test/Lifelog",
  addresses: [{ ip: "100.64.0.10", kind: "Tailscale" }],
};

describe("Desktop views: ease of use, live feedback & accessibility", () => {
  it("sidebar shows live working status, counts, and navigates cleanly", async () => {
    const restore = installFakeDom();
    try {
      const { mountSidebar } = await import("../src/views/sidebar.js");
      const store = createStore({
        status: sampleStatus,
        sessions: [
          { session_id: "s1", stage: "Incoming", files: [] },
          { session_id: "s2", stage: "Archive", has_transcript: true, files: [] },
        ],
      });
      const el = new FakeElement("aside");
      const render = mountSidebar(el, store, { onImport() {}, onOpenSettings() {} });
      render(store.getState());

      const navBtns = el.querySelectorAll(".nav-item");
      assert.equal(navBtns.length, 3);
      assert.equal(navBtns[0].getAttribute("aria-current"), "page");

      // Active job updates sidebar live status copy clearly
      store.setJob("s1", "transcribing");
      render(store.getState());
      assert.match(el.querySelector(".sidebar-status-label").textContent, /Transcribing/i);

      await navBtns[1].click();
      assert.equal(store.getState().nav, "notes");
      assert.equal(store.getState().selectedId, null);
    } finally {
      restore();
    }
  });

  it("sidebar replaces simulated glyph canvas with live phone connection indicator (#112, #114)", async () => {
    const restore = installFakeDom();
    try {
      const { mountSidebar } = await import("../src/views/sidebar.js");
      const nowMs = 1_767_000_000_000;
      const store = createStore({
        status: { ...sampleStatus, active_uploads: 0, last_peer_seen_at_ms: null, last_upload_at_ms: null },
        sessions: [],
      });
      const el = new FakeElement("aside");
      const render = mountSidebar(el, store, {
        onImport() {},
        onOpenSettings() {},
        now: () => nowMs,
      });

      render(store.getState());
      assert.equal(el.querySelector(".glyph-mini-canvas"), null, "simulated LED canvas must be removed");
      const statusBtn = el.querySelector(".sidebar-status");
      assert.equal(statusBtn.getAttribute("data-connection-state"), "waiting");
      assert.equal(statusBtn.getAttribute("role"), null, "button must keep its native button role");
      const liveWrap = el.querySelector('[role="status"]');
      assert.ok(liveWrap, "live status region sits as sibling outside interactive button");
      assert.equal(liveWrap.getAttribute("aria-live"), "polite");
      assert.equal(statusBtn.querySelector('[role="status"]'), null, "avoid nesting role=status inside button");
      assert.match(statusBtn.getAttribute("aria-label"), /Waiting for phone/i);
      assert.match(el.querySelector(".sidebar-status-label").textContent, /Waiting for phone/i);

      // Indexing job uses valid active-dot glyph (never is-undefined)
      store.setJob("s_idx", "indexing");
      render(store.getState());
      assert.equal(el.querySelector(".connection-glyph").getAttribute("data-glyph"), "active-dot");
      store.setJob("s_idx", null);

      // NaN upload timestamp never leaks NaNd ago
      store.setState({
        status: {
          ...sampleStatus,
          active_uploads: 0,
          last_peer_seen_at_ms: nowMs - 10_000,
          last_upload_at_ms: Number.NaN,
        },
      });
      render(store.getState());
      assert.doesNotMatch(el.querySelector(".sidebar-status-sub").textContent, /NaN/i);

      // Recently seen authenticated peer -> connected
      store.setState({
        status: {
          ...sampleStatus,
          active_uploads: 0,
          last_peer_seen_at_ms: nowMs - 15_000,
          last_upload_at_ms: null,
        },
      });
      render(store.getState());
      assert.equal(statusBtn.getAttribute("data-connection-state"), "connected");
      assert.match(el.querySelector(".sidebar-status-label").textContent, /Phone connected/i);

      // Active upload -> receiving audio
      store.setState({
        status: {
          ...sampleStatus,
          active_uploads: 1,
          last_peer_seen_at_ms: nowMs - 1_000,
          last_upload_at_ms: null,
        },
      });
      render(store.getState());
      assert.equal(statusBtn.getAttribute("data-connection-state"), "transferring");
      assert.match(el.querySelector(".sidebar-status-label").textContent, /Receiving audio/i);

      // Peer stale (> 2 min) -> offline with relative last seen
      store.setState({
        status: {
          ...sampleStatus,
          active_uploads: 0,
          last_peer_seen_at_ms: nowMs - 5 * 60_000,
          last_upload_at_ms: null,
        },
      });
      render(store.getState());
      assert.equal(statusBtn.getAttribute("data-connection-state"), "offline");
      assert.match(el.querySelector(".sidebar-status-label").textContent, /Phone offline/i);
      assert.match(el.querySelector(".sidebar-status-sub").textContent, /5m ago/i);

      // Receiver error takes highest priority
      store.setState({
        status: {
          ...sampleStatus,
          receiver_error: "Port in use",
          active_uploads: 0,
          last_peer_seen_at_ms: nowMs - 1_000,
        },
      });
      render(store.getState());
      assert.equal(statusBtn.getAttribute("data-connection-state"), "error");
      assert.match(el.querySelector(".sidebar-status-label").textContent, /Connection issue/i);
    } finally {
      restore();
    }
  });

  it("sidebar gives all 6 phone connection states distinct non-color cues, pulse, and settings affordance (#120)", async () => {
    const restore = installFakeDom();
    try {
      const { mountSidebar } = await import("../src/views/sidebar.js");
      const nowMs = 1_767_000_000_000;
      const openedTabs = [];
      const store = createStore({
        status: { ...sampleStatus, active_uploads: 0, last_peer_seen_at_ms: null, last_upload_at_ms: null },
        sessions: [],
      });
      const el = new FakeElement("aside");
      const render = mountSidebar(el, store, {
        onImport() {},
        onOpenSettings(tab) {
          openedTabs.push(tab);
        },
        now: () => nowMs,
      });

      const cases = [
        {
          expectedState: "connected",
          expectedLabel: /Phone connected/i,
          expectedSub: /Last upload 1m ago/i,
          expectedPulsing: false,
          status: {
            ...sampleStatus,
            active_uploads: 0,
            last_peer_seen_at_ms: nowMs - 10_000,
            last_upload_at_ms: nowMs - 65_000,
          },
        },
        {
          expectedState: "transferring",
          expectedLabel: /Receiving audio/i,
          expectedSub: /Transferring from phone/i,
          expectedPulsing: true,
          status: {
            ...sampleStatus,
            active_uploads: 1,
            last_peer_seen_at_ms: nowMs - 1_000,
            last_upload_at_ms: null,
          },
        },
        {
          expectedState: "waiting",
          expectedLabel: /Waiting for phone/i,
          expectedSub: /Pair in Settings/i,
          expectedPulsing: false,
          status: {
            ...sampleStatus,
            active_uploads: 0,
            last_peer_seen_at_ms: null,
            last_upload_at_ms: null,
          },
        },
        {
          expectedState: "offline",
          expectedLabel: /Phone offline/i,
          expectedSub: /Last seen 2h ago/i,
          expectedPulsing: false,
          status: {
            ...sampleStatus,
            active_uploads: 0,
            last_peer_seen_at_ms: nowMs - 2 * 60 * 60_000,
            last_upload_at_ms: null,
          },
        },
        {
          expectedState: "error",
          expectedLabel: /Connection issue/i,
          expectedSub: /Click to inspect/i,
          expectedPulsing: false,
          status: {
            ...sampleStatus,
            receiver_error: "Port 8787 already in use",
            active_uploads: 0,
            last_peer_seen_at_ms: nowMs - 5_000,
          },
        },
        {
          expectedState: "local",
          expectedLabel: /Local mode/i,
          expectedSub: /Local import ready/i,
          expectedPulsing: false,
          status: {
            ...sampleStatus,
            addresses: [],
            active_uploads: 0,
            last_peer_seen_at_ms: null,
            last_upload_at_ms: null,
          },
        },
      ];

      const seenGlyphs = new Set();
      for (const c of cases) {
        store.setState({ status: c.status });
        render(store.getState());
        const statusBtn = el.querySelector(".sidebar-status");
        assert.equal(statusBtn.getAttribute("data-connection-state"), c.expectedState);
        assert.match(el.querySelector(".sidebar-status-label").textContent, c.expectedLabel);
        assert.match(el.querySelector(".sidebar-status-sub").textContent, c.expectedSub);

        const glyph = statusBtn.querySelector(".connection-glyph");
        assert.ok(glyph, `${c.expectedState} must render .connection-glyph instead of bare 7px dot`);
        assert.equal(glyph.getAttribute("aria-hidden"), "true");
        const glyphKey = glyph.getAttribute("data-glyph");
        assert.ok(glyphKey, `${c.expectedState} glyph must declare data-glyph`);
        seenGlyphs.add(glyphKey);

        assert.equal(
          statusBtn.classList.contains("is-pulsing"),
          c.expectedPulsing,
          `${c.expectedState} pulsing class mismatch`
        );

        const chevron = statusBtn.querySelector(".sidebar-status-chevron");
        assert.ok(chevron, "status control must show trailing chevron affordance");
        assert.equal(chevron.getAttribute("aria-hidden"), "true");

        const liveWrap = el.querySelector('[role="status"]');
        assert.equal(liveWrap.getAttribute("aria-live"), "polite");
        assert.equal(statusBtn.querySelector('[role="status"]'), null);
        assert.match(statusBtn.getAttribute("aria-label"), c.expectedLabel);
        assert.match(statusBtn.getAttribute("aria-label"), /Open connection settings/i);
      }

      assert.equal(seenGlyphs.size, 6, "all 6 connection states must use distinct glyph shapes/tokens");

      // Hostile edge cases: null status (starting), zero timestamp, clock skew, error over active upload
      store.setState({ status: null });
      render(store.getState());
      assert.equal(el.querySelector(".sidebar-status").getAttribute("data-connection-state"), "starting");
      assert.equal(el.querySelector(".connection-glyph").getAttribute("data-glyph"), "hollow-dot");
      assert.equal(el.querySelector(".sidebar-status").classList.contains("is-pulsing"), false);

      store.setState({
        status: { ...sampleStatus, active_uploads: 0, last_peer_seen_at_ms: 0, last_upload_at_ms: 0 },
      });
      render(store.getState());
      assert.equal(el.querySelector(".sidebar-status").getAttribute("data-connection-state"), "waiting");

      store.setState({
        status: { ...sampleStatus, active_uploads: 0, last_peer_seen_at_ms: nowMs + 60_000, last_upload_at_ms: nowMs + 30_000 },
      });
      render(store.getState());
      assert.equal(el.querySelector(".sidebar-status").getAttribute("data-connection-state"), "connected");
      assert.match(el.querySelector(".sidebar-status-sub").textContent, /just now/i);

      store.setState({
        status: { ...sampleStatus, receiver_error: "TLS failure", active_uploads: 2, last_peer_seen_at_ms: nowMs },
      });
      render(store.getState());
      assert.equal(el.querySelector(".sidebar-status").getAttribute("data-connection-state"), "error");
      assert.equal(el.querySelector(".sidebar-status").classList.contains("is-pulsing"), false);

      await el.querySelector(".sidebar-status").click();
      assert.deepEqual(openedTabs, ["phone"]);
    } finally {
      restore();
    }
  });

  it("session list shows clear empty copy when search matches nothing and marks active job", async () => {
    const restore = installFakeDom();
    try {
      const { mountSessionList } = await import("../src/views/session_list.js");
      const store = createStore({
        sessions: [{ session_id: "standup_mon", stage: "Incoming", files: [] }],
      });
      store.setJob("standup_mon", "transcribing");
      const el = new FakeElement("section");
      const list = mountSessionList(el, store);
      list.render(store.getState());

      const meta = el.querySelector(".session-row-meta");
      assert.equal(meta.textContent, "Transcribing…");
      const dot = el.querySelector(".status-dot");
      assert.equal(dot.getAttribute("aria-hidden"), "true");
      assert.equal(dot.classList.contains("amber"), true);

      store.setState({ search: "zzz-missing" });
      list.render(store.getState());
      assert.match(el.textContent, /No recordings match your search/i);
    } finally {
      restore();
    }
  });

  it("session list groups recordings by day, collapses older days, auto-expands on search, and shows On phone badge (#131)", async () => {
    const restore = installFakeDom();
    try {
      const { mountSessionList } = await import("../src/views/session_list.js");
      const nowMs = new Date(2026, 11, 30, 15, 0, 0).getTime();
      const todayMs = new Date(2026, 11, 30, 9, 15, 0).getTime();
      const yestMs = new Date(2026, 11, 29, 17, 45, 0).getTime();
      const store = createStore({
        sessions: [
          { session_id: "2026-12-30_local_standup", stage: "Incoming", files: [] },
        ],
        phoneRecordings: [
          {
            session_id: "2026-12-30_phone_memo",
            display_name: "Walk memo",
            recorded_at_ms: todayMs,
            duration_ms: 95_000,
            size_bytes: 512_000,
            sync_status: "on_phone",
          },
          {
            session_id: "2026-12-29_phone_lecture",
            display_name: "History lecture",
            recorded_at_ms: yestMs,
            duration_ms: 300_000,
            size_bytes: 2_048_000,
            sync_status: "on_phone",
          },
        ],
      });
      const el = new FakeElement("section");
      const list = mountSessionList(el, store, { now: () => nowMs });
      list.render(store.getState());

      const headers = el.querySelectorAll(".day-group-header");
      assert.equal(headers.length, 2);
      assert.equal(headers[0].getAttribute("aria-expanded"), "true", "most recent day expanded by default");
      assert.equal(headers[1].getAttribute("aria-expanded"), "false", "older days collapsed by default");
      const todayPanelId = headers[0].getAttribute("aria-controls");
      const yestPanelId = headers[1].getAttribute("aria-controls");
      assert.ok(todayPanelId && el.querySelector(`#${todayPanelId}`), "aria-controls must reference panel id");
      assert.ok(yestPanelId && el.querySelector(`#${yestPanelId}`), "collapsed aria-controls must reference panel id");
      assert.equal(el.querySelector(`#${todayPanelId}`).hidden, false);
      assert.equal(el.querySelector(`#${yestPanelId}`).hidden, true);
      assert.match(headers[0].textContent, /Today/);
      assert.match(headers[1].textContent, /Yesterday/);

      // On phone row displays badge (icon + text) and metadata
      const phoneRow = el.querySelector('[data-sync-status="on_phone"]');
      assert.ok(phoneRow, "on_phone row must render in Inbox");
      assert.match(phoneRow.querySelector(".on-phone-badge").textContent, /On phone/);
      assert.match(phoneRow.querySelector(".session-row-meta").textContent, /1:35/);

      // Expand Yesterday manually, verify in-place focus retention and state survives refresh
      headers[1].focus();
      await headers[1].click();
      assert.equal(document.activeElement, headers[1], "toggle keeps keyboard focus on same button");
      assert.equal(el.querySelectorAll(".day-group-header")[1].getAttribute("aria-expanded"), "true");
      assert.equal(el.querySelector(`#${yestPanelId}`).hidden, false);
      list.render(store.getState());
      assert.equal(el.querySelectorAll(".day-group-header")[1].getAttribute("aria-expanded"), "true");
      assert.equal(
        document.activeElement?.getAttribute("data-day-toggle"),
        "2026-12-29",
        "re-render restores focus to focused day header"
      );

      // Collapse Yesterday, then search matching yesterday auto-expands it; clicking during search must not corrupt saved manual state
      await el.querySelectorAll(".day-group-header")[1].click();
      assert.equal(el.querySelectorAll(".day-group-header")[1].getAttribute("aria-expanded"), "false");
      store.setState({ search: "History" });
      list.render(store.getState());
      const matchHeaders = el.querySelectorAll(".day-group-header");
      assert.equal(matchHeaders.length, 1);
      assert.equal(matchHeaders[0].getAttribute("aria-expanded"), "true");
      await matchHeaders[0].click();
      assert.equal(matchHeaders[0].getAttribute("aria-expanded"), "true", "search match stays expanded on click");

      store.setState({ search: "" });
      list.render(store.getState());
      assert.equal(el.querySelectorAll(".day-group-header")[1].getAttribute("aria-expanded"), "false");

      // Reduced-motion CSS disables .day-group-header transition
      const componentsCss = readFileSync(
        new URL("../src/styles/components.css", import.meta.url),
        "utf8"
      );
      const reducedMotionBlock = componentsCss.match(/@media\s*\(prefers-reduced-motion:\s*reduce\)\s*\{([\s\S]*?)\n\}/);
      assert.ok(reducedMotionBlock, "prefers-reduced-motion block must exist in components.css");
      assert.match(
        reducedMotionBlock[1],
        /\.day-group-header\s*\{\s*transition:\s*none;\s*\}/,
        ".day-group-header must disable transition under prefers-reduced-motion"
      );

      // On a fresh list where Yesterday was not manually collapsed, emptying Today auto-expands Yesterday
      const el2 = new FakeElement("section");
      const store2 = createStore({
        sessions: [{ session_id: "2026-12-30_local_standup", stage: "Incoming", files: [] }],
        phoneRecordings: [store.getState().phoneRecordings[1]],
      });
      const list2 = mountSessionList(el2, store2, { now: () => nowMs });
      list2.render(store2.getState());
      assert.equal(el2.querySelectorAll(".day-group-header")[1].getAttribute("aria-expanded"), "false");
      store2.setState({ sessions: [] });
      list2.render(store2.getState());
      const onlyHeaders = el2.querySelectorAll(".day-group-header");
      assert.equal(onlyHeaders.length, 1);
      assert.match(onlyHeaders[0].textContent, /Yesterday/);
      assert.equal(onlyHeaders[0].getAttribute("aria-expanded"), "true");
    } finally {
      restore();
    }
  });

  it("inspector disables playback for On phone metadata-only recordings (#131)", async () => {
    const restore = installFakeDom();
    try {
      const { mountInspector } = await import("../src/views/inspector.js");
      const store = createStore({
        nav: "inbox",
        sessions: [],
        phoneRecordings: [
          {
            session_id: "2026-12-30_remote",
            display_name: "Voice memo on phone",
            recorded_at_ms: new Date(2026, 11, 30, 10, 0, 0).getTime(),
            duration_ms: 60_000,
            size_bytes: 256_000,
            sync_status: "on_phone",
          },
        ],
      });
      const el = new FakeElement("main");
      const render = mountInspector(el, store, {
        onTranscribe() {},
        onSummarize() {},
        onImport() {},
        onOpenSettings() {},
      });
      render(store.getState());

      assert.match(el.querySelector(".doc-title").textContent, /Voice memo on phone/);
      assert.match(el.querySelector(".on-phone-badge").textContent, /On phone/);
      const playBtn = el.querySelector(".play-toggle");
      assert.ok(playBtn, "shows disabled Play button for On phone recording");
      assert.equal(playBtn.disabled, true);
      assert.match(el.querySelector(".audio-disabled-note").textContent, /still on your phone/i);
    } finally {
      restore();
    }
  });

  it("inspector labels its tablist, disables duplicate actions, and explains empty state", async () => {
    const restore = installFakeDom();
    try {
      const { mountInspector } = await import("../src/views/inspector.js");
      const store = createStore({
        sessions: [
          {
            session_id: "call_notes",
            stage: "Incoming",
            files: [{ filename: "part_001.ogg", size_bytes: 2048 }],
          },
        ],
      });
      store.setJob("call_notes", "transcribing");
      const el = new FakeElement("main");
      const render = mountInspector(el, store, {
        onTranscribe() {},
        onSummarize() {},
        onImport() {},
        onOpenSettings() {},
      });
      render(store.getState());

      const tablist = el.querySelector('[role="tablist"]');
      assert.ok(tablist, "inspector segmented control needs role=tablist");
      assert.ok(tablist.getAttribute("aria-label"), "inspector tablist needs an accessible label");

      const primaryBtn = el.querySelectorAll("button").find((b) => b.classList.contains("primary"));
      assert.equal(primaryBtn.disabled, true);
      assert.equal(primaryBtn.textContent, "Transcribing…");

      // Clearing search result with no match shows calm empty guidance instead of stale session
      store.setState({ search: "does-not-exist" });
      render(store.getState());
      assert.match(el.textContent, /Select a recording on the left/i);
    } finally {
      restore();
    }
  });

  it("settings modal exposes proper ARIA tablist, label bindings, QR label, and live feedback", async () => {
    const restore = installFakeDom();
    try {
      const { mountSettingsModal } = await import("../src/views/settings_modal.js");
      const store = createStore({
        status: sampleStatus,
        llmConfig: {
          base_url: "http://127.0.0.1:11434/v1",
          model: "qwen2.5:7b",
          has_api_key: true,
          auto_extract: false,
        },
      });
      const dialog = new FakeElement("dialog");
      const modal = mountSettingsModal(dialog, store, { onRefreshAll: async () => {} });
      modal.open("phone");

      assert.equal(dialog.open, true);
      const tablist = dialog.querySelector('[role="tablist"]');
      assert.ok(tablist, "settings tab bar must have role=tablist");
      assert.ok(tablist.getAttribute("aria-label"), "settings tablist needs aria-label");
      const tabs = dialog.querySelectorAll('[role="tab"]');
      assert.equal(tabs.length, 5);
      assert.equal(tabs[0].getAttribute("aria-selected"), "true");
      assert.equal(tabs[1].getAttribute("aria-selected"), "false");

      const qr = dialog.querySelector(".qr-canvas");
      assert.equal(qr.getAttribute("aria-label"), "Pairing QR code");

      const labels = dialog.querySelectorAll("label");
      for (const lbl of labels) {
        const targetId = lbl.getAttribute("for");
        assert.ok(targetId, `label "${lbl.textContent}" must bind htmlFor to its control`);
        assert.ok(dialog.querySelector(`#${targetId}`), `missing control #${targetId}`);
      }

      // AI Notes tab: labels bound + feedback region announces politely
      await tabs[2].click();
      assert.equal(tabs[2].getAttribute("aria-selected"), "true");
      const aiLabels = dialog.querySelectorAll("label").filter((l) => l.getAttribute("for") || l.querySelector("input"));
      assert.ok(aiLabels.length >= 4);
      const liveRegion = dialog.querySelector('[aria-live="polite"]');
      assert.ok(liveRegion, "AI probe/save feedback must expose aria-live=polite");

      // Memory tab: labels bound + feedback region announces politely
      await tabs[3].click();
      assert.equal(tabs[3].getAttribute("aria-selected"), "true");
      const memLabels = dialog.querySelectorAll("label");
      for (const lbl of memLabels) {
        const targetId = lbl.getAttribute("for");
        assert.ok(targetId, `memory label "${lbl.textContent}" must bind htmlFor`);
        assert.ok(dialog.querySelector(`#${targetId}`), `missing control #${targetId}`);
      }
      assert.ok(dialog.querySelector('[aria-live="polite"]'), "memory status must expose aria-live=polite");

      // Updates tab: feedback region announces politely
      await tabs[4].click();
      assert.ok(dialog.querySelector('[aria-live="polite"]'), "update status must expose aria-live=polite");
    } finally {
      restore();
    }
  });

  it("settings modal surfaces clipboard and token-reset errors instead of failing silently", async () => {
    const restore = installFakeDom({
      clipboardWrite: async () => {
        throw new Error("clipboard blocked");
      },
      onInvoke: async (cmd) => {
        if (cmd === "rotate_token") throw new Error("permission denied");
        return null;
      },
    });
    try {
      const { mountSettingsModal } = await import("../src/views/settings_modal.js");
      const store = createStore({ status: sampleStatus });
      const dialog = new FakeElement("dialog");
      const modal = mountSettingsModal(dialog, store, { onRefreshAll: async () => {} });
      modal.open("phone");

      const copyBtn = dialog.querySelectorAll("button").find((b) => b.textContent === "Copy");
      await copyBtn.click();
      assert.match(store.getState().globalError, /clipboard blocked/i);

      const resetBtn = dialog.querySelectorAll("button").find((b) => b.textContent === "Reset Key");
      // First click only arms confirmation (does not call rotate_token yet)
      await resetBtn.click();
      assert.equal(resetBtn.textContent, "Confirm Reset?");
      // Second click executes and surfaces error cleanly
      await resetBtn.click();
      assert.match(store.getState().globalError, /permission denied/i);
    } finally {
      restore();
    }
  });

  it("inspector audio player shows playing state, real waveform, keyboard scrub, and preserves playback across tabs", async () => {
    const restore = installFakeDom();
    try {
      const { mountInspector } = await import("../src/views/inspector.js");
      const store = createStore({
        nav: "notes",
        sessions: [
          {
            session_id: "lecture_01",
            stage: "Archive",
            has_transcript: true,
            has_summary_txt: false,
            files: [
              { filename: "part_001.ogg", size_bytes: 4096 },
              { filename: "transcript.json", size_bytes: 256 },
            ],
          },
        ],
      });

      let fakeAudio;
      let revokedCount = 0;
      let loadCalls = 0;
      const el = new FakeElement("main");
      const render = mountInspector(el, store, {
        onTranscribe() {},
        onSummarize() {},
        onImport() {},
        onOpenSettings() {},
        audioPlayerOptions: {
          loadAudioBytes: async () => {
            loadCalls += 1;
            return new Uint8Array([79, 103, 103, 83]);
          },
          decodePeaks: async () => ({
            peaks: [0.1, 0.9, 0.5, 0.0, 0.7, 0.2],
            duration: 90,
          }),
          createObjectUrl: () => "blob:mock-audio-1",
          revokeObjectUrl: () => {
            revokedCount += 1;
          },
          createAudioElement: () => {
            const listeners = new Map();
            fakeAudio = {
              preload: "",
              src: "",
              duration: 90,
              currentTime: 0,
              ended: false,
              addEventListener(t, fn) {
                const list = listeners.get(t) ?? [];
                list.push(fn);
                listeners.set(t, list);
              },
              async play() {
                for (const fn of listeners.get("play") ?? []) fn();
              },
              pause() {
                for (const fn of listeners.get("pause") ?? []) fn();
              },
              emit(t) {
                for (const fn of listeners.get(t) ?? []) fn();
              },
            };
            return fakeAudio;
          },
        },
      });
      render(store.getState());

      const deck = el.querySelector(".audio-deck");
      assert.ok(deck, "playable session renders inline audio deck");
      const playBtn = deck.querySelector(".play-toggle");
      const slider = deck.querySelector('[role="slider"]');
      assert.equal(playBtn.getAttribute("aria-pressed"), "false");
      assert.equal(deck.querySelector('[role="status"]').textContent, "Ready");

      await playBtn.click();
      assert.equal(loadCalls, 1);
      assert.equal(deck.classList.contains("is-playing"), true);
      assert.equal(playBtn.getAttribute("aria-pressed"), "true");
      assert.equal(playBtn.textContent, "Pause");
      assert.equal(deck.querySelector('[role="status"]').textContent, "Playing");
      assert.equal(deck.querySelectorAll(".waveform-bar").length, 6);
      assert.equal(deck.querySelector(".audio-time").textContent, "0:00 / 1:30");

      // Keyboard scrub moves playhead and played bars honestly
      await slider.dispatchEvent("keydown", { key: "ArrowRight" });
      assert.equal(fakeAudio.currentTime, 5);
      assert.equal(deck.querySelector(".audio-time").textContent, "0:05 / 1:30");

      // Switching Notes -> Transcript keeps the exact same active player alive
      const tabs = el.querySelectorAll('[role="tab"]');
      await tabs[1].click();
      render(store.getState());
      assert.equal(el.querySelector(".audio-deck"), deck);
      assert.equal(revokedCount, 0);

      await playBtn.click();
      assert.equal(deck.classList.contains("is-paused"), true);
      assert.equal(playBtn.getAttribute("aria-pressed"), "false");
      assert.equal(deck.querySelector('[role="status"]').textContent, "Paused");

      // Filtering session out cleanly disposes & revokes blob URL
      store.setState({ search: "no-match" });
      render(store.getState());
      assert.equal(revokedCount, 1);
    } finally {
      restore();
    }
  });

  it("audio player keeps empty baseline on decode failure and surfaces playback errors", async () => {
    const restore = installFakeDom();
    try {
      const { createAudioPlayer } = await import("../src/components/audio_player.js");
      const player = createAudioPlayer(
        "s_err",
        { filename: "broken.ogg", size_bytes: 12 },
        {
          loadAudioBytes: async () => {
            throw new Error("Audio file not found");
          },
          createObjectUrl: () => "blob:never",
          revokeObjectUrl: () => {},
        }
      );
      await player.togglePlay();
      const state = player.getState();
      assert.equal(state.mode, "error");
      assert.equal(state.peakCount, 0);
      assert.equal(player.element.querySelectorAll(".waveform-bar").length, 0);
      assert.match(player.element.querySelector('[role="alert"]').textContent, /Audio file not found/i);
      assert.equal(player.element.querySelector(".play-toggle").disabled, false);
      player.dispose();
    } finally {
      restore();
    }
  });

  it("settings updates tab installs in place via Update & Restart and only offers manual link after failure", async () => {
    const calls = [];
    let shouldFailInstall = false;
    const origFetch = globalThis.fetch;
    globalThis.fetch = async () => ({
      ok: true,
      status: 200,
      json: async () => [
        {
          tag_name: "v0.0.99-beta.1",
          draft: false,
          prerelease: true,
          html_url: "https://github.com/weiihengg/audio-lifelog/releases/tag/v0.0.99-beta.1",
          assets: [
            {
              name: "Audio-Lifelog_0.0.99-beta.1_aarch64.dmg",
              browser_download_url:
                "https://github.com/weiihengg/audio-lifelog/releases/download/v0.0.99-beta.1/Audio-Lifelog_0.0.99-beta.1_aarch64.dmg",
              digest: `sha256:${"b".repeat(64)}`,
            },
          ],
        },
      ],
    });
    const restore = installFakeDom({
      onInvoke: async (cmd, args) => {
        calls.push({ cmd, args });
        if (cmd === "install_desktop_update") {
          if (shouldFailInstall) throw new Error("Disk full");
          return {
            status: "restarting",
            mode: "direct-dmg",
            message: "Installing update in place and restarting automatically…",
          };
        }
        return null;
      },
    });
    try {
      const { mountSettingsModal } = await import("../src/views/settings_modal.js");
      const store = createStore({ status: sampleStatus, updateChannel: "beta" });

      // Happy path: calls install_desktop_update, never open_external_url
      const dialog = new FakeElement("dialog");
      const modal = mountSettingsModal(dialog, store, { onRefreshAll: async () => {} });
      modal.open("updates");

      const checkBtn = dialog.querySelectorAll("button").find((b) => b.textContent === "Check for Updates");
      await checkBtn.click();

      const installBtn = dialog.querySelectorAll("button").find((b) => b.textContent === "Update & Restart");
      assert.ok(installBtn, "primary update action must be Update & Restart, never Download Update");
      assert.equal(
        dialog.querySelectorAll("button").find((b) => b.textContent === "Open release page"),
        undefined,
        "manual release page link must stay hidden before any failure"
      );

      await installBtn.click();
      assert.equal(calls.filter((c) => c.cmd === "install_desktop_update").length, 1);
      assert.equal(calls.filter((c) => c.cmd === "open_external_url").length, 0);
      assert.match(dialog.querySelector('[role="status"]').textContent, /restarting automatically/i);

      // Failure path: surfaces error and reveals secondary manual recovery button
      shouldFailInstall = true;
      const dialog2 = new FakeElement("dialog");
      const modal2 = mountSettingsModal(dialog2, store, { onRefreshAll: async () => {} });
      modal2.open("updates");
      const checkBtn2 = dialog2.querySelectorAll("button").find((b) => b.textContent === "Check for Updates");
      await checkBtn2.click();
      const retryBtn = dialog2.querySelectorAll("button").find((b) => b.textContent === "Update & Restart");
      assert.ok(retryBtn);
      await retryBtn.click();
      assert.match(dialog2.querySelector('[role="status"]').textContent, /Automatic update failed:.*Disk full/i);
      const fallbackBtn = dialog2.querySelectorAll("button").find((b) => b.textContent === "Open release page");
      assert.ok(fallbackBtn, "manual recovery button appears only after automatic update fails");
    } finally {
      globalThis.fetch = origFetch;
      restore();
    }
  });

  it("settings updates tab disables controls while checking and installing so concurrent actions cannot race", async () => {
    let resolveCheck;
    const origFetch = globalThis.fetch;
    globalThis.fetch = () =>
      new Promise((resolve) => {
        resolveCheck = resolve;
      });
    const restore = installFakeDom();
    try {
      const { mountSettingsModal } = await import("../src/views/settings_modal.js");
      const store = createStore({ status: sampleStatus, updateChannel: "stable" });
      const dialog = new FakeElement("dialog");
      const modal = mountSettingsModal(dialog, store, { onRefreshAll: async () => {} });
      modal.open("updates");

      const checkBtn = dialog.querySelectorAll("button").find((b) => b.textContent === "Check for Updates");
      const pendingClick = checkBtn.click();

      // After re-render while fetch is in flight, both check and channel buttons must stay disabled.
      const renderedCheckBtn = dialog.querySelectorAll("button").find((b) => b.textContent === "Checking…");
      assert.ok(renderedCheckBtn, "check button must show Checking… while request is in flight");
      assert.equal(renderedCheckBtn.disabled, true, "check button must remain disabled while checking");
      const channelBtns = dialog
        .querySelectorAll(".seg-btn")
        .filter((b) => b.textContent === "Stable" || b.textContent === "Beta");
      assert.equal(channelBtns.length, 2);
      assert.equal(channelBtns.every((b) => b.disabled), true, "channel buttons must be disabled while checking");

      resolveCheck({
        ok: true,
        status: 200,
        json: async () => [],
      });
      await pendingClick;

      const settledCheckBtn = dialog.querySelectorAll("button").find((b) => b.textContent === "Check for Updates");
      assert.equal(settledCheckBtn.disabled, false, "check button re-enables once check completes");
      assert.equal(
        dialog
          .querySelectorAll(".seg-btn")
          .filter((b) => b.textContent === "Stable" || b.textContent === "Beta")
          .every((b) => !b.disabled),
        true,
        "channel buttons re-enable once check completes"
      );
    } finally {
      globalThis.fetch = origFetch;
      restore();
    }
  });

  it("settings updates tab fails closed when a release asset lacks a SHA-256 digest", async () => {
    const calls = [];
    const origFetch = globalThis.fetch;
    globalThis.fetch = async () => ({
      ok: true,
      status: 200,
      json: async () => [
        {
          tag_name: "v0.0.99-beta.2",
          draft: false,
          prerelease: true,
          html_url: "https://github.com/weiihengg/audio-lifelog/releases/tag/v0.0.99-beta.2",
          assets: [
            {
              name: "Audio-Lifelog_0.0.99-beta.2_aarch64.dmg",
              browser_download_url:
                "https://github.com/weiihengg/audio-lifelog/releases/download/v0.0.99-beta.2/Audio-Lifelog_0.0.99-beta.2_aarch64.dmg",
            },
          ],
        },
      ],
    });
    const restore = installFakeDom({
      onInvoke: async (cmd, args) => {
        calls.push({ cmd, args });
        return null;
      },
    });
    try {
      const { mountSettingsModal } = await import("../src/views/settings_modal.js");
      const store = createStore({ status: sampleStatus, updateChannel: "beta" });
      const dialog = new FakeElement("dialog");
      const modal = mountSettingsModal(dialog, store, { onRefreshAll: async () => {} });
      modal.open("updates");

      const checkBtn = dialog.querySelectorAll("button").find((b) => b.textContent === "Check for Updates");
      await checkBtn.click();

      assert.equal(
        dialog.querySelectorAll("button").find((b) => b.textContent === "Update & Restart"),
        undefined,
        "must not offer Update & Restart when SHA-256 checksum is missing"
      );
      assert.match(dialog.querySelector('[role="status"]').textContent, /SHA-256|checksum/i);
      const fallbackBtn = dialog.querySelectorAll("button").find((b) => b.textContent === "Open release page");
      assert.ok(fallbackBtn, "manual recovery link should appear when update is blocked for missing checksum");
      assert.equal(calls.filter((c) => c.cmd === "install_desktop_update").length, 0);
    } finally {
      globalThis.fetch = origFetch;
      restore();
    }
  });

  it("settings updates tab re-enables controls if the app does not exit after update succeeds", async (t) => {
    t.mock.timers.enable({ apis: ["setTimeout"] });
    const origFetch = globalThis.fetch;
    globalThis.fetch = async () => ({
      ok: true,
      status: 200,
      json: async () => [
        {
          tag_name: "v0.0.99-beta.3",
          draft: false,
          prerelease: true,
          html_url: "https://github.com/weiihengg/audio-lifelog/releases/tag/v0.0.99-beta.3",
          assets: [
            {
              name: "Audio-Lifelog_0.0.99-beta.3_aarch64.dmg",
              browser_download_url:
                "https://github.com/weiihengg/audio-lifelog/releases/download/v0.0.99-beta.3/Audio-Lifelog_0.0.99-beta.3_aarch64.dmg",
              digest: `sha256:${"c".repeat(64)}`,
            },
          ],
        },
      ],
    });
    const restore = installFakeDom({
      onInvoke: async (cmd) => {
        if (cmd === "install_desktop_update") {
          return {
            status: "restarting",
            mode: "direct-dmg",
            message: "Installing update in place and restarting automatically…",
          };
        }
        return null;
      },
    });
    try {
      const { mountSettingsModal } = await import("../src/views/settings_modal.js");
      const store = createStore({ status: sampleStatus, updateChannel: "beta" });
      const dialog = new FakeElement("dialog");
      const modal = mountSettingsModal(dialog, store, { onRefreshAll: async () => {} });
      modal.open("updates");

      const checkBtn = dialog.querySelectorAll("button").find((b) => b.textContent === "Check for Updates");
      await checkBtn.click();
      const installBtn = dialog.querySelectorAll("button").find((b) => b.textContent === "Update & Restart");
      await installBtn.click();

      // Immediately after success, controls remain disabled briefly while exit runs.
      const busyBtn = dialog.querySelectorAll("button").find((b) => b.textContent === "Installing…");
      assert.ok(busyBtn);
      assert.equal(busyBtn.disabled, true);

      // If the app is still alive after the restart watchdog expires, controls recover.
      t.mock.timers.tick(5000);
      const recoveredCheck = dialog.querySelectorAll("button").find((b) => b.textContent === "Check for Updates");
      assert.equal(recoveredCheck.disabled, false, "check button must recover if app did not exit");
      const recoveredInstall = dialog.querySelectorAll("button").find((b) => b.textContent === "Update & Restart");
      assert.equal(recoveredInstall.disabled, false, "install button must recover if app did not exit");
      assert.ok(
        dialog.querySelectorAll("button").find((b) => b.textContent === "Open release page"),
        "manual recovery link should appear if app failed to restart"
      );
    } finally {
      globalThis.fetch = origFetch;
      restore();
    }
  });

  it("session list renders Sync All from Phone (N) and per-row Import for on_phone items (#132)", async () => {
    const restore = installFakeDom();
    try {
      const { mountSessionList } = await import("../src/views/session_list.js");
      const syncAllCalls = [];
      const importCalls = [];
      const nowMs = new Date(2026, 11, 30, 15, 0, 0).getTime();
      const store = createStore({
        sessions: [{ session_id: "2026-12-30_local", stage: "Incoming", files: [] }],
        phoneRecordings: [
          {
            session_id: "2026-12-30_phone_a",
            display_name: "Morning walk",
            recorded_at_ms: nowMs - 1000,
            duration_ms: 60_000,
            size_bytes: 512_000,
            sync_status: "on_phone",
          },
          {
            session_id: "2026-12-30_phone_b",
            display_name: "Standup",
            recorded_at_ms: nowMs - 2000,
            duration_ms: 120_000,
            size_bytes: 1_024_000,
            sync_status: "on_phone",
          },
        ],
      });
      const el = new FakeElement("section");
      const list = mountSessionList(el, store, {
        now: () => nowMs,
        onSyncAllPhone: () => syncAllCalls.push("all"),
        onImportPhone: (ids) => importCalls.push(ids),
      });
      list.render(store.getState());

      const syncAllBtn = el.querySelector(".sync-all-btn");
      assert.ok(syncAllBtn);
      assert.equal(syncAllBtn.hidden, false);
      assert.equal(syncAllBtn.textContent, "Queue Phone Sync (2)");
      await syncAllBtn.click();
      assert.deepEqual(syncAllCalls, ["all"]);

      const importBtns = el.querySelectorAll(".on-phone-import-btn");
      assert.equal(importBtns.length, 2);
      await importBtns[0].click();
      assert.deepEqual(importCalls, [["2026-12-30_phone_a"]]);

      // While syncing, buttons disable cleanly with Waiting… label.
      store.setState({
        phoneSync: { state: "syncing", completed_count: 0, total_count: 2, percent: 10 },
      });
      list.render(store.getState());
      assert.equal(el.querySelector(".sync-all-btn").disabled, true);
      assert.equal(el.querySelectorAll(".on-phone-import-btn")[0].disabled, true);
      assert.equal(el.querySelectorAll(".on-phone-import-btn")[0].textContent, "Waiting…");
    } finally {
      restore();
    }
  });

  it("sync banner exposes progressbar ARIA, metrics, Cancel, Dismiss, and plain-English states (#132)", async () => {
    const restore = installFakeDom();
    try {
      const { mountSyncBanner } = await import("../src/views/sync_banner.js");
      let cancelled = 0;
      let dismissed = 0;
      const el = new FakeElement("div");
      const render = mountSyncBanner(el, {
        onCancel: () => {
          cancelled += 1;
        },
        onDismiss: () => {
          dismissed += 1;
        },
      });

      // Idle hides banner.
      render({ phoneSync: { state: "idle" }, phoneSyncDismissedAtMs: 0 });
      assert.equal(el.hidden, true);

      // Syncing shows progressbar + metrics + Cancel button.
      render({
        phoneSync: {
          state: "syncing",
          completed_count: 1,
          failed_count: 0,
          total_count: 3,
          bytes_received: 2 * 1024 * 1024,
          total_bytes: 6 * 1024 * 1024,
          speed_bps: 1024 * 1024,
          eta_secs: 4,
          percent: 33,
          updated_at_ms: 1000,
        },
        phoneSyncDismissedAtMs: 0,
      });
      assert.equal(el.hidden, false);
      assert.equal(el.getAttribute("role"), null, "outer container must not wrap progressbar in role=status");
      const statusCopy = el.querySelector('[role="status"]');
      assert.ok(statusCopy, "status text copy must have its own polite live region");
      assert.equal(statusCopy.getAttribute("aria-live"), "polite");
      const bar = el.querySelector('[role="progressbar"]');
      assert.ok(bar);
      assert.equal(bar.getAttribute("aria-live"), "off");
      assert.equal(bar.getAttribute("aria-valuenow"), "33");
      assert.equal(el.querySelector(".sync-banner-percent").textContent, "33%");
      const metrics = el.querySelector(".sync-banner-metrics").textContent;
      assert.match(metrics, /1 of 3/);
      assert.match(metrics, /2\.0 MB of 6\.0 MB/);
      assert.match(metrics, /1\.0 MB\/s/);
      assert.match(metrics, /~4s left/);

      const cancelBtn = el.querySelectorAll("button").find((b) => b.textContent === "Cancel");
      assert.equal(cancelBtn.hidden, false);
      await cancelBtn.click();
      assert.equal(cancelled, 1);

      // Cancelling disables Cancel button.
      render({
        phoneSync: {
          state: "cancelling",
          completed_count: 1,
          total_count: 3,
          percent: 33,
          updated_at_ms: 1200,
        },
        phoneSyncDismissedAtMs: 0,
      });
      const cancellingBtn = el.querySelectorAll("button").find((b) => b.textContent === "Cancelling…");
      assert.equal(cancellingBtn.disabled, true);

      // Terminal state hides Cancel and shows Dismiss.
      render({
        phoneSync: {
          state: "completed",
          completed_count: 3,
          total_count: 3,
          percent: 100,
          updated_at_ms: 2000,
        },
        phoneSyncDismissedAtMs: 0,
      });
      assert.match(el.querySelector(".sync-banner-title").textContent, /Imported 3 recordings/i);
      const dismissBtn = el.querySelectorAll("button").find((b) => b.textContent === "Dismiss");
      assert.equal(dismissBtn.hidden, false);
      await dismissBtn.click();
      assert.equal(dismissed, 1);

      // Cancel-to-idle shows a dismissible confirmation toast with progress track hidden.
      render({
        phoneSync: {
          state: "idle",
          cancelled_count: 2,
          error: "Sync cancelled.",
          updated_at_ms: 3000,
        },
        phoneSyncDismissedAtMs: 0,
      });
      assert.equal(el.hidden, false);
      assert.equal(el.querySelector(".sync-banner-title").textContent, "Sync cancelled.");
      assert.equal(bar.hidden, true);
    } finally {
      restore();
    }
  });

  it("inspector transcript renders clickable timestamps that seek the inline player", async () => {
    const restore = installFakeDom({
      onInvoke: async (cmd) => {
        if (cmd === "get_session_file_text") {
          return JSON.stringify({
            segments: [
              { start: 12, text: "First spoken thought." },
              { start: 65, text: "Second spoken thought." },
            ],
          });
        }
        return null;
      },
    });
    try {
      const { mountInspector } = await import("../src/views/inspector.js");
      const store = createStore({
        nav: "notes",
        inspectorTab: "transcript",
        sessions: [
          {
            session_id: "2027-01-02_interview",
            stage: "Archive",
            has_transcript: true,
            has_summary_txt: false,
            files: [
              { filename: "part_001.ogg", size_bytes: 4096 },
              { filename: "transcript.json", size_bytes: 256 },
            ],
          },
        ],
      });
      let fakeAudio;
      const el = new FakeElement("main");
      const render = mountInspector(el, store, {
        onTranscribe() {},
        onSummarize() {},
        onImport() {},
        onOpenSettings() {},
        audioPlayerOptions: {
          loadAudioBytes: async () => new Uint8Array([79, 103, 103, 83]),
          decodePeaks: async () => ({ peaks: [0.2, 0.8, 0.4], duration: 120 }),
          createObjectUrl: () => "blob:mock-tx",
          revokeObjectUrl: () => {},
          createAudioElement: () => {
            const listeners = new Map();
            fakeAudio = {
              preload: "",
              src: "",
              duration: 120,
              currentTime: 0,
              ended: false,
              addEventListener(t, fn) {
                const list = listeners.get(t) ?? [];
                list.push(fn);
                listeners.set(t, list);
              },
              async play() {
                for (const fn of listeners.get("play") ?? []) fn();
              },
              pause() {
                for (const fn of listeners.get("pause") ?? []) fn();
              },
            };
            return fakeAudio;
          },
        },
      });
      render(store.getState());
      await new Promise((r) => setTimeout(r, 10));

      const tsBtns = el.querySelectorAll(".transcript-ts");
      assert.equal(tsBtns.length, 2);
      assert.equal(tsBtns[1].textContent, "1:05");
      assert.equal(tsBtns[1].getAttribute("aria-label"), "Jump to 1:05");
      assert.equal(el.querySelector('[role="tabpanel"]').getAttribute("aria-labelledby"), "inspector-tab-transcript");

      await tsBtns[1].click();
      assert.equal(fakeAudio.currentTime, 65);
    } finally {
      restore();
    }
  });
});
