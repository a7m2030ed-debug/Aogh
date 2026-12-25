/* ربط نواة المحادثة بالخادم: المفتاح من البيئة، والمرفقات من القرص */
import fs from "node:fs/promises";
import Anthropic from "@anthropic-ai/sdk";
import { cfg } from "./config.js";
import { filePath } from "./db.js";
import * as core from "./ai-core.js";

let client;
export const hasKey = () => !!(process.env.ANTHROPIC_API_KEY || process.env.ANTHROPIC_AUTH_TOKEN);
export const codeOf = core.codeOf;
export const answer = (o) => core.answer({
  client: (client ||= new Anthropic()), model: cfg.model, timeZone: cfg.timeZone,
  read: (f) => fs.readFile(filePath(f.id), f.type === "text/plain" ? "utf8" : "base64"), ...o,
});
