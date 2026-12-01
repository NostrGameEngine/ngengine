import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { pathToFileURL } from 'node:url';
import { gzipSync } from 'node:zlib';

const source = await readFile(new URL('../../main/resources/runtime.js', import.meta.url));
const binary = new Uint8Array([0, 97, 115, 109, 1, 0, 0, 0]);

async function fixture(run) {
    const dir = await mkdtemp(path.join(tmpdir(), 'nge-wasm-runtime-'));
    const previous = { fetch: globalThis.fetch, TeaVM: globalThis.TeaVM,
        DecompressionStream: globalThis.DecompressionStream, state: globalThis.__wasmTest };
    globalThis.__wasmTest = { paths: [], binary: null };
    try {
        await writeFile(path.join(dir, 'package.json'), '{"type":"module"}');
        await writeFile(path.join(dir, 'runtime.js'), source);
        await writeFile(path.join(dir, 'webapp.js'), 'export function main() {}');
        await writeFile(path.join(dir, 'webapp.wasm-runtime.js'), `
            globalThis.TeaVM = { wasmGC: { async load(url, options) {
                globalThis.__wasmTest.paths.push(url);
                globalThis.__wasmTest.options = options;
                const imports = { teavm: { createWeakRef: value => new WeakRef(value) } };
                options.installImports(imports);
                globalThis.__wasmTest.createWeakRef = imports.teavm.createWeakRef;
                if (url instanceof ArrayBuffer) {
                    globalThis.__wasmTest.binary = new Uint8Array(url);
                }
                return { exports: { main() {} } };
            } } };
        `);
        const runtime = (await import(pathToFileURL(path.join(dir, 'runtime.js')))).default;
        await run(runtime, previous);
    } finally {
        globalThis.fetch = previous.fetch;
        globalThis.TeaVM = previous.TeaVM;
        globalThis.DecompressionStream = previous.DecompressionStream;
        globalThis.__wasmTest = previous.state;
        await rm(dir, { recursive: true, force: true });
    }
}

test('existing releases keep loading the uncompressed module', async () => fixture(async runtime => {
    const result = await runtime({ web_javascript_fallback: false });
    assert.equal(result.backend, 'wasm-gc');
    assert.deepEqual(globalThis.__wasmTest.paths, ['./webapp.wasm']);
}));

test('TeaVM imports keep Java weak references to null empty', async () => fixture(async runtime => {
    await runtime({ web_javascript_fallback: false });
    const { createWeakRef } = globalThis.__wasmTest;
    const target = {};
    assert.equal(createWeakRef(null, {}, {}).deref(), undefined);
    assert.equal(createWeakRef(target).deref(), target);
}));

test('gzip release gives TeaVM the decompressed bytes without an object URL', async () => fixture(async (runtime, previous) => {
    globalThis.fetch = async (input, ...args) => input === './webapp.wasm.gz'
        ? new Response(gzipSync(binary)) : previous.fetch(input, ...args);
    const result = await runtime({ web_wasm_compression: 'gzip', web_javascript_fallback: false,
        web_scheduler_budget_ms: 9 });
    assert.equal(result.backend, 'wasm-gc');
    assert.deepEqual(globalThis.__wasmTest.binary, binary);
    assert.equal(globalThis.__wasmTest.options.scheduler.timeSliceMillis, 9);
    assert.ok(globalThis.__wasmTest.paths[0] instanceof ArrayBuffer);
}));

test('unsupported decompression uses the existing JavaScript fallback', async () => fixture(async runtime => {
    globalThis.DecompressionStream = undefined;
    assert.equal((await runtime({ web_wasm_compression: 'gzip' })).backend, 'javascript');
    await assert.rejects(runtime({ web_wasm_compression: 'gzip', web_javascript_fallback: false }),
        /cannot decompress/);
}));

test('gzip download errors and unsupported formats are reported when fallback is disabled', async () => fixture(async runtime => {
    globalThis.fetch = async () => new Response('', { status: 404 });
    await assert.rejects(runtime({ web_wasm_compression: 'gzip', web_javascript_fallback: false }), /404/);
    await assert.rejects(runtime({ web_wasm_compression: 'unknown', web_javascript_fallback: false }),
        /Unsupported WebAssembly compression/);
}));

test('corrupt gzip data is not accepted as a WebAssembly module', async () => fixture(async runtime => {
    globalThis.fetch = async () => new Response('not gzip');
    await assert.rejects(runtime({ webWasmCompression: 'gzip', web_javascript_fallback: false }));
    assert.deepEqual(globalThis.__wasmTest.paths, []);
}));
