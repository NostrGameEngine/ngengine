import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import vm from "node:vm";

const splash = readFileSync(new URL("../../main/resources/splash.js", import.meta.url), "utf8");

test("splash overrides keep booleans and numbers and skip unset fields", async () => {
    const context = vm.createContext({ window: { addEventListener() {} }, console });
    vm.runInContext(splash.replace('await import("./launcher.js")',
        '({ default: config => globalThis.launched = config })'), context);
    const config = { appSettingsOverrides: { Language: "en", VSync: true } };
    const fields = [
        { dataset: { ngeSetting: "Language" }, value: "it" },
        { dataset: { ngeSetting: "VSync" }, type: "checkbox", checked: false },
        { dataset: { ngeSetting: "FrameRate" }, type: "number", valueAsNumber: 60 },
        { dataset: { ngeSetting: "BaseLanguage" }, value: "" },
        { dataset: { ngeSetting: "Width" }, value: "10", disabled: true }
    ];
    await context.launchWebApp({ querySelectorAll: () => fields, remove() {} }, config);
    assert.deepEqual({ ...context.launched.appSettingsOverrides }, { Language: "it", VSync: false, FrameRate: 60 });
    assert.deepEqual(config.appSettingsOverrides, { Language: "en", VSync: true });
});

function page(config) {
    const launches = [];
    const elements = { "#useWebWorker": { disabled: true }, "button#play": {
        disabled: true,
        addEventListener(type, fn) { if (type === "click") this.click = fn; }
    }};
    const context = vm.createContext({
        window: { addEventListener() {} }, navigator: { serviceWorker: {} },
        document: { querySelector: () => ({ querySelector: id => elements[id] }) },
        fetch: async () => ({ json: async () => config }),
        launches, console
    });
    vm.runInContext(splash + `
        launchWebApp = async (_, config) => launches.push(config);
        startPreloader = async (_, skip) => { if (!skip) throw Error("unwanted bulk preload"); return true; };
    `, context);
    return { context, launches, play: elements["button#play"], worker: elements["#useWebWorker"] };
}

for (const enabled of [true, false]) {
    test("manual Play with on-demand ZIP and worker " + enabled, async () => {
        const {context, launches, play, worker} = page({
            bundle: true, auto_skip_preload: true, auto_start: false, enable_web_worker: false
        });
        await context.main();
        assert.equal(launches.length, 0);
        assert.equal(play.disabled, false);
        assert.equal(play.textContent, "Play");
        assert.equal(worker.disabled, false);
        assert.equal(worker.checked, false);
        worker.checked = enabled;
        play.click();
        assert.equal(launches.length, 1);
        assert.equal(launches[0].enableWebWorker, enabled);
        assert.equal(launches[0].enable_web_worker, enabled);
    });
}

test("other auto-skip apps retain automatic startup", async () => {
    const {context, launches} = page({autoSkipPreload: true});
    await context.main();
    assert.equal(launches.length, 1);
});

test("an uncontrolled ZIP may not start with the Play button", async () => {
    const {context, launches, play} = page({autoSkipPreload:true, autoStart:false, bundle:true});
    context.startPreloader = async () => false;
    await context.main();
    assert.equal(play.disabled, true);
    assert.equal(launches.length, 0);
});
