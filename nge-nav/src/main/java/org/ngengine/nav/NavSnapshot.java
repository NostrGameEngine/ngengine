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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;

final class NavSnapshot {

    final long revision, surfaceRevision;
    final NavChunk[] chunks;
    final NavGeometry[] geometry;
    final NavGeometry[][] obstacles;
    final long[] nodeEnds;
    final long[] clearanceEpoch;
    private static final NavGeometry[] EMPTY = new NavGeometry[0];
    final NavLink[] links;
    private final int[] slots;

    NavSnapshot(long revision, long surfaceRevision, NavChunk[] chunks, NavGeometry[] geometry, NavLink[] links) {
        this(revision, surfaceRevision, chunks, geometry, links, null);
    }

    NavSnapshot(long revision, long surfaceRevision, NavChunk[] chunks, NavGeometry[] geometry, NavLink[] links,
            NavSnapshot previous) {
        this.revision = revision;
        this.surfaceRevision = surfaceRevision;
        this.chunks = chunks;
        this.geometry = geometry;
        this.links = links;
        boolean reuse = previous != null && previous.chunks == chunks;
        if (reuse) {
            slots = previous.slots;
            nodeEnds = previous.nodeEnds;
        } else {
            slots = indexPages(chunks);
            nodeEnds = new long[chunks.length];
            long count = 0;
            for (int i = 0; i < chunks.length; i++) nodeEnds[i] = count += chunks[i].nodeCount;
        }
        if (reuse && previous.geometry == geometry) {
            obstacles = previous.obstacles;
            clearanceEpoch = previous.clearanceEpoch;
            return;
        }
        obstacles = new NavGeometry[chunks.length][];
        clearanceEpoch = new long[chunks.length];
        if (chunks.length == 0) return;
        NavSettings settings = chunks[0].settings;
        @SuppressWarnings("unchecked")
        ArrayList<NavGeometry>[] buckets = (ArrayList<NavGeometry>[]) new ArrayList<?>[chunks.length];
        Vector3f corner = new Vector3f();
        for (NavGeometry g : geometry) {
            if ((g.flags & NavGeometry.MOVABLE_OBSTACLE) != 0) indexObstacle(g, settings, buckets, corner);
        }
        if (reuse) System.arraycopy(previous.clearanceEpoch, 0, clearanceEpoch, 0, chunks.length);
        for (int i = 0; i < chunks.length; i++) {
            NavGeometry[] bucket = buckets[i] == null ? EMPTY : buckets[i].toArray(EMPTY);
            if (reuse && Arrays.equals(previous.obstacles[i], bucket)) {
                obstacles[i] = previous.obstacles[i];
                continue;
            }
            obstacles[i] = bucket;
            // Small planar walk edges and their clearance fit within this one-page halo.
            NavChunkKey key = chunks[i].key;
            if (reuse && settings.planar) {
                for (int y = key.y - 1; y <= key.y + 1; y++) for (int x = key.x - 1; x <= key.x + 1; x++) {
                    int neighbor = index(x, y, 0);
                    if (neighbor >= 0) clearanceEpoch[neighbor] = revision;
                }
            } else clearanceEpoch[i] = revision;
        }
    }

    private void indexObstacle(NavGeometry g, NavSettings settings, ArrayList<NavGeometry>[] buckets, Vector3f corner) {
        float minX = Float.POSITIVE_INFINITY, minY = minX, minZ = minX;
        float maxX = -minX, maxY = maxX, maxZ = maxX;
        for (int i = 0; i < 8; i++) {
            corner.set((i & 1) == 0 ? g.minX : g.maxX, (i & 2) == 0 ? g.minY : g.maxY,
                    (i & 4) == 0 ? g.minZ : g.maxZ);
            settings.toLocal(corner, corner);
            minX = Math.min(minX, corner.x); maxX = Math.max(maxX, corner.x);
            minY = Math.min(minY, corner.y); maxY = Math.max(maxY, corner.y);
            minZ = Math.min(minZ, corner.z); maxZ = Math.max(maxZ, corner.z);
        }
        float span = settings.cellSize * settings.chunkSize;
        float pad = settings.cellSize;
        int x0 = (int) Math.floor((minX - pad) / span), x1 = (int) Math.floor((maxX + pad) / span);
        int y0 = (int) Math.floor((minY - pad) / span), y1 = (int) Math.floor((maxY + pad) / span);
        int z0 = settings.planar ? 0 : (int) Math.floor((minZ - pad) / span);
        int z1 = settings.planar ? 0 : (int) Math.floor((maxZ + pad) / span);
        double volume = (x1 - (double) x0 + 1) * (y1 - (double) y0 + 1) * (z1 - (double) z0 + 1);
        // Huge obstacles in sparse, manually paged worlds must not enumerate empty space.
        if (volume >= chunks.length || x1 == Integer.MAX_VALUE || y1 == Integer.MAX_VALUE || z1 == Integer.MAX_VALUE) {
            for (int i = 0; i < chunks.length; i++) {
                NavChunkKey k = chunks[i].key;
                if (k.x < x0 || k.x > x1 || k.y < y0 || k.y > y1 || k.z < z0 || k.z > z1) continue;
                if (buckets[i] == null) buckets[i] = new ArrayList<>();
                buckets[i].add(g);
            }
        } else {
            for (int z = z0; z <= z1; z++) for (int y = y0; y <= y1; y++) for (int x = x0; x <= x1; x++) {
                int i = index(x, y, z);
                if (i < 0) continue;
                if (buckets[i] == null) buckets[i] = new ArrayList<>();
                buckets[i].add(g);
            }
        }
    }

    private static int[] indexPages(NavChunk[] chunks) {
        Arrays.sort(chunks, Comparator.comparingLong(chunk -> chunk.serial));
        int capacity = 16;
        while (capacity < chunks.length * 2L) capacity <<= 1;
        int[] slots = new int[capacity];
        for (int i = 0; i < chunks.length; i++) {
            int slot = chunks[i].key.hashCode() & (capacity - 1);
            while (slots[slot] != 0) slot = (slot + 1) & (capacity - 1);
            slots[slot] = i + 1;
        }
        return slots;
    }

    NavChunk chunk(int x, int y, int z) {
        int i = index(x, y, z);
        return i < 0 ? null : chunks[i];
    }

    int index(int x, int y, int z) {
        int slot = (x * 73856093 ^ y * 19349663 ^ z * 83492791) & (slots.length - 1);
        while (slots[slot] != 0) {
            NavChunk chunk = chunks[slots[slot] - 1];
            if (chunk.key.x == x && chunk.key.y == y && chunk.key.z == z) return slots[slot] - 1;
            slot = (slot + 1) & (slots.length - 1);
        }
        return -1;
    }

    NavChunk resolve(long reference) {
        long serial = reference >>> 24;
        int low = 0, high = chunks.length - 1;
        while (low <= high) {
            int middle = (low + high) >>> 1;
            NavChunk chunk = chunks[middle];
            if (chunk.serial < serial) low = middle + 1; else if (chunk.serial > serial) high = middle - 1; else return (
                    (reference & 0xffffffL) >>> 3 < chunk.nodeCount
                )
                ? chunk
                : null;
        }
        return null;
    }

    static long reference(NavChunk chunk, int node, NavMode mode) {
        return (chunk.serial << 24) | ((long) node << 3) | mode.ordinal();
    }

    static int node(long reference) {
        return (int) ((reference & 0xffffffL) >>> 3);
    }

    static NavMode mode(long reference) {
        return NavMode.ALL[(int) reference & 7];
    }
}
