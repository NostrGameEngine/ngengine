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

import static org.junit.jupiter.api.Assertions.*;

import com.jme3.math.Vector3f;
import java.util.ArrayDeque;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class NavSchedulingTest {
    private static NavSettings settings() {
        return NavSettings.builder().plane(Vector3f.ZERO, Vector3f.UNIT_Z).cellSize(.5f)
                .chunkSize(8).autoLoadPages(false).build();
    }

    private static NavGeometry obstacle(float x) {
        return NavGeometry.sphere(new Vector3f(x, 2.25f, 0), .4f, 0, NavGeometry.DEFAULT_FLAGS)
                .asMovableObstacle(1);
    }

    @Test
    void changesPublishOnceAndPreserveUnrelatedClearance() {
        try (NavWorld world = NavWorld.manual(settings())) {
            for (int i = 0; i < 10; i++) world.load(new NavChunkKey(i, 0, 0));
            while (world.pump(20) != 0) {}
            NavLayer layer = world.layer("obstacles");
            NavSource source = layer.add(obstacle(3.9f));
            NavSnapshot first = world.snapshot;
            int left = first.index(0, 0, 0), right = first.index(1, 0, 0), far = first.index(9, 0, 0);
            assertEquals(1, first.obstacles[left].length);
            assertEquals(1, first.obstacles[right].length);
            assertEquals(0, first.obstacles[far].length);
            world.batch(() -> {
                source.replace(obstacle(4.5f));
                world.batch(() -> source.replace(obstacle(10)));
                assertSame(first, world.snapshot);
            });
            NavSnapshot next = world.snapshot;
            assertSame(first.chunks, next.chunks);
            assertSame(first.nodeEnds, next.nodeEnds);
            assertEquals(first.revision + 1, next.revision);
            assertEquals(0, next.obstacles[left].length);
            assertEquals(1, first.obstacles[left].length);
            assertNotEquals(first.clearanceEpoch[left], next.clearanceEpoch[left]);
            assertEquals(first.clearanceEpoch[far], next.clearanceEpoch[far]);
            assertEquals(1, next.obstacles[next.index(2, 0, 0)].length);
        }
    }

    @Test
    void dispatchesWorkToAWorkerAndDeliversOnlyOnOwner() throws Exception {
        Thread owner = Thread.currentThread();
        var queue = new LinkedBlockingQueue<Runnable>();
        var worker = new AtomicReference<Thread>();
        var delivered = new AtomicReference<Thread>();
        try (NavWorld world = new NavWorld(settings())) {
            assertTrue(world.submit(Thread::currentThread, queue::add, (thread, error) -> {
                assertNull(error);
                worker.set(thread);
                delivered.set(Thread.currentThread());
            }));
            Runnable callback = queue.poll(5, TimeUnit.SECONDS);
            assertNotNull(callback);
            assertNull(delivered.get());
            callback.run();
            assertNotNull(worker.get());
            assertNotSame(owner, worker.get());
            assertSame(owner, delivered.get());
        }
    }

    @Test
    void copiesInputsAndDropsLateCallbacksAfterClose() {
        var queue = new ArrayDeque<Runnable>();
        try (NavWorld world = NavWorld.manual(settings())) {
            world.load(new NavChunkKey(0, 0, 0));
            world.pump(10);
            NavView view = world.view().radius(.1f).height(.3f).build();
            Vector3f point = new Vector3f(1.25f, 2.25f, 0);
            Vector3f original = point.clone();
            assertTrue(view.nearestPointAsync(point, queue::add, (result, error) -> {
                assertNull(error);
                assertEquals(original, result);
            }));
            point.set(42, 42, 42);
            assertTrue(queue.isEmpty());
            assertEquals(1, world.pump(10));
            queue.remove().run();
            assertTrue(view.randomPointAsync(1, queue::add, (result, error) -> fail("Callback after close")));
            world.pump(10);
        }
        queue.remove().run();
    }

    @Test
    void aGuidanceJobCanQueueARouteEvenAtCapacityOne() {
        var queue = new ArrayDeque<Runnable>();
        NavSettings config = NavSettings.builder().plane(Vector3f.ZERO, Vector3f.UNIT_Z)
                .chunkSize(8).cellSize(.5f).jobCapacity(1).build();
        try (NavWorld world = NavWorld.manual(config, 1)) {
            for (int i = 0; i < 10; i++) world.load(new NavChunkKey(i, 0, 0));
            while (world.pump(10) != 0) {}
            NavView view = world.view().radius(.1f).height(.3f).build();
            Vector3f from = new Vector3f(1.25f, 2.25f, 0), to = new Vector3f(38.25f, 2.25f, 0);
            var expected = view.findPath(from, to);
            assertTrue(world.submit(() -> view.findPathAsync(from, to, queue::add, (path, error) -> {
                assertNull(error);
                assertEquals(expected.getReason(), path.getReason());
                assertEquals(expected.size(), path.size());
            }), queue::add, (accepted, error) -> assertTrue(accepted)));
            assertEquals(1, world.pump(1));
            queue.remove().run();
            to.set(200, 200, 0);
            for (int i = 0; i < 200 && world.hasQueuedWork(); i++) world.pump(1);
            assertFalse(world.hasQueuedWork());
            assertEquals(1, queue.size());
            queue.remove().run();
        }
    }

    @Test
    void steeringCoalescesMotionAndRejectsDeliveredStepsForObsoleteGoals() {
        var queue = new ArrayDeque<Runnable>();
        try (NavWorld world = NavWorld.manual(settings())) {
            world.load(new NavChunkKey(0, 0, 0));
            world.pump(10);
            NavView view = world.view().radius(.1f).height(.3f).build();
            NavSteering steering = new NavSteering(view.navigator(), queue::add);
            NavMotion motion = new NavMotion();
            motion.up.set(Vector3f.UNIT_Z);
            motion.forward.set(Vector3f.UNIT_X);
            motion.position.set(1.75f, 1.75f, 0);
            steering.target(new Vector3f(3.25f, 1.75f, 0));
            for (int i = 0; i < 10; i++) steering.update(motion, .016f);
            world.pump(10);
            assertEquals(1, queue.size());
            queue.remove().run();
            steering.update(motion, .016f);
            world.pump(10);
            steering.target(new Vector3f(.75f, 1.75f, 0));
            queue.remove().run();
            assertEquals(NavReason.PATH_PENDING, steering.update(motion, .016f).getReason());
            for (int i = 0; i < 2; i++) {
                world.pump(10);
                queue.remove().run();
                NavStep step = steering.update(motion, .016f);
                if (i == 1) {
                    assertEquals(NavStatus.MOVE, step.getStatus());
                    assertTrue(step.getDesiredVelocity(new Vector3f()).x < 0);
                }
            }
        }
    }

    @Test
    void randomSamplesAreRepeatableAcrossSparseNegativePages() {
        try (NavWorld world = NavWorld.manual(settings())) {
            world.load(new NavChunkKey(-5, 0, 0));
            world.load(new NavChunkKey(1, 0, 0));
            world.pump(10);
            NavView view = world.view().radius(.1f).height(.3f).build();
            Vector3f a = new Vector3f(), b = new Vector3f();
            int left = 0;
            for (int i = 1; i <= 1000; i++) {
                assertTrue(view.randomPoint(i, a));
                assertTrue(view.randomPoint(i, b));
                assertEquals(a, b);
                if (a.x < 0) left++;
            }
            assertTrue(left > 420 && left < 580);
        }
    }
}
