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

package org.ngengine.network;

import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import org.ngengine.network.components.SnapshotMessage;
import org.ngengine.network.protocol.DynamicSerializerProtocol;
import org.ngengine.platform.AsyncExecutor;
import org.ngengine.platform.AsyncTask;

/** One lifetime per native peer: the wire ACK has no attempt identifier, so failed gates never reopen. */
final class ReliableChannelGate {
    static final int MAX_CHANNELS = 64;
    static final int MAX_PENDING_COUNT = 256;
    // A single map tick may cover every DIFF group. Reserve independent space for reliable actions.
    static final int MAX_PENDING_SNAPSHOTS = DynamicSerializerProtocol.MAX_DIFF_GROUPS_PER_PEER;
    static final long MAX_PENDING_BYTES = 4L * 1024L * 1024L;
    static final long TIMEOUT_SECONDS = 30L;

    enum Failure { CONTROL_SEND_FAILED, ACK_TIMEOUT, SEND_FAILED, SEND_TIMEOUT, CAPACITY, TIMER_FAILED }
    enum FailureOperation { NONE, OPEN_SYNC, OPEN_ASYNC, SEND_SYNC, SEND_ASYNC, ACK_REPLY_SYNC, ACK_REPLY_ASYNC,
        WATCHDOG_SYNC, WATCHDOG_ASYNC }
    interface Transport {
        default ByteBuffer encode(SnapshotMessage snapshot) { throw new UnsupportedOperationException(); }
        AsyncTask<Void> open(int channel, ByteBuffer control);
        AsyncTask<Void> send(int channel, ByteBuffer frame);
    }
    static final class Diagnostic {
        private final String state;
        private final int pendingCount;
        private final long pendingBytes;
        private final int openControlSendFailed;
        private final int timeouts;
        private final int acknowledgements;
        private final int nativeSends;

        Diagnostic(String state, int pendingCount, long pendingBytes, int openControlSendFailed, int timeouts,
                int acknowledgements, int nativeSends) {
            this.state = state;
            this.pendingCount = pendingCount;
            this.pendingBytes = pendingBytes;
            this.openControlSendFailed = openControlSendFailed;
            this.timeouts = timeouts;
            this.acknowledgements = acknowledgements;
            this.nativeSends = nativeSends;
        }

        public String state() { return state; }
        public int pendingCount() { return pendingCount; }
        public long pendingBytes() { return pendingBytes; }
        public int openControlSendFailed() { return openControlSendFailed; }
        public int timeouts() { return timeouts; }
        public int acknowledgements() { return acknowledgements; }
        public int nativeSends() { return nativeSends; }

        @Override
        public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof Diagnostic)) return false;
            Diagnostic that = (Diagnostic) other;
            return java.util.Objects.equals(state, that.state)
                && pendingCount == that.pendingCount
                && pendingBytes == that.pendingBytes
                && openControlSendFailed == that.openControlSendFailed
                && timeouts == that.timeouts
                && acknowledgements == that.acknowledgements
                && nativeSends == that.nativeSends;
        }

        @Override
        public int hashCode() {
            int result = 0;
            result = 31 * result + java.util.Objects.hashCode(state);
            result = 31 * result + Integer.hashCode(pendingCount);
            result = 31 * result + Long.hashCode(pendingBytes);
            result = 31 * result + Integer.hashCode(openControlSendFailed);
            result = 31 * result + Integer.hashCode(timeouts);
            result = 31 * result + Integer.hashCode(acknowledgements);
            result = 31 * result + Integer.hashCode(nativeSends);
            return result;
        }

        @Override
        public String toString() {
            return "Diagnostic[state=" + state
                + ", pendingCount=" + pendingCount
                + ", pendingBytes=" + pendingBytes
                + ", openControlSendFailed=" + openControlSendFailed
                + ", timeouts=" + timeouts
                + ", acknowledgements=" + acknowledgements
                + ", nativeSends=" + nativeSends
                + "]";
        }
    }

    static final class FailureDiagnostic {
        private final Failure reason;
        private final int channel;
        private final boolean acknowledged;
        private final int pendingCount;
        private final long pendingBytes;
        private final FailureOperation operation;
        private final List<String> causeClasses;

        FailureDiagnostic(Failure reason, int channel, boolean acknowledged, int pendingCount, long pendingBytes,
                FailureOperation operation, List<String> causeClasses) {
            this.reason = reason;
            this.channel = channel;
            this.acknowledged = acknowledged;
            this.pendingCount = pendingCount;
            this.pendingBytes = pendingBytes;
            this.operation = operation;
            this.causeClasses = List.copyOf(causeClasses);
        }

        public Failure reason() { return reason; }
        public int channel() { return channel; }
        public boolean acknowledged() { return acknowledged; }
        public int pendingCount() { return pendingCount; }
        public long pendingBytes() { return pendingBytes; }
        public FailureOperation operation() { return operation; }
        public List<String> causeClasses() { return causeClasses; }

        @Override
        public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof FailureDiagnostic)) return false;
            FailureDiagnostic that = (FailureDiagnostic) other;
            return java.util.Objects.equals(reason, that.reason)
                && channel == that.channel
                && acknowledged == that.acknowledged
                && pendingCount == that.pendingCount
                && pendingBytes == that.pendingBytes
                && java.util.Objects.equals(operation, that.operation)
                && java.util.Objects.equals(causeClasses, that.causeClasses);
        }

        @Override
        public int hashCode() {
            int result = 0;
            result = 31 * result + java.util.Objects.hashCode(reason);
            result = 31 * result + Integer.hashCode(channel);
            result = 31 * result + Boolean.hashCode(acknowledged);
            result = 31 * result + Integer.hashCode(pendingCount);
            result = 31 * result + Long.hashCode(pendingBytes);
            result = 31 * result + java.util.Objects.hashCode(operation);
            result = 31 * result + java.util.Objects.hashCode(causeClasses);
            return result;
        }

        @Override
        public String toString() {
            return "FailureDiagnostic[reason=" + reason
                + ", channel=" + channel
                + ", acknowledged=" + acknowledged
                + ", pendingCount=" + pendingCount
                + ", pendingBytes=" + pendingBytes
                + ", operation=" + operation
                + ", causeClasses=" + causeClasses
                + "]";
        }
    }

    /** Only the direct sanitized class name; never invoke custom cause accessors or retain private text. */
    static List<String> failureCauseClasses(Throwable failure) {
        if (failure == null) return List.of();
        String name = failure.getClass().getName();
        StringBuilder safe = new StringBuilder(Math.min(96, name.length()));
        for (int index = 0; index < name.length() && index < 96; index++) {
            char character = name.charAt(index);
            safe.append(character >= 'A' && character <= 'Z' || character >= 'a' && character <= 'z'
                    || character >= '0' && character <= '9' || character == '.' || character == '$'
                    || character == '_' ? character : '_');
        }
        return List.of(safe.toString());
    }

    private static final class Pending {
        final ByteBuffer frame;
        final long group;
        SnapshotMessage snapshot;

        Pending(ByteBuffer frame, long group, SnapshotMessage snapshot) {
            this.frame = frame;
            this.group = group;
            this.snapshot = snapshot;
        }
    }

    private static final class Channel {
        final int number;
        final ArrayDeque<Pending> pending = new ArrayDeque<>();
        final Map<Long, Pending> replaceable = new HashMap<>();
        boolean acknowledged;
        boolean pumping;
        boolean sending;
        int inFlightBytes;
        long operation;
        long timerToken;
        long deadline;
        boolean timerScheduled;
        Failure expiry;
        AsyncTask<Void> timer;
        AsyncTask<Void> opening;
        AsyncTask<Void> sendingTask;
        Channel(int number) { this.number = number; }
    }

    private final AsyncExecutor executor; // Shared with P2PConnection; its owner closes it.
    private final LongSupplier clock;
    private final Transport transport;
    private final Consumer<Failure> onFailure;
    private final Map<Integer, Channel> channels = new HashMap<>();
    private final ArrayDeque<Channel> ready = new ArrayDeque<>();
    private boolean draining;
    private boolean closed;
    private boolean firstFailureCaptured;
    private Failure pendingFailure;
    private FailureDiagnostic firstFailure;
    private int pendingCount;
    private int pendingSnapshots;
    private long pendingBytes;
    private int controlFailures;
    private int timeouts;
    private int acknowledgements;
    private int nativeSends;

    ReliableChannelGate(AsyncExecutor executor, LongSupplier clock, Transport transport, Consumer<Failure> onFailure) {
        this.executor = Objects.requireNonNull(executor);
        this.clock = Objects.requireNonNull(clock);
        this.transport = Objects.requireNonNull(transport);
        this.onFailure = Objects.requireNonNull(onFailure);
    }

    void submit(int number, ByteBuffer frame, ByteBuffer control) {
        submit(number, frame, control, null, 0L, null);
    }

    void submitAction(int number, ByteBuffer frame, ByteBuffer control, BigInteger entity) {
        submit(number, frame, control, null, 0L, entity);
    }

    void submitSnapshot(int number, SnapshotMessage snapshot, ByteBuffer control) {
        submit(number, null, control, snapshot, snapshot.getDiffGroup(), null);
    }

    private void submit(int number, ByteBuffer frame, ByteBuffer control, SnapshotMessage snapshot, long group,
            BigInteger actionEntity) {
        try {
            synchronized (this) {
                if (isClosed()) return;
                Channel channel = channels.get(number);
                if (snapshot != null && channel != null) {
                    Pending previous = channel.replaceable.get(group);
                    if (previous != null) {
                        previous.snapshot = snapshot; // Keep the group's FIFO slot, even under continuous updates.
                        return;
                    }
                }
                int bytes = frame == null ? 0 : frame.remaining();
                boolean full = snapshot != null ? pendingSnapshots >= MAX_PENDING_SNAPSHOTS
                        : pendingCount - pendingSnapshots >= MAX_PENDING_COUNT;
                if (full || bytes > MAX_PENDING_BYTES - pendingBytes
                        || (channel == null && channels.size() >= MAX_CHANNELS)) {
                    fail(Failure.CAPACITY, number);
                    return;
                }
                boolean first = channel == null;
                if (first) {
                    channel = new Channel(number);
                    channels.put(number, channel);
                }
                if (snapshot != null) {
                    Pending entry = new Pending(null, group, snapshot);
                    channel.replaceable.put(group, entry);
                    channel.pending.add(entry);
                    pendingSnapshots++;
                } else {
                    // Keep the target's pre-event state ahead of its action (especially spawn/despawn).
                    // Fencing every entity for each local event would queue another copy of the whole map.
                    if (actionEntity == null) {
                        channel.replaceable.clear();
                    } else {
                        channel.replaceable.values().removeIf(entry -> actionEntity.equals(entry.snapshot.getNetworkId()));
                    }
                    ByteBuffer owned = ByteBuffer.allocate(bytes);
                    owned.put(frame.duplicate()).flip();
                    channel.pending.add(new Pending(owned, 0L, null));
                }
                pendingCount++;
                pendingBytes += bytes;
                if (first) start(channel, control);
                schedule(channel);
            }
            drain();
        } finally {
            reportFailure();
        }
    }

    private void start(Channel channel, ByteBuffer control) {
        arm(channel, Failure.ACK_TIMEOUT);
        if (closed) return;
        try {
            AsyncTask<Void> opening = Objects.requireNonNull(transport.open(channel.number, Objects.requireNonNull(control)));
            if (closed) { cancel(opening); return; }
            channel.opening = opening;
            opening.catchException(error -> openingFailure(channel, FailureOperation.OPEN_ASYNC, error));
        } catch (Throwable error) {
            openingFailure(channel, FailureOperation.OPEN_SYNC, error);
        }
    }

    private void openingFailure(Channel channel, FailureOperation operation, Throwable error) {
        try {
            synchronized (this) {
                // A valid logical ACK proves opening even if the transport's separate delivery ACK is lost.
                if (closed || channel.acknowledged) return;
                fail(Failure.CONTROL_SEND_FAILED, channel.number, operation, error);
            }
        } finally {
            reportFailure();
        }
    }

    void acknowledge(int number) {
        try {
            synchronized (this) {
                if (isClosed()) return;
                Channel channel = channels.get(number);
                if (channel == null || channel.acknowledged) return;
                if (clock.getAsLong() - channel.deadline >= 0L) { fail(Failure.ACK_TIMEOUT, channel.number); return; }
                channel.acknowledged = true;
                acknowledgements = increment(acknowledgements);
                disarm(channel);
                schedule(channel);
            }
            drain();
        } finally {
            reportFailure();
        }
    }

    private void schedule(Channel channel) {
        if (closed || !channel.acknowledged || channel.pumping || channel.sending || channel.pending.isEmpty()) return;
        channel.pumping = true;
        ready.add(channel);
    }

    // Synchronous ACKs and completions only schedule work. The outer caller drains without recursion.
    private void drain() {
        if (Thread.holdsLock(this)) return;
        synchronized (this) {
            if (draining || ready.isEmpty()) return;
            draining = true;
        }
        while (true) {
            Channel channel;
            Pending entry;
            synchronized (this) {
                if (closed || ready.isEmpty()) {
                    draining = false;
                    return;
                }
                channel = ready.remove();
                entry = channel.pending.remove();
                if (entry.snapshot != null) channel.replaceable.remove(entry.group, entry);
            }

            // Encoding advances the DIFF baseline. Commit only the selected value, outside this
            // monitor: a protocol failure can retire this peer while holding the serializer lock.
            ByteBuffer frame;
            try {
                frame = entry.snapshot == null ? entry.frame : Objects.requireNonNull(transport.encode(entry.snapshot));
            } catch (Throwable error) {
                synchronized (this) {
                    fail(Failure.SEND_FAILED, channel.number, FailureOperation.SEND_SYNC, error);
                }
                continue;
            }

            synchronized (this) {
                if (closed) continue;
                channel.pumping = false;
                if (entry.snapshot != null) {
                    if (!frame.hasRemaining()) { // Unchanged since the last frame actually sent.
                        pendingCount--;
                        pendingSnapshots--;
                        schedule(channel);
                        continue;
                    }
                    if (frame.remaining() > MAX_PENDING_BYTES - pendingBytes) {
                        fail(Failure.CAPACITY, channel.number);
                        continue;
                    }
                    pendingBytes += frame.remaining();
                }
                send(channel, frame, entry.snapshot != null);
            }
        }
    }

    private void send(Channel channel, ByteBuffer frame, boolean snapshot) {
        channel.sending = true;
        channel.inFlightBytes = frame.remaining();
        long operation = ++channel.operation;
        arm(channel, Failure.SEND_TIMEOUT);
        if (closed) return;
        try {
            nativeSends = increment(nativeSends);
            AsyncTask<Void> task = Objects.requireNonNull(transport.send(channel.number, frame));
            if (closed) { cancel(task); return; }
            channel.sendingTask = task;
            task.then(value -> { complete(channel, operation, snapshot); return null; })
                    .catchException(error -> failureCallback(Failure.SEND_FAILED, channel.number,
                            FailureOperation.SEND_ASYNC, error));
        } catch (Throwable error) {
            fail(Failure.SEND_FAILED, channel.number, FailureOperation.SEND_SYNC, error);
        }
    }

    private void complete(Channel channel, long operation, boolean snapshot) {
        try {
            synchronized (this) {
                if (isClosed() || !channel.sending || channel.operation != operation) return;
                if (clock.getAsLong() - channel.deadline >= 0L) { fail(Failure.SEND_TIMEOUT, channel.number); return; }
                pendingCount--;
                if (snapshot) pendingSnapshots--;
                pendingBytes -= channel.inFlightBytes;
                channel.inFlightBytes = 0;
                channel.sending = false;
                channel.sendingTask = null;
                disarm(channel);
                schedule(channel);
            }
            drain();
        } finally {
            reportFailure();
        }
    }

    private void arm(Channel channel, Failure expiry) {
        channel.expiry = expiry;
        channel.deadline = clock.getAsLong() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
        // Reuse one watchdog per channel across successive sends, even if cancelled timers remain in an executor FIFO.
        if (!channel.timerScheduled) scheduleTimer(channel, TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS));
    }

    private void scheduleTimer(Channel channel, long delayNanos) {
        long token = ++channel.timerToken;
        channel.timerScheduled = true;
        try {
            AsyncTask<Void> timer = executor.runLater(() -> {
                try {
                    synchronized (ReliableChannelGate.this) {
                        if (closed || channel.timerToken != token) return null;
                        channel.timer = null;
                        channel.timerScheduled = false;
                        if (channel.expiry == null) return null;
                        long remaining = channel.deadline - clock.getAsLong();
                        if (remaining <= 0L) fail(channel.expiry, channel.number);
                        else scheduleTimer(channel, remaining);
                    }
                    return null;
                } finally {
                    reportFailure();
                }
            }, delayNanos, TimeUnit.NANOSECONDS);
            if (closed || channel.timerToken != token || !channel.timerScheduled) { cancel(timer); return; }
            channel.timer = Objects.requireNonNull(timer);
            timer.catchException(error -> {
                try {
                    synchronized (ReliableChannelGate.this) {
                        if (!closed && channel.timerToken == token && channel.timerScheduled)
                            fail(Failure.TIMER_FAILED, channel.number, FailureOperation.WATCHDOG_ASYNC, error);
                    }
                } finally {
                    reportFailure();
                }
            });
        } catch (Throwable error) {
            fail(Failure.TIMER_FAILED, channel.number, FailureOperation.WATCHDOG_SYNC, error);
        }
    }

    private void disarm(Channel channel) { channel.expiry = null; }

    private void fail(Failure reason, int number) {
        fail(reason, number, FailureOperation.NONE, null);
    }

    private void fail(Failure reason, int number, FailureOperation operation, Throwable error) {
        if (closed || firstFailureCaptured) return;
        firstFailureCaptured = true; // Freeze the initiating failure before collecting cause metadata.
        Channel channel = channels.get(number);
        firstFailure = new FailureDiagnostic(reason, number,
                channel != null && channel.acknowledged, pendingCount, pendingBytes, operation, failureCauseClasses(error));
        if (reason == Failure.CONTROL_SEND_FAILED) controlFailures = increment(controlFailures);
        if (reason == Failure.ACK_TIMEOUT || reason == Failure.SEND_TIMEOUT) timeouts = increment(timeouts);
        close();
        pendingFailure = reason;
    }

    private void failureCallback(Failure reason, int number, FailureOperation operation, Throwable error) {
        try {
            synchronized (this) { fail(reason, number, operation, error); }
        } finally {
            reportFailure();
        }
    }

    private void reportFailure() {
        // A synchronous AsyncTask callback can still be inside an outer submit/pump critical section.
        if (Thread.holdsLock(this)) return;
        Failure failure;
        synchronized (this) {
            failure = pendingFailure;
            pendingFailure = null;
        }
        if (failure != null) onFailure.accept(failure);
    }

    synchronized void close() {
        if (closed) return;
        closed = true;
        ready.clear();
        for (Channel channel : channels.values()) {
            disarm(channel);
            channel.timerToken++;
            channel.timerScheduled = false;
            cancel(channel.timer);
            channel.timer = null;
            cancel(channel.opening);
            cancel(channel.sendingTask);
            channel.opening = null;
            channel.sendingTask = null;
            channel.pending.clear();
            channel.replaceable.clear();
            channel.sending = false;
            channel.inFlightBytes = 0;
        }
        pendingCount = 0;
        pendingSnapshots = 0;
        pendingBytes = 0;
    }

    synchronized FailureDiagnostic failureDiagnostic() { return firstFailure; }

    synchronized boolean needsOpen(int number) { return !isClosed() && !channels.containsKey(number); }
    synchronized boolean isClosed() { return closed || firstFailureCaptured; }
    synchronized Diagnostic diagnostic(int number) {
        Channel channel = channels.get(number);
        String state = isClosed() ? "CLOSED" : channel == null ? "UNUSED" : channel.acknowledged ? "OPEN" : "WAITING_ACK";
        return new Diagnostic(state, pendingCount, pendingBytes, controlFailures, timeouts, acknowledgements, nativeSends);
    }
    private static int increment(int value) { return value == Integer.MAX_VALUE ? value : value + 1; }
    private static void cancel(AsyncTask<?> task) {
        if (task != null) {
            try { task.cancel(); } catch (Throwable ignored) { /* Teardown must release every retained frame. */ }
        }
    }
}
