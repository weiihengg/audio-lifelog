import { GRID_SIZE, isInMask, renderGlyphFrame } from "../glyph_matrix.js";

const COLORS = {
  neutral: [29, 29, 31],
  amber: [178, 80, 0],
  crimson: [215, 0, 21],
  green: [29, 122, 54],
};

/**
 * Refined 28px–32px Braun-style live status emblem in the sidebar footer.
 * Reuses the exact 137-LED circular Glyph Matrix mask without dominating the workspace.
 */
export function mountGlyphIndicator(canvas, getMode) {
  const ctx = canvas.getContext("2d");
  if (!ctx) return () => {};

  const reduced =
    globalThis.matchMedia?.("(prefers-reduced-motion: reduce)")?.matches ?? false;
  const started = performance.now();
  let stopped = false;

  function draw() {
    const mode = getMode();
    const size = Math.min(canvas.width, canvas.height);
    const cell = size / GRID_SIZE;
    const pad = cell * 0.16;
    const r = cell * 0.24;
    ctx.clearRect(0, 0, canvas.width, canvas.height);

    const phase = reduced ? 0 : (performance.now() - started) / 1000;
    const frame = renderGlyphFrame(mode, phase);

    for (let y = 0; y < GRID_SIZE; y += 1) {
      for (let x = 0; x < GRID_SIZE; x += 1) {
        if (!isInMask(x, y)) continue;
        const idx = y * GRID_SIZE + x;
        const lvl = frame.brightness[idx];
        if (lvl <= 0.1) continue;
        const [cr, cg, cb] = COLORS[frame.accent[idx]] ?? COLORS.neutral;
        ctx.fillStyle = `rgba(${cr}, ${cg}, ${cb}, ${Math.min(1, lvl * 1.1).toFixed(2)})`;
        ctx.beginPath();
        ctx.roundRect(x * cell + pad, y * cell + pad, cell - pad * 2, cell - pad * 2, r);
        ctx.fill();
      }
    }
  }

  function loop() {
    if (stopped) return;
    if (!document.hidden) draw();
    if (!reduced) {
      setTimeout(() => requestAnimationFrame(loop), 90);
    }
  }

  draw();
  loop();
  return () => {
    stopped = true;
  };
}
