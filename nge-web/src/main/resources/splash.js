const CONFIG_PATH = "ngeapp.json";

let updateComplete = false;

function formatBytes(value) {
    if (value == null || !Number.isFinite(value) || value < 0) return "";
    if (value === 0) return "0 B";
    const units = ["B", "KiB", "MiB", "GiB", "TiB"];
    const unitIndex = Math.min(
        units.length - 1,
        Math.floor(Math.log(value) / Math.log(1024))
    );
    const scaled = value / Math.pow(1024, unitIndex);
    const digits = scaled >= 100 || unitIndex === 0 ? 0 : (scaled >= 10 ? 1 : 2);
    return `${scaled.toFixed(digits)} ${units[unitIndex]}`;
}

// update the splash screen progress bar
function updateProgress(
    splashEl,
    lastFile,
    done,
    total,
    doneBytes,
    totalBytes,
    status,
    buttonLabel,
    complete
){
    if(updateComplete)return;
    if(complete)updateComplete = true;
    const infoLast = splashEl.querySelector(".lastIndexed");
    const titleEl = splashEl.querySelector("h2");
    const progressBar = splashEl.querySelector("progress");
    const button = splashEl.querySelector("button#play");
    const infoFiles = splashEl.querySelector(".files");
    const infoSizes = splashEl.querySelector(".size");

    if(titleEl) titleEl.textContent = status;
    if(infoLast) {
        const maxLen = 32;
        let lastFileShort = lastFile;
        if(lastFile.length > maxLen) {
            const extIndex = lastFile.lastIndexOf('.');
            const ext = extIndex >=0 ? lastFile.substring(extIndex) : '';
            const name = extIndex >=0 ? lastFile.substring(0, extIndex) : lastFile;
            if(name.length > maxLen - ext.length - 3) {
                lastFileShort = name.substring(0, (maxLen - ext.length - 3)/2) + "..." + name.substring(name.length - (maxLen - ext.length - 3)/2) + ext;
            }
        }
        infoLast.textContent = lastFileShort;
    }

    if(done !=null && total != null) {
        if(infoFiles){
            const v = done + "/" + total;
            infoFiles.textContent = v;
        }
    } else{
        if(infoFiles){
            infoFiles.textContent = " ";
        }
        if(progressBar) {
            progressBar.value = 100;
            progressBar.max = 100;
        }
    }

    if(doneBytes !=null && totalBytes != null && infoSizes) {
        const v = formatBytes(doneBytes) + " / " + formatBytes(totalBytes);
        infoSizes.textContent = v;
    } else if(infoSizes){
        infoSizes.textContent = " ";
    }
    if (progressBar) {
        let progress = 1.0;
        if (doneBytes != null && totalBytes != null && totalBytes > 0) {
            progress = doneBytes / totalBytes;
        } else if (done != null && total != null && total > 0) {
            progress = done / total;
        }
        progressBar.value = progress * 100;
        progressBar.max = 100;
    }

    if(button && buttonLabel) {
        button.textContent = buttonLabel;
        button.disabled = false;
    } else {
        button.textContent = "Loading...";
        button.disabled = true;
    }
}


// toggle the splash screen to ready state (=everything loaded)
async function ready(splashEl){
    updateProgress(splashEl, "", null, null, null, null, "Ready", "Play", true);
}

// load the config file
async function loadConfig(){
    const url = CONFIG_PATH;
    const config = await fetch(url).then(r=> r.json()).catch(e=>{
        console.warn("Failed to load config", e);
        return {};
    });
    return config;
}

function reportProgress(splashEl, data) {
    if (data.type === "preload-progress") {
        const canSkip = data.canSkip;
        const status = data.status || "Loading...";
        updateProgress(
            splashEl,
            data.last || "",
            data.done,
            data.total,
            data.doneBytes,
            data.totalBytes,
            status,
            canSkip ? "Skip and Play" : null
        );

        if (data.complete === true || (data.complete === undefined
                && canSkip && data.done >= data.total)) {
            ready(splashEl);
        }
    }
}

async function withDeadline(operation) {
    let timer;
    try {
        return await Promise.race([operation, new Promise((_, reject) => {
            timer = setTimeout(() => reject(new Error("Service worker timed out")), 10000);
        })]);
    } finally { clearTimeout(timer); }
}

async function startPreloader(splashEl, autoSkip = false, config = {}) {
    const baseURL = new URL('./', window.location.href);
    let abandoned = false;
    try {
        const service = navigator.serviceWorker;
        if (!service) throw new Error("Service workers are unavailable");
        const serviceWorkerPath = new URL('sw.js', baseURL).pathname;
        const serviceWorkerScope = baseURL.pathname;
        let preloadController = null;

        const waitForActivation = (worker) => new Promise(resolve => {
            if (!worker || worker.state === "activated" || worker.state === "redundant") {
                resolve();
                return;
            }
            let timeout = null;
            const finish = () => {
                worker.removeEventListener("statechange", onStateChange);
                if (timeout != null) clearTimeout(timeout);
                resolve();
            };
            const onStateChange = () => {
                if (worker.state === "activated" || worker.state === "redundant") finish();
            };
            worker.addEventListener("statechange", onStateChange);
            timeout = setTimeout(finish, 10000);
        });

        const requestPreload = () => {
            if (abandoned) return false;
            const controller = service.controller;
            if (!controller) return false;
            if (preloadController === controller) return true;
            if (preloadController) {
                preloadController.postMessage({ type: "stop-preload" });
            }
            preloadController = controller;
            if (!autoSkip) {
                controller.postMessage({
                    type: "start-preload",
                    config: CONFIG_PATH
                });
            }
            return true;
        };

        service.addEventListener("message", (event) => {
            if (
                !event.source ||
                !(event.source instanceof ServiceWorker) ||
                event.origin !== location.origin ||
                (preloadController && event.source !== preloadController)
            ) return;


            if (!abandoned) reportProgress(splashEl, event.data);
        });


        service.addEventListener('controllerchange', () => {
            console.log('New service worker controller available');
            requestPreload();
        });

        const registration = await withDeadline(service.register(serviceWorkerPath, {
            scope: serviceWorkerScope,
            updateViaCache: "none"
        }));
        // A fresh worker is already installing the requested script. Only check again
        // when reusing an existing registration.
        if (!registration.installing && !registration.waiting) {
            await withDeadline(registration.update()).catch(error => {
                console.warn("Service worker update check failed", error);
            });
        }
        const installing = registration.installing || registration.waiting;
        await waitForActivation(installing);
        // ready never rejects, even when the script failed to install.
        if (!registration.active && installing?.state === "redundant") {
            throw new Error("The service worker failed to install");
        }
        await withDeadline(service.ready);
        if (!requestPreload()) throw new Error("This page is not controlled by the asset service worker");
        return true;
    } catch (error) {
        abandoned = true;
        console.warn("Service worker unavailable, using direct resource access", error);
    }

    if (!config.bundle) {
        await ready(splashEl);
        return true;
    }

    try {
        // The fetch hook is local to this realm. Keep the game and the resolver
        // together even if the user previously enabled the separate game worker.
        config.enableWebWorker = config.enable_web_worker = false;
        const toggle = splashEl.querySelector("#useWebWorker");
        if (toggle) {
            toggle.checked = false;
            toggle.disabled = true;
        }
        await import("./zip-core.js");
        await import("./asset-resolver.js");
        const preload = await globalThis.installNgeAssetFetch(
            baseURL.href, CONFIG_PATH, data => reportProgress(splashEl, data), globalThis.ngeAssetTransport);
        if (!autoSkip) await preload();
        return true;
    } catch (error) {
        console.error("Could not open game resources", error);
        updateProgress(splashEl, error.message || String(error), null, null, null, null,
            "Could not load game resources. Reload to retry.", null);
        return false;
    }
}

// launch the web app
async function launchWebApp(splashEl,config){
    // Only opt-in controls can override app settings. An empty value keeps the saved preference.
    const overrides = { ...config.appSettingsOverrides };
    for (const field of splashEl.querySelectorAll("[data-nge-setting]")) {
        const key = field.dataset.ngeSetting;
        if (!key || field.disabled || (field.type === "radio" && !field.checked)) continue;
        if (field.type === "checkbox") overrides[key] = field.checked;
        else if (field.type === "number") {
            if (Number.isFinite(field.valueAsNumber)) overrides[key] = field.valueAsNumber;
        } else if (field.value !== "") overrides[key] = field.value;
    }
    splashEl.remove();
    try {
        const module = await import("./launcher.js");
        await module.default({ ...config, appSettingsOverrides: overrides });
    } catch(e) {
        console.error("Failed to launch application", e);
        alert("Failed to launch application: " + e);
    }
}


async function main(){
    const splashEl = document.querySelector("#ngeSplash");
    if(!splashEl){
        console.warn("No splash element found");
        ready(splashEl);
        return;
    }
    const config = await loadConfig();
    if (config.webBuild) {
        const label = document.createElement("small");
        label.textContent = `Build ${config.webBuild} · ${config.webRuntime ?? config.web_runtime ?? "wasm-gc"}`;
        splashEl.appendChild(label);
    }
    const autoSkip = (config.autoSkipPreload ?? config.auto_skip_preload) === true;
    const autoStart = (config.autoStart ?? config.auto_start ?? autoSkip) === true;
    if (autoSkip && autoStart) {
        // A loose export can fetch everything on demand. A ZIP needs a
        // resource resolver, but not a cache scan or asset preload.
        if (!config.bundle || await startPreloader(splashEl, true, config)) {
            await launchWebApp(splashEl, config);
        }
        return;
    }

    const workerToggle = splashEl.querySelector("#useWebWorker");
    if (workerToggle) {
        workerToggle.checked = Boolean(config.enableWebWorker ?? config.enable_web_worker ?? false);
        workerToggle.disabled = false;
    }

    const button = splashEl.querySelector("button#play");
    let launchGamepad = null;
    button.addEventListener("click", () => {
        ready(splashEl);
        // An explicit main-thread requirement takes precedence over the worker toggle.
        const launchConfig = splashEl.hasAttribute?.("data-nge-main-thread")
            ? { ...config, enableWebWorker: false, enable_web_worker: false }
            : workerToggle ? { ...config, enableWebWorker: workerToggle.checked, enable_web_worker: workerToggle.checked }
            : config;
        launchWebApp(splashEl, launchGamepad ? { ...launchConfig, launchGamepad } : launchConfig);
    }, { once: true });
    if (typeof navigator.getGamepads === "function") {
        const previous = new Map();
        const poll = () => {
            if (!button.isConnected) return;
            let gamepads;
            try { gamepads = navigator.getGamepads() || []; } catch { return; }
            const current = new Map();
            for (const pad of gamepads) {
                if (!pad?.connected || pad.mapping !== "standard" || !pad.buttons?.length) continue;
                const pressed = pad.buttons[0].pressed || pad.buttons[0].value > .5;
                const prior = previous.get(pad.index);
                current.set(pad.index, { id: pad.id, pressed });
                if (pressed && !(prior?.id === pad.id && prior.pressed) && !button.disabled) {
                    launchGamepad = { index: pad.index, id: pad.id };
                    button.click();
                    return;
                }
            }
            previous.clear();
            for (const [index, pad] of current) previous.set(index, pad);
            button.toggleAttribute("data-gamepad", current.size > 0);
            requestAnimationFrame(poll);
        };
        requestAnimationFrame(poll);
    }

    updateProgress(splashEl, "", null, null, null, null, "Starting...", null);

    // The start gesture and bulk asset preloading are independent. ZIPs
    // need an active resource resolver before Play can be enabled.
    if (autoSkip) {
        if (!config.bundle || await startPreloader(splashEl, true, config)) await ready(splashEl);
        return;
    }

    await startPreloader(splashEl, false, config);

}





window.addEventListener('DOMContentLoaded', main);
