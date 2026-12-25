/* إرسال رموز الدخول بالإيميل عبر SMTP (Gmail افتراضيًا) */
import nodemailer from "nodemailer";
import { cfg } from "./config.js";

const m = cfg.mail;
export const hasMail = () => !!(m.user && m.pass);
const local = /^(127\.0\.0\.1|localhost)$/.test(m.host);
let box;
export async function sendCode(to, code) {
  box ||= nodemailer.createTransport({
    host: m.host, port: m.port, secure: m.port === 465, requireTLS: !local, ignoreTLS: local,
    auth: { user: m.user, pass: m.pass }, pool: true, maxConnections: 3, connectionTimeout: 10000, greetingTimeout: 10000, socketTimeout: 15000,
  });
  await box.sendMail({
    from: { name: "نديم", address: m.from }, to, subject: `رمز الدخول إلى نديم: ${code}`,
    text: `رمز الدخول: ${code}\n\nصالح 10 دقائق. إذا ما طلبته تجاهل هذه الرسالة، ولا تعطِ الرمز لأحد.`,
    html: `<div dir="rtl" style="font:16px/1.8 Tahoma,Arial,sans-serif;color:#231613;max-width:420px"><p>رمز الدخول إلى نديم:</p><p style="font-size:32px;font-weight:bold;letter-spacing:6px;color:#8c1a2b;margin:0" dir="ltr" align="right">${code}</p><p>صالح 10 دقائق. إذا ما طلبته تجاهل هذه الرسالة، ولا تعطِ الرمز لأحد.</p></div>`,
  });
}
