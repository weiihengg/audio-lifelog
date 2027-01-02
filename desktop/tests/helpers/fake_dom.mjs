/**
 * Minimal zero-dependency DOM + Tauri IPC shim for testing Desktop ESM views
 * at their public mount* seams under `node --test`.
 */
class FakeClassList {
  constructor() {
    this._set = new Set();
  }
  add(...names) {
    for (const n of names) if (n) this._set.add(n);
  }
  remove(...names) {
    for (const n of names) this._set.delete(n);
  }
  toggle(name, force) {
    if (force === undefined) {
      if (this._set.has(name)) {
        this._set.delete(name);
        return false;
      }
      this._set.add(name);
      return true;
    }
    if (force) this._set.add(name);
    else this._set.delete(name);
    return Boolean(force);
  }
  contains(name) {
    return this._set.has(name);
  }
  toString() {
    return Array.from(this._set).join(" ");
  }
}

export class FakeElement {
  constructor(tagName) {
    this.tagName = String(tagName).toUpperCase();
    this.children = [];
    this.parentNode = null;
    this.attributes = new Map();
    this.dataset = {};
    this.listeners = new Map();
    this.style = {};
    this.classList = new FakeClassList();
    this._textContent = "";
    this.value = "";
    this.placeholder = "";
    this.type = "";
    this.id = "";
    this.htmlFor = "";
    this.checked = false;
    this.disabled = false;
    this.hidden = false;
    this.open = false;
    this.selected = false;
    this.width = 0;
    this.height = 0;
  }

  get className() {
    return this.classList.toString();
  }
  set className(val) {
    this.classList = new FakeClassList();
    for (const part of String(val ?? "").split(/\s+/)) {
      if (part) this.classList.add(part);
    }
  }

  get textContent() {
    if (this.children.length === 0) return this._textContent;
    return this.children.map((c) => c.textContent).join("");
  }
  set textContent(val) {
    this.children = [];
    this._textContent = String(val ?? "");
  }

  setAttribute(name, val) {
    const str = String(val);
    this.attributes.set(name, str);
    if (name === "id") this.id = str;
    if (name === "for") this.htmlFor = str;
    if (name === "type") this.type = str;
  }
  getAttribute(name) {
    if (name === "id" && this.id) return this.id;
    if (name === "for" && this.htmlFor) return this.htmlFor;
    if (this.attributes.has(name)) return this.attributes.get(name);
    if (name.startsWith("data-")) {
      const key = name.slice(5).replace(/-([a-z])/g, (_, c) => c.toUpperCase());
      if (this.dataset && Object.prototype.hasOwnProperty.call(this.dataset, key)) {
        return String(this.dataset[key]);
      }
    }
    return null;
  }

  appendChild(node) {
    if (node.tagName === "#FRAGMENT") {
      for (const child of node.children) {
        child.parentNode = this;
        this.children.push(child);
      }
      node.children = [];
      return node;
    }
    node.parentNode = this;
    this.children.push(node);
    return node;
  }
  append(...nodes) {
    for (const n of nodes) this.appendChild(n);
  }
  replaceChildren(...nodes) {
    this.children = [];
    this._textContent = "";
    this.append(...nodes);
  }

  addEventListener(type, fn) {
    const list = this.listeners.get(type) ?? [];
    list.push(fn);
    this.listeners.set(type, list);
  }
  async dispatchEvent(type, extra = {}) {
    const list = this.listeners.get(type) ?? [];
    for (const fn of list) {
      await fn({ type, target: this, preventDefault() {}, ...extra });
    }
  }
  click() {
    if (this.disabled) return Promise.resolve();
    return this.dispatchEvent("click");
  }
  focus() {
    this._focused = true;
  }
  select() {
    this._selected = true;
  }
  showModal() {
    this.open = true;
  }
  close() {
    this.open = false;
  }
  focus() {
    if (globalThis.document) {
      globalThis.document.activeElement = this;
    }
  }
  getContext() {
    return null;
  }

  _matches(selector) {
    if (selector.startsWith(".")) return this.classList.contains(selector.slice(1));
    if (selector.startsWith("#")) return this.id === selector.slice(1);
    if (selector.startsWith("[")) {
      const attrs = [...selector.matchAll(/\[([a-zA-Z-]+)(?:="([^"]*)")?\]/g)];
      if (attrs.length > 0 && attrs.map((m) => m[0]).join("") === selector) {
        return attrs.every((m) => {
          const actual = this.getAttribute(m[1]);
          return m[2] === undefined ? actual !== null : actual === m[2];
        });
      }
    }
    return this.tagName === selector.toUpperCase();
  }

  querySelectorAll(selector) {
    const out = [];
    const visit = (node) => {
      for (const child of node.children) {
        if (child._matches(selector)) out.push(child);
        visit(child);
      }
    };
    visit(this);
    return out;
  }
  querySelector(selector) {
    return this.querySelectorAll(selector)[0] ?? null;
  }
}

export function installFakeDom({ onInvoke, clipboardWrite } = {}) {
  const prevDoc = globalThis.document;
  const prevNav = globalThis.navigator;
  const prevWindow = globalThis.window;
  const prevTauri = globalThis.__TAURI_INTERNALS__;
  const prevMatchMedia = globalThis.matchMedia;
  const prevSetTimeout = globalThis.setTimeout;

  const tauriInternals = {
    invoke: onInvoke ?? (async () => null),
  };

  globalThis.document = {
    hidden: true,
    activeElement: null,
    createElement: (tag) => new FakeElement(tag),
    createDocumentFragment: () => new FakeElement("#FRAGMENT"),
  };
  Object.defineProperty(globalThis, "navigator", {
    configurable: true,
    value: {
      userAgent: "Mozilla/5.0 (Macintosh; Intel Mac OS X 14_0)",
      clipboard: {
        writeText: clipboardWrite ?? (async () => {}),
      },
    },
  });
  globalThis.__TAURI_INTERNALS__ = tauriInternals;
  globalThis.window = { __TAURI_INTERNALS__: tauriInternals };
  globalThis.matchMedia = () => ({ matches: true });
  globalThis.setTimeout = (fn, ms, ...args) => {
    const id = prevSetTimeout(fn, ms, ...args);
    id?.unref?.();
    return id;
  };

  return () => {
    globalThis.document = prevDoc;
    if (prevNav !== undefined) {
      Object.defineProperty(globalThis, "navigator", { configurable: true, value: prevNav });
    }
    globalThis.window = prevWindow;
    globalThis.__TAURI_INTERNALS__ = prevTauri;
    globalThis.matchMedia = prevMatchMedia;
    globalThis.setTimeout = prevSetTimeout;
  };
}
