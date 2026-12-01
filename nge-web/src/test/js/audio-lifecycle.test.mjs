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
    const context = vm.createContext({
        window: { AudioContext: Context, addEventListener: (name, callback) => gestures.set(name, callback) },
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
    return { call, events, nodes, gestures, audioContext, resumes: () => resumes };
}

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
