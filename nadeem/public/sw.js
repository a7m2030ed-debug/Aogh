/* يحفظ هيكل التطبيق ليفتح فورًا وبلا إنترنت. الشبكة أولًا فيصل كل تحديث مباشرة،
   ولا يُحفظ شيء من /api — المحادثات لا تُترك على الجهاز. */
const CACHE = "nadeem-2";
const SHELL = ["/", "/styles.css", "/app.js", "/vendor/marked.js", "/vendor/purify.js", "/sadu.svg", "/icons/icon.svg",
  "/fonts/plex-ar-400.woff2", "/fonts/plex-ar-600.woff2", "/fonts/plex-la-400.woff2", "/fonts/plex-la-600.woff2",
  "/fonts/readex-ar.woff2", "/fonts/readex-la.woff2"];
self.addEventListener("install", (e) => e.waitUntil(caches.open(CACHE).then((c) => c.addAll(SHELL)).then(() => self.skipWaiting())));
self.addEventListener("activate", (e) => e.waitUntil(
  caches.keys().then((ks) => Promise.all(ks.filter((k) => k !== CACHE).map((k) => caches.delete(k)))).then(() => self.clients.claim())));
self.addEventListener("fetch", (e) => {
  const u = new URL(e.request.url);
  if (e.request.method !== "GET" || u.origin !== location.origin || u.pathname.startsWith("/api/") || u.pathname === "/healthz") return;
  e.respondWith((async () => {
    const c = await caches.open(CACHE);
    if (u.pathname.startsWith("/fonts/")) { const hit = await c.match(e.request); if (hit) return hit; }
    try {
      const r = await fetch(e.request);
      if (r.ok) c.put(e.request, r.clone());
      return r;
    } catch (err) {
      const hit = (await c.match(e.request)) || (e.request.mode === "navigate" && (await c.match("/")));
      if (hit) return hit;
      throw err;
    }
  })());
});
