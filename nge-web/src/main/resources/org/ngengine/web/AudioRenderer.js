import Binds from "./WebBindsHub.js";

const instances = {};

// The page owns Web Audio even when the game loop runs in a worker. Resume the
// clock, not the sources: their offsets, queued PCM and deliberate pauses survive.
function resumeContext(ctx, gesture = false) {
    if (window.document.hidden || (ctx.state !== "suspended" && ctx.state !== "interrupted")) return;
    // Autoplay policy can leave a resume promise pending until the next real gesture.
    if (!gesture && ctx.nge.resuming) return;
    const request = ctx.resume();
    ctx.nge.resuming = request;
    const settled = () => {
        if (ctx.nge.resuming === request) ctx.nge.resuming = null;
    };
    request.then(settled, settled);
}

function restoreAudio() {
    for (const ctx of Object.values(instances)) resumeContext(ctx);
}
 
function createAudioContext(sampleRate, id){
    const options = {
        sampleRate,
        latencyHint: "interactive"
    };
    const Context = window.AudioContext || window.webkitAudioContext; 
    const ctx = new Context(options);
    ctx.nge = {};
    ctx.nge.buffers = {};
    ctx.nge.sources = {};    
    ctx.nge.convolver = ctx.createConvolver();
    ctx.nge.convolver.connect(ctx.destination);
    ctx.nge.env = false;

    instances[id] = ctx;
    // Safari can report an interruption after the visibility event has fired.
    ctx.onstatechange = () => {
        if (ctx.state === "interrupted") resumeContext(ctx);
    };
}


function freeAudioContext(id){
    const ctx = instances[id];
    if(ctx){
        ctx.onstatechange = null;
        ctx.nge.convolver.disconnect();
        for(const src of Object.values(ctx.nge.sources)){
            if (src.stream) {
                discardStreamNodes(src.stream);
                src.input.disconnect();
            } else if(src.node){
                if (src.started) src.node.stop();
                src.node.disconnect();
            }
            if(src.panner) src.panner.disconnect();
            if(src.gain) src.gain.disconnect();
        }
        ctx.nge.sources = {};
        ctx.nge.buffers = {};
        ctx.close();
        delete instances[id];
    }
}

function createAudioBuffer(ctxId, id,  f32channelData, lengthInSamples, sampleRate){
    const numChannels = f32channelData.length;
    const ctx = instances[ctxId];
    if(!ctx) throw new Error("Invalid context id");
    const audioBuffer = ctx.createBuffer(numChannels, lengthInSamples, sampleRate);
    for(let c=0;c<numChannels;c++){
        audioBuffer.copyToChannel(f32channelData[c], c, 0);
    }
    ctx.nge.buffers[id] = audioBuffer;
}
    
function freeAudioBuffer(ctxId, bufId){
    const ctx = instances[ctxId];
    if(!ctx) throw new Error("Invalid context id");
    if(ctx.nge.buffers[bufId]){
        delete ctx.nge.buffers[bufId];
    }
}

function createAudioSource(ctxId, id, streamed){
    const ctx = instances[ctxId];
    if(!ctx) throw new Error("Invalid context id");
    ctx.nge.sources[id] ={
        node: streamed ? null : ctx.createBufferSource(),
        input: streamed ? ctx.createGain() : null,
        stream: streamed ? { chunks: [], end: 0, finished: false, primed: false } : null,
        panner: ctx.createPanner(),
        gain: ctx.createGain(),

        loop: false,
        pausedAt: 0,
        startTime: 0,
        maxDistance: 10000,
        refDistance: 1,
        direction: [1,0,0],
        velocity: [0,0,0],
        position: [0,0,0],
        coneInnerAngle: 360,
        coneOuterAngle: 0,
        coneOuterGain: 0,
        pitch: 1,
        volume: 1,
        duration: 0,
        positional: false,
        started: false,
        reconnectionNeeded: true
        
    };
}

function freeAudioSource(ctxId, srcId){
    const ctx = instances[ctxId];
    if(!ctx) throw new Error("Invalid context id");
    const src = ctx.nge.sources[srcId];
    if(src){
        delete ctx.nge.sources[srcId];
        if (src.stream) {
            discardStreamNodes(src.stream);
            src.input.disconnect();
        }
        if(src.node && src.started){
            src.node.stop();
        }
        if(src.node) src.node.disconnect();
        if(src.panner) src.panner.disconnect();
        if(src.gain) src.gain.disconnect();
    }
}



function applyProperties(ctxId, srcId){
    const ctx = instances[ctxId];
    if(!ctx) throw new Error("Invalid context id");
    const src = ctx.nge.sources[srcId];
    if(!src) throw new Error("Invalid source id");
    
    if(src.reconnectionNeeded){
        const input = src.input || src.node;
        if(src.positional){
            input.disconnect();
            src.panner.disconnect();
            src.gain.disconnect();
            input.connect(src.panner);
            src.panner.connect(src.gain);
            if(!ctx.nge.env){
                src.gain.connect(ctx.destination);
            } else {
                src.gain.connect(ctx.nge.convolver);
            }
        } else {
            input.disconnect();
            src.panner.disconnect();
            src.gain.disconnect();
            input.connect(src.gain);
            if(!ctx.nge.env){
                src.gain.connect(ctx.destination);
            } else {
                src.gain.connect(ctx.nge.convolver);
            }
        }
        src.reconnectionNeeded = false;
    }

    src.panner.maxDistance = src.maxDistance;
    src.panner.refDistance = src.refDistance;
    src.panner.setOrientation(...src.direction);
    src.panner.setPosition(...src.position);
    // TODO velocity
    src.panner.coneInnerAngle = src.coneInnerAngle;
    src.panner.coneOuterAngle = src.coneOuterAngle;
    src.panner.coneOuterGain = src.coneOuterGain;
    src.gain.gain.value = src.volume;
    if (src.stream) return;

    if(src.duration){
        src.node.loop = src.loop;
        src.node.loopEnd = src.duration;
        src.node.loopStart = 0;
    } else {
        src.node.loop = false;
    }
    src.node.playbackRate.value = src.pitch;

    if(src.node.buffer !== src.buffer){
        src.node.buffer = src.buffer;
    }
}

function discardStreamNodes(stream) {
    for (const chunk of stream.chunks) {
        const node = chunk.node;
        if (!node) continue;
        chunk.node = null;
        node.stop();
        node.disconnect();
    }
    stream.end = 0;
}

function drainStream(ctxId, srcId, src) {
    const stream = src.stream;
    if (stream.finished && stream.chunks.length === 0 && src.started) {
        src.started = false;
        Binds.notify("audioSourceEnded", ctxId, srcId);
    }
}

function scheduleStream(ctxId, srcId, ctx, src) {
    const stream = src.stream;
    if (!src.started) return;
    if (!stream.primed && !stream.finished) {
        if (src.positional) {
            if (stream.chunks.length < 2) return;
        } else {
            const queuedSeconds = stream.chunks.reduce((sum, chunk) => sum + chunk.buffer.duration, 0);
            if (queuedSeconds < 0.999) return;
        }
    }
    // Prime the first start only. After an underrun the next PCM is already late.
    stream.primed = true;
    for (const chunk of stream.chunks) {
        if (chunk.node) continue;
        const node = ctx.createBufferSource();
        chunk.start = stream.end > ctx.currentTime ? stream.end : ctx.currentTime + 0.015;
        chunk.node = node;
        node.buffer = chunk.buffer;
        node.playbackRate.value = src.pitch;
        node.connect(src.input);
        stream.end = chunk.start + (chunk.buffer.duration - chunk.offset) / src.pitch;
        node.addEventListener("ended", () => {
            if (chunk.node !== node || ctx.nge.sources[srcId] !== src) return;
            node.disconnect();
            stream.chunks.splice(stream.chunks.indexOf(chunk), 1);
            if (!stream.chunks.length) stream.end = 0;
            Binds.notify("audioChunkPlayed", ctxId, srcId, chunk.buffer.length);
            drainStream(ctxId, srcId, src);
        }, { once: true });
        node.start(chunk.start, chunk.offset);
    }
    drainStream(ctxId, srcId, src);
}

function suspendStream(ctxId, srcId, ctx, src) {
    const stream = src.stream;
    for (const chunk of stream.chunks) {
        if (chunk.node) chunk.offset += Math.max(0, ctx.currentTime - chunk.start) * src.pitch;
    }
    discardStreamNodes(stream);
    stream.chunks = stream.chunks.filter(chunk => {
        if (chunk.offset < chunk.buffer.duration) return true;
        Binds.notify("audioChunkPlayed", ctxId, srcId, chunk.buffer.length);
        return false;
    });
}

function queueAudioChunk(ctxId, srcId, channels, sampleRate) {
    const ctx = instances[ctxId];
    const src = ctx?.nge.sources[srcId];
    if (!src?.stream) return;
    const buffer = ctx.createBuffer(channels.length, channels[0].length, sampleRate);
    channels.forEach((channel, i) => buffer.copyToChannel(channel, i, 0));
    src.stream.chunks.push({ buffer, offset: 0, node: null });
    scheduleStream(ctxId, srcId, ctx, src);
}

function finishAudioStream(ctxId, srcId) {
    const ctx = instances[ctxId];
    const src = ctx?.nge.sources[srcId];
    if (!src?.stream) return;
    src.stream.finished = true;
    scheduleStream(ctxId, srcId, ctx, src);
}


function playAudioSource(ctxId, srcId){
    const ctx = instances[ctxId];
    if(!ctx) throw new Error("Invalid context id");
    const src = ctx.nge.sources[srcId];
    if(!src) throw new Error("Invalid source id");   
    applyProperties(ctxId, srcId);
    if (src.stream) {
        src.started = true;
        scheduleStream(ctxId, srcId, ctx, src);
        return;
    }
    src.startTime = ctx.currentTime;
    src.node.start(0, src.pausedAt);
    src.started = true;
    const playingNode = src.node;
    src.node.addEventListener('ended', ()=>{
        // stop/pause replace the node; freeing a source/context retires it.
        if (instances[ctxId] !== ctx || ctx.nge.sources[srcId] !== src
                || src.node !== playingNode) return;
        src.started = false;
        Binds.notify("audioSourceEnded", ctxId, srcId);
    }, { once: true });
}

function pauseAudioSource(ctxId, srcId){
    const ctx = instances[ctxId];
    if(!ctx) throw new Error("Invalid context id");
    const src = ctx.nge.sources[srcId];
    if(!src) throw new Error("Invalid source id");
    if (src.stream) {
        src.started = false;
        suspendStream(ctxId, srcId, ctx, src);
        return;
    }
    src.pausedAt = ctx.currentTime - src.startTime;
    if(src.started) src.node.stop(0);
    src.node.disconnect();
    src.node = ctx.createBufferSource(); 
    src.started = false;
    src.reconnectionNeeded = true;
}

function setAudioBuffer(ctxId, srcId, bufId){
    const ctx = instances[ctxId];
    if(!ctx) throw new Error("Invalid context id");
    const src = ctx.nge.sources[srcId];
    if(!src) throw new Error("Invalid source id");
    const buf = ctx.nge.buffers[bufId];
    if(!buf) throw new Error("Invalid buffer id");
    src.buffer = buf;
    src.duration = buf.duration;
    applyProperties(ctxId, srcId);
}


function setContextAudioEnv(ctxId, i8data){
    const ctx = instances[ctxId];
    if(!ctx) throw new Error("Invalid context id");
    if(i8data){
        ctx.decodeAudioData(i8data.buffer).then((audioBuffer)=>{
            ctx.nge.convolver.buffer = audioBuffer;
        });
        ctx.nge.env = true;
    } else {
        ctx.nge.env = false;
    }
    for(const [srcId, src] of Object.entries(ctx.nge.sources)){
        src.reconnectionNeeded = true;    
        applyProperties(ctxId, srcId);
    }
}


function setAudioLoop(ctxId, srcId, v){
    const ctx = instances[ctxId];
    if(!ctx) throw new Error("Invalid context id");
    const src = ctx.nge.sources[srcId];
    if(!src) throw new Error("Invalid source id");
    src.loop = v;
    applyProperties(ctxId, srcId);
}


function setAudioPositional(ctxId, srcId, v){
    const ctx = instances[ctxId];
    if(!ctx) throw new Error("Invalid context id");
    const src = ctx.nge.sources[srcId];
    if(!src) throw new Error("Invalid source id");
    src.positional = v;
    src.reconnectionNeeded = true;
    applyProperties(ctxId, srcId);
}

function setAudioPosition(ctxId, srcId, x, y, z){
    const ctx = instances[ctxId];
    if(!ctx) throw new Error("Invalid context id");
    const src = ctx.nge.sources[srcId];
    if(!src) throw new Error("Invalid source id");
    src.position = [x,y,z];
    applyProperties(ctxId, srcId);
}

function setAudioVelocity(ctxId, srcId, x, y, z){
    const ctx = instances[ctxId];
    if(!ctx) throw new Error("Invalid context id");
    const src = ctx.nge.sources[srcId];
    if(!src) throw new Error("Invalid source id");
    src.velocity = [x,y,z];
    applyProperties(ctxId, srcId);
}

function setAudioMaxDistance(ctxId, srcId, v){
    const ctx = instances[ctxId];
    if(!ctx) throw new Error("Invalid context id");
    const src = ctx.nge.sources[srcId];
    if(!src) throw new Error("Invalid source id");
    src.maxDistance = v;
    applyProperties(ctxId, srcId);
}

function setAudioRefDistance(ctxId, srcId, v){
    const ctx = instances[ctxId];
    if(!ctx) throw new Error("Invalid context id");
    const src = ctx.nge.sources[srcId];
    if(!src) throw new Error("Invalid source id");
    src.refDistance = v;
    applyProperties(ctxId, srcId);
}

function setAudioDirection(ctxId, srcId, x, y, z){
    const ctx = instances[ctxId];
    if(!ctx) throw new Error("Invalid context id");
    const src = ctx.nge.sources[srcId];
    if(!src) throw new Error("Invalid source id");
    src.direction = [x,y,z];
    applyProperties(ctxId, srcId);
}

function setAudioConeInnerAngle(ctxId, srcId, v){
    const ctx = instances[ctxId];
    if(!ctx) throw new Error("Invalid context id");
    const src = ctx.nge.sources[srcId];
    if(!src) throw new Error("Invalid source id");
    src.coneInnerAngle = v;
    applyProperties(ctxId, srcId);
}


function setAudioConeOuterAngle(ctxId, srcId, v){
    const ctx = instances[ctxId];
    if(!ctx) throw new Error("Invalid context id");
    const src = ctx.nge.sources[srcId];
    if(!src) throw new Error("Invalid source id");
    src.coneOuterAngle = v;
    applyProperties(ctxId, srcId);
}

function setAudioConeOuterGain(ctxId, srcId, v){
    const ctx = instances[ctxId];
    if(!ctx) throw new Error("Invalid context id");
    const src = ctx.nge.sources[srcId];
    if(!src) throw new Error("Invalid source id");
    src.coneOuterGain = v;
    applyProperties(ctxId, srcId);
}

function setAudioPitch(ctxId, srcId, v){
    const ctx = instances[ctxId];
    if(!ctx) throw new Error("Invalid context id");
    const src = ctx.nge.sources[srcId];
    if(!src) throw new Error("Invalid source id");
    if (src.stream && src.pitch !== v) {
        suspendStream(ctxId, srcId, ctx, src);
        src.pitch = v;
        scheduleStream(ctxId, srcId, ctx, src);
        return;
    }
    src.pitch = v;
    applyProperties(ctxId, srcId);
}

function setAudioVolume(ctxId, srcId, v){
    const ctx = instances[ctxId];
    if(!ctx) throw new Error("Invalid context id");
    const src = ctx.nge.sources[srcId];
    if(!src) throw new Error("Invalid source id");
    src.volume = v;
    applyProperties(ctxId, srcId);
}

function getAudioPlaybackRate(ctxId, srcId){
    const ctx = instances[ctxId];
    if(!ctx) throw new Error("Invalid context id");
    const src = ctx.nge.sources[srcId];
    if(!src) throw new Error("Invalid source id");
    return src.node.playbackRate.value;   
}

function setAudioContextListener(
    ctxId,
    posX, posY, posZ,
    velX, velY, velZ,
    dirX, dirY, dirZ,
    upX, upY, upZ
){
    const ctx = instances[ctxId];
    if(!ctx) throw new Error("Invalid context id");
    const listener = ctx.listener;
    if (listener.positionX) {
        listener.positionX.value = posX;
        listener.positionY.value = posY;
        listener.positionZ.value = posZ;
    } else if (listener.setPosition) {
        listener.setPosition(posX, posY, posZ);
    }


    if (listener.forwardX && listener.upX) {
        listener.forwardX.value = dirX;
        listener.forwardY.value = dirY;
        listener.forwardZ.value = dirZ;
        listener.upX.value = upX;
        listener.upY.value = upY;
        listener.upZ.value = upZ;
    } else if (listener.setOrientation) {
        listener.setOrientation(dirX, dirY, dirZ, upX, upY, upZ);
    }
}

function bind(){
    window.document.addEventListener("visibilitychange", restoreAudio);
    window.addEventListener("pageshow", restoreAudio);
    window.addEventListener("focus", restoreAudio);
    // A user gesture may still be required after an OS interruption or autoplay.
    const resumeAudio = event => {
        if (!event.isTrusted) return;
        for (const ctx of Object.values(instances)) resumeContext(ctx, true);
    };
    for (const type of ["touchend", "pointerup", "click", "keydown"]) {
        window.addEventListener(type, resumeAudio, { capture: true, passive: true });
    }
    Binds.addEventListener("createAudioContext", (sampleRate, id) => {
        createAudioContext(sampleRate, id);
         
    });

    Binds.addEventListener("freeAudioContext", (id) => {
        freeAudioContext(id);
    });

    Binds.addEventListener("createAudioBuffer", (ctxId, id, f32channelData, lengthInSamples, sampleRate) => {
        createAudioBuffer(ctxId, id, f32channelData, lengthInSamples, sampleRate);
          
    });

    Binds.addEventListener("freeAudioBuffer", (ctxId, bufId) => {
        freeAudioBuffer(ctxId, bufId);
    });

    Binds.addEventListener("createAudioSource", (ctxId, id, streamed) => {
        createAudioSource(ctxId, id, streamed);
    });

    Binds.addEventListener("freeAudioSource", (ctxId, srcId) => {
        freeAudioSource(ctxId, srcId);
    });

    Binds.addEventListener("setAudioBuffer", (ctxId, srcId, bufId) => {
        setAudioBuffer(ctxId, srcId, bufId);
    });

    Binds.addEventListener("setAudioPositional", (ctxId, srcId, v) => {
        setAudioPositional(ctxId, srcId, v);
    });

    Binds.addEventListener("setContextAudioEnv", (ctxId, i8data) => {
        setContextAudioEnv(ctxId, i8data);
    });

    Binds.addEventListener("setAudioPosition", (ctxId, srcId, x, y, z) => {
        setAudioPosition(ctxId, srcId, x, y, z);
    });

    Binds.addEventListener("setAudioVelocity", (ctxId, srcId, x, y, z) => {
        setAudioVelocity(ctxId, srcId, x, y, z);
    });

    Binds.addEventListener("setAudioMaxDistance", (ctxId, srcId, v) => {
        setAudioMaxDistance(ctxId, srcId, v);
    });

    Binds.addEventListener("setAudioRefDistance", (ctxId, srcId, v) => {
        setAudioRefDistance(ctxId, srcId, v);
    });

    Binds.addEventListener("setAudioDirection", (ctxId, srcId, x, y, z) => {
        setAudioDirection(ctxId, srcId, x, y, z);
    });

    Binds.addEventListener("setAudioConeInnerAngle", (ctxId, srcId, v) => {
        setAudioConeInnerAngle(ctxId, srcId, v);
    });

    Binds.addEventListener("setAudioConeOuterAngle", (ctxId, srcId, v) => {
        setAudioConeOuterAngle(ctxId, srcId, v);
    });

    Binds.addEventListener("setAudioConeOuterGain", (ctxId, srcId, v) => {
        setAudioConeOuterGain(ctxId, srcId, v);
    });

    Binds.addEventListener("setAudioLoop", (ctxId, srcId, v) => {
        setAudioLoop(ctxId, srcId, v);
    });

    Binds.addEventListener("setAudioPitch", (ctxId, srcId, v) => {
        setAudioPitch(ctxId, srcId, v);
    });

    Binds.addEventListener("setAudioVolume", (ctxId, srcId, v) => {
        setAudioVolume(ctxId, srcId, v);
    });

    Binds.addEventListener("getAudioPlaybackRate", (ctxId, srcId) => {
        return getAudioPlaybackRate(ctxId, srcId);
    });

    Binds.addEventListener("playAudioSource", (ctxId, srcId) => {
        playAudioSource(ctxId, srcId);
    });

    Binds.addEventListener("pauseAudioSource", (ctxId, srcId) => {
        pauseAudioSource(ctxId, srcId);
    });

    Binds.addEventListener("queueAudioChunk", queueAudioChunk);
    Binds.addEventListener("finishAudioStream", finishAudioStream);

    Binds.addEventListener("setAudioContextListener", (
        ctxId,
        posX, posY, posZ,
        velX, velY, velZ,
        dirX, dirY, dirZ,
        upX, upY, upZ
    ) => {
        setAudioContextListener(
            ctxId,
            posX, posY, posZ,
            velX, velY, velZ,
            dirX, dirY, dirZ,
            upX, upY, upZ
        );
    });
}

export default {
    bind: bind
}
