/* الحسابات والجلسات والدعوات.
   كلمات المرور بـ scrypt، والرموز (جلسة/دعوة) يُحفظ تجزئتها فقط. */
import crypto from "node:crypto";
import { promisify } from "node:util";
import { one, run, tx, day } from "./db.js";
import { cfg } from "./config.js";
import { sendCode, hasMail } from "./mail.js";

const scrypt = promisify(crypto.scrypt);
const OPT = { N: 32768, r: 8, p: 1, maxmem: 64 * 1024 * 1024 };
export const id = () => crypto.randomBytes(12).toString("base64url");
export const token = () => crypto.randomBytes(32).toString("base64url");
export const hash = (t) => crypto.createHash("sha256").update(String(t)).digest("hex");
export const same = (a, b) => crypto.timingSafeEqual(Buffer.from(hash(a)), Buffer.from(hash(b)));

export async function hashPass(p) {
  const salt = crypto.randomBytes(16);
  return salt.toString("hex") + ":" + (await scrypt(p, salt, 32, OPT)).toString("hex");
}
async function checkPass(p, stored) {
  if (!stored) { await scrypt(p, "x", 32, OPT); return false; } // حساب إيميل بلا كلمة مرور
  const [salt, key] = stored.split(":");
  return crypto.timingSafeEqual(await scrypt(p, Buffer.from(salt, "hex"), 32, OPT), Buffer.from(key, "hex"));
}
const dummy = hashPass("x"); // حتى لا يكشف زمن الرد وجود الاسم من عدمه

export class Fail extends Error {
  constructor(status, code) {
    super(code);
    this.status = status;
    this.code = code;
  }
}

/* ---- إبطاء التخمين: 8 محاولات خاطئة لكل اسم/عنوان في ربع ساعة ---- */
const fails = new Map();
export function guard(key, max = 8) {
  const f = fails.get(key);
  if (f && f.until < Date.now()) fails.delete(key);
  else if (f && f.n >= max) throw new Fail(429, "too_many");
}
export function failed(key) {
  if (fails.size > 5000) fails.clear();
  const f = fails.get(key) || { n: 0 };
  fails.set(key, { n: f.n + 1, until: Date.now() + 9e5 });
}

export function clean({ name, username, password }) {
  name = String(name || "").trim().slice(0, 40);
  username = String(username || "").trim().toLowerCase();
  password = String(password || "");
  if (!name) throw new Fail(400, "name");
  if (!/^[a-z0-9._-]{3,30}$/.test(username)) throw new Fail(400, "username");
  if (password.length < 8 || password.length > 200) throw new Fail(400, "password");
  return { name, username, password };
}

export async function addUser(body, role, limit, check = () => {}) {
  const u = clean(body);
  const pass = await hashPass(u.password);
  const uid = id();
  tx(() => {
    check();
    if (one("SELECT 1 FROM users WHERE username = ?", u.username)) throw new Fail(409, "taken");
    run("INSERT INTO users (id,name,username,pass,role,limit_usd,created) VALUES (?,?,?,?,?,?,?)",
      uid, u.name, u.username, pass, role, limit, Date.now());
  });
  return uid;
}

export async function login({ username, password }, ip) {
  const key = String(username || "").trim().toLowerCase().slice(0, 40);
  guard("u:" + key + "|" + ip);
  guard("ip:" + ip, 80);
  const u = one("SELECT * FROM users WHERE username = ?", key);
  const ok = await checkPass(String(password || "").slice(0, 200), u ? u.pass : await dummy);
  if (!u || !ok) {
    failed("u:" + key + "|" + ip);
    failed("ip:" + ip);
    throw new Fail(401, "wrong_login");
  }
  if (u.disabled) throw new Fail(403, "disabled");
  return u.id;
}

export async function changePass(user, current, next) {
  guard("p:" + user.id);
  if (!(await checkPass(String(current || "").slice(0, 200), user.pass))) {
    failed("p:" + user.id);
    throw new Fail(403, "wrong_password");
  }
  await setPass(user.id, next);
}
export async function setPass(uid, next) {
  next = String(next || "");
  if (next.length < 8 || next.length > 200) throw new Fail(400, "password");
  const p = await hashPass(next);
  tx(() => {
    run("UPDATE users SET pass = ? WHERE id = ?", p, uid);
    run("DELETE FROM sessions WHERE user_id = ?", uid);
  });
}

export function openSession(uid) {
  const t = token();
  run("INSERT INTO sessions (hash,user_id,seen) VALUES (?,?,?)", hash(t), uid, Date.now());
  return t;
}
export function userOf(t) {
  if (!t) return null;
  const h = hash(t);
  const u = one("SELECT u.*, s.seen FROM sessions s JOIN users u ON u.id = s.user_id WHERE s.hash = ?", h);
  if (!u || u.disabled || u.seen < Date.now() - 60 * 864e5) return null;
  if (u.seen < Date.now() - 36e5) run("UPDATE sessions SET seen = ? WHERE hash = ?", Date.now(), h);
  return u;
}

/* ---- دخول العملاء: رمز من 6 أرقام على الإيميل، بلا كلمة مرور ---- */
function mailOf(v) {
  const email = String(v || "").trim();
  const m = /^([^\s@<>",;:()[\]\\]{1,64})@([a-z0-9-]+(?:\.[a-z0-9-]+)+)$/i.exec(email);
  if (!m || email.length > 200) throw new Fail(400, "email");
  // إيميل واحد = حساب واحد: a.b+x@gmail.com هو نفسه ab@gmail.com
  let [, box, host] = m.map((x) => x.toLowerCase());
  box = box.split("+")[0] || box;
  if (host === "googlemail.com") host = "gmail.com";
  if (host === "gmail.com") box = box.replaceAll(".", "");
  return { email, who: box + "@" + host };
}
let sentDay = "", sentN = 0;
export async function emailStart(b, ip) {
  if (!cfg.open) throw new Fail(403, "closed");
  if (!hasMail()) throw new Fail(503, "mail");
  const { email, who } = mailOf(b.email), now = Date.now();
  guard("mail:" + ip, 60);
  const old = one("SELECT * FROM codes WHERE who = ?", who), recent = old && old.since > now - 36e5;
  if (old && old.sent > now - 6e4) throw new Fail(429, "code_wait");
  if (recent && old.count >= 5) throw new Fail(429, "code_many");
  if (sentDay !== day()) { sentDay = day(); sentN = 0; }
  if (sentN >= cfg.mail.perDay) throw new Fail(503, "mail");
  sentN++;
  failed("mail:" + ip);
  const code = String(crypto.randomInt(1e6)).padStart(6, "0");
  run("INSERT OR REPLACE INTO codes (who,hash,tries,sent,count,since) VALUES (?,?,0,?,?,?)",
    who, hash(who + ":" + code), now, recent ? old.count + 1 : 1, recent ? old.since : now);
  try { await sendCode(email, code); } catch (e) {
    console.error("[mail]", e.code || "", e.responseCode || "");
    run("DELETE FROM codes WHERE who = ?", who);
    throw new Fail(503, "mail");
  }
}
/* يعيد رقم المستخدم، أو null إن كان جديدًا ولم يكتب اسمه ويوافق بعد (والرمز يبقى صالحًا) */
export function emailVerify(b, ip) {
  if (!cfg.open) throw new Fail(403, "closed");
  const { email, who } = mailOf(b.email);
  guard("code:" + ip, 60);
  const c = one("SELECT * FROM codes WHERE who = ?", who);
  if (!c || !c.hash || c.sent < Date.now() - 6e5 || c.tries >= 5) throw new Fail(400, "code_old");
  if (!same(c.hash, hash(who + ":" + String(b.code || "").trim()))) {
    run("UPDATE codes SET tries = tries + 1 WHERE who = ?", who);
    failed("code:" + ip);
    throw new Fail(400, "code_bad");
  }
  const u = one("SELECT id, disabled FROM users WHERE username = ?", who);
  if (u?.disabled) throw new Fail(403, "disabled");
  if (!u) {
    const name = String(b.name || "").trim().slice(0, 40);
    if (!("name" in b)) return null;
    if (!name) throw new Fail(400, "name");
    if (b.agree !== true) throw new Fail(400, "agree");
    const uid = id();
    tx(() => {
      run("INSERT INTO users (id,name,username,pass,role,limit_usd,created,email,agreed) VALUES (?,?,?,'','free',?,?,?,?)",
        uid, name, who, cfg.freeLimit, Date.now(), email, Date.now());
      run("UPDATE codes SET hash = '' WHERE who = ?", who);
    });
    return uid;
  }
  run("UPDATE codes SET hash = '' WHERE who = ?", who); // الرمز لمرة واحدة، ويبقى عدّاد الإرسال
  return u.id;
}

/* حد الرسائل اليومي. المفتاح تجزئة الإيميل لا رقم الحساب، فلا يتجدد بحذف الحساب وإعادة التسجيل */
const quotaKey = (u) => hash("daily:" + u.username);
export const usedToday = (u) => one("SELECT n FROM daily WHERE who = ? AND day = ?", quotaKey(u), day())?.n || 0;
export const countToday = (u, by) =>
  run("INSERT INTO daily (who,day,n) VALUES (?,?,MAX(0,?)) ON CONFLICT(who,day) DO UPDATE SET n = MAX(0, n + ?)", quotaKey(u), day(), by, by);

/* دعوة لعضو جديد، أو رابط تعيين كلمة مرور لعضو موجود (userId) */
export function invite({ label, limit, userId = null }) {
  const t = token();
  run("INSERT INTO invites (hash,user_id,label,limit_usd,created,expires) VALUES (?,?,?,?,?,?)",
    hash(t), userId, String(label || "").trim().slice(0, 40), limit ?? cfg.userLimit, Date.now(), Date.now() + 7 * 864e5);
  return t;
}
export function readInvite(t) {
  const i = one("SELECT * FROM invites WHERE hash = ? AND expires > ?", hash(t || ""), Date.now());
  if (!i) throw new Fail(404, "bad_invite");
  return i;
}
export function burn(h) {
  if (!run("DELETE FROM invites WHERE hash = ?", h).changes) throw new Fail(404, "bad_invite");
}
