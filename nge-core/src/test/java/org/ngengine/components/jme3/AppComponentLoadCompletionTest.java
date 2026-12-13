package org.ngengine.components.jme3;

import static org.junit.jupiter.api.Assertions.assertEquals;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class AppComponentLoadCompletionTest {
    @Test void loaderReturningDoesNotSealTheNumberOfGpuRequests() {
        AtomicInteger ready = new AtomicInteger();
        var barrier = new AppComponentLoader.LoadCompletion(ready::incrementAndGet);
        barrier.reserve(); // Async fragment scheduled.
        barrier.done();    // load() has returned 1 to the component manager.
        barrier.reserve(); // Running fragment asks for a GPU preload.
        barrier.reserve(); // A second preload finishes inline on an unsupported backend.
        barrier.done();
        barrier.done();    // CPU callback.
        assertEquals(0, ready.get());
        barrier.done();    // GPU callback, a later frame.
        assertEquals(1, ready.get());
    }

    @Test void noPreloadDoesNotIntroduceAnExtraFrame() {
        AtomicInteger ready = new AtomicInteger();
        var barrier = new AppComponentLoader.LoadCompletion(ready::incrementAndGet);
        barrier.reserve();
        barrier.done();
        barrier.done();
        assertEquals(1, ready.get());
    }

    @Test void completedLoadCannotBeReopenedByARetainedConsumer() {
        var barrier = new AppComponentLoader.LoadCompletion(() -> {});
        barrier.done();
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, barrier::reserve);
    }
}
