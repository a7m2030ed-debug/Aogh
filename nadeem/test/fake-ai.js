/* خدمة وهمية تتكلم بروتوكول Messages المتدفق — للاختبار بلا مفتاح ولا تكلفة.
   سلوكها يتبع نص آخر رسالة. وللتجربة اليدوية: node test/fake-ai.js 4010 */
import http from "node:http";
import { pathToFileURL } from "node:url";

const wait = (ms) => new Promise((r) => setTimeout(r, ms));
export const seen = [];

export function fakeAi(opts = {}) {
  return http.createServer(async (req, res) => {
    let raw = "";
    for await (const c of req) raw += c;
    const body = JSON.parse(raw || "{}");
    seen.push({ body, headers: req.headers });
    const lastUser = body.messages.findLast((m) => m.role === "user");
    const ask = lastUser.content.filter((b) => b.type === "text").map((b) => b.text).join(" ");
    const resumed = body.messages.at(-1).role === "assistant";
    if (ask.includes("مفتاح خاطئ")) {
      res.writeHead(401, { "content-type": "application/json" });
      return res.end(JSON.stringify({ type: "error", error: { type: "authentication_error", message: "invalid x-api-key" } }));
    }
    res.writeHead(200, { "content-type": "text/event-stream", "request-id": "req_test" });
    const ev = (type, d) => res.write(`event: ${type}\ndata: ${JSON.stringify({ type, ...d })}\n\n`);
    const usage = { input_tokens: 1000, output_tokens: 1, cache_read_input_tokens: 0, cache_creation_input_tokens: 0 };
    ev("message_start", { message: { id: "msg_1", type: "message", role: "assistant", model: body.model, content: [], stop_reason: null, stop_sequence: null, usage } });
    let i = 0;
    const block = async (start, deltas) => {
      ev("content_block_start", { index: i, content_block: start });
      for (const d of deltas) { if (res.destroyed) return; ev("content_block_delta", { index: i, delta: d }); await wait(ask.includes("بطيء") ? 60 : opts.delay ?? 1); }
      ev("content_block_stop", { index: i++ });
    };
    const text = (t) => (t.match(/[\s\S]{1,7}/g) || []).map((x) => ({ type: "text_delta", text: x }));
    let stop = "end_turn", out = 500, searches = 0;
    await block({ type: "thinking", thinking: "", signature: "" }, [{ type: "signature_delta", signature: "sig" }]);
    if (ask.includes("توقف مؤقت") && !resumed) {
      await block({ type: "server_tool_use", id: "srvtoolu_1", name: "web_search", input: {} }, [{ type: "input_json_delta", partial_json: '{"query":"x"}' }]);
      stop = "pause_turn";
    } else if (ask.includes("مرفوض")) {
      await block({ type: "text", text: "" }, text("نص جزئي "));
      stop = "refusal";
    } else {
      if (body.tools) {
        searches = 1;
        await block({ type: "server_tool_use", id: "srvtoolu_2", name: "web_search", input: {} }, [{ type: "input_json_delta", partial_json: '{"query":"x"}' }]);
        await wait(opts.delay ? 900 : 0);
        ev("content_block_start", { index: i, content_block: { type: "web_search_tool_result", tool_use_id: "srvtoolu_2", content: [
          { type: "web_search_result", url: "https://example.com/a", title: "مصدر أول", encrypted_content: "e", page_age: null },
          { type: "web_search_result", url: "javascript:alert(1)", title: "سيئ", encrypted_content: "e", page_age: null }] } });
        ev("content_block_stop", { index: i++ });
      }
      const reply = opts.reply?.(ask) ?? (ask.includes("بطيء") ? "كلمة ".repeat(200) : `سمعتك: ${ask}`);
      await block({ type: "text", text: "" }, text(reply));
    }
    ev("message_delta", { delta: { stop_reason: stop, stop_sequence: null }, usage: { output_tokens: out, ...(searches && { server_tool_use: { web_search_requests: searches, web_fetch_requests: 0 } }) } });
    ev("message_stop", {});
    res.end();
  });
}
if (import.meta.url === pathToFileURL(process.argv[1]).href) fakeAi({ delay: 25 }).listen(+process.argv[2] || 4010, () => console.log("fake ai up"));
