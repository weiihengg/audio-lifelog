import { invoke } from "@tauri-apps/api/core";
import { listen } from "@tauri-apps/api/event";
import { open, save } from "@tauri-apps/plugin-dialog";

/** Thin boundary around Tauri IPC so views never import Tauri internals directly. */
export const ipc = {
  getStatus: () => invoke("get_status"),
  getSessions: () => invoke("get_sessions"),
  listPhoneRecordings: () => invoke("list_phone_recordings"),
  startPhoneSync: (sessionIds = null) => invoke("start_phone_sync", { sessionIds }),
  cancelPhoneSync: () => invoke("cancel_phone_sync"),
  getPhoneSyncStatus: () => invoke("get_phone_sync_status"),
  onPhoneSyncProgress: (handler) => listen("phone-sync-progress", (event) => handler(event.payload)),
  getLlmConfig: () => invoke("get_llm_config"),
  saveLlmConfig: (payload) => invoke("save_llm_config_command", payload),
  probeLlm: (payload) => invoke("probe_llm_connection", payload),
  getHindsightConfig: () => invoke("get_hindsight_config"),
  saveHindsightConfig: (payload) => invoke("save_hindsight_config_command", payload),
  probeHindsight: (payload) => invoke("probe_hindsight_connection", payload),
  retainSessionMemory: (sessionId) => invoke("retain_session_memory_command", { sessionId }),
  queryHindsight: (payload) => invoke("query_hindsight_command", payload),
  getSessionMetadata: (sessionId) => invoke("get_session_metadata", { sessionId }),
  processSession: (sessionId, whisperModel) =>
    invoke("process_session_command", { sessionId, whisperModel }),
  extractSummary: (sessionId) =>
    invoke("extract_session_summary_command", { sessionId }),
  getFileText: (sessionId, filename) =>
    invoke("get_session_file_text", { sessionId, filename }),
  getSessionAudioBytes: (sessionId, filename) =>
    invoke("get_session_audio_bytes", { sessionId, filename }),
  saveFileAs: async (sessionId, filename) => {
    const dest = await save({ defaultPath: filename });
    if (!dest) return null;
    return invoke("save_session_file_as", { sessionId, filename, destination: dest });
  },
  pickAndImportAudio: async () => {
    const selected = await open({
      multiple: false,
      filters: [{ name: "Audio", extensions: ["ogg", "opus", "m4a", "wav", "mp3"] }],
    });
    if (!selected) return null;
    return invoke("import_audio_file", { sourcePath: selected, sessionId: null });
  },
  chooseStorageRoot: async () => {
    const selected = await open({ directory: true, multiple: false });
    if (!selected) return null;
    return invoke("set_storage_root", { path: selected });
  },
  revealFolder: (sessionId = null) => invoke("reveal_in_finder", { sessionId }),
  rotateToken: () => invoke("rotate_token"),
  openExternalUrl: (url) => invoke("open_external_url", { url }),
  installDesktopUpdate: ({ downloadUrl, assetName = null, channel = "stable", expectedSha256 = null }) =>
    invoke("install_desktop_update", { downloadUrl, assetName, channel, expectedSha256 }),
  listTranscriptionModels: () => invoke("list_transcription_models"),
  selectTranscriptionModel: (modelId) =>
    invoke("select_transcription_model", { modelId }),
  downloadTranscriptionModel: (modelId) =>
    invoke("download_transcription_model", { modelId }),
  cancelTranscriptionModelDownload: (modelId) =>
    invoke("cancel_transcription_model_download", { modelId }),
  deleteTranscriptionModel: (modelId) =>
    invoke("delete_transcription_model", { modelId }),
  verifyTranscriptionModel: (modelId) =>
    invoke("verify_transcription_model", { modelId }),
  onTranscriptionModelProgress: (handler) =>
    listen("transcription-model-progress", (event) => handler(event.payload)),
};
