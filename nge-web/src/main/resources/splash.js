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
    if (config.bundle && !("serviceWorker" in navigator)) {
        alert("This application requires a browser with Service Worker support.");
        throw new Error("Service workers required");
    }
    return config;
}


// start the  launcher
async function startPreloader(splashEl, autoSkip = false){
    if ('serviceWorker' in navigator) {
        const baseURL = new URL('./', window.location.href);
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
            const controller = navigator.serviceWorker.controller;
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

        navigator.serviceWorker.addEventListener("message", (event) => {
            if (
                !event.source ||
                !(event.source instanceof ServiceWorker) ||
                event.origin !== location.origin ||
                (preloadController && event.source !== preloadController)
            ) return;
            

            if (event.data.type === "preload-progress") {
                const canSkip = event.data.canSkip;
                const status = event.data.status || "Loading...";
                updateProgress(
                    splashEl,
                    event.data.last || "",
                    event.data.done,
                    event.data.total,
                    event.data.doneBytes,
                    event.data.totalBytes,
                    status,
                    canSkip ? "Skip and Play" : null
                );
                
                if (event.data.complete === true || (event.data.complete === undefined
                        && canSkip && event.data.done >= event.data.total)) {
                    ready(splashEl);
                }
            }
        });

     
        navigator.serviceWorker.addEventListener('controllerchange', () => {
            console.log('New service worker controller available');
            requestPreload();
        });

        try {
            const registration = await navigator.serviceWorker.register(serviceWorkerPath, {
                scope: serviceWorkerScope,
                updateViaCache: "none"
            });
            // A fresh worker is already installing the requested script. Only check again
            // when reusing an existing registration.
            if (!registration.installing && !registration.waiting) {
                await registration.update().catch(error => {
                    console.warn("Service worker update check failed", error);
                });
            }
            const installing = registration.installing || registration.waiting;
            await waitForActivation(installing);
            // ready never rejects, even when the script failed to install.
            if (!registration.active && installing?.state === "redundant") {
                throw new Error("The service worker failed to install");
            }
            let activationTimer;
            try {
                await Promise.race([navigator.serviceWorker.ready, new Promise((_, reject) => {
                    activationTimer = setTimeout(() => reject(new Error("Service worker activation timed out")), 15000);
                })]);
            } finally {
                clearTimeout(activationTimer);
            }
            if (!requestPreload()) {
                const reloadKey = "nge-service-worker-reload";
                if (!sessionStorage.getItem(reloadKey)) {
                    sessionStorage.setItem(reloadKey, "1");
                    console.log("No active service worker controller - reloading once");
                    window.location.reload();
                    return false;
                }
                throw new Error("Service worker is active but does not control this page");
            }
            sessionStorage.removeItem("nge-service-worker-reload");
        } catch(e) {
            console.error("Service worker registration failed", e);
            const title = splashEl.querySelector("h2");
            const detail = splashEl.querySelector(".lastIndexed");
            if (title) title.textContent = "Could not start the asset service worker";
            if (detail) detail.textContent = (e.message || String(e))
                + " Use localhost or HTTPS with a certificate trusted by this browser.";
            const retry = splashEl.querySelector("button#play");
            if (retry) {
                const replacement = retry.cloneNode(false);
                replacement.textContent = "Retry";
                replacement.disabled = false;
                replacement.addEventListener("click", () => window.location.reload());
                retry.replaceWith(replacement);
            }
            return false;
        }

        return true;
    } else {
        console.warn("Service workers are not supported.");
        ready(splashEl);
        return false;
    }

    
}

// launch the web app
async function launchWebApp(splashEl,config){
    splashEl.remove();
    try {
        const module = await import("./launcher.js");
        await module.default(config);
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
    if (autoSkip) {
        // A loose export can fetch everything on demand. A ZIP needs a
        // controlling service worker, but not a cache scan or asset preload.
        if (!config.bundle || await startPreloader(splashEl, true)) {
            await launchWebApp(splashEl, config);
        }
        return;
    }

    const workerToggle = splashEl.querySelector("#useWebWorker");
    if (workerToggle) {
        const isCapacitor = config.is_capacitor ?? (typeof Capacitor !== "undefined"
            && Capacitor.getPlatform && Capacitor.getPlatform() !== "web");
        workerToggle.checked = Boolean(config.enableWebWorker ?? config.enable_web_worker ?? !isCapacitor);
        workerToggle.disabled = false;
    }

    const button = splashEl.querySelector("button#play");
    button.addEventListener("click", (e) => {
        ready(splashEl);
        // Override both aliases for this launch only; leave the app configuration unchanged.
        const launchConfig = workerToggle ? {
            ...config,
            enableWebWorker: workerToggle.checked,
            enable_web_worker: workerToggle.checked
        } : config;
        launchWebApp(splashEl, launchConfig);
    });

    updateProgress(splashEl, "", null, null, null, null, "Starting...", null);

    await startPreloader(splashEl);
    
}





window.addEventListener('DOMContentLoaded', main);
