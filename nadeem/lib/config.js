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
};
