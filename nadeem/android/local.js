/* نديم على الأندرويد بلا خادم: يجيب عن نفس طلبات /api من داخل الجوال.
   المحادثات والمرفقات في IndexedDB، والمفتاح مشفّر بمخزن مفاتيح أندرويد (MainActivity). */
import Anthropic from "@anthropic-ai/sdk";
import { answer, codeOf } from "../lib/ai-core.js";

const native = window.NadeemNative;
const MB = 1024 * 1024;
const timeZone = Intl.DateTimeFormat().resolvedOptions().timeZone || "Asia/Riyadh";
const fail = (code) => { throw { code }; };
const newId = () => crypto.randomUUID().replaceAll("-", "");

/* ---- التخزين ---- */
const opening = new Promise((ok, no) => {
  const r = indexedDB.open("nadeem", 1);
  r.onupgradeneeded = () => { for (const s of ["chats", "files", "kv"]) r.result.createObjectStore(s); };
  r.onsuccess = () => ok(r.result);
  r.onerror = () => no(r.error);
});
async function db(store, mode, fn) {
  const t = (await opening).transaction(store, mode), q = fn(t.objectStore(store));
  return new Promise((ok, no) => { t.oncomplete = () => ok(q?.result); t.onerror = t.onabort = () => no(t.error); });
}
const get = (s, k) => db(s, "readonly", (o) => o.get(k));
const put = (s, k, v) => db(s, "readwrite", (o) => o.put(v, k));
const del = (s, k) => db(s, "readwrite", (o) => o.delete(k));
const values = (s) => db(s, "readonly", (o) => o.getAll());

const month = () => new Date().toLocaleDateString("en-CA").slice(0, 7);
const spent = async () => (await get("kv", "cost." + month())) || 0;
/* الجمع داخل معاملة واحدة حتى لا يضيع استهلاك ردّين متزامنين */
const addCost = (c) => db("kv", "readwrite", (o) => { const k = "cost." + month(), r = o.get(k); r.onsuccess = () => o.put((r.result || 0) + c, k); });

const models = [
  ["claude-opus-5-6", "Opus 5.6 — الأذكى"],
  ["claude-sonnet-5-6", "Sonnet 5.6 — نصف السعر"],
  ["claude-haiku-5-5", "Haiku 5.5 — الأسرع والأرخص"],
];
const client = (apiKey) => new Anthropic({ apiKey, dangerouslyAllowBrowser: true });
async function saveKey(v) {
  const key = String(v || "").trim();
  if (!key) return;
  // قائمة النماذج مجانية: نتأكد أن المفتاح يعمل قبل حفظه
  try { await client(key).models.list({ limit: 1 }); } catch (e) { console.warn("key check", e?.status); fail(codeOf(e)); }
  if (!native.setKey(key)) fail("key_store");
}
async function me() {
  const m = await get("kv", "me");
  if (!m) fail("login");
  return { id: "me", role: "local", ...m, spent: await spent(), ready: !!native.getKey() };
}
async function saveMe(b, old = { about: "", limit: 5, model: models[0][0] }) {
  const name = String(b.name || "").trim().slice(0, 40), limit = +(b.limit ?? old.limit);
  if (!name) fail("name");
  if (!Number.isFinite(limit) || limit < 0) fail("limit_value");
  await saveKey(b.key);
  await put("kv", "me", { name, limit, about: String(b.about ?? old.about).trim().slice(0, 4000), model: models.some(([m]) => m === b.model) ? b.model : old.model });
  return me();
}

/* ---- الردود الجارية ---- */
const runs = new Map();
const emit = (r, ev) => r.subs.forEach((f) => f(ev));
const wait = (ms) => new Promise((r) => setTimeout(r, ms));

async function demo({ signal, onText, history }) {
  const t = `هذا **رد تجريبي** مكتوب داخل التطبيق، وليس من الذكاء الاصطناعي.\n\nوصلتني رسالتك: «${history.at(-1).text.slice(0, 80) || "ملف مرفق"}»\n\nعشان أرد عليك فعلًا:\n\n1. أنشئ مفتاحًا من [platform.claude.com](https://platform.claude.com)\n2. افتح القائمة، ثم اضغط اسمك\n3. ألصق المفتاح واحفظ`;
  await wait(600);
  for (const w of t.match(/\S+\s*/g)) { if (signal.aborted) throw new Error("aborted"); onText(w); await wait(35); }
  return { text: t, sources: [], state: "ok", long: false };
}
const base64 = (blob) => new Promise((ok, no) => { const r = new FileReader(); r.onload = () => ok(r.result.slice(r.result.indexOf(",") + 1)); r.onerror = () => no(r.error); r.readAsDataURL(blob); });
async function read(f) {
  const x = await get("files", f.id);
  if (!x) throw new Error("missing file");
  return f.type === "text/plain" ? x.blob.text() : base64(x.blob);
}

function start(chat, user, { search, deep }) {
  const r = { text: "", status: "think", subs: new Set(), ctl: new AbortController() };
  runs.set(chat.id, r);
  const isDemo = !user.ready;
  const save = async (text, sources, state) => {
    const c = await get("chats", chat.id);
    if (!c) return null;
    const m = { id: ++c.seq, role: "assistant", text, files: [], sources, state, ...(isDemo && { demo: true }) };
    c.messages.push(m);
    c.updated = Date.now();
    await put("chats", c.id, c);
    return m;
  };
  r.done = (async () => {
    let end;
    try {
      const o = {
        history: chat.messages.filter((m) => !m.demo), signal: r.ctl.signal,
        onText: (delta) => { r.text += delta; r.status = "write"; emit(r, { type: "text", delta }); },
        onStatus: (status) => { r.status = status; emit(r, { type: "status", status }); },
      };
      const a = isDemo ? await demo(o) : await answer({ ...o, client: client(native.getKey()), model: user.model, timeZone, read, user, search, deep, onUsage: (c) => addCost(c).catch((e) => console.error(e)) });
      end = { type: "done", message: await save(a.text, a.sources, a.state), long: a.long };
    } catch (e) {
      const kept = r.text.trim();
      if (r.ctl.signal.aborted) end = { type: "done", message: kept ? await save(r.text, [], "stopped") : null };
      else {
        const code = codeOf(e);
        console.error("[ai]", code, e?.status ?? "", e?.requestID ?? "");
        end = { type: "error", code, message: kept && code !== "refused" ? await save(r.text, [], "cut") : null };
      }
    }
    runs.delete(chat.id);
    emit(r, end);
  })().catch((e) => { console.error(e); runs.delete(chat.id); emit(r, { type: "error", code: "store_full", message: null }); });
}
async function stop(id) { const r = runs.get(id); if (r) { r.ctl.abort(); await r.done; } }

/* بديل EventSource بنفس شكله */
function follow(id) {
  const src = { readyState: 1, onmessage: null, onerror: null, close() { src.readyState = 2; r?.subs.delete(put1); } };
  const r = runs.get(id), put1 = (ev) => src.readyState === 1 && src.onmessage?.({ data: JSON.stringify(ev) });
  // اللقطة والاشتراك في اللحظة نفسها حتى لا يضيع نص ولا يتكرر
  setTimeout(() => { if (src.readyState !== 1) return; if (!runs.has(id) || !r) return put1({ type: "idle" }); put1({ type: "snapshot", text: r.text, status: r.status }); r.subs.add(put1); });
  return src;
}

/* ---- الطلبات ---- */
async function chatOf(id) { return (await get("chats", id)) || fail("no_chat"); }
async function mayRun(user, id) {
  if (id && runs.has(id)) fail("running");
  if (runs.size >= 2) fail("two_running");
  if (user.ready && user.spent >= user.limit) fail("limit");
}
const titleFrom = (t) => { const s = t.replace(/\s+/g, " ").trim(); return s.length > 48 ? s.slice(0, 48).replace(/\s\S*$/, "") + "…" : s; };

async function dropFiles(keep) {
  // تُحذف مرفقات المحادثات المحذوفة، وما رُفع ولم يُرسل خلال يوم
  const used = new Set((await values("chats")).flatMap((c) => c.messages.flatMap((m) => m.files.map((f) => f.id))));
  for (const f of await values("files")) if (!used.has(f.id) && f.created < keep) await del("files", f.id);
}

async function send(b) {
  const user = await me(), text = String(b.text || "").trim(), now = Date.now();
  if (!text && !b.files?.length) fail("empty_message");
  if (text.length > 100000) fail("too_long");
  await mayRun(user, b.chatId);
  const c = b.chatId ? await chatOf(b.chatId) : { id: newId(), title: titleFrom(text) || "ملف مرفق", created: now, seq: 0, messages: [] };
  if (b.editFrom) {
    const i = c.messages.findIndex((m) => m.id === b.editFrom);
    if (i < 0) fail("server");
    c.messages.splice(i);
  }
  const files = [];
  for (const id of b.files || []) {
    const f = (await get("files", id)) || fail("server");
    files.push({ id, name: f.name, type: f.type, size: f.size });
  }
  c.messages.push({ id: ++c.seq, role: "user", text, files, sources: [], state: "ok" });
  if (c.messages.flatMap((m) => m.files).reduce((s, f) => s + f.size, 0) > 20 * MB) fail("chat_files");
  c.updated = now;
  await put("chats", c.id, c);
  start(c, user, b);
  return { chatId: c.id };
}

async function upload(blob, headers) {
  if (!blob.size) fail("empty_file");
  if (blob.size > 15 * MB) fail("too_big");
  const h = new Uint8Array(await blob.slice(0, 12).arrayBuffer()), s = String.fromCharCode(...h);
  let type = s.startsWith("\xff\xd8\xff") ? "image/jpeg" : s.startsWith("\x89PNG\r\n") ? "image/png" : s.startsWith("RIFF") && s.slice(8) === "WEBP" ? "image/webp" : /^GIF8[79]a/.test(s) ? "image/gif" : s.startsWith("%PDF-") ? "application/pdf" : "";
  if (!type) {
    if (blob.size > MB) fail("file_type");
    try { if (new TextDecoder("utf-8", { fatal: true }).decode(await blob.arrayBuffer()).includes("\0")) fail("file_type"); } catch { fail("file_type"); }
    type = "text/plain";
  }
  const f = { id: newId(), name: decodeURIComponent(headers["x-name"]).slice(0, 120), type, size: blob.size };
  // نسخة في الذاكرة: ملف المنتقي قد لا يبقى مقروءًا بعد إغلاق التطبيق
  await put("files", f.id, { ...f, created: Date.now(), blob: new Blob([await blob.arrayBuffer()], { type }) });
  return f;
}

async function route(method, path, body, headers) {
  const [p, query] = path.split("?"), [what, id, act] = p.split("/");
  switch (`${method} ${what}${id ? "/:" : ""}${act ? "/" + act : ""}`) {
    case "GET me": return me();
    case "POST local": return saveMe(body);
    case "PATCH me": return saveMe(body, await get("kv", "me"));
    case "DELETE key": native.setKey(""); return me();
    case "DELETE all":
      await Promise.all([...runs.keys()].map(stop));
      native.setKey("");
      for (const s of ["chats", "files", "kv"]) await db(s, "readwrite", (o) => o.clear());
      return {};
    case "GET chats": {
      const q = (new URLSearchParams(query).get("q") || "").trim().toLowerCase();
      return (await values("chats")).filter((c) => !q || c.title.toLowerCase().includes(q) || c.messages.some((m) => m.text.toLowerCase().includes(q)))
        .sort((a, b) => b.updated - a.updated).map(({ id, title, updated }) => ({ id, title, updated }));
    }
    case "GET chats/:": { const c = await chatOf(id); return { id, title: c.title, running: runs.has(id), messages: c.messages }; }
    case "PATCH chats/:": {
      if (runs.has(id)) fail("running");
      const c = await chatOf(id), t = String(body.title || "").trim().slice(0, 100);
      if (!t) fail("name");
      await put("chats", id, { ...c, title: t });
      return {};
    }
    case "DELETE chats/:": await stop(id); await del("chats", id); await dropFiles(Date.now() - 6e5); return {};
    case "POST chats/:/stop": await stop(id); return {};
    case "POST chats/:/regenerate": {
      const user = await me(), c = await chatOf(id);
      await mayRun(user, id);
      c.messages.splice(c.messages.findLastIndex((m) => m.role === "user") + 1);
      await put("chats", id, c);
      start(c, user, body);
      return { chatId: id };
    }
    case "POST send": return send(body);
    case "POST files": return upload(body, headers);
  }
  return fail("server");
}

const urls = new Map();
let heard = null;
window.NadeemLocal = {
  models, follow,
  async api(...a) {
    try { return await route(...a); } catch (e) {
      if (e?.name === "QuotaExceededError") fail("store_full");
      if (!e?.code || typeof e.code !== "string") { console.error(e); fail("server"); }
      throw e;
    }
  },
  async fileUrl(id) {
    if (!urls.has(id)) { const f = await get("files", id).catch(() => null); if (!f) return null; urls.set(id, URL.createObjectURL(f.blob)); }
    return urls.get(id);
  },
  copy: async (t) => native.copy(t),
  mic: () => new Promise((ok) => { heard = ok; native.listen(); }),
  onSpeech: (t) => { heard?.(t); heard = null; }, // نص، أو "" عند الإلغاء، أو null إن لم تتوفر الخدمة
  say: {
    server: "صار خطأ داخل التطبيق. حاول مرة ثانية.",
    limit: "وصلت حدك لهذا الشهر. تقدر ترفعه من الإعدادات.",
    store_full: "مساحة الجوال ما تكفي للحفظ. احذف محادثات قديمة أو وفّر مساحة.",
    key: "المفتاح غير صحيح أو ما له صلاحية. راجعه من الإعدادات.",
    key_store: "ما قدرت أحفظ المفتاح على هذا الجوال.",
    billing: "رصيد مفتاحك انتهى. اشحنه من platform.claude.com.",
    model: "النموذج المختار غير متاح لمفتاحك. غيّره من الإعدادات.",
    network: "تعذر الاتصال. تأكد من الإنترنت وحاول.",
  },
};
dropFiles(Date.now() - 864e5).catch(() => {});
