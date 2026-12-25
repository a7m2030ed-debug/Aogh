"use strict";
/* نديم — الواجهة. بلا إطار عمل: دالة h لبناء العناصر، وحالة واحدة S. */
(() => {
const $ = (s, r = document) => r.querySelector(s);
const app = $("#app");
// في تطبيق الأندرويد يحل NadeemLocal محل الخادم: نفس الطلبات، والبيانات على الجهاز (android/local.js)
const L = window.NadeemLocal || null;
// تطبيق العملاء: نفس الواجهة من الخادم داخل غلاف أندرويد يعطيها الصوت والنسخ
const N = (!L && window.NadeemNative) || null;
let heard = null;
if (N) window.NadeemHost = { onSpeech: (t) => { heard?.(t); heard = null; } };
const H = L || (N && { copy: async (t) => N.copy(t), mic: () => new Promise((ok) => { heard = ok; N.listen(); }) });

function h(tag, props = {}, ...kids) {
  const e = document.createElement(tag);
  for (const [k, v] of Object.entries(props || {})) {
    if (v == null || v === false) continue;
    if (k.startsWith("on")) e.addEventListener(k.slice(2), v);
    else if (k === "class") e.className = v;
    else if (k in e && !["list", "form"].includes(k)) e[k] = v;
    else e.setAttribute(k, v === true ? "" : v);
  }
  e.append(...kids.flat(9).filter((x) => x != null && x !== false));
  return e;
}
const PATHS = {
  menu: "M4 7h16M4 12h16M4 17h10", plus: "M12 5v14M5 12h14", x: "M6 6l12 12M18 6L6 18", up: "M12 19V5M5 12l7-7 7 7", down: "M12 5v14M5 12l7 7 7-7",
  stop: "M7 7h10v10H7z", copy: "M9 9h11v11H9zM5 15H4V4h11v1", redo: "M20 11a8 8 0 1 0-2.300 6.300M20 4v7h-7", edit: "M4 20h4L19 9l-4-4L4 16zM13 7l4 4",
  dots: "M5 12h.01M12 12h.01M19 12h.01", web: "M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zM3 12h18M12 3c3 3 3 15 0 18M12 3c-3 3-3 15 0 18",
  deep: "M12 3a6 6 0 0 0-3.500 10.900V17h7v-3.100A6 6 0 0 0 12 3zM9.500 20.500h5", clip: "M20 11l-8.500 8.500a5 5 0 0 1-7-7L13 4a3.500 3.500 0 0 1 5 5l-8.500 8.500a1.800 1.800 0 0 1-2.600-2.600L14.500 7.500",
  flag: "M6 21V4h12l-3 4 3 4H6", mic: "M12 3a3 3 0 0 0-3 3v6a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3zM5 11a7 7 0 0 0 14 0M12 18v3", file: "M6 3h8l4 4v14H6zM14 3v4h4",
};
function ic(n) {
  const s = document.createElementNS("http://www.w3.org/2000/svg", "svg"), p = document.createElementNS(s.namespaceURI, "path");
  s.setAttribute("viewBox", "0 0 24 24");
  s.setAttribute("aria-hidden", "true");
  p.setAttribute("d", PATHS[n]);
  if (n === "dots") p.setAttribute("stroke-width", "3");
  s.append(p);
  return s;
}

/* ---- الذاكرة المحلية: تفضيلات ومسودات فقط ---- */
const mem = {
  get(k, d) { try { return JSON.parse(localStorage.getItem("nadeem." + k)) ?? d; } catch { return d; } },
  set(k, v) { try { v == null || v === "" ? localStorage.removeItem("nadeem." + k) : localStorage.setItem("nadeem." + k, JSON.stringify(v)); } catch { /* ممتلئة */ } },
};

const SAY = {
  offline: "ما فيه اتصال. تأكد من الإنترنت وحاول مرة ثانية.",
  server: "صار خطأ عندنا. حاول بعد لحظات.",
  wrong_login: "اسم المستخدم أو كلمة المرور غير صحيحة.",
  too_many: "محاولات كثيرة. انتظر ربع ساعة ثم حاول.",
  disabled: "حسابك موقوف. تواصل مع صاحب التطبيق.",
  name: "اكتب الاسم.",
  username: "اسم المستخدم: من 3 إلى 30 حرفًا إنجليزيًا أو رقمًا، بلا مسافات.",
  password: "كلمة المرور 8 أحرف على الأقل.",
  wrong_password: "كلمة المرور الحالية غير صحيحة.",
  taken: "اسم المستخدم مأخوذ. اختر غيره.",
  bad_invite: "الرابط منتهي أو مستخدم. اطلب رابطًا جديدًا.",
  setup_code: "رمز الإعداد غير صحيح. تجده في سجل الخادم.",
  limit: "وصلت حدك لهذا الشهر. يتجدد أول الشهر، أو اطلب من صاحب التطبيق رفعه.",
  total_limit: "التطبيق وصل حد الصرف لهذا الشهر.",
  two_running: "عندك ردّان جاريان. انتظر واحدًا يخلص.",
  running: "الرد السابق ما خلص بعد.",
  too_long: "الرسالة طويلة جدًا. قسمها أو أرفقها ملفًا.",
  too_big: "الملف كبير. الحد 15 ميجابايت، وللملفات النصية 1 ميجابايت.",
  chat_files: "مرفقات هذه المحادثة وصلت 20 ميجابايت. ابدأ محادثة جديدة للملف.",
  store_full: "مساحة ملفاتك امتلأت. احذف محادثات قديمة فيها مرفقات.",
  file_type: "النوع غير مدعوم. أرسل صورة أو PDF أو ملفًا نصيًا. ملفات Word احفظها PDF أولًا.",
  empty_file: "الملف فارغ.",
  no_chat: "المحادثة غير موجودة.",
  limit_value: "اكتب الحد رقمًا بالدولار.",
  key: "التطبيق ما ارتبط بالذكاء الاصطناعي بعد. يحتاج صاحبه يضيف مفتاح API صحيحًا.",
  billing: "رصيد خدمة الذكاء الاصطناعي انتهى. يحتاج صاحب التطبيق يشحنه.",
  model: "النموذج المحدد في الإعدادات غير متاح لهذا الحساب.",
  busy: "الخدمة مزدحمة الآن. حاول بعد دقيقة.",
  network: "تعذر الوصول لخدمة الذكاء الاصطناعي. حاول بعد لحظات.",
  rejected: "ما انقبل الطلب. قد تكون المحادثة طويلة جدًا أو الملف تالفًا. جرّب محادثة جديدة.",
  refused: "ما أقدر أساعد في هذا الطلب. عدّل رسالتك وحاول.",
  empty: "ما وصل رد. حاول مرة ثانية.",
  email: "اكتب الإيميل كامل، مثل name@gmail.com.",
  code_bad: "الرمز غير صحيح. تأكد من آخر رسالة وصلتك.",
  code_old: "الرمز انتهى. اطلب رمزًا جديدًا.",
  code_wait: "أرسلنا لك رمزًا قبل قليل. انتظر دقيقة قبل ما تطلب غيره.",
  code_many: "طلبت رموزًا كثيرة. حاول بعد ساعة.",
  agree: "لازم توافق عشان تكمّل.",
  mail: "ما قدرنا نرسل الرمز الآن. حاول بعد شوي.",
  closed: "التسجيل مقفل حاليًا.",
  daily: "خلصت رسائلك المجانية اليوم. تتجدد بعد منتصف الليل.",
  long_chat: "المحادثة وصلت أقصى طول. ابدأ محادثة جديدة.",
  extras: "الملفات غير متاحة في النسخة المجانية.",
  paused: "نديم متوقف مؤقتًا. حاول في وقت ثاني.",
};
Object.assign(SAY, L?.say);
const OWNER_ONLY = ["key", "billing", "model", "limit", "total_limit"]; // أعطال تخص المالك، لا يفهمها العميل
const say = (code) => (S.me?.free && OWNER_ONLY.includes(code) ? SAY.paused : SAY[code] || SAY.server);

async function api(method, path, body, headers) {
  if (L) return L.api(method, path, body, headers);
  let r;
  try {
    r = await fetch("/api/" + path, {
      method,
      headers: { ...(method !== "GET" && { "x-nadeem": "1" }), ...(body && !headers && { "content-type": "application/json" }), ...headers },
      body: body && !headers ? JSON.stringify(body) : body,
    });
  } catch { throw { code: "offline" }; }
  const d = await r.json().catch(() => ({ error: "server" }));
  if (r.ok) return d;
  if (r.status === 401 && d.error === "login" && S.me) { S.me = null; leave(); auth(d.open ? "email" : "login"); }
  throw { code: d.error, ...d };
}

let toastT;
function toast(t) {
  const e = $("#toast");
  e.textContent = t;
  e.classList.add("on");
  clearTimeout(toastT);
  toastT = setTimeout(() => e.classList.remove("on"), 3500);
}
async function copy(t) {
  try { await (H ? H.copy(t) : navigator.clipboard.writeText(t)); toast("انتسخ"); } catch { toast("ما قدرت أنسخ. حدّد النص وانسخه."); }
}

/* ---- نوافذ ---- */
function sheet(title, ...body) {
  const d = h("dialog", { "aria-label": title, onclose: () => d.remove(), onclick: (e) => e.target === d && d.close() },
    h("div", { class: "top" }, h("h2", {}, title), h("button", { class: "icon", type: "button", "aria-label": "إغلاق", onclick: () => d.close() }, ic("x"))),
    h("div", { class: "in" }, body));
  document.body.append(d);
  d.showModal();
  return d;
}
function confirmBox(title, text, yes, fn) {
  const err = h("p", { class: "err", role: "alert" });
  const d = sheet(title, h("p", {}, text), err, h("div", { class: "foot" },
    h("button", { class: "btn", onclick: async (e) => {
      e.target.disabled = true;
      try { await fn(); d.close(); } catch (x) { err.textContent = say(x.code); e.target.disabled = false; }
    } }, yes),
    h("button", { class: "btn soft", onclick: () => d.close() }, "إلغاء")));
  d.querySelector("p").style.margin = 0;
}
const field = (label, props, hint) => h("label", { class: "field" }, label, h(props.rows ? "textarea" : "input", props), hint && h("small", {}, hint));
function onSubmit(err, fn) {
  return async (e) => {
    e.preventDefault();
    const b = e.target.querySelector("[type=submit]");
    err.textContent = "";
    b.disabled = true;
    try { await fn(Object.fromEntries(new FormData(e.target))); } catch (x) { err.textContent = say(x.code); if (!x.code) console.error(x); }
    b.disabled = false;
  };
}

/* ================= الدخول ================= */
const keyField = () => field("مفتاح Claude (اختياري)", { name: "key", type: "password", dir: "ltr", autocomplete: "off", placeholder: S.me?.ready ? "محفوظ. اكتب مفتاحًا جديدًا لتغييره" : "sk-ant-…", autocapitalize: "none", spellcheck: false },
  "بدونه تجرّب التطبيق بردود تجريبية. تحصل عليه من platform.claude.com، ويُحفظ مشفرًا على جوالك.");
const latin = { autocapitalize: "none", spellcheck: false, dir: "ltr" };
const inviteToken = () => /^#join=([\w-]+)$/.exec(location.hash)?.[1];

/* دخول العملاء: إيميل، ثم رمز، ثم الاسم والموافقة لمن يسجل أول مرة */
function emailAuth() {
  const err = h("p", { class: "err", role: "alert" }), form = h("form", {});
  let email = "", code = "", timer;
  const legal = () => h("a", { href: "/privacy", target: N ? null : "_blank" }, "سياسة الخصوصية");
  const enter = (me) => { S.me = me; history.replaceState(null, "", "/"); shell(); };
  const step = (title, text, submit, ...body) => {
    clearInterval(timer);
    err.textContent = "";
    const f = h("form", { onsubmit: onSubmit(err, submit) }, h("h1", {}, title), h("p", {}, text), body);
    $(".auth form", app).replaceWith(f);
    f.querySelector("input")?.focus({ preventScroll: true });
  };
  const askMail = () => step("نديم", "اسأل واكتب وترجم وافهم أي موضوع. مجانًا.", async (v) => { email = v.email.trim(); await api("POST", "email/start", { email }); askCode(); },
    field("إيميلك", { name: "email", type: "email", required: true, autocomplete: "email", inputMode: "email", placeholder: "name@gmail.com", value: email, ...latin }, "نرسل لك رمز دخول. ما تحتاج كلمة مرور."),
    err, h("button", { class: "btn", type: "submit" }, "أرسل الرمز"),
    h("p", { class: "hint" }, legal(), " · ", h("button", { type: "button", class: "link", onclick: () => auth("login") }, "عندي اسم مستخدم")));
  const askCode = () => {
    const again = h("button", { type: "button", class: "link", disabled: true, onclick: async () => {
      again.disabled = true;
      try { await api("POST", "email/start", { email }); toast("أرسلنا رمزًا جديدًا"); err.textContent = ""; count(); } catch (e) { err.textContent = say(e.code); again.disabled = false; }
    } });
    const count = () => {
      let s = 60;
      clearInterval(timer);
      const tick = () => { again.disabled = s > 0; again.textContent = s > 0 ? `إرسال رمز جديد بعد ${s} ثانية` : "أرسل رمزًا جديدًا"; if (s-- <= 0) clearInterval(timer); };
      tick();
      timer = setInterval(tick, 1000);
    };
    step("اكتب الرمز", ["أرسلنا رمزًا من 6 أرقام إلى ", h("bdi", {}, email), ". إذا ما لقيته شف الرسائل غير المرغوبة."], async (v) => {
      // أرقام عربية من بعض لوحات المفاتيح
      code = v.code.replace(/[٠-٩]/g, (d) => d.charCodeAt(0) - 0x660).replace(/\D/g, "");
      const r = await api("POST", "email/verify", { email, code });
      r.fresh ? askName() : enter(r);
    },
      field("الرمز", { name: "code", required: true, autocomplete: "one-time-code", inputMode: "numeric", maxLength: 12, class: "code", dir: "ltr" }),
      err, h("button", { class: "btn", type: "submit" }, "متابعة"),
      h("p", { class: "hint" }, again, " · ", h("button", { type: "button", class: "link", onclick: askMail }, "تغيير الإيميل")));
    count();
  };
  const askName = () => step("أهلًا بك", "باقي خطوة وحدة وتبدأ.", async (v) => enter(await api("POST", "email/verify", { email, code, name: v.name, agree: v.agree === "on" })),
    field("وش نناديك؟", { name: "name", required: true, autocomplete: "given-name", maxLength: 40 }),
    h("div", { class: "consent" }, h("b", {}, "وين تروح رسائلك؟"),
      h("p", {}, "الردود يكتبها ذكاء اصطناعي من شركة خارجية اسمها Anthropic. نرسل لها اسمك ونص محادثاتك عشان ترد عليك، وما نرسل لها إيميلك.")),
    h("label", { class: "check" }, h("input", { type: "checkbox", name: "agree", required: true }), h("span", {}, "عمري 18 سنة أو أكثر، وأوافق على إرسال رسائلي إلى Anthropic وعلى ", legal(), ".")),
    err, h("button", { class: "btn", type: "submit" }, "ابدأ"));
  document.title = "نديم";
  app.replaceChildren(h("div", { class: "auth" }, form, h("div", { class: "sadu", role: "img", "aria-label": "نقشة سدو" })));
  askMail();
}

async function auth(mode) {
  if (mode === "email" && !inviteToken()) return emailAuth();
  if (mode === "email") mode = "login";
  let inv = null, bad = null;
  const tk = inviteToken();
  if (tk) {
    try { inv = await api("POST", "invite", { token: tk }); mode = inv.kind; } catch (e) { bad = e.code; }
  }
  document.title = "نديم";
  const T = {
    login: ["نديم", "سجّل دخولك وكمّل سوالفك.", "دخول", "login"],
    setup: ["أهلًا بك", "أنشئ حساب المالك. منه تدعو الناس وتحدد استخدامهم.", "إنشاء الحساب", "setup"],
    join: ["أهلًا " + (inv?.label || "بك"), "وصلتك دعوة لتطبيق نديم. أنشئ حسابك وابدأ.", "إنشاء الحساب", "join"],
    reset: ["كلمة مرور جديدة", "اختر كلمة مرور جديدة لحساب " + (inv?.username || "") + ".", "حفظ ودخول", "join"],
    local: ["نديم", "كل محادثاتك تنحفظ على جوالك فقط.", "ابدأ", "local"],
  }[mode];
  const err = h("p", { class: "err", role: "alert" }, bad ? say(bad) : "");
  const fresh = mode !== "login";
  app.replaceChildren(h("div", { class: "auth" },
    h("form", { onsubmit: onSubmit(err, async (v) => {
      S.me = await api("POST", T[3], { ...v, token: tk });
      history.replaceState(null, "", "/");
      shell();
    }) },
      h("h1", {}, T[0]), h("p", {}, T[1]),
      mode === "setup" && field("رمز الإعداد", { name: "code", required: true, autocomplete: "off", ...latin }, "مكتوب في سجل الخادم عند أول تشغيل، أو ما وضعته في SETUP_CODE."),
      (mode === "setup" || mode === "join" || mode === "local") && field("اسمك", { name: "name", required: true, autocomplete: "name", maxLength: 40, value: inv?.label || "" }),
      mode === "local" && keyField(),
      mode !== "reset" && mode !== "local" && field("اسم المستخدم", { name: "username", required: true, autocomplete: "username", ...latin }, fresh && "حروف إنجليزية أو أرقام، مثل ahmad99"),
      mode !== "local" && field("كلمة المرور", { name: "password", type: "password", required: true, autocomplete: fresh ? "new-password" : "current-password", ...latin }, fresh && "8 أحرف على الأقل"),
      err, h("button", { class: "btn", type: "submit" }, T[2]),
      mode === "join" && h("p", { class: "hint" }, "ردود نديم يكتبها ذكاء اصطناعي من شركة Anthropic، وتصلها رسائلك واسمك. بإنشاء الحساب توافق على ", h("a", { href: "/privacy", target: N ? null : "_blank" }, "سياسة الخصوصية"), "."),
      mode === "login" && h("p", { class: "hint" }, "نسيت كلمة المرور؟ اطلب من صاحب التطبيق رابطًا جديدًا.")),
    h("div", { class: "sadu", role: "img", "aria-label": "نقشة سدو" })));
}

/* ================= الحالة ================= */
const S = {
  me: null, chats: [], q: "", id: null, title: "", msgs: [], live: null, fail: null, long: false, loading: false,
  files: [], edit: null, search: mem.get("search", false), deep: mem.get("deep", false),
};
let es = null, U = {}, seq = 0;

function leave() { es?.close(); es = null; seq++; }

/* ================= الهيكل ================= */
function shell() {
  const close = () => box.classList.remove("open");
  U = {};
  U.list = h("nav", { "aria-label": "المحادثات" });
  U.me = h("button", { class: "me", onclick: () => { close(); settings(); } });
  U.title = h("h1", {});
  U.more = h("button", { class: "icon", "aria-label": "خيارات المحادثة", onclick: () => chatMenu({ id: S.id, title: S.title }) }, ic("dots"));
  U.scroll = h("div", { class: "scroll", onscroll: watchBottom });
  U.down = h("button", { class: "down", hidden: true, "aria-label": "انزل لآخر المحادثة", onclick: () => toBottom(true) }, ic("down"));
  U.pend = h("div", { class: "pend", hidden: true });
  U.editing = h("div", { class: "editing", hidden: true }, "تعدّل رسالة سابقة. ما بعدها بينحذف.", h("button", { type: "button", onclick: endEdit }, "إلغاء"));
  U.text = h("textarea", {
    id: "draft", rows: 1, dir: "auto", placeholder: "اكتب رسالتك", "aria-label": "رسالتك", enterKeyHint: matchMedia("(pointer:coarse)").matches ? "enter" : "send",
    oninput: () => { grow(); if (!S.edit) mem.set("draft." + (S.id || "new"), U.text.value); syncGo(); },
    onkeydown: (e) => {
      if (e.key === "Enter" && !e.shiftKey && !e.isComposing && !matchMedia("(pointer:coarse)").matches) { e.preventDefault(); submit(); }
      if (e.key === "Escape" && S.edit) endEdit();
    },
    onpaste: (e) => { const f = [...e.clipboardData.files]; if (f.length) { e.preventDefault(); addFiles(f); } },
  });
  U.pick = h("input", { type: "file", multiple: true, hidden: true, accept: "image/*,.pdf,.txt,.md,.csv,.json,.html,.css,.js,.py,.xml,.log,text/*", onchange: () => { addFiles([...U.pick.files]); U.pick.value = ""; } });
  const tog = (k, icon, label, tip) => h("button", { type: "button", class: "tog", title: tip, "aria-pressed": String(S[k]), onclick: (e) => {
    S[k] = !S[k];
    mem.set(k, S[k]);
    e.currentTarget.setAttribute("aria-pressed", String(S[k]));
  } }, ic(icon), h("span", {}, label));
  const X = L || S.me.extras; // البحث والملفات والتعمّق
  U.go = h("button", { type: "submit", class: "go" });
  U.mic = mic();
  const dock = h("form", { class: "dock col", onsubmit: (e) => { e.preventDefault(); S.live ? stop() : submit(); } },
    h("div", { class: "box" }, U.editing, U.pend, U.text,
      h("div", { class: "bar" },
        X && h("button", { type: "button", class: "icon", "aria-label": "إرفاق صورة أو ملف", title: "إرفاق صورة أو ملف", onclick: () => U.pick.click() }, ic("clip")), U.pick,
        X && tog("search", "web", "بحث", "يبحث في الويب قبل الرد"), X && tog("deep", "deep", "تعمّق", "يفكر أطول للأسئلة الصعبة"),
        h("span", { class: "gap" }), U.mic, U.go)));
  U.warn = h("div", { class: "warn", hidden: true });
  const main = h("main", {
    ondragover: (e) => { if (e.dataTransfer.types.includes("Files")) { e.preventDefault(); main.classList.add("drop"); } },
    ondragleave: (e) => { if (!main.contains(e.relatedTarget)) main.classList.remove("drop"); },
    ondrop: (e) => { e.preventDefault(); main.classList.remove("drop"); addFiles([...e.dataTransfer.files]); },
  },
    h("header", {}, h("button", { class: "icon menu", "aria-label": "المحادثات", onclick: () => box.classList.add("open") }, ic("menu")), U.title, U.more,
      h("button", { class: "icon menu", "aria-label": "محادثة جديدة", onclick: () => go(null) }, ic("plus"))),
    U.warn, U.scroll, U.down, dock);
  let t;
  const box = h("div", { class: "shell" },
    h("aside", { onclick: (e) => e.target.closest("a") && close() },
      h("div", { class: "brand" }, h("h2", {}, "نديم"), h("button", { class: "icon close", "aria-label": "إغلاق القائمة", onclick: close }, ic("x"))),
      h("button", { class: "new", onclick: () => { close(); go(null); } }, ic("plus"), "محادثة جديدة"),
      h("input", { id: "find", type: "search", placeholder: "ابحث في محادثاتك", "aria-label": "ابحث في محادثاتك", value: S.q, oninput: (e) => { clearTimeout(t); S.q = e.target.value; t = setTimeout(loadChats, 250); } }),
      U.list, U.me),
    h("div", { class: "shade", onclick: close }), main);
  app.replaceChildren(box);
  drawMe();
  loadChats();
  route();
}

function drawMe() {
  if (S.me.free) {
    U.me.replaceChildren(h("i", {}, [...S.me.name][0]), h("span", {}, h("b", {}, S.me.name), h("small", {}, `باقي ${S.me.left} من ${S.me.daily} رسالة اليوم`)));
    U.warn.hidden = S.me.ready && S.me.left > 3;
    U.warn.textContent = !S.me.ready ? SAY.paused : S.me.left ? `باقي لك ${S.me.left === 1 ? "رسالة وحدة" : S.me.left === 2 ? "رسالتين" : S.me.left + " رسائل"} اليوم.` : SAY.daily;
    return;
  }
  const left = Math.max(0, S.me.limit - S.me.spent), pct = S.me.limit ? Math.round((left / S.me.limit) * 100) : 0;
  U.me.replaceChildren(h("i", {}, [...S.me.name][0]), h("span", {}, h("b", {}, S.me.name), h("small", {}, `باقي ${pct}٪ من استخدام الشهر`)));
  U.warn.hidden = S.me.ready;
  if (L) return U.warn.replaceChildren("وضع التجربة: الردود مو حقيقية. ", h("button", { type: "button", onclick: settings }, "أضف مفتاحك"));
  U.warn.textContent = S.me.role === "owner" ? "باقي خطوة: أضف ANTHROPIC_API_KEY في إعدادات الخادم وأعد تشغيله عشان يرد نديم." : say("key");
}
const refreshMe = () => api("GET", "me").then((m) => { S.me = m; drawMe(); }, () => {});

async function loadChats() {
  const q = S.q;
  try {
    const list = await api("GET", "chats" + (q.trim() ? "?q=" + encodeURIComponent(q) : ""));
    if (q !== S.q) return;
    S.chats = list;
    drawChats();
  } catch (e) { if (S.me && !S.chats.length) U.list.replaceChildren(h("p", {}, say(e.code))); }
}
function drawChats() {
  const day = new Date().setHours(0, 0, 0, 0);
  const group = (t) => (t >= day ? "اليوم" : t >= day - 864e5 ? "أمس" : t >= day - 6 * 864e5 ? "آخر أسبوع" : "أقدم");
  let g, out = [];
  for (const c of S.chats) {
    if (group(c.updated) !== g) out.push(h("h3", {}, (g = group(c.updated))));
    out.push(h("div", { class: "row" + (c.id === S.id ? " on" : "") },
      h("a", { href: "#c=" + c.id, dir: "auto", title: c.title, "aria-current": c.id === S.id ? "page" : null }, c.title),
      h("button", { "aria-label": "خيارات " + c.title, onclick: () => chatMenu(c) }, ic("dots"))));
  }
  if (!out.length) out = [h("p", {}, S.q.trim() ? "ما لقيت شي بهذا البحث." : "محادثاتك بتظهر هنا.")];
  U.list.replaceChildren(...out);
}
function chatMenu(c) {
  const err = h("p", { class: "err", role: "alert" });
  const d = sheet("خيارات المحادثة",
    h("form", { class: "inv", onsubmit: onSubmit(err, async (v) => {
      await api("PATCH", "chats/" + c.id, v);
      if (c.id === S.id) { S.title = v.title.trim(); drawHead(); }
      loadChats();
      d.close();
    }) }, field("العنوان", { name: "title", value: c.title, maxLength: 100, required: true, dir: "auto" }), h("button", { class: "btn", type: "submit" }, "حفظ")),
    err,
    h("div", { class: "foot" },
      h("button", { class: "btn soft small", onclick: async () => {
        try {
          const x = await api("GET", "chats/" + c.id);
          copy(x.messages.map((m) => (m.role === "user" ? "**أنا:** " : "**نديم:** ") + m.text).join("\n\n"));
        } catch (e) { err.textContent = say(e.code); }
      } }, "نسخ المحادثة كاملة"),
      h("button", { class: "btn soft small", onclick: () => {
        d.close();
        confirmBox("حذف المحادثة", `«${c.title}» بتنحذف نهائيًا مع مرفقاتها.`, "حذف", async () => {
          await api("DELETE", "chats/" + c.id);
          mem.set("draft." + c.id, null);
          if (c.id === S.id) go(null);
          loadChats();
        });
      } }, "حذف المحادثة")));
}

/* ================= التنقل ================= */
const hashId = () => /^#c=([\w-]+)$/.exec(location.hash)?.[1] || null;
function go(id) {
  const to = id ? "#c=" + id : "/";
  if (id !== hashId()) history.pushState(null, "", to);
  route();
}
window.addEventListener("popstate", () => S.me && route());
window.addEventListener("hashchange", () => (inviteToken() ? (leave(), auth("login")) : S.me && hashId() !== S.id && route()));

async function route() {
  if (inviteToken()) return auth("login");
  const id = hashId();
  leave();
  Object.assign(S, { id, title: "", msgs: [], live: null, fail: null, long: false, files: [], edit: null, loading: !!id });
  U.editing.hidden = true;
  U.text.value = mem.get("draft." + (id || "new"), "");
  grow();
  drawPend();
  draw();
  drawChats();
  if (id) await loadChat();
  if (matchMedia("(hover:hover)").matches) U.text.focus();
}
async function loadChat() {
  const n = seq, id = S.id;
  try {
    const c = await api("GET", "chats/" + id);
    if (n !== seq) return;
    Object.assign(S, { title: c.title, msgs: c.messages, loading: false, live: c.running ? { text: "", status: "think" } : null });
    draw();
    toBottom(true);
    if (c.running) follow();
  } catch (e) {
    if (n !== seq || !S.me) return;
    S.loading = false;
    if (e.code === "no_chat") { toast(say("no_chat")); return go(null); }
    S.fail = { code: e.code, load: true };
    draw();
  }
}

/* الالتحاق بالرد الجاري. المتصفح يعيد الاتصال وحده، وأول حدث بعد العودة هو النص كاملًا. */
function follow() {
  es?.close();
  const n = seq, src = (es = L ? L.follow(S.id) : new EventSource(`/api/chats/${S.id}/stream`));
  src.onmessage = (m) => {
    if (n !== seq) return src.close();
    const e = JSON.parse(m.data);
    if (e.type === "snapshot") S.live = { text: e.text, status: e.status };
    else if (e.type === "text") { S.live.text += e.delta; S.live.status = "write"; }
    else if (e.type === "status") S.live.status = e.status;
    else {
      src.close();
      S.live = null;
      refreshMe();
      loadChats();
      if (e.type === "idle") return loadChat(); // خلص الرد ونحن غير متصلين
      if (e.message) S.msgs.push(e.message);
      S.long = !!e.long;
      S.fail = e.type === "error" ? { code: e.code } : null;
      return draw();
    }
    drawLive();
  };
  src.onerror = () => { if (src.readyState === 2 && n === seq) { S.live = null; loadChat(); } };
}
document.addEventListener("visibilitychange", () => {
  // جوالات كثيرة تجمّد الاتصال في الخلفية: نلتحق من جديد عند العودة
  if (!document.hidden && S.me && S.id && S.live) follow();
});

/* ================= الرسم ================= */
function md(text) {
  if (!window.marked || !window.DOMPurify) return h("div", { class: "md", style: null }, text);
  const box = h("div", { class: "md" });
  box.innerHTML = DOMPurify.sanitize(marked.parse(text, { gfm: true, breaks: true }), {
    FORBID_TAGS: ["style", "img", "svg", "math", "form", "input", "button", "textarea", "select", "video", "audio", "iframe"],
    ALLOWED_ATTR: ["href", "class", "start", "align", "colspan", "rowspan"],
  });
  for (const e of box.querySelectorAll("[class]")) if (!(e.tagName === "CODE" && /^language-[\w+#-]+$/.test(e.className))) e.removeAttribute("class");
  // الاتجاه من أول حرف في كل فقرة أو قائمة أو جدول. لا يوضع على ما بداخلها لأن auto يتجاهل نص الأبناء ذوي الاتجاه
  for (const e of box.querySelectorAll("p,h1,h2,h3,h4,h5,h6,ul,ol,blockquote,table"))
    if (/^[UO]L$/.test(e.tagName) || !e.parentElement.closest("li,blockquote")) e.dir = "auto";
  for (const a of box.querySelectorAll("a")) {
    if (!/^https?:/.test(a.href)) a.removeAttribute("href");
    a.target = "_blank";
    a.rel = "noopener noreferrer";
  }
  for (const t of box.querySelectorAll("table")) { const w = h("div", { class: "tbl" }); t.replaceWith(w); w.append(t); }
  for (const p of box.querySelectorAll("pre")) {
    const code = p.textContent, lang = p.querySelector("code")?.className.replace("language-", "") || "";
    const w = h("div", { class: "pre" }, h("div", {}, h("span", {}, lang), h("button", { type: "button", onclick: () => copy(code.replace(/\n$/, "")) }, "نسخ")));
    p.replaceWith(w);
    w.append(p);
  }
  return box;
}
let hl;
function paintCode(root) {
  const codes = [...root.querySelectorAll("pre code[class^=language-]")];
  if (!codes.length) return;
  hl ||= new Promise((ok) => document.head.append(h("script", { src: "/vendor/highlight.js", onload: ok, onerror: () => { hl = null; } })));
  hl.then(() => codes.forEach((c) => { const l = c.className.slice(9); if (window.hljs?.getLanguage(l)) c.innerHTML = hljs.highlight(c.textContent, { language: l }).value; }));
}

const act = (icon, label, fn) => h("button", { type: "button", "aria-label": label, title: label, onclick: fn }, ic(icon));
function attach(f) {
  if (L) {
    if (!f.type.startsWith("image/")) return h("span", { class: "chip" }, ic("file"), h("span", { dir: "auto" }, f.name));
    const img = h("img", { alt: f.name, onload: () => near && toBottom() });
    L.fileUrl(f.id).then((u) => { if (u) img.src = u; });
    return img;
  }
  if (f.type.startsWith("image/")) return h("a", { href: "/api/files/" + f.id, target: "_blank" }, h("img", { src: "/api/files/" + f.id, alt: f.name, onload: () => near && toBottom() }));
  return h("a", { class: "chip", href: "/api/files/" + f.id, target: "_blank" }, ic("file"), h("span", { dir: "auto" }, f.name));
}
const NOTE = { stopped: "أوقفت الرد هنا.", cut: "الرد انقطع قبل ما يكتمل. اكتب «كمّل»." };

function message(m, last) {
  if (m.role === "user")
    return h("article", { class: "msg user", "aria-label": "رسالتك" }, m.files.length > 0 && h("div", { class: "att" }, m.files.map(attach)),
      h("div", { class: "body", dir: "auto" }, m.text),
      h("div", { class: "acts" }, m.text && act("copy", "نسخ", () => copy(m.text)), !S.live && act("edit", "تعديل", () => startEdit(m))));
  const body = md(m.text);
  paintCode(body);
  return h("article", { class: "msg bot", "aria-label": "رد نديم" }, body,
    NOTE[m.state] && h("p", { class: "note" }, NOTE[m.state]),
    m.sources.length > 0 && h("div", { class: "src", "aria-label": "المصادر" }, m.sources.map((s) => h("a", { href: s.url, target: "_blank", rel: "noopener noreferrer", dir: "auto", title: s.title }, s.title))),
    h("div", { class: "acts" }, act("copy", "نسخ", () => copy(m.text)), last && !S.live && act("redo", "رد جديد", regenerate), !L && m.id > 0 && act("flag", "إبلاغ عن الرد", () => report(m))));
}

function report(m) {
  const err = h("p", { class: "err", role: "alert" });
  const d = sheet("إبلاغ عن الرد", h("form", { class: "in", onsubmit: onSubmit(err, async (v) => { await api("POST", "report", { message: m.id, reason: v.reason }); d.close(); toast("وصل بلاغك، شكرًا لك"); }) },
    field("وش المشكلة؟", { name: "reason", rows: 3, required: true, maxLength: 500, placeholder: "مثال: كلام مسيء أو معلومة خطيرة" }, "يوصلنا نص هذا الرد فقط مع بلاغك، بدون بقية المحادثة."),
    err, h("button", { class: "btn", type: "submit" }, "إرسال البلاغ")));
  d.querySelector("form.in").style.padding = "0";
}

const STARTS = [
  ["اكتب لي رسالة", "اكتب لي رسالة رسمية قصيرة إلى … بخصوص …"],
  ["اشرح لي موضوع", "اشرح لي ببساطة وبمثال: "],
  ["لخّص ملف", null],
  ["أعطني أفكار", "أعطني 5 أفكار عملية لـ"],
  ["ترجم نص", "ترجم هذا النص إلى الإنجليزية ترجمة طبيعية:\n\n"],
];
function hello() {
  return h("div", { class: "hello" }, h("div", { class: "sadu" }),
    h("div", { class: "col" }, h("h1", {}, `وش في بالك يا ${S.me.name.split(" ")[0]}؟`),
      h("div", { class: "starts" }, STARTS.filter(([, t]) => t !== null || L || S.me.extras).map(([label, text]) => h("button", { type: "button", onclick: () => {
        if (text === null) { U.text.value = "لخّص هذا الملف في نقاط واضحة."; U.pick.click(); } else U.text.value = text;
        U.text.dispatchEvent(new Event("input"));
        U.text.focus();
      } }, label)))));
}

function drawHead() {
  U.title.textContent = S.id ? S.title : "";
  U.title.dir = "auto";
  U.more.hidden = !S.id;
  document.title = S.title ? S.title + " — نديم" : "نديم";
}
function draw() {
  drawHead();
  syncGo();
  if (!S.id && !S.msgs.length && !S.live) { U.scroll.replaceChildren(hello()); U.live = null; return watchBottom(); }
  const col = h("div", { class: "col" });
  if (S.loading) col.append(h("div", { class: "msg wait" }, h("i", {}), "أفتح المحادثة…"));
  S.msgs.forEach((m, i) => col.append(message(m, i === S.msgs.length - 1)));
  U.live = null;
  if (S.live) { U.live = h("article", { class: "msg bot", "aria-live": "off" }); col.append(U.live); }
  else if (S.fail || S.msgs.at(-1)?.role === "user") {
    const f = S.fail || { code: "empty" };
    col.append(h("div", { class: "msg fail", role: "alert" }, h("p", {}, say(f.code)),
      f.code !== "refused" && h("button", { class: "btn small", type: "button", onclick: () => (f.load ? route() : regenerate()) }, "حاول مرة ثانية")));
  }
  if (S.long) col.append(h("p", { class: "note" }, "المحادثة صارت طويلة، وكل رد فيها يستهلك أكثر من حدك. محادثة جديدة أوفر."));
  const y = U.scroll.scrollTop, stick = near;
  U.scroll.replaceChildren(col);
  if (S.live) drawLive(true);
  if (stick) toBottom(); else U.scroll.scrollTop = y;
  watchBottom();
}
let frame = 0;
function drawLive(now) {
  if (!now) { frame ||= requestAnimationFrame(() => { frame = 0; if (S.live) drawLive(true); }); return; }
  if (!U.live) return draw();
  const { text, status } = S.live;
  const wait = status !== "write" || !text ? h("div", { class: "wait" }, h("i", {}), status === "search" ? "أبحث في الويب…" : "أفكر…") : null;
  U.live.replaceChildren(...[text && md(text), wait].filter(Boolean));
  if (near) toBottom();
}

let near = true;
function watchBottom() {
  const s = U.scroll;
  near = s.scrollHeight - s.scrollTop - s.clientHeight < 90;
  U.down.hidden = near || (!S.id && !S.msgs.length);
}
function toBottom(force) { if (force) near = true; U.scroll.scrollTop = U.scroll.scrollHeight; }

/* ================= الكتابة والإرسال ================= */
function grow() { const t = U.text; t.style.height = "auto"; t.style.height = t.scrollHeight + "px"; }
function syncGo() {
  const live = !!S.live;
  U.go.replaceChildren(ic(live ? "stop" : "up"));
  U.go.setAttribute("aria-label", live ? "إيقاف الرد" : "إرسال");
  U.go.disabled = !live && (S.loading || S.files.some((f) => !f.id) || !(U.text.value.trim() || S.files.length));
}
function startEdit(m) {
  S.edit = m.id;
  S.files = [...m.files];
  U.text.value = m.text;
  U.editing.hidden = false;
  drawPend();
  grow();
  U.text.focus();
}
function endEdit() {
  S.edit = null;
  S.files = [];
  U.editing.hidden = true;
  U.text.value = mem.get("draft." + (S.id || "new"), "");
  drawPend();
  grow();
}

async function submit() {
  if (U.go.disabled || S.live) return;
  const text = U.text.value.trim(), files = S.files, edit = S.edit, draftKey = "draft." + (S.id || "new"), n = seq, before = S.msgs;
  U.text.value = "";
  S.files = [];
  S.edit = null;
  S.fail = null;
  U.editing.hidden = true;
  grow();
  drawPend();
  if (edit) S.msgs = S.msgs.slice(0, S.msgs.findIndex((m) => m.id === edit));
  S.msgs = [...S.msgs, { id: 0, role: "user", text, files, sources: [], state: "ok" }];
  S.live = { text: "", status: "think" };
  near = true;
  draw();
  try {
    const r = await api("POST", "send", { chatId: S.id || undefined, text, files: files.map((f) => f.id), search: S.search, deep: S.deep, editFrom: edit || undefined });
    if (!edit) mem.set(draftKey, null);
    if (n !== seq) return loadChats();
    if (!S.id) {
      S.id = r.chatId;
      S.title = text.replace(/\s+/g, " ").slice(0, 48);
      history.pushState(null, "", "#c=" + r.chatId);
      drawHead();
    }
    follow();
    loadChats();
    // أرقام الرسائل الحقيقية لازمة للتعديل
    api("GET", "chats/" + r.chatId).then((c) => {
      if (n !== seq) return;
      S.title = c.title;
      const users = c.messages.filter((m) => m.role === "user");
      const mine = S.msgs.filter((m) => m.role === "user").at(-1);
      if (mine && !mine.id) mine.id = users.at(-1).id;
      drawHead();
    }, () => {});
  } catch (e) {
    if (n !== seq || !S.me) return;
    // لم تُرسل: نعيد كل شيء كما كان
    S.msgs = before;
    S.live = null;
    S.files = files;
    S.edit = edit;
    U.editing.hidden = !edit;
    U.text.value = text;
    grow();
    drawPend();
    draw();
    toast(say(e.code));
  }
}
async function regenerate() {
  if (S.live) return;
  const before = S.msgs, n = seq;
  S.msgs = S.msgs.slice(0, S.msgs.findLastIndex((m) => m.role === "user") + 1);
  S.live = { text: "", status: "think" };
  S.fail = null;
  draw();
  try {
    await api("POST", `chats/${S.id}/regenerate`, { search: S.search, deep: S.deep });
    if (n === seq) follow();
  } catch (e) {
    if (n !== seq || !S.me) return;
    S.msgs = before;
    S.live = null;
    S.fail = before.at(-1)?.role === "user" ? { code: e.code } : null;
    draw();
    toast(say(e.code));
  }
}
function stop() { U.go.disabled = true; api("POST", `chats/${S.id}/stop`, {}).catch((e) => { toast(say(e.code)); syncGo(); }); }

/* ---- المرفقات ---- */
async function shrink(f) {
  // الصور تُصغَّر قبل الرفع: أسرع وأوفر، والنموذج لا يستفيد من حجم أكبر
  if (!f.type.startsWith("image/")) return f;
  try {
    const b = await createImageBitmap(f, { imageOrientation: "from-image" }), k = Math.min(1, 1568 / Math.max(b.width, b.height));
    if (k === 1 && f.size < 6e5 && /jpeg|png|webp/.test(f.type)) return f;
    const c = h("canvas", { width: Math.max(1, Math.round(b.width * k)), height: Math.max(1, Math.round(b.height * k)) }), x = c.getContext("2d");
    x.fillStyle = "#fff";
    x.fillRect(0, 0, c.width, c.height);
    x.drawImage(b, 0, 0, c.width, c.height);
    return (await new Promise((ok) => c.toBlob(ok, "image/jpeg", 0.86))) || f;
  } catch { return f; }
}
function addFiles(list) {
  if (!L && !S.me.extras) { if (list.length) toast(say("extras")); return; }
  for (const f of list) {
    if (S.files.length >= 8) { toast("8 ملفات بالكثير في الرسالة."); break; }
    const item = { name: f.name || "صورة", type: f.type };
    S.files.push(item);
    const n = seq;
    shrink(f).then((b) => api("POST", "files", b, { "content-type": "application/octet-stream", "x-name": encodeURIComponent(item.name) }))
      .then((r) => { Object.assign(item, r); }, (e) => { if (n === seq) { S.files = S.files.filter((x) => x !== item); toast(say(e.code)); } })
      .finally(() => n === seq && drawPend());
  }
  drawPend();
}
function drawPend() {
  U.pend.hidden = !S.files.length;
  U.pend.replaceChildren(...S.files.map((f) => h("div", { class: "chip" + (f.id ? "" : " busy") }, ic("file"), h("span", { dir: "auto" }, f.id ? f.name : "يرفع " + f.name),
    h("button", { type: "button", "aria-label": "إزالة " + f.name, onclick: () => { S.files = S.files.filter((x) => x !== f); drawPend(); } }, ic("x")))));
  syncGo();
}

/* ---- الكتابة بالصوت (خدمة المتصفح نفسه) ---- */
function mic() {
  if (H) return h("button", { type: "button", class: "icon mic", "aria-label": "اكتب بصوتك", onclick: async () => {
    const t = await H.mic();
    if (t === null) return toast("الكتابة بالصوت غير متاحة على هذا الجهاز.");
    if (!t) return;
    U.text.value = (U.text.value ? U.text.value.replace(/\s*$/, " ") : "") + t;
    U.text.dispatchEvent(new Event("input"));
  } }, ic("mic"));
  const R = window.SpeechRecognition || window.webkitSpeechRecognition;
  if (!R) return null;
  let rec = null;
  const b = h("button", { type: "button", class: "icon mic", "aria-label": "اكتب بصوتك", title: "اكتب بصوتك", "aria-pressed": "false", onclick: () => {
    if (rec) return rec.stop();
    const base = U.text.value ? U.text.value.replace(/\s*$/, " ") : "";
    rec = new R();
    Object.assign(rec, { lang: "ar-SA", interimResults: true, continuous: true });
    rec.onresult = (e) => { U.text.value = base + [...e.results].map((r) => r[0].transcript).join(""); U.text.dispatchEvent(new Event("input")); };
    rec.onerror = (e) => { if (e.error === "not-allowed" || e.error === "service-not-allowed") toast("اسمح للتطبيق باستخدام المايك من إعدادات المتصفح."); else if (e.error !== "aborted" && e.error !== "no-speech") toast("الكتابة بالصوت ما اشتغلت على هذا الجهاز."); };
    rec.onend = () => { rec = null; b.classList.remove("on"); b.setAttribute("aria-pressed", "false"); };
    try { rec.start(); b.classList.add("on"); b.setAttribute("aria-pressed", "true"); } catch { rec = null; }
  } }, ic("mic"));
  return b;
}

/* ================= الإعدادات ================= */
let installEv = null;
window.addEventListener("beforeinstallprompt", (e) => { e.preventDefault(); installEv = e; });
function installBlock() {
  if (N || matchMedia("(display-mode:standalone)").matches || navigator.standalone) return null;
  const ios = /iphone|ipad|ipod/i.test(navigator.userAgent) || (navigator.platform === "MacIntel" && navigator.maxTouchPoints > 1);
  return [h("hr"), h("div", {}, h("b", {}, "ثبّت نديم كتطبيق"),
    installEv ? h("div", {}, h("button", { class: "btn small", onclick: async (e) => { const b = e.target; b.disabled = true; await installEv?.prompt(); installEv = null; b.hidden = true; } }, "تثبيت على هذا الجهاز"))
      : h("small", { class: "hint" }, ios ? "من سفاري: زر المشاركة، ثم «إضافة إلى الشاشة الرئيسية»." : "من قائمة المتصفح اختر «تثبيت التطبيق» أو «إضافة إلى الشاشة الرئيسية»."))];
}
const usd = (n) => "\u2066$" + n.toFixed(2) + "\u2069"; // معزول الاتجاه داخل الجملة العربية
function meter(spent, limit) {
  const i = h("i");
  i.style.width = Math.min(100, limit ? (spent / limit) * 100 : 100) + "%";
  return h("div", { class: "meter" }, i);
}
function settings() {
  if (L) return localSettings();
  const free = S.me.free;
  const err = h("p", { class: "err", role: "alert" }), err2 = h("p", { class: "err", role: "alert" });
  const d = sheet("الإعدادات",
    free ? h("div", {}, h("b", {}, "رسائلك اليوم"), h("small", { class: "hint" }, `باقي ${S.me.left} من ${S.me.daily}. تتجدد بعد منتصف الليل.`), meter(S.me.daily - S.me.left, S.me.daily))
      : h("div", {}, h("b", {}, "استخدامك هذا الشهر"), h("small", { class: "hint" }, `${usd(S.me.spent)} من ${usd(S.me.limit)}`), meter(S.me.spent, S.me.limit)),
    S.me.role === "owner" && h("button", { class: "btn soft", onclick: () => { d.close(); members(); } }, "الأعضاء والدعوات"),
    h("form", { class: "in", onsubmit: onSubmit(err, async (v) => { S.me = await api("PATCH", "me", v); drawMe(); toast("انحفظ"); d.close(); if (!S.id) draw(); }) },
      field("اسمك", { name: "name", value: S.me.name, required: true, maxLength: 40 }),
      field("وش تبي نديم يعرف عنك؟", { name: "about", value: S.me.about, rows: 4, maxLength: 4000, placeholder: "مثال: أشتغل في إدارة عيادات، وأحب الردود مختصرة." }, "يراعيه في كل محادثة."),
      err, h("button", { class: "btn", type: "submit" }, "حفظ")),
    installBlock(), h("hr"),
    free && h("p", { class: "hint" }, "حسابك: ", h("bdi", {}, S.me.email), S.me.support && [h("br"), "للمساعدة: ", h("a", { href: "mailto:" + S.me.support }, h("bdi", {}, S.me.support))]),
    h("p", { class: "hint" }, "نديم ذكاء اصطناعي وقد يخطئ. ", h("a", { href: "/privacy", target: N ? null : "_blank" }, "سياسة الخصوصية")),
    !free && h("details", {}, h("summary", {}, "تغيير كلمة المرور"),
      h("form", { class: "in", onsubmit: onSubmit(err2, async (v) => { S.me = await api("POST", "password", v); toast("تغيّرت، وخرجت أجهزتك الثانية"); d.close(); }) },
        field("الحالية", { name: "current", type: "password", required: true, autocomplete: "current-password", ...latin }),
        field("الجديدة", { name: "next", type: "password", required: true, autocomplete: "new-password", ...latin }, "8 أحرف على الأقل"),
        err2, h("button", { class: "btn", type: "submit" }, "تغيير"))),
    h("button", { class: "btn soft", onclick: async () => {
      try { await api("POST", "logout", {}); } catch (e) { return toast(say(e.code)); }
      d.close();
      signedOut();
    } }, "تسجيل الخروج"),
    S.me.role !== "owner" && h("button", { class: "btn soft danger", onclick: () => confirmBox("حذف حسابي", "حسابك وكل محادثاتك ومرفقاتك بتنحذف نهائيًا، وما نقدر نرجعها.", "حذف نهائي", async () => {
      await api("DELETE", "me");
      d.close();
      signedOut();
      toast("انحذف حسابك");
    }) }, "حذف حسابي"));
  d.querySelectorAll("form.in").forEach((f) => { f.style.padding = "0"; });
}

function signedOut() {
  leave();
  S.me = null;
  S.chats = [];
  for (const k of Object.keys(localStorage)) if (k.startsWith("nadeem.draft.")) localStorage.removeItem(k);
  history.replaceState(null, "", "/");
  boot();
}

function localSettings() {
  const err = h("p", { class: "err", role: "alert" });
  const d = sheet("الإعدادات",
    h("div", {}, h("b", {}, "استخدامك هذا الشهر"), h("small", { class: "hint" }, `${usd(S.me.spent)} من ${usd(S.me.limit)} (تقدير)`), meter(S.me.spent, S.me.limit)),
    h("form", { class: "in", onsubmit: onSubmit(err, async (v) => { S.me = await api("PATCH", "me", v); drawMe(); toast("انحفظ"); d.close(); if (!S.id) draw(); }) },
      keyField(),
      field("حدك الشهري بالدولار", { name: "limit", type: "number", inputMode: "decimal", min: 0, step: "0.5", value: S.me.limit, required: true, dir: "ltr" }, "يوقف الإرسال إذا وصلته."),
      h("label", { class: "field" }, "النموذج", h("select", { name: "model" }, L.models.map(([id, label]) => h("option", { value: id, selected: id === S.me.model }, label)))),
      field("اسمك", { name: "name", value: S.me.name, required: true, maxLength: 40 }),
      field("وش تبي نديم يعرف عنك؟", { name: "about", value: S.me.about, rows: 4, maxLength: 4000, placeholder: "مثال: أشتغل في إدارة عيادات، وأحب الردود مختصرة." }, "يراعيه في كل محادثة."),
      err, h("button", { class: "btn", type: "submit" }, "حفظ")),
    S.me.ready && h("button", { class: "btn soft", onclick: async () => { S.me = await api("DELETE", "key"); drawMe(); d.close(); toast("انحذف المفتاح من الجوال"); } }, "حذف المفتاح"),
    h("button", { class: "btn soft", onclick: () => confirmBox("حذف كل شيء", "المحادثات والمرفقات والمفتاح بتنحذف نهائيًا من هذا الجوال.", "حذف", async () => {
      await api("DELETE", "all");
      localStorage.clear();
      location.replace("/");
    }) }, "حذف كل البيانات"));
  d.querySelector("form.in").style.padding = "0";
}

async function members() {
  let a;
  try { a = await api("GET", "admin"); } catch (e) { return toast(say(e.code)); }
  const err = h("p", { class: "err", role: "alert" }), link = h("div"), list = h("div", { class: "people" });
  const showLink = (t, who) => {
    const url = location.origin + "/#join=" + t;
    link.replaceChildren(h("small", { class: "hint" }, `أرسل الرابط إلى ${who}. يشتغل مرة وحدة وينتهي بعد 7 أيام.`),
      h("div", { class: "linkbox" }, h("output", {}, url),
        h("button", { class: "btn small", onclick: () => (navigator.share ? navigator.share({ url }).catch(() => {}) : copy(url)) }, navigator.share ? "مشاركة" : "نسخ")));
    link.scrollIntoView({ block: "center" });
  };
  const redo = async () => { a = await api("GET", "admin"); drawList(); };
  const guard = (fn) => async () => { try { err.textContent = ""; await fn(); } catch (e) { err.textContent = say(e.code); err.scrollIntoView({ block: "center" }); } };
  function drawList() {
    drawReports();
    total.replaceChildren(h("b", {}, "صرف الشهر على الجميع"), h("small", { class: "hint" }, `${usd(a.spent)} من ${usd(a.total)} · النموذج ${a.model}`), meter(a.spent, a.total));
    list.replaceChildren(
      ...a.invites.map((i) => h("div", { class: "person" }, h("div", { class: "who" }, h("b", {}, i.label || "دعوة"), h("small", {}, "دعوة لم تُستخدم، تنتهي " + new Date(i.expires).toLocaleDateString("ar-SA-u-ca-gregory", { day: "numeric", month: "long" }))),
        h("div", { class: "foot" }, h("button", { class: "btn soft small", onclick: guard(async () => { await api("DELETE", "admin/invites/" + i.hash); await redo(); }) }, "إلغاء الدعوة")))),
      ...a.members.map((m) => h("div", { class: "person" },
        h("div", { class: "who" }, h("b", {}, m.name + (m.role === "owner" ? " (المالك)" : m.disabled ? " (موقوف)" : "")), h("small", {}, `${usd(m.spent)} من ${usd(m.limit)}`)),
        meter(m.spent, m.limit),
        h("div", { class: "foot" },
          h("button", { class: "btn soft small", onclick: () => limitBox(m, redo) }, "تغيير الحد"),
          h("button", { class: "btn soft small", onclick: guard(async () => showLink((await api("POST", `admin/users/${m.id}/reset`, {})).token, m.name)) }, "رابط كلمة مرور"),
          m.role !== "owner" && [
            h("button", { class: "btn soft small", onclick: guard(async () => { await api("PATCH", "admin/users/" + m.id, { disabled: !m.disabled }); await redo(); }) }, m.disabled ? "تفعيل" : "إيقاف"),
            h("button", { class: "btn soft small", onclick: () => confirmBox("حذف العضو", `حساب ${m.name} وكل محادثاته بتنحذف نهائيًا.`, "حذف", async () => { await api("DELETE", "admin/users/" + m.id); await redo(); }) }, "حذف"),
          ]))));
  }
  const total = h("div");
  const custs = h("div", { class: "people" });
  let findT;
  const find = async (q) => {
    if (!q.trim()) return custs.replaceChildren();
    try {
      const l = await api("GET", "admin/find/" + encodeURIComponent(q.trim()));
      custs.replaceChildren(...(l.length ? l.map((m) => h("div", { class: "person" },
        h("div", { class: "who" }, h("b", {}, m.name + (m.disabled ? " (موقوف)" : "")), h("small", {}, `${m.today} رسالة اليوم`)), h("small", { class: "hint" }, h("bdi", {}, m.email)),
        h("div", { class: "foot" },
          h("button", { class: "btn soft small", onclick: guard(async () => { await api("PATCH", "admin/users/" + m.id, { disabled: !m.disabled }); await find(q); }) }, m.disabled ? "تفعيل" : "إيقاف"),
          h("button", { class: "btn soft small", onclick: () => confirmBox("حذف العميل", `حساب ${m.name} وكل محادثاته بتنحذف نهائيًا.`, "حذف", async () => { await api("DELETE", "admin/users/" + m.id); await find(q); await redo(); }) }, "حذف")))) : [h("p", { class: "hint" }, "ما لقيت عميل بهذا الاسم أو الإيميل.")]));
    } catch (e) { err.textContent = say(e.code); }
  };
  const reports = h("div", { class: "people" });
  const drawReports = () => reports.replaceChildren(...(a.reports.length ? [h("h3", {}, `البلاغات (${a.reports.length})`)] : []), ...a.reports.map((r) => h("details", { class: "person" },
    h("summary", {}, r.reason || "بلاغ"), h("small", { class: "hint" }, r.email ? h("bdi", {}, r.email) : "حساب محذوف أو عضو"), h("div", { class: "quote", dir: "auto" }, r.text),
    h("button", { class: "btn soft small", onclick: guard(async () => { await api("DELETE", "admin/reports/" + r.id); await redo(); }) }, "تم التعامل معه"))));
  const c = a.customers;
  sheet("الأعضاء والدعوات", total,
    c && !c.mail && h("p", { class: "err" }, "الإيميل غير مضبوط، فما يقدر العملاء يسجلون. أضف MAIL_USER و MAIL_PASS في إعدادات الخادم."),
    c && h("div", {}, h("b", {}, "العملاء"), h("small", { class: "hint" }, `${c.total} مسجل، منهم ${c.fresh} هذا الأسبوع. اليوم: ${c.active} استخدموه و${c.messages} رسالة.`)),
    c && field("ابحث عن عميل", { type: "search", placeholder: "الاسم أو الإيميل", oninput: (e) => { clearTimeout(findT); const q = e.target.value; findT = setTimeout(() => find(q), 300); } }), custs, reports, h("hr"),
    h("form", { class: "inv", onsubmit: onSubmit(err, async (v) => { showLink((await api("POST", "admin/invites", v)).token, v.label || "الشخص"); await redo(); }) },
      field("ادعُ شخصًا", { name: "label", placeholder: "اسمه", maxLength: 40, required: true }),
      field("حده الشهري بالدولار", { name: "limit", type: "number", inputMode: "decimal", min: 0, step: "0.5", value: a.defaultLimit, required: true, dir: "ltr" }),
      h("button", { class: "btn", type: "submit" }, "إنشاء رابط دعوة")),
    err, link, list);
  drawList();
}
function limitBox(m, done) {
  const err = h("p", { class: "err", role: "alert" });
  const d = sheet("حد " + m.name, h("form", { class: "inv", onsubmit: onSubmit(err, async (v) => { await api("PATCH", "admin/users/" + m.id, v); await done(); d.close(); refreshMe(); }) },
    field("الحد الشهري بالدولار", { name: "limit", type: "number", inputMode: "decimal", min: 0, step: "0.5", value: m.limit, required: true, dir: "ltr" }), h("button", { class: "btn", type: "submit" }, "حفظ")), err);
}

/* ================= البداية ================= */
async function boot() {
  if (!L && "serviceWorker" in navigator) navigator.serviceWorker.register("/sw.js").catch(() => {});
  if (inviteToken()) return auth("login");
  try {
    S.me = await api("GET", "me");
    shell();
  } catch (e) {
    if (e.code === "login") return auth(L ? "local" : e.setup ? "setup" : e.open ? "email" : "login");
    app.replaceChildren(h("div", { class: "auth" }, h("form", { onsubmit: (x) => { x.preventDefault(); boot(); } }, h("h1", {}, "نديم"), h("p", {}, say(e.code)), h("button", { class: "btn", type: "submit" }, "حاول مرة ثانية")), h("div", { class: "sadu" })));
  }
}
/* زر الرجوع في الأندرويد: يقفل النافذة أو القائمة قبل أن يرجع */
window.NadeemBack = () => {
  const d = [...document.querySelectorAll("dialog[open]")].at(-1), s = $(".shell.open");
  if (d) d.close();
  else if (s) s.classList.remove("open");
  else if (S.me && S.id) go(null);
  else return false;
  return true;
};
boot();
})();
