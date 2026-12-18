import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import vm from "node:vm";

const source = readFileSync(new URL("../../main/resources/org/ngengine/web/ClipboardProxy.js", import.meta.url), "utf8")
    .replace("import Binds from './WebBindsHub.js';", "")
    .replace("export default { inject, bind };", "bind(); inject();");

function page(clipboard) {
    const listeners = {};
    const panels = [];
    const context = vm.createContext({
        navigator: { language: "it", clipboard },
        Binds: { addEventListener(name, fn) { listeners[name] = fn; } },
        document: {
            body: { appendChild(panel) { panels.push(panel); } },
            createElement() {
                return {
                    style: {}, setAttribute() {}, focus() {}, showModal() {},
                    append(...children) { this.children = children; },
                    addEventListener(event, fn) { this[event + "Listener"] = fn; },
                    remove() { panels.splice(panels.indexOf(this), 1); },
                    close(value) { this.returnValue = value; this.closeListener(); }
                };
            }
        }
    });
    vm.runInContext(source, context);
    return { listeners, panels, clipboard: context.ngeClipboard };
}

test("permitted clipboard reads do not display a prompt", async () => {
    const {listeners, clipboard, panels} = page({readText: async () => "invite"});
    assert.equal(await listeners.clipboardReadText(), "invite");
    assert.equal(await clipboard.readText(), "invite");
    assert.equal(panels.length, 0);
});

test("rejected worker reads reuse one manual paste dialog", async () => {
    const {listeners, panels} = page({readText: async () => { throw new DOMException("Denied", "NotAllowedError"); }});
    const result = Promise.all([listeners.clipboardReadText(), listeners.clipboardReadText()]);
    await new Promise(setImmediate);
    assert.equal(panels.length, 1);
    const [label, field, , accept] = panels[0].children;
    assert.match(label, /Incolla/);
    field.value = "invite";
    accept.onclick();
    assert.deepEqual(await result, ["invite", "invite"]);
    assert.equal(panels.length, 0);
});

test("cancel discards input when Clipboard API is absent and allows another attempt", async () => {
    const {clipboard, panels} = page();
    const result = clipboard.readText();
    const [, field, cancel] = panels[0].children;
    field.value = "discard";
    cancel.onclick();
    assert.equal(await result, "");
    const retry = clipboard.readText();
    const next = panels[0].children[1];
    next.value = "retry";
    next.onkeydown({key: "Enter"});
    assert.equal(await retry, "retry");
});
