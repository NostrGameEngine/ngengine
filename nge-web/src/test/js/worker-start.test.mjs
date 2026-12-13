import assert from 'node:assert/strict';
import {readFile} from 'node:fs/promises';
import test from 'node:test';
import vm from 'node:vm';

test('main is acknowledged before the game exits and a later failure reaches the page', async () => {
    const source = await readFile(new URL('../../main/resources/worker.js', import.meta.url), 'utf8');
    let launch, stop, args;
    const events = [];
    vm.runInNewContext(source.replace(/^import .*;$/gm, ''), {
        console: {log() {}},
        self: {addEventListener() {}, postMessage: event => events.push(event)},
        Binds: {addEventListener: (_, listener) => { launch = listener; }, fireEvent() {}},
        loadRuntime: async () => ({backend: 'wasm-gc', main(value) {
            args = value;
            return new Promise((_, reject) => { stop = reject; });
        }})
    });
    const input = ['local'];
    assert.equal(launch({args: input}), undefined);
    await new Promise(resolve => setImmediate(resolve));
    assert.equal(args, input);
    assert.equal(events.length, 0);
    stop('test failure');
    await new Promise(resolve => setImmediate(resolve));
    assert.equal(events[0].kind, 'runtime');
    assert.equal(events[0].message, 'test failure');
});
