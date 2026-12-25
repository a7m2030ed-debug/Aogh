/* اختبار شامل: يشغّل الخادم الحقيقي في عملية مستقلة أمام خدمة ذكاء وهمية */
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { fakeAi, seen } from "./fake-ai.js";

const dir = fs.mkdtempSync(path.join(os.tmpdir(), "nadeem-"));
let ai, child, base;
const listen = (s) => new Promise((r) => s.listen(0, "127.0.0.1", () => r(s.address().port)));

async function boot(env = {}) {
  child = spawn(process.execPath, ["--disable-warning=ExperimentalWarning", "server.js"], {
    cwd: path.join(import.meta.dirname, ".."),
    env: { PATH: process.env.PATH, HOST: "127.0.0.1", PORT: "0", DATA_DIR: dir, SETUP_CODE: "start-123", ANTHROPIC_API_KEY: "test",
      ANTHROPIC_BASE_URL: `http://127.0.0.1:${ai.address().port}`, TOTAL_LIMIT_USD: "50", ...env },
  });
  child.stderr.on("data", (d) => process.env.VERBOSE && process.stderr.write(d));
  base = await new Promise((ok, no) => {
    child.stdout.on("data", (d) => { const m = /المنفذ (\d+)/.exec(d); if (m) ok(`http://127.0.0.1:${m[1]}`); });
    child.on("exit", () => no(new Error("server exited")));
  });
}
const halt = () => new Promise((r) => { child.once("exit", r); child.kill("SIGTERM"); });

/* عميل بكعكته الخاصة */
function client() {
  let cookie = "";
  const c = async (method, p, body, headers = {}) => {
    const raw = Buffer.isBuffer(body);
    const r = await fetch(base + "/api/" + p, { method, headers: { cookie, "x-nadeem": "1", ...headers }, body: body && !raw ? JSON.stringify(body) : body });
    const s = r.headers.get("set-cookie");
    if (s) { cookie = s.split(";")[0]; c.setCookie = s; }
    return { status: r.status, body: await r.json().catch(() => null), headers: r.headers };
  };
  c.events = async (id, until = () => false) => {
    const ctl = new AbortController(), r = await fetch(`${base}/api/chats/${id}/stream`, { headers: { cookie }, signal: ctl.signal });
    const out = [];
    let buf = "";
    for await (const ch of r.body.pipeThrough(new TextDecoderStream())) {
      buf += ch;
      const parts = buf.split("\n\n");
      buf = parts.pop();
      for (const p of parts) if (p.startsWith("data: ")) out.push(JSON.parse(p.slice(6)));
      if (until(out)) { ctl.abort(); break; }
    }
    return out;
  };
  c.say = async (text, extra = {}) => {
    const r = await c("POST", "send", { text, ...extra });
    assert.equal(r.status, 200, JSON.stringify(r.body));
    const ev = await c.events(r.body.chatId);
    return { id: r.body.chatId, end: ev.at(-1), ev };
  };
  return c;
}

const owner = client(), sara = client();
let saraId;

before(async () => { ai = fakeAi(); await listen(ai); await boot(); });
after(async () => { await halt(); ai.close(); ai.closeAllConnections(); fs.rmSync(dir, { recursive: true, force: true }); });

test("الإعداد الأول محمي بالرمز ويُقفل بعد استخدامه", async () => {
  assert.deepEqual((await owner("GET", "me")).body, { error: "login", setup: true });
  const u = { name: "المالك", username: "Owner", password: "password-1" };
  assert.equal((await owner("POST", "setup", { ...u, code: "x" })).body.error, "setup_code");
  assert.equal((await owner("POST", "setup", { ...u, code: "start-123" })).body.role, "owner");
  assert.match(owner.setCookie, /HttpOnly; SameSite=Lax/);
  assert.equal((await client()("POST", "setup", { ...u, username: "two", code: "start-123" })).body.error, "setup_done");
});

test("الدعوة تعمل مرة واحدة، والدخول يتحقق من كلمة المرور", async () => {
  const { token } = (await owner("POST", "admin/invites", { label: "سارة", limit: 1 })).body;
  assert.equal((await sara("POST", "invite", { token })).body.label, "سارة");
  assert.equal((await sara("POST", "join", { token, name: "سارة", username: "owner", password: "password-2" })).body.error, "taken");
  const j = await sara("POST", "join", { token, name: "سارة", username: "sara", password: "password-2" });
  assert.equal(j.body.role, "member");
  saraId = j.body.id;
  assert.equal((await client()("POST", "join", { token, name: "ع", username: "third", password: "password-3" })).body.error, "bad_invite");
  assert.equal((await client()("POST", "login", { username: "sara", password: "nope-nope" })).status, 401);
  assert.equal((await client()("POST", "login", { username: "SARA", password: "password-2" })).status, 200);
});

test("طلبات من مواقع أخرى مرفوضة", async () => {
  assert.equal((await owner("POST", "logout", {}, { origin: "https://evil.example" })).status, 403);
  assert.equal((await owner("POST", "logout", {}, { "x-nadeem": "" })).status, 403);
  assert.equal((await owner("GET", "me")).status, 200);
});

test("رسالة، رد متدفق، حفظ، ثم سياق المحادثة", async () => {
  const a = await owner.say("مرحبا");
  assert.equal(a.end.type, "done");
  assert.equal(a.end.message.text, "سمعتك: مرحبا");
  const b = await owner.say("ثانية", { chatId: a.id, deep: true });
  const req = seen.at(-1);
  assert.deepEqual(req.body.messages.map((m) => m.role), ["user", "assistant", "user"]);
  assert.equal(req.body.output_config.effort, "high");
  assert.equal(req.body.fallbacks, "default");
  assert.equal(req.body.tools, undefined);
  assert.equal(b.id, a.id);
  const c = (await owner("GET", "chats/" + a.id)).body;
  assert.equal(c.messages.length, 4);
  assert.equal(c.title, "مرحبا");
  // 1000 إدخال × 4$ + 500 إخراج × 20$ لكل مليون، مرتين
  assert.ok(Math.abs((await owner("GET", "me")).body.spent - 0.028) < 1e-9);
});

test("تعديل رسالة قديمة يحذف ما بعدها، ورد جديد يستبدل الأخير", async () => {
  const a = await owner.say("واحد");
  await owner.say("اثنين", { chatId: a.id });
  const first = (await owner("GET", "chats/" + a.id)).body.messages[0].id;
  await owner.say("واحد معدل", { chatId: a.id, editFrom: first });
  let m = (await owner("GET", "chats/" + a.id)).body.messages;
  assert.deepEqual(m.map((x) => x.text), ["واحد معدل", "سمعتك: واحد معدل"]);
  await owner("POST", `chats/${a.id}/regenerate`, {});
  await owner.events(a.id);
  m = (await owner("GET", "chats/" + a.id)).body.messages;
  assert.equal(m.length, 2);
});

test("البحث: أداة، ومصادر بروابط آمنة فقط، واستكمال بعد التوقف المؤقت", async () => {
  const a = await owner.say("توقف مؤقت", { search: true });
  assert.equal(a.end.message.text, "سمعتك: توقف مؤقت");
  assert.deepEqual(a.end.message.sources, [{ url: "https://example.com/a", title: "مصدر أول" }]);
  assert.equal(seen.at(-1).body.messages.at(-1).role, "assistant");
});

test("الإيقاف يحفظ ما كُتب ويُحسب استهلاكه", async () => {
  const before = (await owner("GET", "me")).body.spent;
  const { chatId } = (await owner("POST", "send", { text: "بطيء" })).body;
  assert.equal((await owner("POST", "send", { chatId, text: "x" })).body.error, "running");
  await owner.events(chatId, (e) => e.filter((x) => x.type === "text").length > 3);
  await owner("POST", `chats/${chatId}/stop`, {});
  const m = (await owner("GET", "chats/" + chatId)).body.messages.at(-1);
  assert.equal(m.state, "stopped");
  assert.match(m.text, /^كلمة/);
  assert.ok((await owner("GET", "me")).body.spent > before);
});

test("الرد يكمل على الخادم بعد انقطاع العميل", async () => {
  const { chatId } = (await owner("POST", "send", { text: "بطيء جدا" })).body;
  await owner.events(chatId, (e) => e.some((x) => x.type === "text"));
  const again = await owner.events(chatId, (e) => e.length > 2);
  assert.equal(again[0].type, "snapshot");
  assert.ok(again[0].text.length > 0);
  await owner("POST", `chats/${chatId}/stop`, {});
});

test("الرفض والأخطاء تصل برمز واضح ولا تُحفظ كرد", async () => {
  const a = await owner.say("مرفوض");
  assert.deepEqual([a.end.type, a.end.code, a.end.message], ["error", "refused", null]);
  const b = await owner.say("مفتاح خاطئ");
  assert.equal(b.end.code, "key");
  assert.equal((await owner("GET", "chats/" + b.id)).body.messages.length, 1);
});

test("المرفقات: الأنواع، والإرسال للنموذج، والعزل بين المستخدمين", async () => {
  const png = Buffer.concat([Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]), Buffer.alloc(20)]);
  const up = (c, b, n) => c("POST", "files", b, { "x-name": encodeURIComponent(n), "content-type": "application/octet-stream" });
  const img = (await up(owner, png, "صورة.png")).body, txt = (await up(owner, Buffer.from("سطر"), "a.txt")).body;
  assert.equal(img.type, "image/png");
  assert.equal((await up(owner, Buffer.from([0, 1, 2, 255]), "x.exe")).body.error, "file_type");
  assert.equal((await sara("POST", "send", { text: "x", files: [img.id] })).body.error, "no_file");
  assert.equal((await sara("GET", "files/" + img.id)).status, 404);
  const a = await owner.say("شوف", { files: [img.id, txt.id] });
  assert.deepEqual(seen.at(-1).body.messages[0].content.map((b) => b.type), ["image", "document", "text"]);
  await owner("DELETE", "chats/" + a.id);
  assert.equal(fs.readdirSync(path.join(dir, "files")).length, 0);
});

test("كل عضو يرى محادثاته فقط، والبحث داخل النص", async () => {
  const a = await owner.say("سر المالك %100");
  assert.equal((await sara("GET", "chats/" + a.id)).status, 404);
  assert.equal((await sara("GET", `chats/${a.id}/stream`)).status, 404);
  assert.equal((await sara("DELETE", "chats/" + a.id)).status, 404);
  assert.equal((await sara("POST", "send", { chatId: a.id, text: "x" })).status, 404);
  assert.equal((await sara("GET", "chats")).body.length, 0);
  assert.equal((await sara("GET", "admin")).status, 403);
  assert.equal((await owner("GET", "chats?q=" + encodeURIComponent("%100"))).body.length, 1);
});

test("الحد الشهري يوقف الإرسال، والمالك يغيره", async () => {
  await owner("PATCH", "admin/users/" + saraId, { limit: 0.01 });
  await sara.say("أولى");
  assert.equal((await sara("POST", "send", { text: "ثانية" })).body.error, "limit");
  await owner("PATCH", "admin/users/" + saraId, { limit: 5 });
  await sara.say("ثانية");
});

test("رابط كلمة المرور والإيقاف يخرجان الجلسات القديمة", async () => {
  const { token } = (await owner("POST", `admin/users/${saraId}/reset`, {})).body;
  const fresh = client();
  assert.equal((await fresh("POST", "join", { token, password: "password-9" })).body.username, "sara");
  assert.equal((await sara("GET", "me")).status, 401);
  await owner("PATCH", "admin/users/" + saraId, { disabled: true });
  assert.equal((await fresh("GET", "me")).status, 401);
  assert.equal((await client()("POST", "login", { username: "sara", password: "password-9" })).body.error, "disabled");
  await owner("DELETE", "admin/users/" + saraId);
  assert.equal((await owner("GET", "admin")).body.members.length, 1);
});

test("التخمين المتكرر يُوقَف", async () => {
  for (let i = 0; i < 8; i++) await client()("POST", "login", { username: "ghost", password: "wrong-pass" });
  assert.equal((await client()("POST", "login", { username: "ghost", password: "wrong-pass" })).body.error, "too_many");
});

test("إعادة التشغيل تحفظ الرد الجاري والجلسة", async () => {
  const { chatId } = (await owner("POST", "send", { text: "بطيء" })).body;
  await owner.events(chatId, (e) => e.filter((x) => x.type === "text").length > 2);
  await halt();
  await boot();
  const m = (await owner("GET", "chats/" + chatId)).body.messages;
  assert.equal(m.at(-1).state, "stopped");
});

test("الملفات الثابتة والحماية", async () => {
  const r = await fetch(base + "/");
  assert.match(r.headers.get("content-security-policy"), /script-src 'self'/);
  for (const p of ["/app.js", "/sw.js", "/manifest.webmanifest", "/vendor/marked.js", "/vendor/purify.js", "/vendor/highlight.js", "/fonts/readex-ar.woff2", "/icons/icon-512.png", "/healthz"])
    assert.equal((await fetch(base + p)).status, 200, p);
  for (const p of ["/server.js", "/../server.js", "/%2e%2e/lib/db.js", "/.env"]) assert.equal((await fetch(base + p)).status, 404, p);
});
