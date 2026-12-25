/* خادم SMTP وهمي يحفظ الرسائل بدل إرسالها */
import net from "node:net";
export const inbox = [];
export const fakeMail = (state = {}) => net.createServer((s) => {
  let data = null, to = "", buf = "";
  s.on("error", () => {});
  s.write("220 test\r\n");
  s.on("data", (d) => {
    buf += d;
    let i;
    while ((i = buf.indexOf("\r\n")) >= 0) {
      const l = buf.slice(0, i);
      buf = buf.slice(i + 2);
      if (data !== null) {
        if (l === ".") { inbox.push({ to, raw: data }); state.log?.(to, codeIn(data)); data = null; s.write("250 ok\r\n"); } else data += l + "\n";
      } else if (/^EHLO/i.test(l)) s.write("250-test\r\n250 AUTH PLAIN LOGIN\r\n");
      else if (/^AUTH/i.test(l)) s.write("235 ok\r\n");
      else if (/^RCPT/i.test(l)) { to = /<(.+)>/.exec(l)[1]; s.write(state.down ? "550 no\r\n" : "250 ok\r\n"); }
      else if (/^DATA/i.test(l)) { data = ""; s.write("354 go\r\n"); }
      else if (/^QUIT/i.test(l)) s.end("221 bye\r\n");
      else s.write("250 ok\r\n");
    }
  });
});
/* الرمز من عنوان الرسالة (مرمّز RFC 2047 لأنه عربي) */
export function codeIn(raw) {
  const subject = /^Subject: ([\s\S]*?)\n(?=\S)/m.exec(raw)[1].replace(/\n\s+/g, " ").replace(/\?=\s+=\?/g, "?==?");
  const text = subject.replace(/=\?utf-8\?([bq])\?(.*?)\?=/gi, (_, k, t) => k.toLowerCase() === "b" ? Buffer.from(t, "base64").toString()
    : decodeURIComponent(t.replace(/_/g, " ").replace(/%/g, "%25").replace(/=([0-9A-F]{2})/gi, "%$1")));
  return /(\d{6})/.exec(text)[1];
}
