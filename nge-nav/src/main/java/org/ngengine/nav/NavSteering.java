/**
 * Copyright (c) 2025-2026, Nostr Game Engine
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *
 * 1. Redistributions of source code must retain the above copyright notice, this
 *    list of conditions and the following disclaimer.
 *
 * 2. Redistributions in binary form must reproduce the above copyright notice,
 *    this list of conditions and the following disclaimer in the documentation
 *    and/or other materials provided with the distribution.
 *
 * 3. Neither the name of the copyright holder nor the names of its
 *    contributors may be used to endorse or promote products derived from
 *    this software without specific prior written permission.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
 * AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
 * IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE
 * DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE LIABLE
 * FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL
 * DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR
 * SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER
 * CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY,
 * OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE
 * OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 *
 * Nostr Game Engine is a fork of the jMonkeyEngine, which is licensed under
 * the BSD 3-Clause License.
 */

package org.ngengine.nav;

import com.jme3.math.Vector3f;
import java.util.concurrent.Executor;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/**
 * Single-flight guidance for ordinary walking. The owner submits measured motion and reads
 * the last delivered step; the planner alone touches the navigator. Use runner::enqueue
 * for delivery. Returned steps are borrowed until the next update.
 */
public final class NavSteering {
    private final NavNavigator navigator;
    private final NavWorld world;
    private final Executor delivery;
    private final NavMotion motion = new NavMotion();
    private final Vector3f target = new Vector3f();
    private final Vector3f submittedTarget = new Vector3f();
    private final Supplier<NavStep> work = this::compute;
    private final BiConsumer<NavStep, RuntimeException> callback = this::accept;
    private NavStep published = new NavStep(), writing = new NavStep();
    private NavView view, submittedView;
    private boolean active, busy, reset, submittedReset;
    private long version, submittedVersion;
    private float dt;

    /** Transfers ownership of the navigator. A null executor selects synchronous tool mode. */
    public NavSteering(NavNavigator navigator, Executor delivery) {
        this.navigator = navigator;
        this.delivery = delivery;
        view = navigator.getView();
        world = view.world;
    }

    public void setView(NavView next) {
        if (next.world != world) throw new IllegalArgumentException("Different navigation world");
        if (view == next) return;
        view = next;
        invalidate();
    }

    public void target(Vector3f goal) {
        if (!Vector3f.isValidVector(goal)) throw new IllegalArgumentException("Invalid target");
        if (active && target.equals(goal)) return;
        target.set(goal);
        active = true;
        invalidate();
    }

    public void clearTarget() {
        active = false;
        invalidate();
    }

    private void invalidate() {
        version++;
        reset = true;
        published.reset(NavStatus.YIELD, active ? NavReason.PATH_PENDING : NavReason.NO_TARGET,
                world.getRevision(), view.revision);
    }

    public NavStep update(NavMotion measured, float seconds) {
        if (world.closed) return published.reset(NavStatus.YIELD, NavReason.CLOSED, world.getRevision(), view.revision);
        if (!active || busy) return published;
        motion.set(measured.position, measured.forward, measured.velocity, measured.time);
        motion.up.set(measured.up);
        motion.mode = measured.mode;
        submittedView = view;
        submittedTarget.set(target);
        submittedVersion = version;
        submittedReset = reset;
        dt = seconds;
        reset = false;
        busy = true;
        if (delivery == null) accept(compute(), null);
        else if (!world.submit(work, delivery, callback)) {
            busy = false;
            reset = submittedReset;
            published.reset(NavStatus.YIELD, NavReason.QUEUE_FULL, world.getRevision(), view.revision);
        }
        return published;
    }

    private NavStep compute() {
        if (submittedReset) navigator.clearTarget();
        navigator.setView(submittedView);
        navigator.target(submittedTarget);
        return navigator.update(motion, dt, writing);
    }

    private void accept(NavStep result, RuntimeException error) {
        busy = false;
        if (submittedVersion != version) return;
        if (error != null) {
            reset = true;
            published.reset(NavStatus.YIELD, NavReason.FAILED, world.getRevision(), view.revision);
            throw error;
        }
        writing = published;
        published = result;
    }
}
