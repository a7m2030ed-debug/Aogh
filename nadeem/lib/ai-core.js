/* نواة المحادثة — مشتركة بين الخادم وتطبيق الأندرويد، بلا أي اعتماد على Node.
   نموذج Claude عبر المكتبة الرسمية.
   سجل المحادثة يُعاد إرساله نصًا فقط (بلا كتل التفكير)، فيبقى تعديل رسالة
   قديمة أو تشغيل البحث في منتصف المحادثة صالحًا دائمًا. */
import Anthropic from "@anthropic-ai/sdk";

/* دولار لكل مليون وحدة: إدخال، إخراج، قراءة مخزن، كتابة مخزن.
   Haiku 5.5 بخمسة أضعاف إذا تجاوز الطلب 100 ألف وحدة. */
const PRICES = [
  [/^claude-(fable|mythos)/, 10, 50, 1, 12.5],
  [/^claude-opus-5-[56]/, 4, 20, 0.2, 5],
  [/^claude-opus/, 5, 25, 0.5, 6.25],
  [/^claude-sonnet-5-[56]/, 2, 10, 0.1, 2.5],
  [/^claude-sonnet-5/, 2, 10, 0.2, 2.5],
  [/^claude-sonnet/, 3, 15, 0.3, 3.75],
  [/^claude-haiku-5-5/, 0.1, 0.5, 0.01, 0.125, 5],
  [/^claude-haiku/, 1, 5, 0.1, 1.25],
];
const SEARCH_USD = 0.01;

export function costOf(model, u) {
  // نموذج غير معروف يُحسب بأعلى سعر حتى لا يتجاوز أحد حدّه بلا علم
  const p = PRICES.find(([re]) => re.test(model)) || PRICES[0];
  const size = (u.input_tokens || 0) + (u.cache_read_input_tokens || 0) + (u.cache_creation_input_tokens || 0);
  const times = p[5] && size > 100_000 ? p[5] : 1;
  return (
    times * ((u.input_tokens || 0) * p[1] + (u.output_tokens || 0) * p[2] +
      (u.cache_read_input_tokens || 0) * p[3] + (u.cache_creation_input_tokens || 0) * p[4]) / 1e6 +
    (u.server_tool_use?.web_search_requests || 0) * SEARCH_USD
  );
}

function systemPrompt(user, timeZone) {
  const day = new Intl.DateTimeFormat("en-GB", { timeZone, dateStyle: "full" }).format(new Date());
  const base = `You are Nadeem (نديم), a warm, capable assistant in a private chat app. You run on Claude, a model made by Anthropic; say so plainly if someone asks what you are.

Reply in the language and dialect the person writes in. If they write in Gulf or Saudi Arabic, answer in natural, clear Arabic close to theirs. Answer first, then add only the detail that helps. Match length to the question: a short question gets a short answer. Use Markdown when structure helps (lists, tables, fenced code with a language name), and plain prose otherwise. If you are not sure of a fact, say so. When web search is available, use it for anything recent or likely to have changed; when it is not and the answer depends on recent facts, say that turning on web search in the message box would help.

Today is ${day} (${timeZone}).`;
  const about = `The person's name is ${user.name}.` + (user.about ? `\n\nThey asked you to keep this in mind in every chat:\n${user.about}` : "");
  return [{ type: "text", text: base }, { type: "text", text: about }];
}

/* read(f) يعيد base64 للصور وPDF، ونصًا للملفات النصية */
async function blocks(files, read) {
  return Promise.all(files.map(async (f) => {
    const data = await read(f);
    if (f.type.startsWith("image/"))
      return { type: "image", source: { type: "base64", media_type: f.type, data } };
    if (f.type === "application/pdf")
      return { type: "document", title: f.name, source: { type: "base64", media_type: f.type, data } };
    return { type: "document", title: f.name, source: { type: "text", media_type: "text/plain", data } };
  }));
}

const isLink = (u) => /^https?:\/\//.test(u || "");

/* يعيد {text, sources, state, usage[]} — ويستدعي onUsage حتى عند الإيقاف أو الخطأ */
export async function answer({ client, model: wanted, timeZone, read, history, user, search, deep, signal, maxTokens = 32000, onText, onStatus, onUsage }) {
  const messages = [];
  for (const m of history) {
    const content = [...(await blocks(m.files, read)), ...(m.text ? [{ type: "text", text: m.text }] : [])];
    messages.push({ role: m.role, content });
  }
  let text = "", container, context = 0;
  const cited = new Map(), found = new Map();

  for (let round = 0; round < 6; round++) {
    const stream = client.beta.messages.stream({
      model: wanted,
      max_tokens: maxTokens,
      system: systemPrompt(user, timeZone),
      messages,
      cache_control: { type: "ephemeral" },
      thinking: { type: "adaptive" },
      output_config: { effort: deep ? "high" : "low" },
      // إن رفض مرشّح السلامة طلبًا بالخطأ يُعاد تلقائيًا على نموذج بديل
      ...(!/haiku/.test(wanted) && { betas: ["server-side-fallback-2026-07-01"], fallbacks: "default" }), // غير مدعوم في Haiku
      ...(search && { tools: [{ type: "web_search_20260318", name: "web_search", max_uses: 5 }] }),
      ...(container && { container }),
    }, { signal });

    let msg, model = wanted, usage = null, wrote = 0;
    try {
      for await (const e of stream) {
        if (e.type === "message_start") {
          model = e.message.model || model;
          usage = { ...e.message.usage };
        } else if (e.type === "message_delta") {
          usage = { ...usage, ...Object.fromEntries(Object.entries(e.usage || {}).filter(([, v]) => v != null)) };
        } else if (e.type === "content_block_start") {
          if (e.content_block.type === "server_tool_use") onStatus("search");
          else if (e.content_block.type === "thinking") onStatus("think");
        } else if (e.type === "content_block_delta" && e.delta.type === "text_delta") {
          text += e.delta.text;
          wrote += e.delta.text.length;
          onText(e.delta.text);
        }
      }
      msg = await stream.finalMessage();
      usage = msg.usage;
      model = msg.model || model;
    } finally {
      // عند الإيقاف في المنتصف لا يصل عدّاد الإخراج النهائي، فنقدّره من طول النص
      if (usage) {
        if (!msg) usage.output_tokens = Math.max(usage.output_tokens || 0, Math.ceil(wrote / 2) + 200);
        onUsage(costOf(model, usage), usage);
      }
    }

    container = msg.container?.id || container;
    context = (usage.input_tokens || 0) + (usage.cache_read_input_tokens || 0) + (usage.cache_creation_input_tokens || 0);
    for (const b of msg.content) {
      if (b.type === "text")
        for (const c of b.citations || []) if (isLink(c.url)) cited.set(c.url, c.title || c.url);
      if (b.type === "web_search_tool_result" && Array.isArray(b.content))
        for (const r of b.content) if (isLink(r.url)) found.set(r.url, r.title || r.url);
    }
    if (msg.stop_reason === "pause_turn") {
      messages.push({ role: "assistant", content: msg.content });
      continue;
    }
    if (msg.stop_reason === "refusal") throw Object.assign(new Error("refused"), { code: "refused" });
    if (!text.trim()) throw Object.assign(new Error("empty"), { code: "empty" });
    const sources = [...(cited.size ? cited : found)].slice(0, 8).map(([url, title]) => ({ url, title }));
    return { text, sources, state: msg.stop_reason === "end_turn" ? "ok" : "cut", long: context > 150000 };
  }
  if (!text.trim()) throw Object.assign(new Error("empty"), { code: "empty" });
  return { text, sources: [...found].slice(0, 8).map(([url, title]) => ({ url, title })), state: "cut", long: false };
}

export function codeOf(e) {
  if (e.code === "refused" || e.code === "empty") return e.code;
  if (e instanceof Anthropic.APIConnectionError) return "network";
  if (e instanceof Anthropic.AuthenticationError || e instanceof Anthropic.PermissionDeniedError) return "key";
  if (e instanceof Anthropic.NotFoundError) return "model";
  if (e instanceof Anthropic.RateLimitError) return "busy";
  if (e instanceof Anthropic.APIError) return e.status === 402 ? "billing" : e.status === 413 || e.status === 400 ? "rejected" : "busy";
  return "server";
}
