/* الردود الجارية — الرد يُكمَل على الخادم ولو أُغلق التطبيق أو انقطع الاتصال،
   والعميل يلتحق به متى عاد فيستلم ما فاته ثم البقية مباشرة. */
import { all, one, run, month } from "./db.js";
import { answer, codeOf } from "./ai.js";

const runs = new Map();
/* فشل انتهى قبل أن يلتحق العميل بالبث: يُحفظ دقيقة ليصله السبب بدل صمت */
const missed = new Map();
export function takeMissed(chatId) {
  const ev = missed.get(chatId);
  missed.delete(chatId);
  return ev;
}
export const running = (chatId) => runs.has(chatId);
export const countOf = (uid) => [...runs.values()].filter((r) => r.uid === uid).length;

const emit = (r, ev) => r.subs.forEach((f) => f(ev));

export const parse = (m) => ({ ...m, files: JSON.parse(m.files), sources: JSON.parse(m.sources) });

/* onLost: لم يصل أي رد لعطل عندنا، فلا تُحسب الرسالة على صاحبها */
export function start(chatId, user, { search, deep, maxTokens, onLost }) {
  const r = { uid: user.id, text: "", status: "think", subs: new Set(), ctl: new AbortController() };
  runs.set(chatId, r);
  missed.delete(chatId);
  const save = (text, sources, state) => {
    if (!one("SELECT 1 FROM chats WHERE id = ?", chatId)) return null; // حُذفت أثناء الرد
    const now = Date.now();
    const { lastInsertRowid } = run(
      "INSERT INTO messages (chat_id,role,text,sources,state,created) VALUES (?,'assistant',?,?,?,?)",
      chatId, text, JSON.stringify(sources), state, now);
    run("UPDATE chats SET updated = ? WHERE id = ?", now, chatId);
    return { id: Number(lastInsertRowid), role: "assistant", text, files: [], sources, state, created: now };
  };
  r.done = (async () => {
    let end;
    try {
      const history = all("SELECT * FROM messages WHERE chat_id = ? ORDER BY id", chatId).map(parse);
      const a = await answer({
        history, user, search, deep, maxTokens, signal: r.ctl.signal,
        onText: (delta) => { r.text += delta; r.status = "write"; emit(r, { type: "text", delta }); },
        onStatus: (status) => { r.status = status; emit(r, { type: "status", status }); },
        onUsage: (cost, u) => run(
          "INSERT INTO usage (user_id,month,cost,input,output,created) VALUES ((SELECT id FROM users WHERE id = ?),?,?,?,?,?)",
          user.id, month(), cost,
          (u.input_tokens || 0) + (u.cache_read_input_tokens || 0) + (u.cache_creation_input_tokens || 0),
          u.output_tokens || 0, Date.now()),
      });
      end = { type: "done", message: save(a.text, a.sources, a.state), long: a.long };
    } catch (e) {
      if (r.ctl.signal.aborted) end = { type: "done", message: r.text.trim() ? save(r.text, [], "stopped") : null };
      else {
        const code = codeOf(e);
        // تفاصيل الخطأ للسجل فقط، بلا محتوى المحادثة
        console.error(`[ai] ${code} status=${e.status ?? "-"} request=${e.requestID ?? "-"} ${e.status === 400 || code === "server" ? e.message : ""}`);
        const keep = code !== "refused" && r.text.trim();
        end = { type: "error", code, message: keep ? save(r.text, [], "cut") : null };
        if (!keep && code !== "refused") onLost?.();
      }
    }
    runs.delete(chatId);
    if (end.type === "error" && !r.subs.size) {
      missed.set(chatId, end);
      setTimeout(() => { if (missed.get(chatId) === end) missed.delete(chatId); }, 6e4).unref();
    }
    emit(r, end);
    r.subs.clear();
  })().catch((e) => { runs.delete(chatId); console.error("[run]", e); emit(r, { type: "error", code: "server", message: null }); });
}

export function follow(chatId, fn) {
  const r = runs.get(chatId);
  if (!r) return null;
  fn({ type: "snapshot", text: r.text, status: r.status });
  r.subs.add(fn);
  return () => r.subs.delete(fn);
}
export async function stop(chatId) {
  const r = runs.get(chatId);
  if (!r) return;
  r.ctl.abort();
  await r.done;
}
export const stopUser = (uid) => Promise.all([...runs].filter(([, r]) => r.uid === uid).map(([id]) => stop(id)));
export const stopAll = () => Promise.all([...runs.keys()].map(stop));
