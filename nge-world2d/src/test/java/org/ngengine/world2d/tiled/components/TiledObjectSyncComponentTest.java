package org.ngengine.world2d.tiled.components;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.math.BigInteger;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.ngengine.Components;
import org.ngengine.components.AbstractComponentManager;
import org.ngengine.network.interpolation.TransformInterpolatorAndPredictor;
import org.ngengine.network.protocol.DynamicSerializerProtocol;
import org.ngengine.network.quantization.TransformQuantizer;
import org.ngengine.world2d.TiledWorld2dManagerComponent;
import org.ngengine.world2d.tiled.components.messages.TiledObjectSnapshotMessage;
import org.ngengine.world2d.tiled.core.TiledMap;
import org.ngengine.world2d.tiled.core.TiledObjectLayer;
import org.ngengine.world2d.tiled.core.entity.TiledObjectEntity;
import org.ngengine.world2d.tiled.core.tileset.Tile;
import org.ngengine.world2d.tiled.core.tileset.Tileset;

import com.jme3.math.Quaternion;
import com.jme3.math.Transform;
import com.jme3.math.Vector3f;
import com.jme3.system.Clock;

public class TiledObjectSyncComponentTest {
    private static final float EPSILON = 0.03f;

    @Test
    public void runtimeTilesetReferenceWinsOverCollidingMapGid() {
        TiledMap map = new TiledMap(4, 4);
        Tileset terrain = tileset("tilesets/terrain.tsx", "terrain", 1, "floor");
        Tileset particles = tileset("tilesets/spray.tsx", "spray", 0, "particle_extinguisher");
        map.addTileset(terrain);
        map.addTileset(particles);

        Tile resolved = TiledTileReferenceResolver.resolve(
            null,
            map,
            1,
            "tilesets/spray.tsx",
            "particle_extinguisher",
            0
        );

        assertEquals(particles.getTile(0), resolved);
    }

    @Test
    public void stableTileReferencePreservesEditorAuthoredHorizontalFlip() {
        TiledMap map = new TiledMap(4, 4);
        Tileset walls = tileset("tilesets/walls.tsx", "walls", 31, "wall");
        map.addTileset(walls);

        int flippedGid = 31 | Tile.FLIPPED_HORIZONTALLY_FLAG;
        Tile resolved = TiledTileReferenceResolver.resolve(
            null,
            map,
            flippedGid,
            "tilesets/walls.tsx",
            "wall",
            0
        );

        assertEquals("wall", resolved.getClazz());
        assertEquals(0, resolved.getId());
        assertEquals(Tile.FLIPPED_HORIZONTALLY_FLAG, resolved.getFlippedMask());
        assertEquals(0, walls.getTile(0).getFlippedMask());
    }

    @Test
    public void runtimeTileReferenceRoundTripsThroughTheNetworkProtocol() {
        TiledObjectSnapshotMessage snapshot = new TiledObjectSnapshotMessage();
        snapshot.setTileSource("tilesets/spray.tsx");
        snapshot.setTileClass("particle_extinguisher");
        snapshot.setTileId(7);
        snapshot.setProperties(Map.of("nge:internal:pose-time", 23_000L, "role", "fixture"));

        DynamicSerializerProtocol sender = new DynamicSerializerProtocol(true, ignored -> { }, 1L);
        DynamicSerializerProtocol receiver = new DynamicSerializerProtocol(true, ignored -> { }, -1L);
        TiledObjectSnapshotMessage decoded = (TiledObjectSnapshotMessage) receiver.toMessage(
            sender.toByteBuffer(snapshot, null)
        );

        assertEquals("tilesets/spray.tsx", decoded.getTileSource());
        assertEquals("particle_extinguisher", decoded.getTileClass());
        assertEquals(7, decoded.getTileId());
        assertEquals(23_000L, decoded.getProperties().get("nge:internal:pose-time"));
        assertEquals(Map.of("role", "fixture"), TiledObjectSyncComponent.entityProperties(decoded));
    }

    @Test
    public void lagAfterSnapshotGapSettlesOnLatestTransformWithoutClearingHistory()
            throws Exception {
        TiledMap map = new TiledMap(16, 16);
        map.setTileWidth(256);
        map.setTileHeight(128);
        TiledObjectLayer players = new TiledObjectLayer(map.getWidth(), map.getHeight());
        players.setName("players");
        map.addLayer(players);

        TiledObjectEntity entity =
            new TiledObjectEntity(BigInteger.valueOf(77), 0, 0, 32, 32);
        entity.putProperty("net.sync.component", ReplicaObjectSyncComponent.class.getName());
        players.add(entity);

        TiledWorld2dManagerComponent worlds =
            new TiledWorld2dManagerComponent((String) null);
        Components.mount(entity, worlds);
        entity.getComponentManager().setParent(new TestComponentManager());
        entity.getComponentManager().update(null, map, players, entity, 0f);
        ReplicaObjectSyncComponent sync =
            entity.getComponentManager().getComponent(ReplicaObjectSyncComponent.class);

        TransformQuantizer quantizer = worlds.getTransformQuantizer(map);
        Vector3f initial = new Vector3f(36f, 0f, 36f);
        Vector3f latest = new Vector3f(1408f, 0f, 1152f);
        sync.onSnapshot(snapshot(quantizer, initial));
        assertEquals(1, sync.getInterpolatorFactoryInvocationCount());

        Vector3f expectedInitial =
            quantizer.dequantizePosition(quantizer.quantizePosition(initial));
        Vector3f expectedLatest =
            quantizer.dequantizePosition(quantizer.quantizePosition(latest));
        assertEquals(expectedInitial.x, entity.getX(), EPSILON);
        assertEquals(expectedInitial.z, entity.getY(), EPSILON);

        TransformInterpolatorAndPredictor interpolator =
            field(sync, "transformInterpolator", TransformInterpolatorAndPredictor.class);
        long staleSnapshotTime = System.currentTimeMillis() - 2_000L;
        interpolator.clear();
        interpolator.addTransformPoint(
            staleSnapshotTime,
            new Transform(
                expectedInitial,
                new Quaternion(),
                new Vector3f(1f, 1f, 1f)
            )
        );
        setField(sync, "lastSnapshotPointMillis", staleSnapshotTime);

        sync.onSnapshot(snapshot(quantizer, latest));
        assertEquals(1, sync.getInterpolatorFactoryInvocationCount());
        assertEquals(2, interpolator.size());
        assertEquals(expectedInitial.x, entity.getX(), EPSILON);
        assertEquals(expectedInitial.z, entity.getY(), EPSILON);

        sync.onTiledEntityLogicUpdate(entity.getComponentManager(), 0f, entity);

        assertEquals(expectedLatest.x, entity.getX(), EPSILON);
        assertEquals(expectedLatest.z, entity.getY(), EPSILON);
        assertEquals(2, interpolator.size());
    }

    @Test
    public void sparseSnapshotsAndBurstsKeepTheRemoteReplicaMoving() {
        for (int framesBetweenSnapshots : new int[]{8, 15, 6}) {
            MotionReplica sync = new MotionReplica();
            Clock.setProvider(sync);
            try {
                double previous = 0;
                int stops = 0;
                double maxStep = 0;
                for (int frame = 0; frame < 360; frame++) {
                    sync.now = Math.round(frame * 1000.0 / 60);
                    if (framesBetweenSnapshots == 6 && frame % 12 == 0) {
                        if (frame > 0) {
                            sync.receive(frame - 6, 80 + (frame - 6) * 3);
                        }
                        sync.receive(frame, 80 + frame * 3);
                    } else if (framesBetweenSnapshots != 6 && frame % framesBetweenSnapshots == 0) {
                        sync.receive(frame, 80 + frame * 3);
                    }
                    sync.update();
                    double x = sync.entity.getX();
                    if (frame >= 60) {
                        double step = x - previous;
                        if (step < 0.01) {
                            stops++;
                        }
                        maxStep = Math.max(maxStep, step);
                    }
                    previous = x;
                }
                assertTrue(stops < 8, "immobile or reversed frames: " + stops);
                assertTrue(maxStep < 9, "largest frame step: " + maxStep);
            } finally {
                Clock.resetProvider();
            }
        }
    }

    @Test
    public void jitterBufferKeepsUniformMotionWhenSnapshotDeliveryIsIrregular() {
        int[] arrivalGaps = {10, 24, 7, 31, 9, 16, 5, 21};
        for (boolean networkChangesMidRun : new boolean[]{false, true}) {
            MotionReplica sync = new MotionReplica();
            Clock.setProvider(sync);
            try {
                double previous = 0;
                int nextArrival = 0;
                int gapIndex = 0;
                for (int frame = 0; frame < 960; frame++) {
                    sync.now = Math.round(frame * 1000.0 / 60);
                    if (frame == nextArrival) {
                        int sentFrame = networkChangesMidRun ? frame : frame - frame % 6;
                        sync.receive(sentFrame, 80 + sentFrame * 3);
                        nextArrival += networkChangesMidRun && frame < 240
                            ? 6 : arrivalGaps[gapIndex++ % arrivalGaps.length];
                    }
                    sync.update();
                    double x = sync.entity.getX();
                    if (frame >= 360) {
                        double step = x - previous;
                        assertTrue(step > 0.1 && step < 5, "uneven movement at frame " + frame + ": " + step);
                    }
                    if (networkChangesMidRun && frame >= 240) {
                        assertTrue(x >= previous - 0.01, "moved backward after a packet delay at frame " + frame);
                    }
                    previous = x;
                }
            } finally {
                Clock.resetProvider();
            }
        }
    }

    @Test
    public void steadyPlayerDoesNotPulseWhenFrameCallbacksAreUneven() {
        MotionReplica sync = new MotionReplica();
        sync.smoothing = 0.055f;
        Clock.setProvider(sync);
        try {
            int[] frameGaps = {9, 21, 14, 23, 16, 11, 24};
            int nextPoseFrame = 0;
            double previous = 80;
            for (int step = 0; step < 300; step++) {
                int gapMillis = frameGaps[step % frameGaps.length];
                sync.now += gapMillis;
                while (Math.round(nextPoseFrame * 1000.0 / 60) <= sync.now) {
                    sync.receive(nextPoseFrame, 80 + nextPoseFrame * 3);
                    nextPoseFrame += 5;
                }
                sync.update();
                double x = sync.entity.getX();
                if (step > 140) {
                    double speed = (x - previous) / gapMillis;
                    assertTrue(speed > 0.135 && speed < 0.225, "irregular speed at " + step + ": " + speed);
                }
                previous = x;
            }
        } finally {
            Clock.resetProvider();
        }
    }

    @Test
    public void bufferedReplicaContinuesForwardUnderOrderedMobileJitter() {
        MotionReplica sync = new MotionReplica();
        sync.smoothing = 0.055f;
        sync.delay = 1_000;
        sync.maxExtrapolation = 0;
        Clock.setProvider(sync);
        try {
            int poseFrame = 0;
            long arrival = 400;
            double previous = 0;
            for (int frame = 0; frame < 1_000; frame++) {
                sync.now = Math.round(frame * 1000.0 / 60);
                while (arrival <= sync.now) {
                    sync.receive(poseFrame, 80 + poseFrame * 2);
                    poseFrame += 6;
                    int poseMillis = poseFrame * 1000 / 60;
                    arrival = Math.max(arrival, poseMillis + 400 + ((poseMillis * 173 / 100) % 420));
                }
                sync.update();
                double x = sync.entity.getX();
                if (frame >= 240) {
                    double step = x - previous;
                    assertTrue(step > 1.65 && step < 2.35,
                        "irregular motion at frame " + frame + ": " + step);
                }
                previous = x;
            }
        } finally {
            Clock.resetProvider();
        }
    }

    @Test
    public void bufferedReplicaDoesNotRewindAfterBurstStalls() {
        MotionReplica sync = new MotionReplica();
        sync.smoothing = 0.055f;
        sync.delay = 1_000;
        sync.maxExtrapolation = 0;
        sync.adaptiveCap = 2_000;
        Clock.setProvider(sync);
        try {
            int poseFrame = 0;
            long arrival = 240;
            double previous = 0;
            int heldFrames = 0;
            for (int frame = 0; frame < 1_800; frame++) {
                sync.now = Math.round(frame * 1000.0 / 60);
                while (arrival <= sync.now) {
                    sync.receive(poseFrame, 80 + poseFrame * 2);
                    poseFrame += 6;
                    int poseMillis = poseFrame * 1000 / 60;
                    int latency = 240 + (poseMillis % 5_300 == 0 ? 1_900 : 0);
                    arrival = Math.max(arrival, poseMillis + latency);
                }
                sync.update();
                double x = sync.entity.getX();
                if (frame >= 240) {
                    double step = x - previous;
                    assertTrue(step >= -0.01,
                        "motion reversed after a stalled delivery at frame " + frame + ": " + step);
                    if (Math.abs(step) < 0.01) {
                        heldFrames++;
                    }
                }
                previous = x;
            }
            assertTrue(heldFrames < 50, "too many stationary frames: " + heldFrames);
        } finally {
            Clock.resetProvider();
        }
    }

    @Test
    public void delayedReplicaDoesNotJumpAheadWhenMovementResumesAfterAnIdleGap() {
        for (long latency : new long[]{35, 285, 940}) {
            MotionReplica sync = new MotionReplica() {
                @Override
                protected long getSparsePoseResumeWindowMillis() {
                    return 110;
                }
            };
            sync.smoothing = 0.055f;
            sync.delay = 1_000;
            sync.maxExtrapolation = 0;
            sync.adaptiveCap = 2_000;
            Clock.setProvider(sync);
            try {
                double oldX = 0;
                long lastFrame = 0;
                for (int tick = 0; tick <= 420; tick++) {
                    sync.now = Math.round(tick * 1000.0 / 60);
                    while (Math.round(lastFrame * 1000.0 / 60) + latency <= sync.now) {
                        int f = (int) lastFrame;
                        if (f == 0 || f >= 120) {
                            sync.receive(f, 80 + Math.max(0, f - 119) * 2);
                        }
                        lastFrame += 6;
                    }
                    sync.update();
                    double x = sync.entity.getX();
                    if (tick >= 110) {
                        assertTrue(x >= oldX - 0.02, "rewound at " + tick + ", one-way delay " + latency);
                        assertTrue(x - oldX < 4.5, "jumped at " + tick + ": " + (x - oldX)
                                + ", one-way delay " + latency);
                    }
                    oldX = x;
                }
                assertTrue(oldX > 400, "never resumed motion for one-way delay " + latency);
            } finally {
                Clock.resetProvider();
            }
        }
    }

    @Test
    public void longGapDuringContinuousMovementDoesNotBecomeAFalseIdle() {
        double[] maxSteps = new double[2];
        int[] held = new int[2];
        for (int pass = 0; pass < 2; pass++) {
            MotionReplica sync = new MotionReplica() {
                @Override
                protected long getSparsePoseResumeWindowMillis() {
                    return 110;
                }
            };
            sync.smoothing = 0.055f;
            sync.delay = 2_000;
            sync.maxExtrapolation = 0;
            sync.adaptiveCap = 2_000;
            Clock.setProvider(sync);
            try {
                double oldX = 0;
                for (int frame = 0; frame < 360; frame++) {
                    sync.now = Math.round(frame * 1000.0 / 60);
                    boolean skipSnapshot = pass == 1 && frame > 120 && frame < 192;
                    if (frame % 6 == 0 && !skipSnapshot) {
                        sync.receive(frame, 80 + frame * 2);
                    }
                    sync.update();
                    double x = sync.entity.getX();
                    if (frame >= 250 && frame <= 350) {
                        double step = x - oldX;
                        if (step < 0.1) held[pass]++;
                        maxSteps[pass] = Math.max(maxSteps[pass], step);
                    }
                    oldX = x;
                }
            } finally {
                Clock.resetProvider();
            }
        }
        assertTrue(maxSteps[1] < maxSteps[0] * 2 && held[1] < held[0] + 8,
                "control peak=" + maxSteps[0] + ", hold=" + held[0]
                    + "; missing snapshots peak=" + maxSteps[1] + ", hold=" + held[1]);
    }

    @Test
    public void stationaryHintDoesNotManufactureAnIdleDuringAnActiveSenderGap() {
        MotionReplica sender = new MotionReplica() {
            @Override
            protected long getSparsePoseResumeWindowMillis() {
                return 110;
            }
        };
        Clock.setProvider(sender);
        try {
            sender.entity.setX(83);
            sender.now = 10_000;
            sender.requestSnapshot(null);
            sender.now += 1_200;
            sender.entity.setX(230);
            TiledObjectSnapshotMessage moving = sender.requestSnapshot(null);
            String key = "nge:internal:pose-resumed";
            assertEquals(0L, moving.getProperties().get(key));
            for (int i = 0; i < 5; i++) {
                sender.now += 100;
                TiledObjectSnapshotMessage stationary = sender.requestSnapshot(null);
                assertEquals(moving.getProperties(), stationary.getProperties());
            }
            long lastStationary = sender.now;
            sender.now += 100;
            sender.entity.setX(240);
            TiledObjectSnapshotMessage resumed = sender.requestSnapshot(null);
            assertEquals(lastStationary, resumed.getProperties().get(key));
            assertTrue(!TiledObjectSyncComponent.entityProperties(resumed).containsKey(key));
        } finally {
            Clock.resetProvider();
        }
    }

    @Test
    public void poseTimestampIsRetainedWhileStationary() {
        MotionReplica sync = new MotionReplica();
        Clock.setProvider(sync);
        try {
            sync.now = 10_000L;
            TiledObjectSnapshotMessage initial = sync.requestSnapshot(null);
            sync.now += 100;
            TiledObjectSnapshotMessage stationary = sync.requestSnapshot(null);
            assertEquals(initial.getProperties(), stationary.getProperties());
            sync.entity.setX(4);
            TiledObjectSnapshotMessage moved = sync.requestSnapshot(null);
            assertEquals(10_100L, moved.getProperties().get("nge:internal:pose-time"));
        } finally {
            Clock.resetProvider();
        }
    }

    @Test
    public void settlesAfterSilenceResumesSmoothlyAndSnapsOnTeleport() {
        MotionReplica sync = new MotionReplica();
        Clock.setProvider(sync);
        try {
            for (int frame = 0; frame <= 90; frame++) {
                sync.now = Math.round(frame * 1000.0 / 60);
                if (frame <= 30 && frame % 6 == 0) {
                    sync.receive(frame, 80 + frame * 3);
                }
                sync.update();
            }
            assertEquals(170, sync.entity.getX(), 0.15);
            sync.receive(90, 220);
            sync.update();
            assertTrue(sync.entity.getX() < 220);
            sync.now += 100;
            sync.receive(96, 2200);
            assertEquals(2200, sync.entity.getX(), EPSILON);
        } finally {
            Clock.resetProvider();
        }
    }

    private static class MotionReplica extends TiledObjectSyncComponent implements Clock.Provider {
        final TiledObjectEntity entity = new TiledObjectEntity(BigInteger.valueOf(77), 0, 0, 32, 32);
        final TiledWorld2dManagerComponent worlds = new TiledWorld2dManagerComponent((String) null);
        final TiledMap map = new TiledMap(16, 16);
        long now;
        float smoothing;
        long delay = 100;
        long maxExtrapolation = 100;
        long adaptiveCap = 650;

        MotionReplica() {
            map.setTileWidth(256);
            map.setTileHeight(128);
            TiledObjectLayer layer = new TiledObjectLayer(16, 16);
            layer.setName("players");
            map.addLayer(layer);
            layer.add(entity);
        }

        public long nanoTime() { return now * 1_000_000; }
        public long currentTimeMillis() { return now; }
        public Instant now() { return Instant.ofEpochMilli(now); }
        public boolean checkAuthority() { return false; }
        public TiledObjectEntity getNetworkEntity() { return entity; }
        public <T> T getInstanceOf(Class<T> type) {
            return type == TiledWorld2dManagerComponent.class ? type.cast(worlds) : null;
        }

        protected long getMaxAdaptiveInterpolationDelayMillis() { return adaptiveCap; }
        protected float getRemoteMotionSmoothingSeconds() { return smoothing; }

        protected TransformInterpolatorAndPredictor createTransformInterpolator(float scale) {
            return new TransformInterpolatorAndPredictor(Duration.ofMillis(delay), Duration.ofSeconds(6),
                Duration.ofMillis(maxExtrapolation), Duration.ofMillis(800), 128, 0.35f, 5f * scale, 2f, 12f * scale, 1f, 2.6f);
        }

        void receive(int frame, float x) {
            TiledObjectSnapshotMessage snapshot = snapshot(worlds.getTransformQuantizer(map), new Vector3f(x, 0, 130));
            snapshot.setProperties(Map.of("nge:internal:pose-time", 10_000L + Math.round(frame * 1000.0 / 60)));
            onSnapshot(snapshot);
        }

        void update() {
            onTiledEntityLogicUpdate(null, 1f / 60, entity);
        }
    }

    private static TiledObjectSnapshotMessage snapshot(
            TransformQuantizer quantizer,
            Vector3f position) {
        TiledObjectSnapshotMessage snapshot = new TiledObjectSnapshotMessage();
        snapshot.setPackedTranslation(quantizer.quantizePosition(position));
        snapshot.setPackedRotation(quantizer.quantizeRotation(new Quaternion()));
        snapshot.setProperties(Map.of());
        snapshot.setWidth(32);
        snapshot.setHeight(32);
        return snapshot;
    }

    private static Tileset tileset(
            String source,
            String name,
            int firstGid,
            String tileClass) {
        Tileset tileset = new Tileset();
        tileset.setSource(source);
        tileset.setName(name);
        tileset.setFirstGid(firstGid);
        Tile tile = new Tile(0, firstGid, 32, 32);
        tile.setClazz(tileClass);
        tile.setTileset(tileset);
        tileset.addTile(tile);
        return tileset;
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = TiledObjectSyncComponent.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static <T> T field(Object target, String name, Class<T> type)
            throws Exception {
        Field field = TiledObjectSyncComponent.class.getDeclaredField(name);
        field.setAccessible(true);
        return type.cast(field.get(target));
    }

    public static class ReplicaObjectSyncComponent extends TiledObjectSyncComponent {
        private int interpolatorFactoryInvocationCount;

        @Override
        public boolean checkAuthority() {
            return false;
        }

        @Override
        protected TransformInterpolatorAndPredictor createTransformInterpolator(float worldScale) {
            interpolatorFactoryInvocationCount++;
            return super.createTransformInterpolator(worldScale);
        }

        int getInterpolatorFactoryInvocationCount() {
            return interpolatorFactoryInvocationCount;
        }
    }

    private static class TestComponentManager extends AbstractComponentManager {
    }
}
