import { describe, it } from "node:test";
import assert from "node:assert/strict";
import { createStore } from "../src/core/store.js";
import { applyProgressEvent } from "../src/core/model_catalog.js";
import { FakeElement, installFakeDom } from "./helpers/fake_dom.mjs";

function makeFixtureCatalog() {
  return {
    models: [
      {
        spec: {
          id: "whisper-base",
          display_name: "Whisper Base",
          family: "whisper",
          family_label: "Whisper (99 languages)",
          total_bytes: 147_951_465,
          wer_percent: 4.5,
          accuracy_percent: 95.5,
          benchmark_source: "whisper.cpp LibriSpeech benchmark",
          quantized_caveat: null,
          working_memory_label: "~0.5 GB",
          license: "MIT",
          attribution: "OpenAI Whisper weights converted to GGML.",
          is_default: false,
          highlight_tag: null,
          hashes_verified: true,
        },
        state: "downloaded",
        percent: 100,
        downloaded_bytes: 147_951_465,
        speed_bytes_per_sec: 0,
        eta_seconds: null,
        is_selected: true,
        is_recommended: false,
        recommendation_reason: null,
        needs_redownload: false,
        error_code: null,
        error_message: null,
      },
      {
        spec: {
          id: "whisper-large-v3-q5_0",
          display_name: "Whisper Large v3 (q5_0)",
          family: "whisper",
          family_label: "Whisper (99 languages)",
          total_bytes: 1_081_140_203,
          wer_percent: 1.85,
          accuracy_percent: 98.15,
          benchmark_source: "whisper.cpp LibriSpeech benchmark",
          quantized_caveat: "q5_0 quantized.",
          working_memory_label: "~1.9 GB",
          license: "MIT",
          attribution: "OpenAI Whisper weights converted to GGML.",
          is_default: true,
          highlight_tag: "Default multilingual",
          hashes_verified: true,
        },
        state: "not_downloaded",
        percent: 0,
        downloaded_bytes: 0,
        speed_bytes_per_sec: 0,
        eta_seconds: null,
        is_selected: false,
        is_recommended: true,
        recommendation_reason: "Best accuracy for 16 GB RAM",
        needs_redownload: false,
        error_code: null,
        error_message: null,
      },
      {
        spec: {
          id: "parakeet-tdt-0.6b-v3",
          display_name: "Parakeet TDT 0.6B v3",
          family: "parakeet",
          family_label: "Parakeet (English + 24 EU)",
          total_bytes: 670_000_000,
          wer_percent: 1.93,
          accuracy_percent: 98.07,
          benchmark_source: "NVIDIA Hugging Face model card",
          quantized_caveat: null,
          working_memory_label: "~1.2 GB",
          license: "CC-BY-4.0",
          attribution: "NVIDIA Parakeet.",
          is_default: false,
          highlight_tag: "Fastest English",
          hashes_verified: false,
        },
        state: "not_downloaded",
        percent: 0,
        downloaded_bytes: 0,
        speed_bytes_per_sec: 0,
        eta_seconds: null,
        is_selected: false,
        is_recommended: false,
        recommendation_reason: null,
        needs_redownload: false,
        error_code: null,
        error_message: null,
      },
    ],
    selection: {
      selected_model_id: "whisper-base",
      needs_reselect: false,
      migration_note: null,
    },
    active_download_model_id: null,
    engine_status: {
      native_inference_available: false,
      note: "Active transcription uses verify_audio.py.",
      update_strategy: "Managed in-app.",
    },
  };
}

describe("Settings → Transcription model catalog UI", () => {
  it("keeps legacy whisperModel default engine-compatible and renders selector + catalog cards with ARIA", async () => {
    const restore = installFakeDom();
    const { ipc } = await import("../src/core/ipc.js");
    const origList = ipc.listTranscriptionModels;
    const origDelete = ipc.deleteTranscriptionModel;
    const origVerify = ipc.verifyTranscriptionModel;
    ipc.listTranscriptionModels = async () => makeFixtureCatalog();
    ipc.deleteTranscriptionModel = async () => ({
      ...makeFixtureCatalog(),
      models: makeFixtureCatalog().models.map((m) =>
        m.spec.id === "whisper-base" ? { ...m, state: "not_downloaded", is_selected: false } : m
      ),
    });
    ipc.verifyTranscriptionModel = async () => true;

    try {
      const { mountSettingsModal } = await import("../src/views/settings_modal.js");
      const store = createStore({
        modelCatalog: makeFixtureCatalog(),
      });
      assert.equal(store.getState().whisperModel, "base");

      const dialog = new FakeElement("dialog");
      const modal = mountSettingsModal(dialog, store, { onRefreshAll() {} });
      modal.open("transcription");

      // Legacy faster-whisper profile selector is present and defaults to "base".
      const select = dialog.querySelector("#whisper-profile-select");
      assert.ok(select, "legacy faster-whisper select must render");
      assert.equal(select.children.length, 4);

      // 3 fixture cards with role="meter" accuracy bars.
      const cards = dialog.querySelectorAll(".model-card");
      assert.equal(cards.length, 3);
      const meters = dialog.querySelectorAll('[role="meter"]');
      assert.equal(meters.length, 3);
      assert.equal(meters[0].getAttribute("aria-valuenow"), "95.50");

      // Default GGML badge is explicitly scoped to the native engine so users do not conflate it with Transcribe's base profile.
      assert.match(cards[1].textContent, /Default \(native engine\)/);

      // Active downloaded card has NO dead disabled "Active model" button; it exposes Verify + Delete.
      const baseCard = cards[0];
      const baseButtons = baseCard.querySelectorAll("button");
      assert.ok(baseButtons.some((b) => b.textContent === "Verify integrity"));
      assert.ok(baseButtons.some((b) => b.textContent === "Delete"));
      assert.equal(
        baseButtons.find((b) => b.textContent === "Active model"),
        undefined
      );

      // Parakeet card is honestly disabled with reason.
      const parakeetBtn = cards[2].querySelectorAll("button")[0];
      assert.equal(parakeetBtn.disabled, true);
      assert.equal(parakeetBtn.textContent, "Checksum pending");
      assert.match(cards[2].textContent, /pending live verification/i);

      // Two-step Delete announces confirmation prompt via aria-live status region.
      const delBtn = baseButtons.find((b) => b.textContent === "Delete");
      await delBtn.click();
      const status = dialog.querySelector('[role="status"]');
      assert.match(status.textContent, /Confirm Delete\?/i);
      const confirmBtn = dialog
        .querySelectorAll(".model-card")[0]
        .querySelectorAll("button")
        .find((b) => b.textContent === "Confirm Delete?");
      assert.ok(confirmBtn);
      await confirmBtn.click();
      // Deleting a GGML catalog model MUST NOT wipe legacy whisperModel.
      assert.equal(store.getState().whisperModel, "base");

      // Disables Delete when a transcription job is active.
      store.setState({ modelCatalog: makeFixtureCatalog() });
      store.setJob("s1", "transcribing");
      const activeDelBtn = dialog
        .querySelectorAll(".model-card")[0]
        .querySelectorAll("button")
        .find((b) => b.textContent === "Delete");
      assert.equal(activeDelBtn.disabled, true);
    } finally {
      ipc.listTranscriptionModels = origList;
      ipc.deleteTranscriptionModel = origDelete;
      ipc.verifyTranscriptionModel = origVerify;
      restore();
    }
  });

  it("patches progress bar in place without destroying card DOM nodes during downloads", async () => {
    const restore = installFakeDom();
    try {
      const { mountSettingsModal } = await import("../src/views/settings_modal.js");
      const downloadingCatalog = makeFixtureCatalog();
      downloadingCatalog.active_download_model_id = "whisper-large-v3-q5_0";
      downloadingCatalog.models[1] = {
        ...downloadingCatalog.models[1],
        state: "downloading",
        percent: 25,
        downloaded_bytes: 270_000_000,
        speed_bytes_per_sec: 10 * 1024 * 1024,
        eta_seconds: 80,
      };
      const store = createStore({ modelCatalog: downloadingCatalog });
      const dialog = new FakeElement("dialog");
      const modal = mountSettingsModal(dialog, store, { onRefreshAll() {} });
      modal.open("transcription");

      const barBefore = dialog.querySelector('[role="progressbar"]');
      const cancelBtnBefore = dialog
        .querySelectorAll(".model-card")[1]
        .querySelectorAll("button")
        .find((b) => b.textContent === "Cancel");
      assert.ok(barBefore);
      assert.ok(cancelBtnBefore);
      assert.equal(barBefore.getAttribute("aria-valuenow"), "25");

      // Progress tick updates same DOM node in place.
      const next = applyProgressEvent(store.getState().modelCatalog, {
        model_id: "whisper-large-v3-q5_0",
        state: "downloading",
        percent: 60,
        downloaded_bytes: 650_000_000,
        speed_bytes_per_sec: 12 * 1024 * 1024,
        eta_seconds: 35,
      });
      store.setState({ modelCatalog: next });

      const barAfter = dialog.querySelector('[role="progressbar"]');
      const cancelBtnAfter = dialog
        .querySelectorAll(".model-card")[1]
        .querySelectorAll("button")
        .find((b) => b.textContent === "Cancel");
      assert.equal(barAfter, barBefore, "progressbar DOM node must be patched in place");
      assert.equal(cancelBtnAfter, cancelBtnBefore, "Cancel button DOM node must survive progress ticks");
      assert.equal(barAfter.getAttribute("aria-valuenow"), "60");
    } finally {
      restore();
    }
  });

  it("shows retryable error state instead of eternal Loading when catalog fetch fails", async () => {
    const restore = installFakeDom();
    const { ipc } = await import("../src/core/ipc.js");
    const origList = ipc.listTranscriptionModels;
    let attempts = 0;
    ipc.listTranscriptionModels = async () => {
      attempts += 1;
      if (attempts === 1) throw new Error("backend unavailable");
      return makeFixtureCatalog();
    };

    try {
      const { mountSettingsModal } = await import("../src/views/settings_modal.js");
      const store = createStore({ modelCatalog: null, modelCatalogError: "", modelCatalogLoading: false });
      const dialog = new FakeElement("dialog");
      const modal = mountSettingsModal(dialog, store, { onRefreshAll() {} });
      modal.open("transcription");

      // Wait for initial async fetch failure to settle deterministically.
      await new Promise((r) => setImmediate(r));
      assert.match(dialog.textContent, /backend unavailable/i);
      const retryBtn = dialog
        .querySelectorAll("button")
        .find((b) => b.textContent === "Retry");
      assert.ok(retryBtn, "Retry button must be shown when catalog fetch fails");

      await retryBtn.click();
      await new Promise((r) => setImmediate(r));
      assert.equal(dialog.querySelectorAll(".model-card").length, 3);
    } finally {
      ipc.listTranscriptionModels = origList;
      restore();
    }
  });

  it("restores focus to matching model action button after structural re-render", async () => {
    const restore = installFakeDom();
    try {
      const { mountSettingsModal } = await import("../src/views/settings_modal.js");
      const store = createStore({ modelCatalog: makeFixtureCatalog() });
      const dialog = new FakeElement("dialog");
      const modal = mountSettingsModal(dialog, store, { onRefreshAll() {} });
      modal.open("transcription");

      const firstVerify = dialog
        .querySelectorAll(".model-card")[0]
        .querySelectorAll("button")
        .find((b) => b.dataset.action === "verify");
      assert.ok(firstVerify);
      globalThis.document.activeElement = firstVerify;

      let refocused = false;
      const origCreate = globalThis.document.createElement;
      globalThis.document.createElement = (tag) => {
        const el = origCreate(tag);
        const origFocus = el.focus?.bind(el);
        el.focus = () => {
          if (el.dataset?.modelId === "whisper-base" && el.dataset?.action === "verify") {
            refocused = true;
          }
          origFocus?.();
        };
        return el;
      };

      // Trigger structural re-render by flipping transcribing state.
      store.setJob("s1", "transcribing");
      assert.equal(refocused, true, "matching action button should receive focus after re-render");
      globalThis.document.createElement = origCreate;
    } finally {
      restore();
    }
  });
});
