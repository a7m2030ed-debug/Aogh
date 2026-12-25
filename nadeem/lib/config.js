/* الإعدادات — كلها من متغيرات البيئة (انظر .env.example) */
import path from "node:path";
import { fileURLToPath } from "node:url";

const root = path.join(path.dirname(fileURLToPath(import.meta.url)), "..");
const num = (v, d) => (v !== undefined && v !== "" && Number.isFinite(+v) ? +v : d);

export const cfg = {
  root,
  port: num(process.env.PORT, 3000),
  host: process.env.HOST || "0.0.0.0",
  dataDir: path.resolve(root, process.env.DATA_DIR || "data"),
  trustProxy: process.env.TRUST_PROXY === "1",
  setupCode: process.env.SETUP_CODE || "",
  model: process.env.MODEL || "claude-opus-5-6",
  userLimit: num(process.env.USER_LIMIT_USD, 5),
  totalLimit: num(process.env.TOTAL_LIMIT_USD, 30),
  timeZone: process.env.TIME_ZONE || "Asia/Riyadh",
  ipHeader: (process.env.IP_HEADER || "").toLowerCase(),
  /* نسخة العملاء: تسجيل مفتوح بالإيميل، مجاني بحد رسائل يومي */
  open: process.env.OPEN_SIGNUP === "1",
  daily: num(process.env.DAILY_MESSAGES, 20),
  freeExtras: process.env.FREE_EXTRAS === "1", // البحث والملفات والتعمّق للمجاني
  freeLimit: num(process.env.FREE_LIMIT_USD, 1),
  support: process.env.SUPPORT_EMAIL || process.env.MAIL_USER || "",
  mail: {
    host: process.env.MAIL_HOST || "smtp.gmail.com", port: num(process.env.MAIL_PORT, 465),
    user: process.env.MAIL_USER || "", pass: process.env.MAIL_PASS || "", from: process.env.MAIL_FROM || process.env.MAIL_USER || "",
    perDay: num(process.env.MAIL_PER_DAY, 400), // Gmail يوقف الحساب بعد 500 رسالة في اليوم
  },
};
