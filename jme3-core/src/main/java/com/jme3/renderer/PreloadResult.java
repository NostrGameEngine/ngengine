/*
 * Copyright (c) 2025 jMonkeyEngine
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are
 * met:
 *
 * * Redistributions of source code must retain the above copyright
 *   notice, this list of conditions and the following disclaimer.
 *
 * * Redistributions in binary form must reproduce the above copyright
 *   notice, this list of conditions and the following disclaimer in the
 *   documentation and/or other materials provided with the distribution.
 *
 * * Neither the name of 'jMonkeyEngine' nor the names of its contributors
 *   may be used to endorse or promote products derived from this software
 *   without specific prior written permission.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS
 * "AS IS" AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED
 * TO, THE IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR
 * PURPOSE ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT OWNER OR
 * CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL,
 * EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO,
 * PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR
 * PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF
 * LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING
 * NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
 * SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */
package com.jme3.renderer;

/**
 * Best-effort completion of a preload's submitted commands, never physical residency.
 * submitted means the ordinary preload returned; a failed preload can still have issued
 * partial commands. Only GPU_COMPLETE is a signaled acknowledgement. failure preserves
 * submission/wait errors; cleanupFailure separately reports unsuccessful ticket disposal.
 */
public final class PreloadResult {
    private final Outcome outcome;
    private final boolean submitted;
    private final Throwable failure, cleanupFailure;
    PreloadResult(Outcome outcome, boolean submitted, Throwable failure, Throwable cleanupFailure) {
        this.outcome = outcome; this.submitted = submitted;
        this.failure = failure; this.cleanupFailure = cleanupFailure;
    }
    public Outcome outcome() { return outcome; }
    public boolean submitted() { return submitted; }
    public Throwable failure() { return failure; }
    public Throwable cleanupFailure() { return cleanupFailure; }
    public enum Outcome {
        GPU_COMPLETE, UNSUPPORTED_INPUT, NON_WAITABLE, UNSUPPORTED, POOL_FULL, PRELOAD_FAILED,
        FAILED, TIMED_OUT, CONTEXT_INVALIDATED, CANCELLED, SHUTDOWN, WRONG_THREAD
    }

    public boolean gpuComplete() { return outcome == Outcome.GPU_COMPLETE; }
}
