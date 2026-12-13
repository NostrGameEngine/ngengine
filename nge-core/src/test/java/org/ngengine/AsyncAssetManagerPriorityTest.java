package org.ngengine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import org.junit.jupiter.api.Test;

class AsyncAssetManagerPriorityTest {
    @Test
    void prioritizedLoadsPassQueuedWorkWithoutInterruptingOrStarvingIt() throws Exception {
        var assets = new AsyncAssetManager(null);
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var finished = new CountDownLatch(5);
        var order = new ArrayList<String>();
        BiConsumer<String, Throwable> complete = (value, error) -> {
            order.add(error == null ? value : error.toString());
            finished.countDown();
        };
        try {
            assets.runInLoaderThread(loader -> {
                started.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Load gate timed out");
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(error);
                }
                return "running";
            }, complete);
            assertTrue(started.await(5, TimeUnit.SECONDS));
            assets.runInLoaderThread(false, loader -> "ordinary first", complete);
            assets.runInLoaderThread(false, loader -> "ordinary second", complete);
            assets.runInLoaderThread(true, loader -> "priority first", complete);
            assets.runInLoaderThread(true, loader -> "priority second", complete);
            release.countDown();
            assertTrue(finished.await(5, TimeUnit.SECONDS));
            assertEquals(List.of("running", "priority first", "ordinary first", "priority second", "ordinary second"), order);
        } finally {
            release.countDown();
            assets.close();
        }
    }
}
