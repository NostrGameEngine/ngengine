importScripts("./zip-core.js", "./asset-resolver.js");

configureAssets(self.registration.scope, (...args) => fetch(...args), async message => {
    for (const client of await self.clients.matchAll({ includeUncontrolled: true, type: "window" })) {
        client.postMessage(message);
    }
});

self.addEventListener("fetch", event => {
    const request = event.request;
    const url = new URL(request.url);
    if (request.method !== "GET" || url.origin !== self.location.origin
            || !url.href.startsWith(SCOPE) || request.headers.has("Range")) return;
    // Bootstrap/manifest requests stay network-first, with a saved offline fallback.
    const path = decodeURIComponent(url.pathname.slice(new URL(SCOPE).pathname.length));
    if (path === "sw.js") return;
    if (path === WASM_ENTRY_MODULE && !url.search) {
        const result = (async () => {
            const state = await initialize();
            const entry = state.entries.get(path);
            if (!entry) return { response: await fetch(request) };
            const saved = await cachedResource(state, entry);
            if (saved) return { response: saved };
            if (state.jobs.has(path)) return { response: await requestResource(state, entry, true) };
            if (state.startupWrites.has(path)) {
                await state.startupWrites.get(path);
                const cached = await cachedResource(state, entry);
                if (cached) return { response: cached };
            }
            let writing;
            const stream = streamEntryModule(state, entry);
            writing = stream.then(result => result.writing).catch(error => {
                // Cache quota and persistence are not a prerequisite to compile the module.
                console.warn("Could not cache startup module", error);
            }).finally(() => {
                if (state.startupWrites.get(path) === writing) state.startupWrites.delete(path);
            });
            state.startupWrites.set(path, writing);
            return { response: (await stream).response, writing };
        })();
        event.respondWith(result.then(result => result.response).catch(error => {
            console.warn("Startup module request failed", error);
            return new Response("Resource unavailable", { status: 503 });
        }));
        event.waitUntil(result.then(result => result.writing, () => undefined));
        return;
    }
    event.respondWith((async () => {
        try {
            const manifestFile = ["ngeapp.json", "resources.index.txt", "preload-ignore.txt"].includes(path);
            if (!path || path === "index.html" || manifestFile) {
                try {
                    const response = await fetch(request, { cache: "no-cache" });
                    if (response.ok) return response;
                } catch (_) { /* Use the last complete manifest and cached launcher offline. */ }
                if (manifestFile) {
                    const cached = await (await getCache()).match(SNAPSHOT_KEY);
                    if (!cached) throw new Error("No saved preload manifest");
                    const snapshot = await cached.json();
                    if (path === "ngeapp.json") return new Response(JSON.stringify(snapshot.config), {
                        headers: { "Content-Type": "application/json" }
                    });
                    return new Response(path === "resources.index.txt" ? snapshot.index : snapshot.ignore);
                }
            }
            const state = await initialize();
            const entry = state.entries.get(path || "index.html");
            if (!entry || url.search) return fetch(request);
            const saved = await cachedResource(state, entry);
            return saved || await requestResource(state, entry, true, writing => event.waitUntil(writing));
        } catch (error) {
            console.warn("Resource request failed", path, error);
            return new Response("Resource unavailable", { status: 503 });
        }
    })());
});

self.addEventListener("message", event => {
    if (event.source?.type !== "window") return;
    if (event.data?.type === "start-preload") event.waitUntil(startPreload(event.data.config));
    else if (event.data?.type === "stop-preload") preloading = false;
});
self.addEventListener("install", event => event.waitUntil(self.skipWaiting()));
self.addEventListener("activate", event => event.waitUntil(self.clients.claim()));
