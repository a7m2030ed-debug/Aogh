/* التخزين — SQLite المدمجة في Node، ملف واحد + مجلد للمرفقات.
   النسخ الاحتياطي = نسخ مجلد DATA_DIR. */
import { DatabaseSync } from "node:sqlite";
import fs from "node:fs";
import path from "node:path";
import { cfg } from "./config.js";

fs.mkdirSync(path.join(cfg.dataDir, "files"), { recursive: true });
const db = new DatabaseSync(path.join(cfg.dataDir, "nadeem.db"));

db.exec(`
PRAGMA journal_mode = WAL;
PRAGMA foreign_keys = ON;
PRAGMA busy_timeout = 3000;
CREATE TABLE IF NOT EXISTS users (
  id TEXT PRIMARY KEY, name TEXT NOT NULL, username TEXT NOT NULL UNIQUE COLLATE NOCASE,
  pass TEXT NOT NULL, role TEXT NOT NULL, limit_usd REAL NOT NULL,
  disabled INTEGER NOT NULL DEFAULT 0, about TEXT NOT NULL DEFAULT '', created INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS sessions (
  hash TEXT PRIMARY KEY, user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE, seen INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS invites (
  hash TEXT PRIMARY KEY, user_id TEXT REFERENCES users(id) ON DELETE CASCADE,
  label TEXT NOT NULL, limit_usd REAL NOT NULL, created INTEGER NOT NULL, expires INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS chats (
  id TEXT PRIMARY KEY, user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  title TEXT NOT NULL, created INTEGER NOT NULL, updated INTEGER NOT NULL);
CREATE INDEX IF NOT EXISTS chats_user ON chats(user_id, updated);
CREATE TABLE IF NOT EXISTS messages (
  id INTEGER PRIMARY KEY AUTOINCREMENT, chat_id TEXT NOT NULL REFERENCES chats(id) ON DELETE CASCADE,
  role TEXT NOT NULL, text TEXT NOT NULL, files TEXT NOT NULL DEFAULT '[]',
  sources TEXT NOT NULL DEFAULT '[]', state TEXT NOT NULL DEFAULT 'ok', created INTEGER NOT NULL);
CREATE INDEX IF NOT EXISTS messages_chat ON messages(chat_id, id);
CREATE TABLE IF NOT EXISTS files (
  id TEXT PRIMARY KEY, user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  chat_id TEXT REFERENCES chats(id) ON DELETE CASCADE,
  name TEXT NOT NULL, type TEXT NOT NULL, size INTEGER NOT NULL, created INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS usage (
  id INTEGER PRIMARY KEY, user_id TEXT REFERENCES users(id) ON DELETE SET NULL,
  month TEXT NOT NULL, cost REAL NOT NULL, input INTEGER NOT NULL, output INTEGER NOT NULL, created INTEGER NOT NULL);
CREATE INDEX IF NOT EXISTS usage_month ON usage(month, user_id);
CREATE TABLE IF NOT EXISTS codes (
  who TEXT PRIMARY KEY, hash TEXT NOT NULL, tries INTEGER NOT NULL, sent INTEGER NOT NULL, count INTEGER NOT NULL, since INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS daily (who TEXT NOT NULL, day TEXT NOT NULL, n INTEGER NOT NULL, PRIMARY KEY (who, day));
CREATE TABLE IF NOT EXISTS reports (
  id INTEGER PRIMARY KEY, user_id TEXT REFERENCES users(id) ON DELETE SET NULL,
  text TEXT NOT NULL, reason TEXT NOT NULL, created INTEGER NOT NULL);
`);
// ترقية قواعد أُنشئت قبل نسخة العملاء
const cols = db.prepare("PRAGMA table_info(users)").all().map((c) => c.name);
if (!cols.includes("email")) db.exec("ALTER TABLE users ADD COLUMN email TEXT");
if (!cols.includes("agreed")) db.exec("ALTER TABLE users ADD COLUMN agreed INTEGER");

const cache = new Map();
const st = (sql) => cache.get(sql) || (cache.set(sql, db.prepare(sql)), cache.get(sql));
export const one = (sql, ...a) => st(sql).get(...a);
export const all = (sql, ...a) => st(sql).all(...a);
export const run = (sql, ...a) => st(sql).run(...a);

export function tx(fn) {
  db.exec("BEGIN IMMEDIATE");
  try {
    const r = fn();
    db.exec("COMMIT");
    return r;
  } catch (e) {
    db.exec("ROLLBACK");
    throw e;
  }
}

export const filePath = (id) => path.join(cfg.dataDir, "files", id);

/* يحذف من القرص كل ملف لم يعد له سجل، ومعه المرفقات التي رُفعت ولم تُرسل خلال يوم */
export function sweep() {
  run("DELETE FROM files WHERE chat_id IS NULL AND created < ?", Date.now() - 864e5);
  run("DELETE FROM sessions WHERE seen < ?", Date.now() - 60 * 864e5);
  run("DELETE FROM invites WHERE expires < ?", Date.now());
  run("DELETE FROM codes WHERE sent < ?", Date.now() - 36e5);
  run("DELETE FROM daily WHERE day < ?", day(Date.now() - 2 * 864e5));
  const keep = new Set(all("SELECT id FROM files").map((f) => f.id));
  for (const n of fs.readdirSync(path.join(cfg.dataDir, "files"))) if (!keep.has(n)) fs.rmSync(filePath(n), { force: true });
}

export const day = (t = Date.now()) => new Intl.DateTimeFormat("en-CA", { timeZone: cfg.timeZone }).format(t);
export const month = () =>
  new Intl.DateTimeFormat("en-CA", { timeZone: cfg.timeZone, year: "numeric", month: "2-digit" }).format(new Date());
export const spent = (userId) =>
  one("SELECT COALESCE(SUM(cost),0) c FROM usage WHERE month = ? AND user_id = ?", month(), userId).c;
export const spentAll = () => one("SELECT COALESCE(SUM(cost),0) c FROM usage WHERE month = ?", month()).c;
export const close = () => db.close();
