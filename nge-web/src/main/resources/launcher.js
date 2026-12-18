import Binds from "./org/ngengine/web/WebBindsHub.js";
import AudioRenderer from "./org/ngengine/web/AudioRenderer.js";
import ImageLoader from "./org/ngengine/web/ImageLoader.js";
import Nip07Proxy from "./org/ngengine/web/Nip07Proxy.js";
import WindowHooks from "./org/ngengine/web/Window.js";
import WebRTCProxy from "./org/ngengine/web/WebRTCProxy.js";
import ClipboardProxy from "./org/ngengine/web/ClipboardProxy.js";
import { findMissingWebWorkerRequirements } from "./org/ngengine/web/WebWorkerSupport.js";
import loadRuntime from "./runtime.js";




let loadingAnimationTimer = null;
let loadingAnimation = null;
let render = true;
let fullscreenRequested = false;
let fullscreenWarningIssued = false;
let buildLabel = null;

function animLoop(){
    window.requestAnimationFrame(()=>{
        if(render){
            Binds.notify("render");
        }
        animLoop();
    });
}


function renderLoadingAnimation(){
    if(loadingAnimation) return;
    const el = document.createElement("div");
    el.setAttribute("id", "ngeLoading");
    el.innerHTML = '<span class="ngeLoader"></span>';  
    if (buildLabel) {
        const label = document.createElement("small");
        label.textContent = buildLabel;
        el.appendChild(label);
    }
    document.body.appendChild(el);
    loadingAnimation = el;
}


function bind(canvas, renderTarget, launchGamepad){
    AudioRenderer.bind();
    ImageLoader.bind();
    Nip07Proxy.bind();
    WebRTCProxy.bind();
    WindowHooks.bind(canvas, renderTarget, launchGamepad);
    WindowHooks.bindListeners(canvas, renderTarget);  
    ClipboardProxy.bind();  
    Binds.addEventListener("ping",()=>{
        if(loadingAnimation){
            loadingAnimation.remove();
            loadingAnimation = null;
        }

        if(loadingAnimationTimer) clearTimeout(loadingAnimationTimer);

        loadingAnimationTimer = setTimeout(()=>{
            renderLoadingAnimation();
        }, 1500);
    });
}


function requestAppFullscreen(canvas, explicit = false){
    const target = document.documentElement || canvas;
    if (!explicit && !fullscreenRequested) return;
    if (document.fullscreenElement === target) {
        if (explicit) document.exitFullscreen().catch(() => {});
        return;
    }
    if (!document.fullscreenEnabled || typeof target.requestFullscreen !== "function") {
        if (explicit && /iPhone|iPod/.test(navigator.userAgent) && !navigator.standalone) {
            window.alert(navigator.language?.startsWith("it")
                ? "Per giocare senza barre, in Safari scegli Condividi → Aggiungi alla schermata Home, poi apri il gioco dalla nuova icona."
                : "To play without browser bars in Safari, choose Share → Add to Home Screen, then launch the game from its icon.");
        }
        if (!fullscreenWarningIssued) {
            fullscreenWarningIssued = true;
            console.warn("NGE web: fullscreen was requested, but the Fullscreen API is unavailable.");
        }
        return;
    }
    const request = target.requestFullscreen();
    if (request && typeof request.catch === "function") {
        request.catch(error => {
            console.warn("NGE web: fullscreen request was rejected by the browser.", error);
        });
    }
}

function showFullscreenButton(config, canvas, show){
    const requested = Boolean(show);
    if (fullscreenRequested !== requested) {
        fullscreenRequested = requested;
        fullscreenWarningIssued = false;
        if (!requested && document.fullscreenElement && document.exitFullscreen) {
            const exit = document.exitFullscreen();
            if (exit && typeof exit.catch === "function") exit.catch(() => {});
        }
    }

    const button = document.querySelector("#ngeFullscreenButton");
    if(!config.showFullScreenButton || navigator.standalone || window.matchMedia?.("(display-mode: standalone)").matches){
        if(button) button.remove();
        return;
    }
    const visible = requested || config.offerFullscreen === true;
    if(visible && !button){
        const el = document.createElement("button");
        el.type = "button";
        el.setAttribute("aria-label", navigator.language?.startsWith("it") ? "Schermo intero" : "Fullscreen");
        el.setAttribute("id", "ngeFullscreenButton");
        el.innerHTML = '<span class="ngeFullscreenIcon"></span>';  
        document.body.appendChild(el);
        el.addEventListener("click", (e) => {
            e.stopPropagation();
            requestAppFullscreen(canvas, true);
        });
    }else if(!visible && button){
        button.remove();
    }   
}

function tweakConfig(config){
    if(!config) config = {};
    if(typeof config.is_capacitor === "undefined"){
        config.is_capacitor = typeof Capacitor !== "undefined" && Capacitor.getPlatform
    };
    config.enableWebWorker = Boolean(config.enableWebWorker ?? config.enable_web_worker ?? false);
    if(typeof config.webRuntime === "undefined"){
        config.webRuntime = config.web_runtime || "wasm-gc";
    }
    if(typeof config.webJavaScriptFallback === "undefined"){
        config.webJavaScriptFallback = typeof config.web_javascript_fallback === "undefined"
            ? true
            : Boolean(config.web_javascript_fallback);
    }
    if(typeof config.canvasSelector === "undefined"){
        config.canvasSelector = 'canvas#nge';
    }
    if(typeof config.showFullScreenButton === "undefined"){
        config.showFullScreenButton = !config.is_capacitor;
    }
    return config;
}

export default async function launch(config){
    config = tweakConfig(config);
    // Both execution modes already pass main(String[] args) through the runtime.
    const overrides = config.appSettingsOverrides;
    const args = overrides && Object.keys(overrides).length ? ["--nge-settings=" + JSON.stringify(overrides)] : [];
    // Launch overrides can contain private invitation URLs. Do not log them.

    const canvas = document.querySelector(config.canvasSelector);
    if (config.offerFullscreen) showFullscreenButton(config, canvas, false);
    Binds.addEventListener("toggleFullscreen", (v) => {
        showFullscreenButton(config, canvas,v);
    });
    // Browsers only allow requestFullscreen() while handling a user gesture.
    // Remember the application preference and honor it on the next canvas click.
    canvas.addEventListener("click", () => requestAppFullscreen(canvas), true);
    canvas.addEventListener("touchend", () => requestAppFullscreen(canvas), {capture: true, passive: true});

    // make canvas always full screen
    let resizeTimeout = null;
    function resize() {
        if(resizeTimeout){
            clearTimeout(resizeTimeout);
        }
        resizeTimeout = setTimeout(()=>{
            const {width, height} = WindowHooks.layoutCanvas(canvas, config, window);
            const pixelRatio = Number.isFinite(window.devicePixelRatio) && window.devicePixelRatio > 0
                ? window.devicePixelRatio
                : 1;
            Binds.fireEvent("resizeRenderTarget", width, height, pixelRatio);
            resizeTimeout = null;
        },100);     
    }
    window.addEventListener('resize', resize);
    window.visualViewport?.addEventListener('resize', resize);
    WindowHooks.layoutCanvas(canvas, config, window);
    canvas.addEventListener('resize', resize);

    // listen to loss of webgl context
    canvas.addEventListener("webglcontextlost", (event) => {
        event.preventDefault();
        console.warn("WebGL context lost");
        render = false;
        Binds.fireEvent("webglcontextlost");
    });

    canvas.addEventListener("webglcontextrestored", (event) => {
        console.info("WebGL context restored");
        render = true;
        Binds.fireEvent("webglcontextrestored");
    });

    let worker = null;
    let runInWorker = false;
    let renderTarget = canvas;
    if (config.enableWebWorker) {
        const missing = findMissingWebWorkerRequirements(globalThis, canvas);
        if (missing.length > 0) {
            console.warn(
                `NGE web: Web Worker cannot be used because these requirements are unavailable: ${missing.join(", ")}. `
                + "Falling back to the main thread."
            );
        } else {
            try {
                worker = new Worker("./worker.js", { type: "module" });
                worker.addEventListener("error", event => {
                    console.error("NGE worker error", event.message, event.error);
                });
                worker.addEventListener("messageerror", event => {
                    console.error("NGE worker message error", event.data);
                });
                worker.addEventListener("message", event => {
                    if (event.data && event.data.type === "nge-worker-error") {
                        console.error(
                            `NGE worker ${event.data.kind}: ${event.data.message}`,
                            event.data.stack || ""
                        );
                        if (event.data.kind === "runtime") {
                            clearTimeout(loadingAnimationTimer);
                            renderLoadingAnimation();
                            loadingAnimation.textContent = event.data.message;
                        }
                    }
                });
                renderTarget = canvas.transferControlToOffscreen();
                runInWorker = true;
            } catch (error) {
                if (worker) {
                    worker.terminate();
                    worker = null;
                }
                console.warn(
                    "NGE web: Web Worker initialization failed. Falling back to the main thread.",
                    error
                );
            }
        }
    }

    // Report the selected runtime after capability checks, not just the requested preference.
    const execution = runInWorker ? "Web Worker" : config.enableWebWorker ? "Main thread (fallback)" : "Main thread";
    buildLabel = config.webBuild ? `Build ${config.webBuild} · ${config.webRuntime} · ${execution}` : execution;

    // Bind client actions
    bind(canvas, renderTarget, config.launchGamepad);


    // Start anim loop trigger
    animLoop();

    // resize canvas the first time the backend comes alive
    let firstPing = true;
    Binds.addEventListener("ping", () => {
        if (!firstPing) return;
        resize();
        firstPing = false;
    })


       
    canvas.style.visibility = 'visible';
    console.log("Starting nge...");
    renderLoadingAnimation();
    if (runInWorker) {
        console.info("NGE web: executing on a Web Worker with SharedArrayBuffer.");
        Binds.addEventListener("ready", () => {
            console.log("NGE worker is ready");
            Binds.fireEvent("main", { args, config }).then(() => {
                resize();
            })
        });
        Binds.registerWorker(worker);

    } else {
        console.info("NGE web: executing on the main thread.");
        const runtime = await loadRuntime(config);
        Binds.addEventListener("ready", () => {
            console.log(`Starting NGE with TeaVM ${runtime.backend}`);
            runtime.main(args);
            resize();
        });
        Binds.fireEvent("ready");
    }
    

}
