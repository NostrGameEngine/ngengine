import {test} from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import vm from 'node:vm';

const source = readFileSync(new URL('../../main/resources/org/ngengine/web/Window.js', import.meta.url), 'utf8');

function fixture(userAgent = 'iPhone') {
    const handlers = {}, events = [];
    const addEventListener = (name, fn) => { handlers[name] = fn; };
    const document = {addEventListener, documentElement: {style: {}}};
    const window = {addEventListener, document, navigator: {userAgent}, innerWidth: 390, innerHeight: 844};
    const canvas = {
        style: {}, width: 2532, height: 1170, addEventListener,
        getBoundingClientRect: () => ({left: 5, top: 8, width: window.innerWidth, height: window.innerHeight})
    };
    const env = {document, window, Binds: {fireEvent: (...args) => events.push(args)}};
    vm.runInNewContext(source.replace(/^import Binds.*$/m, '').replace('export default', 'globalThis.hooks ='), env);
    env.hooks.bindListeners(canvas, canvas);
    const layout = (orientation, mode = 1) => env.hooks.layoutCanvas(canvas,
        {ScreenOrientation: orientation, DisplayScaleMode: mode}, window);
    return {window, canvas, handlers, events, layout};
}

test('right click reaches the game without opening the browser menu', () => {
    const {handlers, events} = fixture('Desktop');
    let prevented = false;
    handlers.mousedown({button: 2, clientX: 45, clientY: 72});
    handlers.contextmenu({preventDefault() { prevented = true; }});
    handlers.mouseup({button: 2, clientX: 45, clientY: 72});
    assert.equal(prevented, true);
    assert.deepEqual(events.map(([type, event]) => [type, event.button]), [['mousedown', 2], ['mouseup', 2]]);
});

test('mobile landscape rotates the game and maps touches including release in logical units', () => {
    const {window, canvas, handlers, events, layout} = fixture();
    assert.equal(layout('landscape').width, 844);
    assert.match(canvas.style.transform, /rotate\(90deg\)/);
    const point = {identifier: 4, clientX: 65, clientY: 708};
    handlers.touchstart({touches: [point]});
    handlers.touchend({touches: [], changedTouches: [point]});
    for (const p of [events[0][1].touches[0], events[1][1].changedTouches[0]]) {
        assert.deepEqual([p.identifier, p.clientX, p.clientY], [4, 700, 60]);
    }
    window.innerWidth = 844;
    window.innerHeight = 390;
    assert.equal(layout('landscape').rotated, false);
    assert.equal(canvas.style.transform, '');
    assert.equal(events.at(-1)[0], 'inputreset');
    assert.equal(layout('portrait').rotated, true);
});

test('a rotated stick drag keeps its pointer and logical position when a second finger taps', () => {
    const {handlers, events, layout} = fixture();
    layout('landscape');
    const stick = {identifier: 5, clientX: 225, clientY: 130};
    const drag = {...stick, clientY: 176};
    const start = {identifier: 9, clientX: 29, clientY: 497};
    handlers.touchstart({touches: [stick], changedTouches: [stick]});
    handlers.touchmove({touches: [drag], changedTouches: [drag]});
    handlers.touchstart({touches: [drag, start], changedTouches: [start]});
    handlers.touchend({touches: [drag], changedTouches: [start]});
    handlers.touchend({touches: [], changedTouches: [drag]});
    assert.deepEqual(events.map(([, event]) => {
        const p = event.changedTouches[0];
        return [p.identifier, p.clientX, p.clientY];
    }), [[5, 122, 220], [5, 168, 220], [9, 489, 24], [9, 489, 24], [5, 168, 220]]);
});

test('no rotation on desktop or automatic orientation; framebuffer coordinates scale once', () => {
    assert.equal(fixture('Desktop').layout('landscape').rotated, false);
    const {handlers, events, layout} = fixture();
    assert.equal(layout('auto').rotated, false);
    layout('landscape', 0);
    handlers.mousemove({clientX: 65, clientY: 708, movementX: 2, movementY: -3});
    const e = events.at(-1)[1];
    assert.deepEqual([e.clientX, e.clientY, e.movementX, e.movementY], [2100, 180, -9, 6]);
});
