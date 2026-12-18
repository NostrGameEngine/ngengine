import { readFileSync } from 'node:fs';
import vm from 'node:vm';
import assert from 'node:assert/strict';
import { test } from 'node:test';

// Keep ended events queued after stop(), as in Web Audio across a worker bridge.
function renderer() {
    const listeners = new Map();
    const events = [];
    const nodes = [];
    const gestures = new Map();
    let resumes = 0;
    let audioContext;
    class Node {
        playbackRate = { value: 1 };
        gain = { value: 1 };
        connect() {}
        disconnect() {}
        setOrientation() {}
        setPosition() {}
        start(when, offset) { this.started = true; this.when = when; this.offset = offset; }
        stop() { assert.ok(this.started, 'Cannot stop an unstarted source'); }
        addEventListener(name, callback) { this.ended = callback; }
    }
    class Context {
        currentTime = 0;
        destination = {};
        state = 'suspended';
        constructor() { audioContext = this; }
        async resume() { resumes++; this.state = 'running'; }
        createConvolver() { return new Node(); }
        createPanner() { return new Node(); }
        createGain() { return new Node(); }
        createBufferSource() { const node = new Node(); nodes.push(node); return node; }
        createBuffer(channels, length, rate) {
            return { length, duration: length / rate, copyToChannel() {} };
        }
        close() {}
    }
    const source = readFileSync(new URL('../../main/resources/org/ngengine/web/AudioRenderer.js', import.meta.url), 'utf8')
        .replace('import Binds from "./WebBindsHub.js";', '')
        .replace('export default {', 'globalThis.renderer = {');
    const document = { hidden: false, addEventListener: (name, callback) => gestures.set(name, callback) };
    const context = vm.createContext({
        window: { document, AudioContext: Context, addEventListener: (name, callback) => gestures.set(name, callback) },
        Binds: {
            addEventListener: (name, callback) => listeners.set(name, callback),
            notify: (...args) => { events.push(args); }
        }
    });
    vm.runInContext(source, context);
    context.renderer.bind();
    const call = (name, ...args) => listeners.get(name)(...args);
    call('createAudioContext', 44100, 1);
    call('createAudioSource', 1, 2);
    return { call, events, nodes, gestures, document, audioContext, resumes: () => resumes };
}

test('returning from another app restores interrupted audio without restarting or unpausing sources', () => {
    const { call, audioContext, document, gestures, nodes, resumes } = renderer();
    audioContext.state = 'running';
    call('playAudioSource', 1, 2);
    call('createAudioSource', 1, 3);
    call('playAudioSource', 1, 3);
    call('pauseAudioSource', 1, 3);
    const before = nodes.length;
    document.hidden = true;
    audioContext.state = 'interrupted';
    audioContext.onstatechange();
    gestures.get('visibilitychange')();
    gestures.get('focus')();
    assert.equal(resumes(), 0);
    document.hidden = false;
    gestures.get('visibilitychange')();
    gestures.get('focus')();
    assert.equal(resumes(), 1);
    assert.equal(nodes.length, before);
    assert.equal(audioContext.nge.sources[3].started, false);
});

test('restores late interruptions and ignores freed contexts', async () => {
    const { call, audioContext, gestures, resumes } = renderer();
    gestures.get('pageshow')();
    await Promise.resolve();
    audioContext.state = 'interrupted';
    audioContext.onstatechange();
    assert.equal(resumes(), 2);
    call('freeAudioContext', 1);
    assert.equal(audioContext.onstatechange, null);
    audioContext.state = 'suspended';
    gestures.get('focus')();
    assert.equal(resumes(), 2);
});

test('a blocked automatic resume can be retried on a real touch', async () => {
    const { audioContext, gestures, resumes } = renderer();
    const resume = audioContext.resume;
    let attempts = 0;
    audioContext.resume = () => { attempts++; return new Promise(() => {}); };
    gestures.get('focus')();
    gestures.get('pageshow')();
    assert.equal(attempts, 1);
    audioContext.resume = () => Promise.reject(new Error('user activation required'));
    gestures.get('pointerup')({ isTrusted: true });
    await Promise.resolve();
    audioContext.resume = resume;
    gestures.get('touchend')({ isTrusted: true });
    assert.equal(resumes(), 1);
});

test('auto-started audio resumes on the first trusted gesture', () => {
    const { gestures, resumes } = renderer();
    gestures.get('click')({ isTrusted: false });
    assert.equal(resumes(), 0);
    gestures.get('keydown')({ isTrusted: true });
    gestures.get('click')({ isTrusted: true });
    assert.equal(resumes(), 1);
});

test('natural completion emits one ended notification', () => {
    const { call, events, nodes } = renderer();
    call('playAudioSource', 1, 2);
    nodes[0].ended();
    assert.deepEqual(events, [['audioSourceEnded', 1, 2]]);
});

for (const action of ['pauseAudioSource', 'freeAudioSource', 'freeAudioContext']) {
    test(`queued ended event after ${action} is ignored`, () => {
        const { call, events, nodes } = renderer();
        call('playAudioSource', 1, 2);
        call(action, 1, 2);
        nodes[0].ended();
        assert.deepEqual(events, []);
    });
}

test('context cleanup accepts sources that never started', () => {
    const { call } = renderer();
    call('freeAudioContext', 1);
});

test('streamed PCM starts after priming, queues gaplessly and finishes only after drain', () => {
    const { call, events, nodes } = renderer();
    call('createAudioSource', 1, 3, true);
    call('setAudioPositional', 1, 3, true);
    call('playAudioSource', 1, 3);
    const channels = [new Float32Array(400)];
    call('queueAudioChunk', 1, 3, channels, 8000);
    assert.equal(nodes.length, 1, 'one chunk must not start playback');
    call('queueAudioChunk', 1, 3, channels, 8000);
    assert.equal(nodes[2].when, nodes[1].when + 0.05);
    call('finishAudioStream', 1, 3);
    assert.deepEqual(events, []);
    nodes[1].ended();
    assert.deepEqual(events, [['audioChunkPlayed', 1, 3, 400]]);
    nodes[2].ended();
    assert.deepEqual(events.slice(1), [['audioChunkPlayed', 1, 3, 400], ['audioSourceEnded', 1, 3]]);
});

test('stream pause and pitch changes keep unread samples and retire stale events', () => {
    const { call, events, nodes, audioContext } = renderer();
    call('createAudioSource', 1, 3, true);
    call('setAudioPositional', 1, 3, true);
    call('playAudioSource', 1, 3);
    const channels = [new Float32Array(800)];
    call('queueAudioChunk', 1, 3, channels, 8000);
    call('queueAudioChunk', 1, 3, channels, 8000);
    audioContext.currentTime = nodes[1].when + 0.05;
    call('pauseAudioSource', 1, 3);
    nodes[1].ended();
    nodes[2].ended();
    assert.deepEqual(events, []);
    call('setAudioPitch', 1, 3, 2);
    call('playAudioSource', 1, 3);
    assert.ok(Math.abs(nodes[3].offset - 0.05) < 1e-8);
    assert.equal(nodes[3].playbackRate.value, 2);
    assert.ok(Math.abs(nodes[4].when - nodes[3].when - 0.025) < 1e-8);
    call('freeAudioSource', 1, 3);
    nodes[3].ended();
    assert.deepEqual(events, []);
});

test('scheduled music bridges a render stall and refills without restarting the track', () => {
    const { call, events, nodes, audioContext } = renderer();
    call('createAudioSource', 1, 3, true);
    call('playAudioSource', 1, 3);
    const pcm = [new Float32Array(500), new Float32Array(500)];
    const submit = () => call('queueAudioChunk', 1, 3, pcm, 8000);
    for (let i = 0; i < 15; ++i) submit();
    assert.equal(nodes.length, 1, 'do not start music with less than the initial reserve');
    submit();
    assert.equal(nodes.length, 17);
    // A long cold-start frame immediately after the first audible block.
    audioContext.currentTime = nodes[1].when + 0.85;
    for (let i = 16; i < 32; ++i) submit();
    const scheduled = nodes.slice(1);
    assert.equal(scheduled.length, 32);
    // AudioContext keeps playing even while JavaScript cannot process ended events.
    audioContext.currentTime = scheduled[0].when + 0.85;
    for (const node of scheduled) {
        if (node.when + 1 / 16 <= audioContext.currentTime) node.ended();
    }
    assert.equal(events.length, 13);
    assert.ok(events.every(([kind]) => kind === 'audioChunkPlayed'));
    for (let i = 0; i < 13; ++i) submit();
    for (let i = 2; i < nodes.length; ++i) {
        assert.ok(Math.abs(nodes[i].when - nodes[i - 1].when - 1 / 16) < 1e-8);
    }
});

test('a short non-positional track starts at EOF even below the music priming threshold', () => {
    const { call, nodes, events } = renderer();
    call('createAudioSource', 1, 3, true);
    call('playAudioSource', 1, 3);
    call('queueAudioChunk', 1, 3, [new Float32Array(400)], 8000);
    call('finishAudioStream', 1, 3);
    assert.equal(nodes.length, 2);
    nodes[1].ended();
    assert.deepEqual(events, [['audioChunkPlayed', 1, 3, 400], ['audioSourceEnded', 1, 3]]);
});

test('four quarter-second blocks prime music and an underrun resumes with the first new block', () => {
    const { call, nodes, audioContext } = renderer();
    call('createAudioSource', 1, 3, true);
    call('playAudioSource', 1, 3);
    const submit = () => call('queueAudioChunk', 1, 3, [new Float32Array(2000)], 8000);
    for (let i = 0; i < 3; ++i) submit();
    assert.equal(nodes.length, 1);
    submit();
    assert.equal(nodes.length, 5);
    audioContext.currentTime = nodes[4].when + 0.5;
    for (const node of nodes.slice(1)) node.ended();
    submit();
    assert.equal(nodes.length, 6);
    assert.equal(nodes[5].when, audioContext.currentTime + 0.015);
});
