package org.ngengine.world2d.tiled.components;

import java.math.BigInteger;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.ngengine.components.AbstractComponent;
import org.ngengine.components.ComponentManager;
import org.ngengine.network.RemotePeer;
import org.ngengine.network.components.NetcodeDespawnActionMessage;
import org.ngengine.network.components.SnapshotMessage;
import org.ngengine.network.interpolation.TransformInterpolatorAndPredictor;
import org.ngengine.network.quantization.TransformQuantizer;

import com.jme3.math.Quaternion;
import com.jme3.math.Transform;
import com.jme3.math.Vector3f;
import com.jme3.system.Clock;

import org.ngengine.world2d.tiled.components.fragments.TiledEntityLifecycleFragment;
import org.ngengine.world2d.tiled.components.fragments.TiledEntityLogicFragment;
import org.ngengine.world2d.tiled.components.fragments.TiledNetcodeFragment;
import org.ngengine.world2d.tiled.components.messages.TiledObjectSnapshotMessage;
import org.ngengine.world2d.tiled.core.TiledBase;
import org.ngengine.world2d.tiled.core.TiledMap;
import org.ngengine.world2d.tiled.core.TiledObjectLayer;
import org.ngengine.world2d.tiled.core.entity.TiledObjectEntity;
import org.ngengine.world2d.tiled.core.tileset.Tile;
import org.ngengine.world2d.tiled.enums.ObjectShape;
import org.ngengine.world2d.TiledWorld2dManagerComponent;
import com.jme3.asset.AssetManager;

/**
 * Single authoritative entity-level snapshot producer/consumer.
 */
public class TiledObjectSyncComponent extends AbstractComponent implements TiledNetcodeFragment, TiledEntityLifecycleFragment, TiledEntityLogicFragment {
    private static final float FALLBACK_WORLD_SCALE = 1f;
    private static final long MAX_ADAPTIVE_DELAY_MILLIS = 650;
    private static final long IDLE_SETTLE_AFTER_MILLIS = 600;
    private static final String POSE_TIMESTAMP = "nge:internal:pose-time";
    private static final String POSE_HEADING = "nge:internal:pose-heading";
    private static final String POSE_RESUMED = "nge:internal:pose-resumed";
    private static final long MIN_STATIONARY_MILLIS = 250;

    private boolean despawnRequested = false;
    private transient TransformInterpolatorAndPredictor transformInterpolator;
    private transient Transform snapshotTransformScratch;
    private transient Transform sampledTransformScratch;
    private transient float[] sampledAnglesScratch;
    private transient long lastSnapshotPointMillis = Long.MIN_VALUE;
    private transient String lastAuthorityPeer = null;
    private transient long poseTimestamp;
    private transient long lastStationaryObservation;
    private transient long motionResumedAt;
    private transient long lastSentTranslation;
    private transient long lastSentRotation;
    private transient Float lastSentHeading;
    private transient long lastSourcePointMillis = Long.MIN_VALUE;
    private transient long sourceClockOffset;
    private transient long deliveryHorizonMillis;
    private transient long lastPoseArrivalMillis;
    private transient long playbackMillis = Long.MIN_VALUE;
    private transient long lastPlaybackUpdateMillis = Long.MIN_VALUE;
    private transient boolean recovering;

    @Override
    protected void onEnable(ComponentManager mng, boolean firstTime) {
        despawnRequested = false;
        transformInterpolator = null;
        snapshotTransformScratch = null;
        sampledTransformScratch = null;
        sampledAnglesScratch = null;
        resetPlayback();
        poseTimestamp = 0;
        lastStationaryObservation = 0;
        motionResumedAt = 0;
        lastAuthorityPeer = null;
    }

    @Override
    protected void onDisable(ComponentManager mng) {
        if (transformInterpolator != null) {
            transformInterpolator.clear();
        }
        transformInterpolator = null;
        snapshotTransformScratch = null;
        sampledTransformScratch = null;
        sampledAnglesScratch = null;
        resetPlayback();
        poseTimestamp = 0;
        lastStationaryObservation = 0;
        motionResumedAt = 0;
        lastAuthorityPeer = null;
    }

    @Override
    public BigInteger getNetworkId() {
        TiledObjectEntity entity = getNetworkEntity();
        return entity != null ? entity.getId() : null;
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T extends SnapshotMessage> T requestSnapshot(RemotePeer target) {
        TiledObjectEntity entity = getNetworkEntity();
        if (entity == null || entity.getId() == null || entity.getId().signum() < 0) {
            return null;
        }
        TiledObjectSnapshotMessage snapshot = new TiledObjectSnapshotMessage();
        snapshot.setReliable(true);
        snapshot.setMapScope(getMapScope());
        TiledObjectLayer layer = entity.getObjectGroup();
        TiledMap map = layer != null ? layer.getMap() : null;
        if (map == null) {
            return null;
        }
        snapshot.setLayerName(layer != null ? layer.getName() : null);
        snapshot.setEntityId(entity.getId().toString());
        TransformQuantizer quantizer = requireQuantizer(map);
        Transform transform = new Transform(
            new Vector3f((float) entity.getX(), 0f, (float) entity.getY()),
            new Quaternion().fromAngles(0f, 0f, (float) Math.toRadians(entity.getRotation())),
            new Vector3f(1f, 1f, 1f)
        );
        long[] packed = quantizer.quantizeTransform(transform);
        snapshot.setPackedTranslation(packed[0]);
        snapshot.setPackedRotation(packed[1]);
        snapshot.setName(entity.getName());
        snapshot.setClazz(entity.getClazz());
        snapshot.setVisible(entity.isVisible());
        snapshot.setWidth(entity.getWidth());
        snapshot.setHeight(entity.getHeight());
        snapshot.setShape(entity.getShape() != null ? entity.getShape().name() : null);
        snapshot.setGid(entity.getGid());
        Tile snapshotTile = entity.getTile();
        if (snapshotTile != null) {
            snapshot.setTileId(snapshotTile.getId());
            snapshot.setTileClass(snapshotTile.getClazz());
            snapshot.setTileSource(snapshotTile.getTileset() != null
                ? snapshotTile.getTileset().getSource() : null);
        }
        Map<String, Object> properties = sanitizeProperties(entity.getAllProperties());
        // Keep identical poses replaceable and suppressible by the diff protocol.
        long now = Clock.currentTimeMillis();
        boolean describeIdle = getSparsePoseResumeWindowMillis() > 0;
        Float heading = snapshotHeading(entity);
        if (poseTimestamp == 0 || lastSentTranslation != packed[0] || lastSentRotation != packed[1]
                || !java.util.Objects.equals(lastSentHeading, heading)) {
            if (describeIdle && lastStationaryObservation - poseTimestamp >= MIN_STATIONARY_MILLIS
                    && now - lastStationaryObservation <= MIN_STATIONARY_MILLIS) {
                motionResumedAt = lastStationaryObservation;
            }
            lastStationaryObservation = 0;
            poseTimestamp = Math.max(now, poseTimestamp + 1);
            lastSentTranslation = packed[0];
            lastSentRotation = packed[1];
            lastSentHeading = heading;
        } else if (describeIdle) {
            lastStationaryObservation = now;
        }
        Map<String, Object> wireProperties = new HashMap<>(properties);
        wireProperties.put(POSE_TIMESTAMP, poseTimestamp);
        if (heading != null) wireProperties.put(POSE_HEADING, (double) heading);
        if (describeIdle) {
            wireProperties.put(POSE_RESUMED, motionResumedAt);
        }
        snapshot.setProperties(wireProperties);
        return (T) snapshot;
    }

    @Override
    public <T extends SnapshotMessage> void onSnapshot(T actionMessage) {
        if (!(actionMessage instanceof TiledObjectSnapshotMessage)) {
            return;
        }
        TiledObjectEntity entity = getNetworkEntity();
        if (entity == null) {
            return;
        }
        TiledObjectSnapshotMessage snapshot = (TiledObjectSnapshotMessage) actionMessage;
        TiledMap map = entity.getObjectGroup() != null ? entity.getObjectGroup().getMap() : null;
        if (map == null) {
            return;
        }
        TransformQuantizer quantizer = requireQuantizer(map);
        Vector3f decodedPosition = quantizer.dequantizePosition(snapshot.getPackedTranslation());
        Quaternion decodedRotation = quantizer.dequantizeRotation(snapshot.getPackedRotation());
        ensureInterpolatorState(map);
        String currentAuthorityPeer = snapshot.getSource() != null
            && snapshot.getSource().getRemotePeer() != null
            && snapshot.getSource().getRemotePeer().getPubkey() != null
            ? snapshot.getSource().getRemotePeer().getPubkey().asHex()
            : null;
        if ((lastAuthorityPeer == null && currentAuthorityPeer != null)
            || (lastAuthorityPeer != null && !lastAuthorityPeer.equals(currentAuthorityPeer))) {
            transformInterpolator.clear();
            resetPlayback();
        }
        lastAuthorityPeer = currentAuthorityPeer;

        Map<String, Object> props = snapshot.getProperties();
        Object sourceTime = props != null ? props.get(POSE_TIMESTAMP) : null;
        long sourceMillis = sourceTime instanceof Long ? (Long) sourceTime : 0L;
        long nowMillis = Clock.currentTimeMillis();
        if (sourceMillis <= 0 || sourceMillis != lastSourcePointMillis) {
            long pointMillis = nowMillis;
            long sourceGap = sourceMillis - lastSourcePointMillis;
            if (sourceMillis > 0) {
                if (lastSourcePointMillis <= 0 || sourceGap <= 0 || sourceGap > 5_000) {
                    sourceClockOffset = nowMillis - sourceMillis;
                } else {
                    // Preserve sender spacing, including when several snapshots arrive in one frame.
                    pointMillis = sourceMillis + sourceClockOffset;
                }
            }
            if (lastSnapshotPointMillis != Long.MIN_VALUE) {
                long arrivalGap = nowMillis - lastPoseArrivalMillis;
                long adaptiveCap = getMaxAdaptiveInterpolationDelayMillis();
                // A long wait between two closely spaced source poses is a delivery stall,
                // not an idle actor starting to move again.
                boolean deliveryStall = sourceGap > 0 && sourceGap < 500 && arrivalGap > sourceGap;
                if (arrivalGap > 0 && (arrivalGap < 1_000 || deliveryStall)) {
                    // The oldest pose we had just before this arrival may lag well beyond the
                    // sender's nominal cadence. Keep enough history queued to cover that gap.
                    long horizon = Math.min(adaptiveCap, nowMillis - lastSnapshotPointMillis + 30);
                    deliveryHorizonMillis = Math.max(horizon,
                        Math.max(0L, deliveryHorizonMillis - Math.max(1L, arrivalGap / 125L)));
                }
                pointMillis = Math.max(pointMillis, lastSnapshotPointMillis + 1);
            }
            boolean discontinuity = lastSnapshotPointMillis != Long.MIN_VALUE
                && pointMillis - lastSnapshotPointMillis <= 500
                && Math.hypot(decodedPosition.x - snapshotTransformScratch.getTranslation().x,
                    decodedPosition.z - snapshotTransformScratch.getTranslation().z) > 5 * resolveWorldScale(map);
            if (discontinuity) {
                transformInterpolator.clear();
                playbackMillis = Long.MIN_VALUE;
                recovering = false;
            }
            long resumeWindow = getSparsePoseResumeWindowMillis();
            if (!discontinuity && resumeWindow > 0 && lastSourcePointMillis > 0 && sourceGap > 800
                    && lastSnapshotPointMillis != Long.MIN_VALUE
                    && pointMillis - lastSnapshotPointMillis > resumeWindow) {
                Object resumed = props != null ? props.get(POSE_RESUMED) : null;
                long stationaryUntil = resumed instanceof Long ? (Long) resumed : -1;
                // Older senders lack a hint. Preserve short idle resumes, but don't
                // squeeze a traversal over a missing sample range into one frame burst.
                double traveled = Math.hypot(decodedPosition.x - snapshotTransformScratch.getTranslation().x,
                        decodedPosition.z - snapshotTransformScratch.getTranslation().z);
                long holdUntil = stationaryUntil < 0 && traveled < resolveWorldScale(map) * 0.125
                        ? pointMillis - resumeWindow
                        : stationaryUntil > lastSourcePointMillis && stationaryUntil < sourceMillis
                                ? Math.min(pointMillis - resumeWindow, stationaryUntil + sourceClockOffset)
                                : lastSnapshotPointMillis;
                if (holdUntil > lastSnapshotPointMillis) {
                    transformInterpolator.addTransformPoint(holdUntil, snapshotTransformScratch);
                }
            }
            lastSourcePointMillis = sourceMillis;
            lastSnapshotPointMillis = pointMillis;
            lastPoseArrivalMillis = nowMillis;

            // 2D tiled coordinates map to X/Z, keeping Y flat.
            snapshotTransformScratch.getTranslation().set(decodedPosition.x, 0f, decodedPosition.z);
            Object heading = props != null ? props.get(POSE_HEADING) : null;
            setSnapshotRotation(snapshotTransformScratch.getRotation(), decodedRotation,
                heading instanceof Number ? ((Number) heading).floatValue() : Float.NaN);
            snapshotTransformScratch.getScale().set(1f, 1f, 1f);
            boolean initial = playbackMillis == Long.MIN_VALUE && transformInterpolator.size() == 0;
            transformInterpolator.addTransformPoint(pointMillis, snapshotTransformScratch);
            if (initial) {
                applyTransform(entity, snapshotTransformScratch);
            }
        }
        entity.setName(snapshot.getName());
        entity.setClazz(snapshot.getClazz());
        entity.setVisible(snapshot.isVisible());
        entity.setWidth(snapshot.getWidth());
        entity.setHeight(snapshot.getHeight());
        if (snapshot.getShape() != null && !snapshot.getShape().isEmpty()) {
            try {
                entity.setShape(ObjectShape.valueOf(snapshot.getShape()));
            } catch (IllegalArgumentException ex) {
                // Ignore unknown shape names from remote peers.
            }
        }
        applyTileFromSnapshot(entity, snapshot);
        entity.setProperties(entityProperties(snapshot));
    }

    @Override
    public void onTiledEntityLogicUpdate(ComponentManager mng, float tpf, TiledBase entry) {
        if (!(entry instanceof TiledObjectEntity)) {
            return;
        }
        if (checkAuthority()) {
            if (transformInterpolator != null) {
                transformInterpolator.clear();
            }
            resetPlayback();
            lastAuthorityPeer = null;
            return;
        }
        if (transformInterpolator == null || lastSnapshotPointMillis == Long.MIN_VALUE) {
            return;
        }
        TiledObjectEntity entity = (TiledObjectEntity) entry;
        TiledMap map = entity.getObjectGroup() != null ? entity.getObjectGroup().getMap() : null;
        long now = Clock.currentTimeMillis();
        long baseDelay = transformInterpolator.getInterpolationDelayMillis();
        long delay = Math.max(baseDelay, deliveryHorizonMillis);
        long desired = now - delay;
        long elapsed = lastPlaybackUpdateMillis == Long.MIN_VALUE
            ? 0L : Math.max(0L, now - lastPlaybackUpdateMillis);
        lastPlaybackUpdateMillis = now;
        if (playbackMillis == Long.MIN_VALUE) {
            playbackMillis = desired;
        } else {
            // Slowly adjust the buffer instead of alternating between sprinting and waiting.
            long expected = playbackMillis + elapsed;
            long correction = desired - expected;
            long slower = elapsed == 0 ? 0 : Math.max(1L, elapsed / 5L);
            long faster = elapsed == 0 ? 0 : Math.max(1L, elapsed / 10L);
            playbackMillis = expected + Math.max(-slower, Math.min(faster, correction));
            playbackMillis = Math.min(now - baseDelay, playbackMillis);
        }
        TransformInterpolatorAndPredictor.SampleResult sample =
            transformInterpolator.sample(now, now - playbackMillis, sampledTransformScratch,
                getSparsePoseResumeWindowMillis() > 0,
                getSparsePoseResumeWindowMillis() > 0 ? getMaxAdaptiveInterpolationDelayMillis() : 0);
        Transform target = sampledTransformScratch;
        if (sample.isLagging()) {
            recovering = true;
            if (sample.extrapolationMillis > 0 && now - lastPoseArrivalMillis < IDLE_SETTLE_AFTER_MILLIS) {
                // Out of samples briefly. Don't pull the rendered pose backward to an older packet.
                return;
            }
            // A quiet stream may just be stationary; settle on the last known pose without clearing history.
            target = snapshotTransformScratch;
        } else if (sample.status == TransformInterpolatorAndPredictor.Status.RECOVERED_WITH_SNAP) {
            recovering = true;
        }

        float smoothing = getRemoteMotionSmoothingSeconds();
        if (recovering || smoothing > 0f) {
            double dx = target.getTranslation().x - entity.getX();
            double dy = target.getTranslation().z - entity.getY();
            double distance = Math.hypot(dx, dy);
            if (distance > 5 * resolveWorldScale(map) || tpf <= 0f || distance < 0.05) {
                applyTransform(entity, target);
                recovering = false;
            } else {
                double alpha = 1.0 - Math.exp(-Math.min(elapsed, 100L) / (1000.0 * (recovering ? 0.075 : smoothing)));
                entity.setX(entity.getX() + alpha * dx);
                entity.setY(entity.getY() + alpha * dy);
                applyPoseRotation(entity, target.getRotation(), alpha);
            }
        } else {
            applyTransform(entity, target);
        }
    }

    private void resetPlayback() {
        lastSnapshotPointMillis = Long.MIN_VALUE;
        lastSourcePointMillis = Long.MIN_VALUE;
        deliveryHorizonMillis = 0;
        lastPoseArrivalMillis = 0;
        playbackMillis = Long.MIN_VALUE;
        lastPlaybackUpdateMillis = Long.MIN_VALUE;
        recovering = false;
    }

    protected long getMaxAdaptiveInterpolationDelayMillis() {
        return MAX_ADAPTIVE_DELAY_MILLIS;
    }

    /** Optional transition length after source poses were suppressed for a long idle. */
    protected long getSparsePoseResumeWindowMillis() {
        return 0L;
    }

    protected float getRemoteMotionSmoothingSeconds() {
        return 0f;
    }

    static Map<String, Object> entityProperties(TiledObjectSnapshotMessage snapshot) {
        Map<String, Object> properties = snapshot.getProperties();
        if (properties == null) {
            return Map.of();
        }
        if (!properties.containsKey(POSE_TIMESTAMP) && !properties.containsKey(POSE_RESUMED)
                && !properties.containsKey(POSE_HEADING)) {
            return properties;
        }
        Map<String, Object> clean = new HashMap<>(properties);
        clean.remove(POSE_TIMESTAMP);
        clean.remove(POSE_RESUMED);
        clean.remove(POSE_HEADING);
        return clean;
    }

    private void applyTransform(TiledObjectEntity entity, Transform transform) {
        entity.setX(transform.getTranslation().x);
        entity.setY(transform.getTranslation().z);
        applyPoseRotation(entity, transform.getRotation(), 1d);
    }

    /** Optional render heading carried on the same timeline as translation. */
    protected Float snapshotHeading(TiledObjectEntity entity) {
        return null;
    }

    protected void setSnapshotRotation(Quaternion out, Quaternion tiledRotation, float heading) {
        out.set(tiledRotation).normalizeLocal();
    }

    protected void applyPoseRotation(TiledObjectEntity entity, Quaternion rotation, double alpha) {
        sampledAnglesScratch = rotation.toAngles(sampledAnglesScratch);
        double degrees = Math.toDegrees(sampledAnglesScratch[2]);
        entity.setRotation(alpha == 1d ? degrees
            : entity.getRotation() + alpha * Math.IEEEremainder(degrees - entity.getRotation(), 360));
    }

    private void applyTileFromSnapshot(TiledObjectEntity entity, TiledObjectSnapshotMessage snapshot) {
        int gid = snapshot.getGid();
        TiledObjectLayer layer = entity.getObjectGroup();
        if (layer == null || layer.getMap() == null) {
            entity.setGid(gid);
            return;
        }
        Tile tile = TiledTileReferenceResolver.resolve(
            getInstanceOf(AssetManager.class),
            layer.getMap(),
            gid,
            snapshot.getTileSource(),
            snapshot.getTileClass(),
            snapshot.getTileId()
        );
        if (tile != null) {
            entity.setTile(tile);
        } else {
            entity.setGid(gid);
        }
    }

    @Override
    public void onTiledEntityInitialize(ComponentManager mng, TiledBase entry) {
        despawnRequested = false;
        if (transformInterpolator != null) {
            transformInterpolator.clear();
        }
        resetPlayback();
        poseTimestamp = 0;
        lastStationaryObservation = 0;
        motionResumedAt = 0;
        lastAuthorityPeer = null;
    }

    @Override
    public void onTiledEntityCleanup(ComponentManager mng, TiledBase entry) {
        if (transformInterpolator != null) {
            transformInterpolator.clear();
        }
        resetPlayback();
        poseTimestamp = 0;
        lastStationaryObservation = 0;
        motionResumedAt = 0;
        lastAuthorityPeer = null;
        if (despawnRequested || getComponentId() == null || getNetworkId() == null
                || getNetworkId().signum() < 0) {
            return;
        }
        if (!checkAuthority()) {
            return;
        }
        despawnRequested = true;
        requestRemoteDespawn();
    }

    private Map<String, Object> sanitizeProperties(Map<String, Object> source) {
        if (source == null || source.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> safe = new HashMap<>();
        for (Map.Entry<String, Object> entry : source.entrySet()) {
            if (entry.getKey() == null) {
                continue;
            }
            safe.put(entry.getKey(), sanitizeValue(entry.getValue()));
        }
        return safe;
    }

    private Object sanitizeValue(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof String
            || value instanceof Boolean
            || value instanceof Byte
            || value instanceof Short
            || value instanceof Integer
            || value instanceof Long
            || value instanceof Float
            || value instanceof Double
            || value instanceof Character
            || value instanceof BigInteger
            || value instanceof BigDecimal) {
            return value;
        }
        if (value instanceof Enum<?>) {
            return ((Enum<?>) value).name();
        }
        if (value instanceof Map<?, ?>) {
            Map<?, ?> map = (Map<?, ?>) value;
            Map<String, Object> safeMap = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (entry.getKey() == null) {
                    continue;
                }
                safeMap.put(String.valueOf(entry.getKey()), sanitizeValue(entry.getValue()));
            }
            return safeMap;
        }
        if (value instanceof Collection<?>) {
            Collection<?> col = (Collection<?>) value;
            List<Object> safeList = new ArrayList<>(col.size());
            for (Object item : col) {
                safeList.add(sanitizeValue(item));
            }
            return safeList;
        }
        return String.valueOf(value);
    }

    private TransformQuantizer requireQuantizer(TiledMap map) {
        if (map == null) {
            throw new IllegalStateException("Cannot build tiled snapshot without map context.");
        }
        TiledWorld2dManagerComponent worlds = getInstanceOf(TiledWorld2dManagerComponent.class);
        if (worlds == null) {
            throw new IllegalStateException("Missing " + TiledWorld2dManagerComponent.class.getSimpleName() + " while syncing object snapshot.");
        }
        TransformQuantizer quantizer = worlds.getTransformQuantizer(map);
        if (quantizer == null) {
            throw new IllegalStateException("Missing transform quantizer for map " + map.getName());
        }
        return quantizer;
    }

    private void ensureInterpolatorState(TiledMap map) {
        if (transformInterpolator == null) {
            transformInterpolator = createTransformInterpolator(resolveWorldScale(map));
        }
        if (snapshotTransformScratch == null) {
            snapshotTransformScratch = new Transform(
                new Vector3f(),
                new Quaternion(),
                new Vector3f(1f, 1f, 1f)
            );
        }
        if (sampledTransformScratch == null) {
            sampledTransformScratch = new Transform(
                new Vector3f(),
                new Quaternion(),
                new Vector3f(1f, 1f, 1f)
            );
        }
        if (sampledAnglesScratch == null) {
            sampledAnglesScratch = new float[3];
        }
    }

    /** Allows fast-moving object types to trade a little smoothness for lower visual latency. */
    protected TransformInterpolatorAndPredictor createTransformInterpolator(float worldScale) {
        return new TransformInterpolatorAndPredictor(worldScale);
    }

    private float resolveWorldScale(TiledMap map) {
        if (map == null) {
            return FALLBACK_WORLD_SCALE;
        }
        Float explicitScale = parsePositiveFloat(map.getProperty("worldScale"));
        if (explicitScale != null) {
            return explicitScale;
        }
        Float ppmScale = parsePositiveFloat(map.getPropertyOrDefault("ppm", null));
        if (ppmScale != null) {
            return ppmScale;
        }
        int tileWidth = Math.max(1, map.getTileWidth());
        int tileHeight = Math.max(1, map.getTileHeight());
        return Math.max(tileWidth, tileHeight);
    }

    private Float parsePositiveFloat(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number) {
            float n = ((Number) value).floatValue();
            return Float.isFinite(n) && n > 0f ? n : null;
        }
        String raw = String.valueOf(value).trim();
        if (raw.isEmpty()) {
            return null;
        }
        try {
            float n = Float.parseFloat(raw);
            return Float.isFinite(n) && n > 0f ? n : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private void requestRemoteDespawn() {
        invokeAction((RemotePeer) null, new NetcodeDespawnActionMessage());
    }
}
