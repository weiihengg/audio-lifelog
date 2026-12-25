import { invoke } from "@tauri-apps/api/core";
import { open } from "@tauri-apps/plugin-dialog";
import { checkLatestDesktopRelease, detectDesktopPlatform } from "./updater.js";
import QRCode from "qrcode";

let currentStatus = null;

async function renderQr() {
  if (!currentStatus) return;
  const select = document.getElementById("address-select");
  const host = select.value || "127.0.0.1";
  const payload = JSON.stringify({
    url: `https://${host}:${currentStatus.port}`,
    token: currentStatus.token,
    cert_sha256: currentStatus.cert_sha256,
  });
  const canvas = document.getElementById("qr-canvas");
  await QRCode.toCanvas(canvas, payload, { width: 140, margin: 1 });
}

async function refreshStatus() {
  currentStatus = await invoke("get_status");
  document.getElementById("version-badge").textContent = `v${currentStatus.version}`;
  document.getElementById("storage-path").textContent = currentStatus.storage_root;
  document.getElementById("token-display").textContent =
    currentStatus.token.slice(0, 8) + "…" + currentStatus.token.slice(-4);

  const select = document.getElementById("address-select");
  select.innerHTML = "";
  const addrs = currentStatus.addresses.length
    ? currentStatus.addresses
    : [{ kind: "local", ip: "127.0.0.1" }];
  for (const addr of addrs) {
    const opt = document.createElement("option");
    opt.value = addr.ip;
    opt.textContent = `${addr.ip}:${currentStatus.port} (${addr.kind})`;
    select.appendChild(opt);
  }
  await renderQr();
}

async function refreshSessions() {
  const sessions = await invoke("get_sessions");
  document.getElementById("session-count").textContent = `${sessions.length} sessions`;
  const list = document.getElementById("session-list");
  if (!sessions.length) {
    list.innerHTML = `<p class="muted empty">No sessions stored yet…</p>`;
    return;
  }
  list.innerHTML = "";
  for (const session of sessions) {
    const row = document.createElement("div");
    row.className = "transfer-item";
    const info = document.createElement("div");
    const title = document.createElement("strong");
    title.textContent = session.has_transcript
      ? `${session.session_id} (${session.stage} · Transcribed)`
      : `${session.session_id} (${session.stage})`;
    info.appendChild(title);

    const actions = document.createElement("div");
    actions.className = "btn-row";
    if (session.stage === "Incoming" || session.stage === "Processing") {
      const procBtn = document.createElement("button");
      procBtn.className = "btn small secondary";
      procBtn.textContent = session.stage === "Processing" ? "Retry Process" : "Process";
      procBtn.addEventListener("click", async () => {
        const errEl = document.getElementById("session-error");
        errEl.hidden = true;
        errEl.textContent = "";
        procBtn.disabled = true;
        procBtn.textContent = "Processing…";
        try {
          await invoke("process_session_command", { sessionId: session.session_id });
        } catch (err) {
          const msg = err instanceof Error ? err.message : String(err);
          errEl.textContent = `Processing failed for ${session.session_id}: ${msg}`;
          errEl.hidden = false;
        } finally {
          await refreshSessions();
        }
      });
      actions.appendChild(procBtn);
    }
    for (const file of session.files) {
      const btn = document.createElement("button");
      btn.className = "btn small secondary";
      btn.textContent = `Download ${file.filename}`;
      btn.addEventListener("click", async () => {
        const bytes = await invoke("get_session_file_bytes", {
          sessionId: session.session_id,
          filename: file.filename,
        });
        const blob = new Blob([new Uint8Array(bytes)]);
        const url = URL.createObjectURL(blob);
        const a = document.createElement("a");
        a.href = url;
        a.download = file.filename;
        a.click();
        URL.revokeObjectURL(url);
      });
      actions.appendChild(btn);
    }
    row.appendChild(info);
    row.appendChild(actions);
    list.appendChild(row);
  }
}

async function refreshTransfers() {
  const transfers = await invoke("get_transfers");
  document.getElementById("transfer-count").textContent = `${transfers.length} files`;
  const list = document.getElementById("transfer-list");
  if (!transfers.length) {
    list.innerHTML = `<p class="muted empty">Waiting for incoming sessions…</p>`;
    return;
  }
  list.innerHTML = "";
  for (const item of transfers) {
    const row = document.createElement("div");
    row.className = "transfer-item";
    row.innerHTML = `
      <div>
        <strong>${item.session_id}</strong> / ${item.filename}
        <div class="muted">${(item.size_bytes / 1024).toFixed(1)} KB · ${item.sha256.slice(0, 12)}…</div>
      </div>
      <span class="sha-ok">${item.verified ? "SHA-256 OK" : "UNVERIFIED"}</span>
    `;
    list.appendChild(row);
  }
}

document.getElementById("address-select").addEventListener("change", renderQr);

document.getElementById("copy-token-btn").addEventListener("click", async () => {
  if (currentStatus) {
    await navigator.clipboard.writeText(currentStatus.token);
  }
});

document.getElementById("rotate-token-btn").addEventListener("click", async () => {
  await invoke("rotate_token");
  await refreshStatus();
});

document.getElementById("choose-root-btn").addEventListener("click", async () => {
  const selected = await open({ directory: true, multiple: false });
  if (selected) {
    await invoke("set_storage_root", { path: selected });
    await refreshStatus();
  }
});

document.getElementById("reveal-root-btn").addEventListener("click", async () => {
  if (currentStatus) {
    await invoke("reveal_in_finder", { path: currentStatus.storage_root });
  }
});

const checkUpdateBtn = document.getElementById("check-update-btn");
const updateStatusEl = document.getElementById("update-status");
let pendingDownloadUrl = null;

checkUpdateBtn.addEventListener("click", async () => {
  if (pendingDownloadUrl) {
    window.open(pendingDownloadUrl, "_blank", "noopener,noreferrer");
    return;
  }

  checkUpdateBtn.disabled = true;
  updateStatusEl.textContent = "Checking…";
  try {
    const version = currentStatus?.version ?? "0.0.0";
    const result = await checkLatestDesktopRelease({
      currentVersion: version,
      platform: detectDesktopPlatform(navigator.userAgent),
    });
    updateStatusEl.textContent = result.message;
    if (result.status === "update-available" && result.downloadUrl) {
      pendingDownloadUrl = result.downloadUrl;
      checkUpdateBtn.textContent = `Download ${result.latestVersion}`;
    }
  } finally {
    checkUpdateBtn.disabled = false;
  }
});

refreshStatus();
refreshTransfers();
refreshSessions();
setInterval(() => {
  refreshTransfers();
  refreshSessions();
}, 3000);
