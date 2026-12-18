function configuredRuntime(config) {
    const value = config.webRuntime ?? config.web_runtime ?? "wasm-gc";
    return String(value).trim().toLowerCase();
}

function allowJavaScriptFallback(config) {
    const value = config.webJavaScriptFallback ?? config.web_javascript_fallback;
    return typeof value === "undefined" ? true : Boolean(value);
}

async function loadJavaScriptRuntime() {
    const module = await import("./webapp.js");
    if (typeof module.main !== "function") {
        throw new Error("TeaVM JavaScript module does not export main()");
    }
    return { backend: "javascript", main: module.main };
}

async function loadWasmGCRuntime(config) {
    if (typeof WebAssembly === "undefined") {
        throw new Error("WebAssembly is not supported by this browser");
    }

    await import("./webapp.wasm-runtime.js");
    const teaVM = globalThis.TeaVM;
    if (!teaVM || !teaVM.wasmGC || typeof teaVM.wasmGC.load !== "function") {
        throw new Error("TeaVM Wasm GC loader is unavailable");
    }

    const stackDeobfuscator = config.webStackDeobfuscator
        ?? config.web_stack_deobfuscator
        ?? false;
    const compression = config.webWasmCompression ?? config.web_wasm_compression ?? "none";
    let wasmSource = "./webapp.wasm";
    if (compression === "gzip") {
        if (typeof DecompressionStream !== "function") {
            throw new Error("This browser cannot decompress the gzip WebAssembly module");
        }
        const response = await (globalThis.ngeFetch || fetch)("./webapp.wasm.gz");
        if (!response.ok || !response.body) {
            throw new Error(`Could not download the gzip WebAssembly module: ${response.status}`);
        }
        const stream = response.body.pipeThrough(new DecompressionStream("gzip"));
        wasmSource = await new Response(stream).arrayBuffer();
    } else if (compression !== "none") {
        throw new Error(`Unsupported WebAssembly compression: ${compression}`);
    }
    const instance = await teaVM.wasmGC.load(wasmSource, {
        scheduler: { timeSliceMillis: config.web_scheduler_budget_ms ?? 4 },
        stackDeobfuscator: {
            enabled: Boolean(stackDeobfuscator),
            path: "./webapp.wasm-deobfuscator.wasm",
            externalInfoPath: "./webapp.wasm.teadbg"
        },
        installImports(imports) {
            // Older TeaVM snapshots forward WeakReference(null) to JS WeakRef, which throws.
            const teavm = imports.teavm;
            if (typeof teavm?.createWeakRef === "function") {
                const createWeakRef = teavm.createWeakRef;
                teavm.createWeakRef = (value, ref, queue) => value === null
                    ? { deref: () => undefined }
                    : createWeakRef.call(teavm, value, ref, queue);
            }
        }
    });
    if (!instance.exports || typeof instance.exports.main !== "function") {
        throw new Error("TeaVM Wasm GC module does not export main()");
    }
    return {
        backend: "wasm-gc",
        main: args => instance.exports.main(args || [])
    };
}

export default async function loadRuntime(config = {}) {
    const runtime = configuredRuntime(config);
    if (runtime === "javascript" || runtime === "js") {
        return loadJavaScriptRuntime();
    }
    if (runtime !== "wasm-gc" && runtime !== "wasmgc" && runtime !== "wasm") {
        throw new Error(`Unsupported web runtime: ${runtime}`);
    }

    try {
        return await loadWasmGCRuntime(config);
    } catch (error) {
        if (!allowJavaScriptFallback(config)) {
            throw error;
        }
        console.warn("TeaVM Wasm GC startup failed; using JavaScript fallback", error);
        return loadJavaScriptRuntime();
    }
}
