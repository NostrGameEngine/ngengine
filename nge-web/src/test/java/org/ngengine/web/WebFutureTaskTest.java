package org.ngengine.web;

import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.teavm.classlib.java.util.concurrent.TExecutionException;
import org.teavm.classlib.java.util.concurrent.TFutureTask;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WebFutureTaskTest {
    @Test
    void callableRunsOnlyOnce() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        TFutureTask<Integer> task = new TFutureTask<>(calls::incrementAndGet);
        task.run();
        task.run();
        assertEquals(1, calls.get());
        assertEquals(1, task.get(1, TimeUnit.SECONDS).intValue());
        assertFalse(task.cancel(false));
    }

    @Test
    void cancellationPreventsExecution() {
        AtomicInteger calls = new AtomicInteger();
        TFutureTask<Integer> task = new TFutureTask<>(calls::incrementAndGet);
        assertTrue(task.cancel(false));
        task.run();
        assertEquals(0, calls.get());
        assertTrue(task.isDone());
        assertThrows(CancellationException.class, () -> task.get(1, TimeUnit.SECONDS));
    }

    @Test
    void errorsCompleteTheFuture() {
        TFutureTask<Void> task = new TFutureTask<>(() -> { throw new AssertionError("worker failed"); });
        task.run();
        assertTrue(task.isDone());
        assertThrows(TExecutionException.class, () -> task.get(1, TimeUnit.SECONDS));
    }
}
