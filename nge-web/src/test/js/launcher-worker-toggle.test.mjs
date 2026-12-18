import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import vm from 'node:vm';

const source = readFileSync(new URL('../../main/resources/splash.js', import.meta.url), 'utf8');

async function launcher(config, capacitor, hasToggle = true, serviceWorker, forceMainThread = false) {
    const toggle = { checked: false, disabled: true };
    let play;
    let launched;
    const preload = [];
    const button = { addEventListener: (event, callback) => { play = callback; } };
    const splash = { hasAttribute: name => forceMainThread && name === 'data-nge-main-thread',
        querySelector: selector => selector === '#useWebWorker'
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

test('direct and worker launches pass the same optional settings to main', async () => {
    const script = readFileSync(new URL('../../main/resources/launcher.js', import.meta.url), 'utf8');
    for (const useWorker of [false, true]) {
        const listeners = {};
        let args;
        const noop = () => {};
        const canvas = { addEventListener: noop, transferControlToOffscreen: noop, style: {} };
        const context = vm.createContext({
            console, setTimeout: noop,
            window: { addEventListener: noop }, document: { querySelector: () => canvas },
            Worker: class { addEventListener() {} },
            WindowHooks: { layoutCanvas: noop }, findMissingWebWorkerRequirements: () => [],
            Binds: {
                addEventListener: (key, fn) => { listeners[key] = fn; },
                registerWorker: () => listeners.ready(),
                async fireEvent(key, payload) {
                    if (key === 'main') args = payload.args;
                    else listeners[key]();
                }
            },
            loadRuntime: async () => ({ main: values => { args = values; } })
        });
        const launch = vm.runInContext(script.slice(script.indexOf('function tweakConfig('))
            .replace('export default ', '') + '\nfunction bind() {} function animLoop() {} function renderLoadingAnimation() {}\nlaunch', context);
        await launch({enableWebWorker: useWorker});
        assert.deepEqual([...args], []);
        await launch({enableWebWorker: useWorker, appSettingsOverrides: {Language: 'it'}});
        assert.deepEqual([...args], ['--nge-settings={"Language":"it"}']);
    }
});

test('worker toggle and direct launch agree on defaults and explicit overrides', async () => {
    const script = readFileSync(new URL('../../main/resources/launcher.js', import.meta.url), 'utf8');
    const tweakConfig = vm.runInNewContext(script.slice(script.indexOf('function tweakConfig('),
        script.indexOf('export default async function launch(')) + '\ntweakConfig');
    for (const [config, expected] of [
        [{}, false],
        [{ enable_web_worker: false }, false],
        [{ enable_web_worker: true }, true],
        [{ enableWebWorker: false, enable_web_worker: true }, false],
        [{ enableWebWorker: true, enable_web_worker: false }, true],
        [{ is_capacitor: true }, false],
        [{ is_capacitor: true, enable_web_worker: true }, true]
    ]) {
        const { toggle } = await launcher(config);
        assert.equal(tweakConfig({ ...config }).enableWebWorker, expected);
        assert.equal(toggle.checked, expected);
        assert.equal(toggle.disabled, false);
    }
    assert.equal((await launcher({}, { getPlatform: () => 'ios' })).toggle.checked, false);
    assert.equal((await launcher({}, { getPlatform: () => 'web' })).toggle.checked, false);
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

test('a main-thread requirement overrides either worker setting', async () => {
    const config = Object.freeze({ enableWebWorker: true, enable_web_worker: true });
    const effective = (await launcher(config, undefined, false, undefined, true)).play();
    assert.equal(effective.enableWebWorker, false);
    assert.equal(effective.enable_web_worker, false);
    assert.equal(config.enableWebWorker, true);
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

test('a rejected service worker uses direct ZIP access before enabling Play', async () => {
    const toggle = { checked: true, disabled: false };
    const splash = {querySelector: name => name === '#useWebWorker' ? toggle : null};
    let installed = false, started = false;
    const context = vm.createContext({console: {warn() {}, error() {}}, URL, setTimeout, clearTimeout,
        installNgeAssetFetch: async (scope, config) => {
            assert.equal(scope, 'https://game.test/play/');
            assert.equal(config, 'ngeapp.json');
            installed = true;
            return () => { started = true; };
        },
        window: {location:new URL('https://game.test/play/'), addEventListener() {}},
        navigator: {serviceWorker: {addEventListener() {}, async register() { throw Error('SSL certificate error'); }}}});
    vm.runInContext(source.replace('import("./zip-core.js")', 'null')
        .replace('import("./asset-resolver.js")', 'null'), context);
    const config = {bundle: 'app.zip', enable_web_worker: true};
    assert.equal(await context.startPreloader(splash, true, config), true);
    assert.equal(installed, true);
    assert.equal(started, false);
    assert.equal(toggle.checked, false);
    assert.equal(toggle.disabled, true);
    assert.equal(config.enable_web_worker, false);
    context.navigator = {};
    assert.equal(await context.startPreloader(splash, false, config), true);
    assert.equal(started, true);
});
