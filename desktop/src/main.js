import { invoke } from "@tauri-apps/api/core";
import { open } from "@tauri-apps/plugin-dialog";
import { check } from "@tauri-apps/plugin-updater";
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

document.getElementById("check-update-btn").addEventListener("click", async () => {
  try {
    const update = await check();
    if (update?.available) {
      await update.downloadAndInstall();
    }
  } catch (err) {
    console.warn("Update check failed:", err);
  }
});

refreshStatus();
refreshTransfers();
setInterval(refreshTransfers, 3000);
