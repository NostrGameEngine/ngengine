import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import vm from 'node:vm';

const source = readFileSync(new URL('../../main/resources/splash.js', import.meta.url), 'utf8');

async function launcher(config, capacitor, hasToggle = true, serviceWorker) {
    const toggle = { checked: false, disabled: true };
    let play;
    let launched;
    const preload = [];
    const button = { addEventListener: (event, callback) => { play = callback; } };
    const splash = { querySelector: selector => selector === '#useWebWorker'
        ? (hasToggle ? toggle : null) : button };
    const context = vm.createContext({
        console,
        window: { addEventListener() {}, location: new URL('https://game.test/play/') },
        navigator: serviceWorker ? { serviceWorker } : {},
        sessionStorage: { removeItem() {} },
        URL,
        setTimeout, clearTimeout,
        document: { querySelector: () => splash },
        ...(capacitor ? { Capacitor: capacitor } : {})
    });
    vm.runInContext(source, context);
    context.loadConfig = async () => config;
    if (!serviceWorker) context.startPreloader = async (...args) => { preload.push(args.slice(1)); return true; };
    context.updateProgress = () => {};
    context.ready = () => {};
    context.launchWebApp = (_splash, effective) => { launched = effective; };
    await context.main();
    return { toggle, preload, autoLaunch: launched, play: () => { play(); return launched; } };
}

test('worker toggle follows app settings and launcher defaults', async () => {
    for (const [config, expected] of [
        [{}, true],
        [{ enable_web_worker: false }, false],
        [{ enable_web_worker: true }, true],
        [{ enableWebWorker: false, enable_web_worker: true }, false],
        [{ enableWebWorker: true, enable_web_worker: false }, true],
        [{ is_capacitor: true }, false],
        [{ is_capacitor: true, enable_web_worker: true }, true]
    ]) {
        const { toggle } = await launcher(config);
        assert.equal(toggle.checked, expected);
        assert.equal(toggle.disabled, false);
    }
    assert.equal((await launcher({}, { getPlatform: () => 'ios' })).toggle.checked, false);
    assert.equal((await launcher({}, { getPlatform: () => 'web' })).toggle.checked, true);
});

test('Play applies both override aliases without changing the original configuration', async () => {
    for (const original of [true, false]) {
        const config = Object.freeze({ enableWebWorker: original, enable_web_worker: original, FrameRate: 180 });
        const { toggle, play } = await launcher(config);
        toggle.checked = !original;
        const effective = play();
        assert.equal(effective.enableWebWorker, !original);
        assert.equal(effective.enable_web_worker, !original);
        assert.equal(effective.FrameRate, 180);
        assert.equal(config.enableWebWorker, original);
        assert.equal((await launcher(config)).toggle.checked, original);
    }
});

test('custom launch pages without a toggle retain their existing configuration', async () => {
    const config = { enable_web_worker: false };
    assert.equal((await launcher(config, undefined, false)).play(), config);
});

test('loose exports with auto-skip launch without waiting for a worker or a click', async () => {
    const config = { auto_skip_preload: true, enable_web_worker: false };
    const state = await launcher(config);
    assert.equal(state.autoLaunch, config);
    assert.equal(state.preload.length, 0);
});

test('bundled auto-skip waits for control but never queues a bulk preload', async () => {
    const steps = [];
    const serviceWorker = {
        async register(path) {
            steps.push(path);
            return { update: async () => { steps.push('update'); } };
        },
        get ready() {
            steps.push('ready');
            this.controller = { postMessage: message => steps.push(message.type) };
            return Promise.resolve();
        },
        addEventListener() {}
    };
    const config = { autoSkipPreload: true, bundle: 'game.zip' };
    assert.equal((await launcher(config, undefined, true, serviceWorker)).autoLaunch, config);
    assert.deepEqual(steps, ['/play/sw.js', 'update', 'ready']);
});

test('a fresh service worker installs without a second update request', async () => {
    const steps = [];
    const worker = { state: 'installing', addEventListener(_, listener) {
        queueMicrotask(() => { this.state = 'activated'; steps.push('activated'); listener(); });
    }, removeEventListener() {} };
    const serviceWorker = {
        async register() { return { installing: worker, update: async () => { steps.push('update'); } }; },
        get ready() {
            this.controller = { postMessage: message => steps.push(message.type) };
            return Promise.resolve();
        },
        addEventListener() {}
    };
    const config = { autoSkipPreload: true, bundle: 'game.zip' };
    assert.equal((await launcher(config, undefined, true, serviceWorker)).autoLaunch, config);
    assert.deepEqual(steps, ['activated']);
});

test('a rejected service worker leaves a visible reason and a retry without starting Wasm', async () => {
    let retryClick;
    const title = {}, detail = {}, retry = {addEventListener(_, cb) { retryClick = cb; }};
    const button = { cloneNode: () => retry, replaceWith(replacement) { assert.equal(replacement, retry); } };
    const splash = {querySelector: name => ({h2:title, '.lastIndexed':detail, 'button#play':button})[name]};
    const context = vm.createContext({console: {error() {}}, URL,
        window: {location:new URL('https://game.test/play/'), addEventListener() {}},
        navigator: {serviceWorker: {addEventListener() {}, async register() { throw Error('SSL certificate error'); }}}});
    vm.runInContext(source, context);
    assert.equal(await context.startPreloader(splash, true), false);
    assert.match(title.textContent, /service worker/);
    assert.match(detail.textContent, /SSL certificate error/);
    assert.equal(retry.disabled, false);
    assert.equal(typeof retryClick, 'function');
});
