/* نسخة العملاء: التسجيل بالإيميل، والحد اليومي، وقيود المجاني، وحذف الحساب */
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { DatabaseSync } from "node:sqlite";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { fakeAi, seen } from "./fake-ai.js";
import { fakeMail, inbox, codeIn } from "./fake-mail.js";
import { costOf } from "../lib/ai-core.js";

const dir = fs.mkdtempSync(path.join(os.tmpdir(), "nadeem-c-")), mailState = {};
let ai, mail, child, base, log = "";
const listen = (s) => new Promise((r) => s.listen(0, "127.0.0.1", () => r(s.address().port)));
/* قاعدة من الإصدار الأول، ليمر كل ما تحت على مسار الترقية */
function oldDb() {
  const d = new DatabaseSync(path.join(dir, "nadeem.db"));
  d.exec(`CREATE TABLE users (id TEXT PRIMARY KEY, name TEXT NOT NULL, username TEXT NOT NULL UNIQUE COLLATE NOCASE,
    pass TEXT NOT NULL, role TEXT NOT NULL, limit_usd REAL NOT NULL,
    disabled INTEGER NOT NULL DEFAULT 0, about TEXT NOT NULL DEFAULT '', created INTEGER NOT NULL)`);
  d.close();
}
before(async () => {
  oldDb();
  ai = fakeAi(); mail = fakeMail(mailState);
  await listen(ai); await listen(mail);
  child = spawn(process.execPath, ["--disable-warning=ExperimentalWarning", "server.js"], {
    cwd: path.join(import.meta.dirname, ".."),
    env: { PATH: process.env.PATH, HOST: "127.0.0.1", PORT: "0", DATA_DIR: dir, SETUP_CODE: "s", ANTHROPIC_API_KEY: "test", ANTHROPIC_BASE_URL: `http://127.0.0.1:${ai.address().port}`,
      MODEL: "claude-haiku-5-5", OPEN_SIGNUP: "1", DAILY_MESSAGES: "3", TOTAL_LIMIT_USD: "100", SUPPORT_EMAIL: "help@example.com",
      MAIL_HOST: "127.0.0.1", MAIL_PORT: String(mail.address().port), MAIL_USER: "u@example.com", MAIL_PASS: "p" },
  });
  child.stderr.on("data", (d) => { log += d; });
  base = await new Promise((ok, no) => { child.stdout.on("data", (d) => { const m = /المنفذ (\d+)/.exec(d); if (m) ok(`http://127.0.0.1:${m[1]}`); }); child.on("exit", () => no(new Error(log))); });
});
after(async () => { child.kill("SIGTERM"); await new Promise((r) => child.once("exit", r)); ai.close(); ai.closeAllConnections(); mail.close(); fs.rmSync(dir, { recursive: true, force: true }); });

function client() {
  let cookie = "";
  const c = async (method, p, body) => {
    const r = await fetch(base + "/api/" + p, { method, headers: { cookie, "x-nadeem": "1" }, body: body && JSON.stringify(body) });
    const s = r.headers.get("set-cookie");
    if (s) cookie = s.split(";")[0];
    return { status: r.status, body: await r.json() };
  };
  c.say = async (text, extra) => {
    const r = await c("POST", "send", { text, ...extra });
    if (r.status !== 200) return r.body;
    return { id: r.body.chatId, end: await c.stream(r.body.chatId) };
  };
  c.stream = async (id) => (await (await fetch(`${base}/api/chats/${id}/stream`, { headers: { cookie } })).text()).trim().split("\n\n").at(-1);
  return c;
}
const last = () => codeIn(inbox.at(-1).raw);
const sql = (q, ...a) => { const d = new DatabaseSync(path.join(dir, "nadeem.db")); try { return d.prepare(q).run(...a); } finally { d.close(); } };
async function join(c, email, name = "عميل") {
  assert.equal((await c("POST", "email/start", { email })).status, 200);
  return (await c("POST", "email/verify", { email, code: last(), name, agree: true })).body;
}
const owner = client(), ali = client();

test("المالك أولًا، ثم تُفتح شاشة الإيميل", async () => {
  assert.equal((await owner("POST", "setup", { code: "s", name: "م", username: "owner", password: "password-1" })).body.role, "owner");
  assert.deepEqual((await client()("GET", "me")).body, { error: "login", setup: false, open: true });
});

test("التسجيل: رمز، ثم اسم وموافقة إلزامية، والرمز لمرة واحدة", async () => {
  assert.equal((await ali("POST", "email/start", { email: "not-an-email" })).body.error, "email");
  assert.equal((await ali("POST", "email/start", { email: "a@b.com>, <x@y.com" })).body.error, "email");
  const email = "A.li+shop@gmail.com";
  await ali("POST", "email/start", { email });
  const code = last();
  assert.equal(inbox.at(-1).to, email);
  assert.equal((await ali("POST", "email/start", { email })).body.error, "code_wait");
  assert.equal((await ali("POST", "email/verify", { email, code: code === "111111" ? "222222" : "111111" })).body.error, "code_bad");
  assert.deepEqual((await ali("POST", "email/verify", { email, code })).body, { fresh: true });
  assert.equal((await ali("GET", "me")).status, 401);
  assert.equal((await ali("POST", "email/verify", { email, code, name: "علي" })).body.error, "agree");
  const me = (await ali("POST", "email/verify", { email, code, name: "علي", agree: true })).body;
  assert.deepEqual([me.role, me.daily, me.left, me.extras, me.spent], ["free", 3, 3, false, undefined]);
  assert.equal((await client()("POST", "email/verify", { email, code })).body.error, "code_old");
  // نفس صندوق Gmail بصيغة ثانية = نفس الحساب
  sql("UPDATE codes SET sent = 0");
  const again = client();
  await again("POST", "email/start", { email: "ali@gmail.com" });
  assert.equal((await again("POST", "email/verify", { email: "ali@gmail.com", code: last() })).body.id, me.id);
});

test("تخمين الرمز يتوقف بعد 5 محاولات، وعدد الرموز محدود في الساعة", async () => {
  const c = client(), email = "x@example.com";
  await c("POST", "email/start", { email });
  const code = last(), bad = code === "000000" ? "000001" : "000000";
  for (let i = 0; i < 5; i++) assert.equal((await c("POST", "email/verify", { email, code: bad })).body.error, "code_bad");
  assert.equal((await c("POST", "email/verify", { email, code })).body.error, "code_old");
  for (let i = 0; i < 4; i++) { sql("UPDATE codes SET sent = sent - 61000"); assert.equal((await c("POST", "email/start", { email })).status, 200); }
  sql("UPDATE codes SET sent = sent - 61000");
  assert.equal((await c("POST", "email/start", { email })).body.error, "code_many");
});

test("المجاني على Haiku: بلا بحث ولا تعمّق ولا ملفات ولا بديل، وبحد طول", async () => {
  const a = await ali.say("مرحبا", { search: true, deep: true });
  assert.match(a.end, /سمعتك: مرحبا/);
  const { body } = seen.at(-1);
  assert.deepEqual([body.model, body.tools, body.output_config.effort, body.fallbacks, body.max_tokens], ["claude-haiku-5-5", undefined, "low", undefined, 8000]);
  assert.ok(!JSON.stringify(body).includes("gmail"), "الإيميل لا يُرسل للنموذج");
  assert.equal((await ali("GET", "me")).body.left, 2);
  assert.equal((await ali("POST", "files", { x: 1 })).body.error, "extras");
  assert.equal((await ali("POST", "send", { text: "س".repeat(8001) })).body.error, "too_long");
  assert.equal((await ali("GET", "admin")).status, 403);
  assert.equal((await ali("POST", "login", { username: "ali@gmail.com", password: "" })).body.error, "wrong_login");
});

test("العطل عندنا لا يُحسب، والحد اليومي يوقف، وحذف الحساب لا يجدده", async () => {
  assert.match((await ali.say("مفتاح خاطئ")).end, /"code":"key"/);
  assert.equal((await ali("GET", "me")).body.left, 2);
  const a = await ali.say("ثانية");
  await ali("POST", `chats/${a.id}/regenerate`, {});
  assert.equal((await ali("GET", "me")).body.left, 0);
  assert.equal((await ali.say("رابعة")).error, "daily");
  assert.equal((await ali("DELETE", "me")).status, 200);
  assert.equal((await ali("GET", "me")).status, 401);
  sql("UPDATE codes SET sent = 0");
  const back = client(), me = await join(back, "ali@gmail.com");
  assert.equal(me.left, 0);
  assert.equal((await back("GET", "chats")).body.length, 0);
  assert.equal((await owner("DELETE", "me")).body.error, "owner_self");
});

test("سبب الفشل السريع يصل من التحق متأخرًا، مرة واحدة", async () => {
  const c = client();
  await join(c, "late@example.com");
  const { body } = await c("POST", "send", { text: "مفتاح خاطئ" });
  for (let i = 0; i < 100 && (await c("GET", "chats/" + body.chatId)).body.running; i++) await new Promise((r) => setTimeout(r, 20));
  assert.match(await c.stream(body.chatId), /"code":"key"/);
  assert.match(await c.stream(body.chatId), /idle/);
});

test("المحادثة الطويلة تتوقف قبل أن تكلف أضعافًا", async () => {
  const c = client();
  await join(c, "long@example.com");
  const a = await c.say("بداية");
  sql("UPDATE messages SET text = ? WHERE chat_id = ? AND role = 'assistant'", "ك".repeat(60000), a.id);
  assert.equal((await c.say("تكملة", { chatId: a.id })).error, "long_chat");
  assert.equal((await c("GET", "me")).body.left, 2);
});

test("البلاغ يصل المالك، والبحث عن عميل وإيقافه", async () => {
  const c = client(), other = client();
  await join(c, "sara@example.com", "سارة");
  await join(other, "other@example.com");
  const a = await c.say("شي"), m = (await c("GET", "chats/" + a.id)).body.messages[1];
  assert.equal((await other("POST", "report", { message: m.id, reason: "x" })).status, 404);
  assert.equal((await c("POST", "report", { message: m.id, reason: "مسيء" })).status, 200);
  const v = (await owner("GET", "admin")).body;
  assert.deepEqual([v.reports[0].text, v.reports[0].reason, v.reports[0].email], ["سمعتك: شي", "مسيء", "sara@example.com"]);
  assert.equal(v.members.length, 1);
  assert.equal(v.customers.total, 5);
  const found = (await owner("GET", "admin/find/" + encodeURIComponent("سارة"))).body;
  assert.deepEqual(found.map((u) => [u.email, u.today]), [["sara@example.com", 1]]);
  assert.equal((await owner("GET", "admin/find/%25")).body.length, 0);
  await owner("PATCH", "admin/users/" + found[0].id, { disabled: true });
  assert.equal((await c("GET", "me")).status, 401);
  await owner("DELETE", "admin/reports/" + v.reports[0].id);
  assert.equal((await owner("GET", "admin")).body.reports.length, 0);
});

test("صفحة الخصوصية، وتعطل الإيميل برسالة واضحة", async () => {
  const t = await (await fetch(base + "/privacy")).text();
  assert.ok(t.includes("Anthropic") && t.includes("help@example.com") && !t.includes("{{"));
  mailState.down = true;
  assert.deepEqual((await client()("POST", "email/start", { email: "down@example.com" })).body, { error: "mail" });
  mailState.down = false; // الفشل لا يحبس صاحبه دقيقة
  assert.equal((await client()("POST", "email/start", { email: "down@example.com" })).status, 200);
  for (const s of [...log.matchAll(/@example\.com|@gmail/g)]) assert.fail("إيميل في السجل: " + s);
});

test("سعر Haiku يتغير فوق 100 ألف وحدة", () => {
  const near = (a, b) => assert.ok(Math.abs(a - b) < 1e-9, `${a} ≠ ${b}`);
  near(costOf("claude-haiku-5-5", { input_tokens: 3000, output_tokens: 1000 }), 0.0008);
  near(costOf("claude-haiku-5-5", { input_tokens: 200000, output_tokens: 1000 }), 0.1025);
});
