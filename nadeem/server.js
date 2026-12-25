/* نديم — الخادم. HTTP من Node مباشرة: ملفات الواجهة + واجهة JSON + بث الردود (SSE). */
import http from "node:http";
import fs from "node:fs";
import path from "node:path";
import zlib from "node:zlib";
import crypto from "node:crypto";
import { cfg } from "./lib/config.js";
import { one, all, run, tx, filePath, sweep, spent, spentAll, day, close } from "./lib/db.js";
import * as auth from "./lib/auth.js";
import { hasKey } from "./lib/ai.js";
import { hasMail } from "./lib/mail.js";
import * as runs from "./lib/runs.js";

const { Fail } = auth;
const MB = 1024 * 1024;
const FILE_MAX = 15 * MB, CHAT_FILES_MAX = 20 * MB, TEXT_MAX = 100_000, STORE_MAX = 500 * MB;
const FREE = { text: 8000, chat: 60_000, tokens: 8000 }; // طول الرسالة، وطول المحادثة، وطول الرد

/* رمز الإعداد الأول: يمنع غيرك من إنشاء حساب المالك قبلك */
const setupCode = cfg.setupCode || crypto.randomBytes(4).toString("hex");
const needsSetup = () => !one("SELECT 1 FROM users LIMIT 1");

/* ================= أدوات HTTP ================= */
const CSP = "default-src 'none'; script-src 'self'; style-src 'self'; font-src 'self'; img-src 'self' blob: data:; " +
  "connect-src 'self'; manifest-src 'self'; worker-src 'self'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'";

function json(res, status, body) {
  res.writeHead(status, { "content-type": "application/json; charset=utf-8", "cache-control": "no-store" });
  res.end(JSON.stringify(body));
}
async function readBody(req, max) {
  if (+req.headers["content-length"] > max) throw new Fail(413, "too_big");
  const parts = [];
  let n = 0;
  for await (const c of req) {
    if ((n += c.length) > max) throw new Fail(413, "too_big");
    parts.push(c);
  }
  return Buffer.concat(parts);
}
async function readJson(req) {
  let b;
  try { b = JSON.parse((await readBody(req, 1 * MB)).toString("utf8") || "{}"); }
  catch (e) { throw e instanceof Fail ? e : new Fail(400, "bad_json"); }
  if (!b || typeof b !== "object" || Array.isArray(b)) throw new Fail(400, "bad_json");
  return b;
}
const cookie = (req) => /(?:^|;\s*)nadeem=([\w-]+)/.exec(req.headers.cookie || "")?.[1];
const isHttps = (req) => (cfg.trustProxy && String(req.headers["x-forwarded-proto"]).split(",")[0] === "https") || !!req.socket.encrypted;
const ipOf = (req) => (cfg.trustProxy && cfg.ipHeader && req.headers[cfg.ipHeader]) || (cfg.trustProxy && String(req.headers["x-forwarded-for"] || "").split(",").pop().trim()) || req.socket.remoteAddress;
function setCookie(req, res, value) {
  res.setHeader("set-cookie",
    `nadeem=${value}; Path=/; HttpOnly; SameSite=Lax; Max-Age=${value ? 60 * 86400 : 0}${isHttps(req) ? "; Secure" : ""}`);
}
/* طلبات التعديل تُقبل من صفحة التطبيق نفسه فقط */
function sameSite(req) {
  if (req.headers["x-nadeem"] !== "1") throw new Fail(403, "origin");
  const o = req.headers.origin;
  if (!o) return;
  const host = (cfg.trustProxy && req.headers["x-forwarded-host"]) || req.headers.host;
  let h;
  try { h = new URL(o).host; } catch { /* أصل غير صالح */ }
  if (h !== host) throw new Fail(403, "origin");
}

/* ================= الملفات الثابتة ================= */
const TYPES = {
  ".html": "text/html; charset=utf-8", ".js": "text/javascript; charset=utf-8", ".css": "text/css; charset=utf-8",
  ".svg": "image/svg+xml", ".png": "image/png", ".woff2": "font/woff2", ".webmanifest": "application/manifest+json",
};
const lib = (p) => path.join(cfg.root, "node_modules", p);
const plex = (s, w) => lib(`@fontsource/ibm-plex-sans-arabic/files/ibm-plex-sans-arabic-${s}-${w}-normal.woff2`);
const readex = (s) => lib(`@fontsource-variable/readex-pro/files/readex-pro-${s}-wght-normal.woff2`);
const statics = new Map([
  ["/vendor/marked.js", lib("marked/lib/marked.umd.js")],
  ["/vendor/purify.js", lib("dompurify/dist/purify.min.js")],
  ["/vendor/highlight.js", lib("@highlightjs/cdn-assets/highlight.min.js")],
  ["/fonts/plex-ar-400.woff2", plex("arabic", 400)], ["/fonts/plex-ar-600.woff2", plex("arabic", 600)],
  ["/fonts/plex-la-400.woff2", plex("latin", 400)], ["/fonts/plex-la-600.woff2", plex("latin", 600)],
  ["/fonts/readex-ar.woff2", readex("arabic")], ["/fonts/readex-la.woff2", readex("latin")],
]);
(function walk(dir, base) {
  for (const f of fs.readdirSync(dir, { withFileTypes: true }))
    f.isDirectory() ? walk(path.join(dir, f.name), base + f.name + "/") : statics.set(base + f.name, path.join(dir, f.name));
})(path.join(cfg.root, "public"), "/");
statics.set("/", statics.get("/index.html"));
statics.set("/privacy", statics.get("/privacy.html"));
const esc = (t) => t.replace(/[&<>"]/g, (c) => `&#${c.charCodeAt(0)};`);

const loaded = new Map();
for (const [url, file] of statics) {
  let raw = fs.readFileSync(file);
  if (file.endsWith("privacy.html")) raw = Buffer.from(raw.toString("utf8").replaceAll("{{SUPPORT}}", esc(cfg.support || "صاحب التطبيق")));
  const type = TYPES[path.extname(file)] || "application/octet-stream";
  loaded.set(url, {
    raw, type, etag: '"' + crypto.createHash("sha1").update(raw).digest("base64url") + '"',
    gz: /text|javascript|json|svg/.test(type) ? zlib.gzipSync(raw) : null,
  });
}
function serveStatic(req, res, url) {
  const f = loaded.get(url);
  if (!f) return json(res, 404, { error: "not_found" });
  const h = {
    "content-type": f.type, etag: f.etag, vary: "accept-encoding",
    "cache-control": url.startsWith("/fonts/") ? "public, max-age=31536000, immutable" : "no-cache",
  };
  if (req.headers["if-none-match"] === f.etag) return res.writeHead(304, h).end();
  const gz = f.gz && /\bgzip\b/.test(req.headers["accept-encoding"] || "");
  res.writeHead(200, { ...h, ...(gz && { "content-encoding": "gzip" }), "content-length": (gz ? f.gz : f.raw).length });
  res.end(req.method === "HEAD" ? undefined : gz ? f.gz : f.raw);
}

/* ================= المحادثات ================= */
const publicUser = (u) => ({
  id: u.id, name: u.name, username: u.username, role: u.role, about: u.about,
  ...(u.role === "free"
    ? { free: true, email: u.email, daily: cfg.daily, left: Math.max(0, cfg.daily - auth.usedToday(u)), extras: cfg.freeExtras, support: cfg.support }
    : { limit: u.limit_usd, spent: spent(u.id), extras: true }),
  ready: hasKey(),
});
function chatOf(user, id) {
  const c = one("SELECT * FROM chats WHERE id = ? AND user_id = ?", id, user.id);
  if (!c) throw new Fail(404, "no_chat");
  return c;
}
function mayRun(user, chatId) {
  if (!hasKey()) throw new Fail(503, "key");
  if (chatId && runs.running(chatId)) throw new Fail(409, "running");
  if (runs.countOf(user.id) >= 2) throw new Fail(429, "two_running");
  if (spent(user.id) >= user.limit_usd) throw new Fail(402, "limit");
  if (spentAll() >= cfg.totalLimit) throw new Fail(402, "total_limit");
  if (user.role === "free" && auth.usedToday(user) >= cfg.daily) throw new Fail(402, "daily");
}
const titleFrom = (t) => {
  const s = t.replace(/\s+/g, " ").trim();
  return s.length > 48 ? s.slice(0, 48).replace(/\s\S*$/, "") + "…" : s;
};

/* يبدأ الرد، ويطبق قيود المجاني: عدّاد اليوم وبلا إضافات */
function reply(user, chatId, b) {
  const free = user.role === "free", extras = !free || cfg.freeExtras;
  if (free) auth.countToday(user, 1);
  runs.start(chatId, user, {
    search: extras && !!b.search, deep: extras && !!b.deep,
    ...(free && { maxTokens: FREE.tokens, onLost: () => auth.countToday(user, -1) }),
  });
}

function send(user, b) {
  const text = String(b.text || "").trim();
  const ids = Array.isArray(b.files) ? [...new Set(b.files.map(String))].slice(0, 8) : [];
  if (!text && !ids.length) throw new Fail(400, "empty_message");
  const free = user.role === "free";
  if (text.length > (free ? FREE.text : TEXT_MAX)) throw new Fail(413, "too_long");
  if (free && ids.length && !cfg.freeExtras) throw new Fail(403, "extras");
  if (b.chatId) chatOf(user, String(b.chatId));
  mayRun(user, b.chatId);
  const chatId = b.chatId ? String(b.chatId) : auth.id();
  tx(() => {
    const now = Date.now();
    if (!b.chatId)
      run("INSERT INTO chats (id,user_id,title,created,updated) VALUES (?,?,?,?,?)", chatId, user.id, titleFrom(text) || "ملف مرفق", now, now);
    if (b.editFrom) {
      const m = one("SELECT id FROM messages WHERE id = ? AND chat_id = ? AND role = 'user'", +b.editFrom || 0, chatId);
      if (!m) throw new Fail(404, "no_message");
      run("DELETE FROM messages WHERE chat_id = ? AND id >= ?", chatId, m.id);
    }
    const files = ids.map((id) => {
      const f = one("SELECT * FROM files WHERE id = ? AND user_id = ? AND (chat_id IS NULL OR chat_id = ?)", id, user.id, chatId);
      if (!f) throw new Fail(404, "no_file");
      run("UPDATE files SET chat_id = ? WHERE id = ?", chatId, id);
      return { id: f.id, name: f.name, type: f.type, size: f.size };
    });
    run("INSERT INTO messages (chat_id,role,text,files,created) VALUES (?,'user',?,?,?)", chatId, text, JSON.stringify(files), now);
    run("UPDATE chats SET updated = ? WHERE id = ?", now, chatId);
    // كل رد يعيد إرسال المحادثة كاملة، فالطويلة تكلف أضعافًا
    if (free && one("SELECT SUM(LENGTH(text)) n FROM messages WHERE chat_id = ?", chatId).n > FREE.chat) throw new Fail(413, "long_chat");
    // كل مرفقات المحادثة تُرسل مع كل رد، وللطلب الواحد سقف حجم
    const total = all("SELECT files FROM messages WHERE chat_id = ?", chatId).flatMap((m) => JSON.parse(m.files)).reduce((s, f) => s + f.size, 0);
    if (total > CHAT_FILES_MAX) throw new Fail(413, "chat_files");
  });
  reply(user, chatId, b);
  return { chatId };
}

function regenerate(user, id, b) {
  chatOf(user, id);
  mayRun(user, id);
  const last = one("SELECT id FROM messages WHERE chat_id = ? AND role = 'user' ORDER BY id DESC LIMIT 1", id);
  if (!last) throw new Fail(400, "empty_message");
  run("DELETE FROM messages WHERE chat_id = ? AND id > ?", id, last.id);
  reply(user, id, b);
  return { chatId: id };
}

function stream(req, res, user, id) {
  chatOf(user, id);
  res.writeHead(200, { "content-type": "text/event-stream; charset=utf-8", "cache-control": "no-store", "x-accel-buffering": "no" });
  const put = (ev) => {
    res.write(`data: ${JSON.stringify(ev)}\n\n`);
    if (ev.type === "done" || ev.type === "error" || ev.type === "idle") res.end();
  };
  const off = runs.follow(id, put);
  if (!off) return put(runs.takeMissed(id) || { type: "idle" });
  const beat = setInterval(() => res.write(": .\n\n"), 15000);
  res.on("close", () => { clearInterval(beat); off(); });
}

/* ================= المرفقات ================= */
function sniff(buf) {
  const h = buf.subarray(0, 12);
  if (h.subarray(0, 3).equals(Buffer.from([0xff, 0xd8, 0xff]))) return "image/jpeg";
  if (h.subarray(0, 8).equals(Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]))) return "image/png";
  if (h.toString("latin1", 0, 4) === "RIFF" && h.toString("latin1", 8, 12) === "WEBP") return "image/webp";
  if (/^GIF8[79]a/.test(h.toString("latin1"))) return "image/gif";
  if (h.toString("latin1", 0, 5) === "%PDF-") return "application/pdf";
  try {
    const t = new TextDecoder("utf-8", { fatal: true }).decode(buf);
    if (!t.includes("\0")) return "text/plain";
  } catch { /* ليس نصًا */ }
  throw new Fail(415, "file_type");
}
async function upload(req, user) {
  if (user.role === "free" && !cfg.freeExtras) throw new Fail(403, "extras");
  const buf = await readBody(req, FILE_MAX);
  if (!buf.length) throw new Fail(400, "empty_file");
  const type = sniff(buf);
  if (type === "text/plain" && buf.length > MB) throw new Fail(413, "too_big");
  const used = one("SELECT COALESCE(SUM(size),0) s FROM files WHERE user_id = ?", user.id).s;
  if (used + buf.length > STORE_MAX) throw new Fail(413, "store_full");
  let name = "ملف";
  try { name = decodeURIComponent(req.headers["x-name"] || "") || name; } catch { /* اسم غير صالح */ }
  name = name.replace(/[\x00-\x1f"\\/<>]/g, " ").trim().slice(0, 120) || "ملف";
  const id = auth.id();
  // السجل قبل الملف: التنظيف الدوري يحذف أي ملف بلا سجل
  run("INSERT INTO files (id,user_id,name,type,size,created) VALUES (?,?,?,?,?,?)", id, user.id, name, type, buf.length, Date.now());
  try { await fs.promises.writeFile(filePath(id), buf, { mode: 0o600 }); }
  catch (e) { run("DELETE FROM files WHERE id = ?", id); throw e; }
  return { id, name, type, size: buf.length };
}
function sendFile(res, user, id) {
  const f = one("SELECT * FROM files WHERE id = ? AND user_id = ?", id, user.id);
  if (!f) throw new Fail(404, "no_file");
  res.writeHead(200, {
    "content-type": f.type === "text/plain" ? "text/plain; charset=utf-8" : f.type, "content-length": f.size,
    "content-disposition": `${f.type.startsWith("image/") ? "inline" : "attachment"}; filename*=UTF-8''${encodeURIComponent(f.name)}`,
    "content-security-policy": "default-src 'none'; sandbox", "cache-control": "private, max-age=86400",
  });
  fs.createReadStream(filePath(id)).on("error", () => res.destroy()).pipe(res);
}

/* ================= لوحة المالك ================= */
const limitOf = (v) => {
  const n = +v;
  if (v === "" || v == null || !Number.isFinite(n) || n < 0 || n > 10000) throw new Fail(400, "limit_value");
  return n;
};
function adminView() {
  return {
    members: all("SELECT * FROM users WHERE role <> 'free' ORDER BY created").map((u) => ({
      id: u.id, name: u.name, username: u.username, role: u.role, disabled: !!u.disabled, limit: u.limit_usd, spent: spent(u.id),
    })),
    invites: all("SELECT hash, label, limit_usd AS 'limit', expires FROM invites WHERE user_id IS NULL AND expires > ? ORDER BY created DESC", Date.now()),
    customers: cfg.open && {
      total: one("SELECT COUNT(*) n FROM users WHERE role = 'free'").n,
      fresh: one("SELECT COUNT(*) n FROM users WHERE role = 'free' AND created > ?", Date.now() - 7 * 864e5).n,
      ...one("SELECT COUNT(*) active, COALESCE(SUM(n),0) messages FROM daily WHERE day = ? AND n > 0", day()),
      daily: cfg.daily, mail: hasMail(),
    },
    reports: all("SELECT r.id, r.text, r.reason, r.created, u.email FROM reports r LEFT JOIN users u ON u.id = r.user_id ORDER BY r.id DESC LIMIT 50"),
    spent: spentAll(), total: cfg.totalLimit, model: cfg.model, defaultLimit: cfg.userLimit,
  };
}

async function admin(req, res, me, method, parts) {
  if (me.role !== "owner") throw new Fail(403, "owner_only");
  const [what, id, act] = parts;
  if (method === "GET" && !what) return json(res, 200, adminView());
  if (method === "GET" && what === "find") {
    const like = "%" + String(id || "").trim().slice(0, 100).replace(/[\\%_]/g, "\\$&") + "%";
    return json(res, 200, all(`SELECT * FROM users WHERE role = 'free' AND (email LIKE ? ESCAPE '\\' OR name LIKE ? ESCAPE '\\') ORDER BY created DESC LIMIT 20`, like, like)
      .map((u) => ({ id: u.id, name: u.name, email: u.email, role: u.role, disabled: !!u.disabled, today: auth.usedToday(u), created: u.created })));
  }
  if (method === "DELETE" && what === "reports" && id) {
    run("DELETE FROM reports WHERE id = ?", +id || 0);
    return json(res, 200, { ok: true });
  }
  if (what === "invites") {
    if (method === "POST") {
      const b = await readJson(req);
      return json(res, 200, { token: auth.invite({ label: b.label, limit: limitOf(b.limit) }) });
    }
    if (method === "DELETE" && id) {
      run("DELETE FROM invites WHERE hash = ? AND user_id IS NULL", id);
      return json(res, 200, { ok: true });
    }
  }
  if (what === "users" && id) {
    const u = one("SELECT * FROM users WHERE id = ?", id);
    if (!u) throw new Fail(404, "no_user");
    if (method === "POST" && act === "reset") {
      if (u.role === "free") throw new Fail(400, "no_user");
      run("DELETE FROM invites WHERE user_id = ?", id);
      return json(res, 200, { token: auth.invite({ label: u.name, userId: id }) });
    }
    if (method === "PATCH") {
      const b = await readJson(req);
      if ("limit" in b) run("UPDATE users SET limit_usd = ? WHERE id = ?", limitOf(b.limit), id);
      if ("disabled" in b) {
        if (u.role === "owner") throw new Fail(400, "owner_self");
        run("UPDATE users SET disabled = ? WHERE id = ?", b.disabled ? 1 : 0, id);
        if (b.disabled) {
          run("DELETE FROM sessions WHERE user_id = ?", id);
          await runs.stopUser(id);
        }
      }
      return json(res, 200, { ok: true });
    }
    if (method === "DELETE") {
      if (u.role === "owner") throw new Fail(400, "owner_self");
      await runs.stopUser(id);
      run("DELETE FROM users WHERE id = ?", id);
      sweep();
      return json(res, 200, { ok: true });
    }
  }
  throw new Fail(404, "not_found");
}

/* ================= التوجيه ================= */
async function route(req, res) {
  const url = new URL(req.url, "http://x"), method = req.method;
  if (url.pathname === "/healthz") return json(res, 200, { ok: !!one("SELECT 1 ok") });
  if (!url.pathname.startsWith("/api/")) {
    if (method !== "GET" && method !== "HEAD") throw new Fail(405, "method");
    return serveStatic(req, res, url.pathname);
  }
  if (method !== "GET") sameSite(req);
  const [what, id, act, ...rest] = url.pathname.slice(5).split("/");
  const at = `${method} ${what}${id ? (what === "email" ? "/" + id : "/:") : ""}${act ? "/" + act : ""}`;
  const enter = (uid) => {
    setCookie(req, res, auth.openSession(uid));
    json(res, 200, publicUser(one("SELECT * FROM users WHERE id = ?", uid)));
  };

  /* قبل الدخول */
  switch (at) {
    case "POST setup": {
      if (!needsSetup()) throw new Fail(403, "setup_done");
      auth.guard("setup", 20);
      const b = await readJson(req);
      if (!auth.same(String(b.code || "").trim(), setupCode)) { auth.failed("setup"); throw new Fail(403, "setup_code"); }
      return enter(await auth.addUser(b, "owner", cfg.totalLimit, () => { if (!needsSetup()) throw new Fail(403, "setup_done"); }));
    }
    case "POST email/start": {
      await auth.emailStart(await readJson(req), ipOf(req));
      return json(res, 200, { ok: true });
    }
    case "POST email/verify": {
      const uid = auth.emailVerify(await readJson(req), ipOf(req));
      return uid ? enter(uid) : json(res, 200, { fresh: true });
    }
    case "POST login": return enter(await auth.login(await readJson(req), ipOf(req)));
    case "POST invite": {
      const i = auth.readInvite((await readJson(req)).token);
      const u = i.user_id && one("SELECT username FROM users WHERE id = ?", i.user_id);
      return json(res, 200, { kind: i.user_id ? "reset" : "join", label: i.label, username: u?.username });
    }
    case "POST join": {
      const b = await readJson(req), i = auth.readInvite(b.token);
      if (i.user_id) {
        if (String(b.password || "").length < 8) throw new Fail(400, "password");
        auth.burn(i.hash);
        await auth.setPass(i.user_id, b.password);
        if (one("SELECT disabled FROM users WHERE id = ?", i.user_id)?.disabled) throw new Fail(403, "disabled");
        return enter(i.user_id);
      }
      return enter(await auth.addUser(b, "member", i.limit_usd, () => auth.burn(i.hash)));
    }
  }

  const me = auth.userOf(cookie(req));
  if (!me) return json(res, 401, { error: "login", setup: needsSetup(), ...(cfg.open && { open: true }) });

  /* بعد الدخول */
  if (what === "admin") return admin(req, res, me, method, [id, act, ...rest].filter(Boolean).map(decodeURIComponent));
  switch (at) {
    case "GET me": return json(res, 200, publicUser(me));
    case "PATCH me": {
      const b = await readJson(req);
      const name = String(b.name ?? me.name).trim().slice(0, 40);
      if (!name) throw new Fail(400, "name");
      run("UPDATE users SET name = ?, about = ? WHERE id = ?", name, String(b.about ?? me.about).trim().slice(0, 4000), me.id);
      return json(res, 200, publicUser(one("SELECT * FROM users WHERE id = ?", me.id)));
    }
    case "DELETE me":
      if (me.role === "owner") throw new Fail(400, "owner_self");
      await runs.stopUser(me.id);
      run("DELETE FROM users WHERE id = ?", me.id);
      sweep();
      setCookie(req, res, "");
      return json(res, 200, { ok: true });
    case "POST report": {
      const b = await readJson(req);
      const m = one("SELECT m.text FROM messages m JOIN chats c ON c.id = m.chat_id WHERE m.id = ? AND m.role = 'assistant' AND c.user_id = ?", +b.message || 0, me.id);
      if (!m) throw new Fail(404, "no_message");
      auth.guard("report:" + me.id, 20);
      auth.failed("report:" + me.id);
      run("INSERT INTO reports (user_id,text,reason,created) VALUES (?,?,?,?)", me.id, m.text.slice(0, 5000), String(b.reason || "").trim().slice(0, 500), Date.now());
      return json(res, 200, { ok: true });
    }
    case "POST password": {
      const b = await readJson(req);
      await auth.changePass(me, b.current, b.next);
      return enter(me.id);
    }
    case "POST logout":
      run("DELETE FROM sessions WHERE hash = ?", auth.hash(cookie(req)));
      setCookie(req, res, "");
      return json(res, 200, { ok: true });
    case "GET chats": {
      const q = (url.searchParams.get("q") || "").trim().slice(0, 100);
      const like = "%" + q.replace(/[\\%_]/g, "\\$&") + "%";
      const list = q
        ? all(`SELECT id,title,updated FROM chats c WHERE user_id = ? AND (title LIKE ? ESCAPE '\\' OR EXISTS
            (SELECT 1 FROM messages m WHERE m.chat_id = c.id AND m.text LIKE ? ESCAPE '\\')) ORDER BY updated DESC LIMIT 200`, me.id, like, like)
        : all("SELECT id,title,updated FROM chats WHERE user_id = ? ORDER BY updated DESC LIMIT 1000", me.id);
      return json(res, 200, list);
    }
    case "GET chats/:": {
      const c = chatOf(me, id);
      return json(res, 200, {
        id, title: c.title, running: runs.running(id),
        messages: all("SELECT id,role,text,files,sources,state FROM messages WHERE chat_id = ? ORDER BY id", id).map(runs.parse),
      });
    }
    case "PATCH chats/:": {
      chatOf(me, id);
      const t = String((await readJson(req)).title || "").trim().slice(0, 100);
      if (!t) throw new Fail(400, "name");
      run("UPDATE chats SET title = ? WHERE id = ?", t, id);
      return json(res, 200, { ok: true });
    }
    case "DELETE chats/:":
      chatOf(me, id);
      await runs.stop(id);
      run("DELETE FROM chats WHERE id = ?", id);
      sweep();
      return json(res, 200, { ok: true });
    case "GET chats/:/stream": return stream(req, res, me, id);
    case "POST chats/:/stop":
      chatOf(me, id);
      await runs.stop(id);
      return json(res, 200, { ok: true });
    case "POST chats/:/regenerate": return json(res, 200, regenerate(me, id, await readJson(req)));
    case "POST send": return json(res, 200, send(me, await readJson(req)));
    case "POST files": return json(res, 200, await upload(req, me));
    case "GET files/:": return sendFile(res, me, id);
  }
  throw new Fail(404, "not_found");
}

const server = http.createServer(async (req, res) => {
  res.setHeader("content-security-policy", CSP);
  res.setHeader("x-content-type-options", "nosniff");
  res.setHeader("referrer-policy", "no-referrer");
  if (isHttps(req)) res.setHeader("strict-transport-security", "max-age=31536000");
  try {
    await route(req, res);
  } catch (e) {
    if (!(e instanceof Fail)) console.error("[http]", req.method, req.url.split("?")[0], e);
    if (res.headersSent) return res.destroy();
    if (!req.complete) res.setHeader("connection", "close");
    json(res, e instanceof Fail ? e.status : 500, { error: e instanceof Fail ? e.code : "server" });
  }
});

sweep();
setInterval(sweep, 36e5).unref();
server.listen(cfg.port, cfg.host, () => {
  console.log(`نديم يعمل على المنفذ ${server.address().port} — النموذج ${cfg.model}`);
  if (needsSetup()) console.log(`رمز الإعداد الأول: ${setupCode}`);
  if (cfg.open && !hasMail()) console.warn("تنبيه: التسجيل مفتوح لكن MAIL_USER و MAIL_PASS غير مضبوطين — لن تصل رموز الدخول.");
  if (!hasKey()) console.warn("تنبيه: لا يوجد ANTHROPIC_API_KEY — التطبيق يفتح لكنه لن يرد.");
});

let closing = false;
for (const s of ["SIGTERM", "SIGINT"])
  process.on(s, async () => {
    if (closing) return;
    closing = true;
    setTimeout(() => process.exit(1), 8000).unref();
    await runs.stopAll(); // يحفظ ما كُتب من الردود الجارية
    server.close();
    server.closeAllConnections();
    close();
    process.exit(0);
  });
