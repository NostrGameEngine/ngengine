import Binds from './WebBindsHub.js';

// A Wasm worker cannot transfer a Safari touch activation to the page.
// Ask for an explicit native paste only when an actual read was requested.
let pendingPaste;
function manualPaste() {
    if (pendingPaste) return pendingPaste;
    const italian = navigator.language?.startsWith("it");
    pendingPaste = new Promise(resolve => {
        const panel = document.createElement("dialog");
        const field = document.createElement("input");
        const cancel = document.createElement("button");
        const accept = document.createElement("button");
        panel.style.cssText = "background:#152b2c;color:#efe0b5;border:2px solid #ac8849;border-radius:12px;max-width:80vw;font:16px system-ui";
        field.type = "text";
        field.autocomplete = "off";
        field.spellcheck = false;
        field.style.cssText = "display:block;font:16px system-ui;width:100%;margin:16px 0;padding:10px;box-sizing:border-box;user-select:text;-webkit-user-select:text";
        const instruction = italian ? "Tieni premuto nel campo e scegli Incolla." : "Press and hold in the field and choose Paste.";
        field.setAttribute("aria-label", instruction);
        cancel.textContent = italian ? "Annulla" : "Cancel";
        accept.textContent = "OK";
        for (const b of [cancel, accept]) b.style.cssText = "font:inherit;padding:10px 18px;margin-right:8px";
        for (const type of ["mousedown", "mouseup", "keydown", "keypress", "keyup"]) {
            panel.addEventListener(type, event => event.stopPropagation());
        }
        panel.append(instruction, field, cancel, accept);
        panel.addEventListener("close", () => {
            const value = panel.returnValue === "ok" ? field.value : "";
            panel.remove();
            resolve(value);
        }, {once: true});
        cancel.onclick = () => panel.close();
        accept.onclick = () => panel.close("ok");
        field.onkeydown = event => {
            if (event.key === "Enter") panel.close("ok");
        };
        document.body.appendChild(panel);
        panel.showModal();
        field.focus();
    }).finally(() => { pendingPaste = null; });
    return pendingPaste;
}

async function readText() {
    try {
        if (navigator.clipboard?.readText) return await navigator.clipboard.readText();
    } catch (error) {
        if (error.name !== "NotAllowedError" && error.name !== "SecurityError") throw error;
    }
    return manualPaste();
}

async function inject() {
    if (typeof document !== "undefined") {
        globalThis.ngeClipboard ??= {
            readText,
            writeText: async text => navigator.clipboard.writeText(text)
        };
    } else {
        globalThis.ngeClipboard ??= {
            readText: () => Binds.fireEvent("clipboardReadText"),
            writeText: text => Binds.fireEvent("clipboardWriteText", text)
        };
    }
}

function bind() {
    Binds.addEventListener("clipboardWriteText", async text => navigator.clipboard.writeText(text));
    Binds.addEventListener("clipboardReadText", readText);
}

export default { inject, bind };
