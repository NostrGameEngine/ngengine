import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import vm from 'node:vm';
import { webcrypto } from 'node:crypto';

const sw = readFileSync(new URL('../../main/resources/sw.js', import.meta.url), 'utf8');
const resolver = readFileSync(new URL('../../main/resources/asset-resolver.js', import.meta.url), 'utf8');
const library = readFileSync(new URL('../../main/resources/zip-core.js', import.meta.url), 'utf8');
const scope = 'https://game.test/play/';
const cachedBodies = new WeakMap();

async function fixture({ range = true, cache = new Map(), archive, files, corrupt = false, zip64 = false, level = 0,
        failCacheFor, bundleLoose, beforeCachePut, publishBundleSize = false, comment = true } = {}) {
    const messages = [], requests = [], handlers = {}, intervals = new Set();
    const key = input => new URL(typeof input === 'string' ? input : input.url, scope).href;
    const storage = {
        async keys() { return [...cache.keys()].map(url => new Request(url)); },
        async match(input) {
            const saved = cache.get(key(input));
            if (!saved) return undefined;
            const bytes = cachedBodies.get(saved);
            return bytes ? new Response(bytes, { headers: saved.headers, status: saved.status }) : saved.clone();
        },
        async put(input, response) {
            await beforeCachePut?.(key(input));
            if (key(input).endsWith(failCacheFor || '\0')) throw new Error('Simulated quota failure');
            const bytes = await response.arrayBuffer();
            const saved = new Response(bytes, { headers: response.headers, status: response.status });
            cachedBodies.set(saved, bytes);
            cache.set(key(input), saved);
        },
        async delete(input) { return cache.delete(key(input)); }
    };
    const context = vm.createContext({ console, URL, Response, Request, Headers, Blob, TextEncoder, TextDecoder,
        Uint8Array, Uint16Array, Uint32Array, DataView, ArrayBuffer, ReadableStream, WritableStream,
        TransformStream, CompressionStream, DecompressionStream, crypto: webcrypto, btoa,
        setTimeout, clearTimeout,
        setInterval(fn) { intervals.add(fn); return fn; }, clearInterval(fn) { intervals.delete(fn); },
        caches: { open: async () => storage },
        self: { location: new URL(scope + 'sw.js'), registration: { scope },
            clients: { matchAll: async () => [{ postMessage: message => messages.push(message) }], claim() {} },
            addEventListener: (name, fn) => { handlers[name] = fn; }, skipWaiting() {} },
        importScripts() {}
    });
    vm.runInContext(library, context);
    const zip = context.zip;
    zip.configure({ useWebWorkers: false });
    files ||= new Map([['large.bin', new Uint8Array(1200000).fill(17)],
        ['second.txt', new TextEncoder().encode('second resource')],
        ['third.txt', new TextEncoder().encode('third resource')]]);
    if (!archive) {
        const writer = new zip.ZipWriter(new zip.Uint8ArrayWriter(), { useWebWorkers: false, zip64 });
        for (const [name, bytes] of files) await writer.add(name, new zip.Uint8ArrayReader(bytes), { level });
        archive = await writer.close(comment ? new TextEncoder().encode('A ZIP with a comment') : undefined);
    }
    const parsed = await new zip.ZipReader(new zip.Uint8ArrayReader(archive)).getEntries();
    const index = [...files].map(([name, bytes]) => `${name}-hash ${bytes.length} ${name}`).join('\n');
    context.fetch = async (input, options = {}) => {
        const url = key(input), requestedRange = options.headers?.Range;
        requests.push({ url, range: requestedRange });
        if (url.endsWith('ngeapp.json')) return Response.json({ bundle: 'app.zip', bundleHash: 'bundle-v1',
            bundleLoose, bundleSize: publishBundleSize ? archive.length : undefined });
        if (url.endsWith('resources.index.txt')) return new Response(index);
        if (url.endsWith('preload-ignore.txt')) return new Response('');
        if (url.endsWith('app.zip')) {
            if (!range) return new Response(archive, { headers: { 'Content-Length': archive.length } });
            const [, first, last] = /^bytes=(\d+)-(\d+)$/.exec(requestedRange);
            const start = Number(first), end = Number(last);
            const data = archive.slice(start, end + 1);
            return new Response(corrupt && start === parsed[0].offset && end > 0 ? data.slice(1) : data,
                { status: 206, headers: { 'Content-Range': `bytes ${start}-${end}/${archive.length}` } });
        }
        return new Response('missing', { status: 404 });
    };
    vm.runInContext(resolver, context);
    vm.runInContext(sw, context);
    return { context, cache, archive, files, parsed, messages, requests, intervals,
        fetch(path) {
            let response, lifetime;
            handlers.fetch({ request: new Request(scope + path),
                respondWith: value => { response = value; }, waitUntil: value => { lifetime = value; } });
            return { response, get lifetime() { return lifetime; } };
        },
        start: () => context.startPreload('ngeapp.json'),
        state: () => context.initialize() };
}

test('direct access shares ZIP jobs and works without CacheStorage or a controller', async () => {
    const f = await fixture({publishBundleSize: true});
    const network = f.context.fetch;
    f.context.caches = undefined;
    const messages = [];
    const preload = await f.context.installNgeAssetFetch(scope, 'ngeapp.json', data => messages.push(data));
    assert.equal(f.context.fetch, network);
    assert.equal(f.requests.filter(r => r.url.endsWith('.zip')).length, 0);
    const direct = f.context.ngeFetch;
    const pair = await Promise.all([direct('second.txt'), direct(new Request(scope + 'second.txt'))]);
    for (const response of pair) assert.equal(await response.text(), 'second resource');
    assert.equal(f.requests.some(r => r.url.endsWith('/second.txt')), false);
    assert.ok(f.requests.some(r => r.url.endsWith('.zip') && r.range));
    await preload();
    assert.equal(messages.at(-1).complete, true);
    const count = f.requests.length;
    assert.equal(await (await direct('third.txt')).text(), 'third resource');
    assert.equal(f.requests.length, count);
});

test('direct access only intercepts ordinary manifest reads', async () => {
    const f = await fixture({range: false});
    const calls = [];
    f.context.ngeFetch = async (...args) => { calls.push(args); return new Response('normal'); };
    await f.context.installNgeAssetFetch(scope, 'ngeapp.json', () => {});
    for (const [url, options] of [
        ['../second.txt'], ['other.txt'], ['second.txt?foo=1'], ['https://other.test/second.txt'],
        ['second.txt', {method: 'POST'}], ['second.txt', {headers: {Range: 'bytes=0-5'}}],
        ['second.txt', {headers: {Authorization: 'example'}}],
    ]) {
        assert.equal(await (await f.context.ngeFetch(url, options)).text(), 'normal');
        assert.deepEqual(calls.at(-1), [url, options]);
    }
    assert.equal(await (await f.context.ngeFetch('third.txt')).text(), 'third resource');
    const abort = new AbortController();
    abort.abort();
    await assert.rejects(f.context.ngeFetch('third.txt', {signal: abort.signal}), {name:'AbortError'});
});

test('Wasm GC streams before CacheStorage commits and is reusable offline', async () => {
    const path = 'webapp.wasm.gz';
    const f = await fixture();
    const state = await f.state();
    state.entries.set(path, { path, url: scope + path, hash: 'gc-v1' });
    let download, requests = 0;
    const originalFetch = f.context.fetch;
    f.context.fetch = async (input, options) => {
        if (input !== scope + path) return originalFetch(input, options);
        requests++;
        return new Response(new ReadableStream({ start: controller => { download = controller; } }));
    };
    const request = f.fetch(path);
    const response = await request.response;
    assert.equal(response.status, 200);
    assert.equal(f.cache.has(scope + path), false);
    const second = f.fetch(path);
    download.enqueue(new Uint8Array([0x1f, 0x8b]));
    const body = response.body.getReader();
    assert.deepEqual((await body.read()).value, new Uint8Array([0x1f, 0x8b]));
    download.close();
    await request.lifetime;
    assert.equal(requests, 1);
    assert.equal((await second.response).headers.get('X-NGE-Resource-Hash'), 'gc-v1');
    assert.deepEqual(new Uint8Array(await (await f.fetch(path).response).arrayBuffer()), new Uint8Array([0x1f, 0x8b]));
    assert.equal(requests, 1);
    assert.equal(f.requests.some(r => r.url.endsWith('app.zip')), false);
});

test('Wasm GC bootstrap can play without a writable cache', async () => {
    const path = 'webapp.wasm.gz';
    const f = await fixture({ failCacheFor: path });
    const state = await f.state();
    state.entries.set(path, { path, url: scope + path, hash: 'gc-v1' });
    f.context.fetch = async () => new Response('streamed');
    const request = f.fetch(path);
    assert.equal(await (await request.response).text(), 'streamed');
    await request.lifetime;
    assert.equal(f.cache.has(scope + path), false);
});

test('loose launcher files do not wait for an archive that cannot serve ranges', async () => {
    const f = await fixture({ range: false, bundleLoose: ['launcher.js', 'runtime/'] });
    const state = await f.state();
    const fetch = f.context.fetch;
    f.context.fetch = (input, options) => {
        if (input === scope + 'launcher.js' || input === scope + 'runtime/loader.mjs') {
            return new Response('bootstrap');
        }
        if (input === scope + 'app.zip') throw new Error('Loose files should not touch the archive');
        return fetch(input, options);
    };
    for (const path of ['launcher.js', 'runtime/loader.mjs']) {
        state.entries.set(path, { path, url: scope + path, hash: 'boot-v1', size: 9 });
        const { response } = f.fetch(path);
        assert.equal(await (await response).text(), 'bootstrap');
    }
});

for (const zip64 of [false, true]) test(`small neighbors share a Range and large entries stay exact, ZIP64=${zip64}`, async () => {
    const f = await fixture({ zip64 });
    await f.start();
    assert.equal(f.messages.at(-1).complete, true);
    const [large, small, neighbor] = f.parsed;
    const exactLarge = `bytes=${large.offset}-${small.offset - 1}`;
    assert.equal(f.requests.filter(r => r.range === exactLarge).length, 1);
    assert.equal(f.requests.filter(r => r.range?.startsWith(`bytes=${small.offset}-`)).length, 1);
    assert.ok(f.requests.some(r => r.range?.startsWith(`bytes=${small.offset}-`) &&
        Number(r.range.split('-')[1]) > neighbor.offset));
    assert.equal(f.requests.some(r => r.range?.startsWith(`bytes=${neighbor.offset}-`)), false);
    assert.equal(f.intervals.size, 0);
    for (const [name, bytes] of f.files) {
        assert.deepEqual(new Uint8Array(await f.cache.get(scope + name).clone().arrayBuffer()), bytes);
    }
});

test('complete reload reuses extracted cache without reading the ZIP', async () => {
    const first = await fixture();
    await first.start();
    const next = await fixture(first);
    await next.start();
    assert.equal(next.requests.filter(r => r.url.endsWith('app.zip')).length, 0);
    assert.equal(next.messages.at(-1).complete, true);
});

test('deflated resources use the library codec and CRC validation', async () => {
    const f = await fixture({ level: 6 });
    await f.start();
    assert.equal(f.messages.at(-1).complete, true);
    assert.deepEqual(new Uint8Array(await f.cache.get(scope + 'large.bin').clone().arrayBuffer()),
        f.files.get('large.bin'));
});

test('partial reload fetches only the missing resource and reuses the ZIP directory', async () => {
    const first = await fixture();
    await first.start();
    first.cache.delete(scope + 'second.txt');
    const next = await fixture(first);
    await next.start();
    assert.equal(next.requests.filter(r => r.url.endsWith('app.zip')).length, 1);
    assert.equal(next.messages.at(-1).complete, true);
});

test('a failed shared ZIP window can be retried', async () => {
    const f = await fixture();
    const state = await f.state();
    const entry = state.entries.get('second.txt');
    const prefix = 'bytes=' + f.parsed[1].offset + '-';
    const originalFetch = f.context.fetch;
    let attempts = 0;
    f.context.fetch = async (input, options) => {
        const response = await originalFetch(input, options);
        if (options.headers?.Range?.startsWith(prefix) && ++attempts === 1) {
            return new Response(new Uint8Array(), { status: 206, headers: response.headers });
        }
        return response;
    };
    await assert.rejects(f.context.loadResource(state, entry), /Truncated ZIP/);
    const { response, writing } = await f.context.loadResource(state, entry);
    assert.equal(await response.text(), 'second resource');
    await writing;
    assert.equal(attempts, 2);
});

test('a known-size ZIP reads its central directory in one Range, then reuses it on reload', async () => {
    const f = await fixture({ publishBundleSize: true, zip64: true, comment: false });
    await f.context.openBundle(await f.state());
    const tail = `bytes=${f.archive.length - 256 * 1024}-${f.archive.length - 1}`;
    assert.deepEqual(f.requests.filter(r => r.url.endsWith('app.zip')).map(r => r.range), [tail]);
    const next = await fixture({ ...f, publishBundleSize: true });
    const { response } = next.fetch('second.txt');
    assert.equal(await (await response).text(), 'second resource');
    assert.equal(next.requests.filter(r => r.url.endsWith('app.zip')).length, 1);
});

test('a known-size ZIP with a comment can read outside the initial tail window', async () => {
    const f = await fixture({ publishBundleSize: true });
    const { response } = f.fetch('second.txt');
    assert.equal(await (await response).text(), 'second resource');
});

test('server ignoring Range uses the probe body once, then extracts locally', async () => {
    const f = await fixture({ range: false, publishBundleSize: true });
    await f.start();
    assert.equal(f.requests.filter(r => r.url.endsWith('app.zip')).length, 1);
    assert.equal(f.messages.at(-1).complete, true);
    const download = f.messages.filter(m => m.status === 'Downloading bundled resources...');
    assert.ok(download.length);
    assert.ok(download.every(m => !m.complete && !m.canSkip));
});

test('a partial full-download cache resumes extraction without fetching the ZIP again', async () => {
    const first = await fixture({ range: false });
    await first.start();
    assert.equal(first.cache.get(scope + 'bundle.zip').bodyUsed, false, 'stored ZIP remains reusable');
    first.cache.delete(scope + 'second.txt');
    const next = await fixture(first);
    await next.start();
    assert.equal(next.requests.filter(r => r.url.endsWith('app.zip')).length, 0);
    assert.equal(next.messages.at(-1).complete, true);
});

test('legacy extracted resources survive the upgrade while obsolete megabyte chunks are removed', async () => {
    const first = await fixture();
    await first.start();
    const hashes = {};
    for (const [name, bytes] of first.files) {
        first.cache.set(scope + name, new Response(bytes));
        hashes[scope + name] = name + '-hash';
    }
    first.cache.set(scope + '__hashes__', Response.json(hashes));
    first.cache.set(scope + '__bundle_chunks__/old/0', new Response('obsolete chunk'));
    const next = await fixture(first);
    await next.start();
    assert.equal(next.requests.filter(r => r.url.endsWith('app.zip')).length, 0);
    assert.equal(next.cache.has(scope + '__bundle_chunks__/old/0'), false);
    assert.equal(next.messages.at(-1).complete, true);
});

test('cache write failure does not count as a prepared resource', async () => {
    const f = await fixture({ failCacheFor: 'second.txt' });
    await f.start();
    assert.equal(f.messages.at(-1).complete, false);
    assert.equal(f.messages.at(-1).done, 2);
    assert.equal(f.cache.has(scope + 'second.txt'), false);
});

test('a ZIP asset can be read before persistence and reuses the same in-flight extraction', async () => {
    let finishWrite;
    const f = await fixture({ beforeCachePut: url => url === scope + 'second.txt'
        ? new Promise(resolve => { finishWrite = resolve; }) : undefined });
    const first = f.fetch('second.txt');
    assert.equal(await (await first.response).text(), 'second resource');
    assert.equal(f.cache.has(scope + 'second.txt'), false);
    const second = f.fetch('second.txt');
    assert.equal(await (await second.response).text(), 'second resource');
    const prefix = 'bytes=' + f.parsed[1].offset + '-';
    assert.equal(f.requests.filter(r => r.range?.startsWith(prefix)).length, 1);
    finishWrite();
    await Promise.all([first.lifetime, second.lifetime]);
    assert.equal(f.cache.has(scope + 'second.txt'), true);
});

test('a ZIP asset remains playable if its cache write fails', async () => {
    const f = await fixture({ failCacheFor: 'second.txt' });
    const request = f.fetch('second.txt');
    assert.equal(await (await request.response).text(), 'second resource');
    await request.lifetime;
    assert.equal(f.cache.has(scope + 'second.txt'), false);
    assert.equal((await f.state()).completed.has('second.txt'), false);
});

test('a truncated resource is never cached or reported Ready', async () => {
    const f = await fixture({ corrupt: true });
    await f.start();
    assert.equal(f.cache.has(scope + 'large.bin'), false);
    assert.equal(f.messages.at(-1).complete, false);
    assert.equal(f.messages.at(-1).done, 2);
    assert.ok(f.messages.at(-1).error);
    assert.equal(f.intervals.size, 0);
});

test('foreground request has reserved capacity, pauses new background work and deduplicates', async () => {
    const f = await fixture();
    const state = await f.state();
    const started = [], finish = new Map();
    f.context.loadResource = (s, entry) => {
        started.push(entry.path);
        return new Promise(resolve => finish.set(entry.path, () => resolve({ response: new Response(entry.path) })));
    };
    const request = (name, urgent = false) => f.context.requestResource(state, { path: name }, urgent);
    const a = request('a'), b = request('b'), c = request('c'), d = request('d');
    const urgent = request('urgent', true), same = request('urgent', true);
    assert.deepEqual(started, ['a', 'b', 'c', 'urgent']);
    finish.get('a')(); await a;
    assert.equal(started.includes('d'), false);
    finish.get('urgent')();
    assert.equal(await (await urgent).text(), 'urgent');
    assert.equal(await (await same).text(), 'urgent');
    assert.equal(started.filter(name => name === 'urgent').length, 1);
    assert.ok(started.includes('d'));
    for (const name of ['b', 'c', 'd']) finish.get(name)();
    await Promise.all([b, c, d]);
});

test('an urgent request promotes an already queued background job', async () => {
    const f = await fixture();
    const state = await f.state();
    const started = [], finish = new Map();
    f.context.loadResource = (s, entry) => {
        started.push(entry.path);
        return new Promise(resolve => finish.set(entry.path, () => resolve({ response: new Response(entry.path) })));
    };
    const request = (name, urgent = false) => f.context.requestResource(state, { path: name }, urgent);
    const jobs = ['a', 'b', 'c', 'd', 'e'].map(name => request(name));
    const urgent = request('e', true);
    assert.deepEqual(started, ['a', 'b', 'c', 'e']);
    finish.get('e')(); await urgent;
    finish.get('a')(); await jobs[0];
    assert.ok(started.includes('d'));
    for (const name of ['b', 'c', 'd']) finish.get(name)();
    await Promise.all(jobs);
    assert.equal(started.filter(name => name === 'e').length, 1);
});
