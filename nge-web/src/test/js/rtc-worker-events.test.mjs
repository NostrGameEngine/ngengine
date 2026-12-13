import assert from 'node:assert/strict';
import {readFile} from 'node:fs/promises';
import test from 'node:test';
import vm from 'node:vm';

test('worker RTC proxies deliver standard events as well as legacy event properties', async () => {
    const listeners = new Map(), calls = [];
    const Binds = {
        addEventListener(name, fn) { if (!listeners.has(name)) listeners.set(name, []); listeners.get(name).push(fn); },
        async fireEvent(...args) { calls.push(args); }
    };
    const fire = (name, ...args) => listeners.get(name)?.forEach(fn => fn(...args));
    const source = await readFile(new URL('../../main/resources/org/ngengine/web/WebRTCProxy.js', import.meta.url), 'utf8');
    class WorkerGlobalScope {}
    const self = new WorkerGlobalScope();
    const install = vm.runInNewContext(source.replace(/^import .*;$/m, '').replace('export default { inject, bind};', 'inject'),
        {self, WorkerGlobalScope, Binds, Event, EventTarget, console});
    await install();
    const conn = new self.RTCPeerConnection({});
    const channel = conn.createDataChannel('orders', {ordered: false});
    let standard = 0, legacy = 0, payload;
    const onOpen = () => standard++;
    channel.addEventListener('open', onOpen);
    channel.onopen = () => legacy++;
    channel.addEventListener('message', e => { payload = e.data; });
    await new Promise(resolve => setImmediate(resolve));
    assert.ok(calls.some(([name, , , label, options]) => name === 'rtcCreateDataChannel' && label === 'orders' && !options.ordered));
    fire('rtcOnDataChannelStateChange', channel.id, 'open');
    assert.equal(channel.readyState, 'open');
    assert.equal(standard, 1);
    assert.equal(legacy, 1);
    channel.removeEventListener('open', onOpen);
    fire('rtcOnDataChannelMessage', channel.id, {data: 'received'});
    assert.equal(payload, 'received');
    conn.addEventListener('icecandidate', e => { payload = e.candidate.candidate; }, {once: true});
    fire('rtcOnIceCandidate', conn.id, {candidate: 'candidate'});
    assert.equal(payload, 'candidate');
});
