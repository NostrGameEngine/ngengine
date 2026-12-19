package org.ngengine.world2d;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicBoolean;

import com.jme3.math.Vector2f;
import org.ngengine.box2d4j.b2BodyId;
import org.ngengine.box2d4j.b2Circle;
import org.ngengine.box2d4j.b2ShapeDef;
import org.ngengine.box2d4j.b2ShapeId;
import org.ngengine.box2d4j.b2Vec2;
import org.ngengine.box2d4j.b2WorldId;
import org.junit.jupiter.api.Test;
import org.ngengine.Components;
import org.ngengine.components.AbstractComponent;
import org.ngengine.components.AbstractComponentManager;
import org.ngengine.components.ComponentManager;
import org.ngengine.config.NGEAppSettings;
import org.ngengine.world2d.box2d.TiledPhysicsComponent;
import org.ngengine.world2d.box2d.Box2dHelper;
import org.ngengine.world2d.tiled.components.fragments.TiledPhysicsLogicFragment;
import org.ngengine.world2d.tiled.core.TiledEntity;
import org.ngengine.world2d.tiled.core.TiledMap;
import org.ngengine.world2d.tiled.core.TiledObjectLayer;
import org.ngengine.world2d.tiled.core.entity.TiledObjectEntity;
import org.ngengine.world2d.tiled.core.tileset.Tile;

import static org.ngengine.box2d4j.B2.*;

class TiledPhysicsTileSwapTest {
    @Test
    void destroyedContactShapeIsIgnored() {
        b2WorldId world = b2CreateWorld(b2DefaultWorldDef());
        b2BodyId body = b2CreateBody(world, b2DefaultBodyDef());
        b2ShapeDef shapeDef = b2DefaultShapeDef();
        shapeDef.userData = new Object();
        b2ShapeId shape = b2CreateCircleShape(body, shapeDef, new b2Circle(new b2Vec2(), 1f));
        b2DestroyShape(shape, false);

        assertNull(TiledWorld2dManagerComponent.getShapeUserDataIfValid(shape));
        b2DestroyWorld(world);
    }

    @Test
    void refreshPhysicsIsSafeBeforeTheComponentIsAttached() {
        TiledPhysicsComponent physics = new TiledPhysicsComponent();

        assertDoesNotThrow(physics::refreshPhysics);
    }

    @Test
    void collisionCanBeConfiguredBeforeAttachment() {
        TiledPhysicsComponent physics = new TiledPhysicsComponent();

        physics.setCollisionEnabled(true);
        physics.setCollisionEnabled(false);
        assertFalse(physics.isCollisionEnabled());
        assertNull(physics.getBody());
    }

    @Test
    void initialCollisionStateAppliesToTheFirstDoorBody() {
        TiledMap map = new TiledMap(1, 1);
        map.setTileWidth(64);
        map.setTileHeight(64);
        b2WorldId physicsWorld = b2CreateWorld(b2DefaultWorldDef());
        try {
            TiledWorld2d world = new TiledWorld2d("test", map, physicsWorld, 1, null);
            TestPhysicsComponent physics = new TestPhysicsComponent(map, world);
            physics.setCollisionEnabled(false);
            physics.attach(new TiledObjectEntity(1, 32, 64, tileWithCollision(true)));
            physics.refreshPhysics();

            assertNotNull(physics.getBody());
            assertFalse(b2Body_IsEnabled(physics.getBody()));
            physics.setCollisionEnabled(true);
            assertTrue(b2Body_IsEnabled(physics.getBody()));
        } finally {
            b2DestroyWorld(physicsWorld);
        }
    }

    @Test
    void tileObjectRebuildsCollisionAfterAVisualOnlyState() {
        TiledMap map = new TiledMap(1, 1);
        map.setTileWidth(64);
        map.setTileHeight(64);
        b2WorldId physicsWorld = b2CreateWorld(b2DefaultWorldDef());
        TiledWorld2d world = new TiledWorld2d("test", map, physicsWorld, 1, null);

        Tile closed = tileWithCollision(true);
        Tile open = tileWithCollision(false);
        TiledObjectEntity door = new TiledObjectEntity(1, 32, 64, closed);
        TestPhysicsComponent physics = new TestPhysicsComponent(map, world);
        physics.attach(door);

        physics.refreshPhysics();
        assertNotNull(physics.getBody());
        assertTrue(b2Body_GetShapeCount(physics.getBody()) > 0);

        door.setTile(open);
        physics.refreshPhysics();
        assertNull(physics.getBody());

        door.setTile(closed.copy());
        physics.refreshPhysics();
        assertNotNull(physics.getBody());
        assertTrue(b2Body_GetShapeCount(physics.getBody()) > 0);
    }

    @Test
    void collisionOverrideReactivatesTheExistingDoorBody() {
        TiledMap map = new TiledMap(1, 1);
        map.setTileWidth(64);
        map.setTileHeight(64);
        b2WorldId physicsWorld = b2CreateWorld(b2DefaultWorldDef());
        TiledWorld2d world = new TiledWorld2d("test", map, physicsWorld, 1, null);
        TiledObjectEntity door = new TiledObjectEntity(1, 32, 64, tileWithCollision(true));
        TestPhysicsComponent physics = new TestPhysicsComponent(map, world);
        physics.attach(door);
        physics.refreshPhysics();

        b2BodyId originalBody = physics.getBody();
        assertNotNull(originalBody);
        assertTrue(b2Body_GetShapeCount(originalBody) > 0);

        physics.setCollisionEnabled(false);
        assertFalse(b2Body_IsEnabled(originalBody));

        physics.setCollisionEnabled(true);
        assertSame(originalBody, physics.getBody());
        assertTrue(b2Body_IsEnabled(originalBody));
        assertTrue(b2Body_GetShapeCount(originalBody) > 0);
    }

    @Test
    void externallyDestroyedBodyIsRecreatedInsteadOfDereferenced() {
        TiledMap map = new TiledMap(1, 1);
        map.setTileWidth(64);
        map.setTileHeight(64);
        b2WorldId physicsWorld = b2CreateWorld(b2DefaultWorldDef());
        TiledWorld2d world = new TiledWorld2d("test", map, physicsWorld, 1, null);
        TiledObjectEntity entity = new TiledObjectEntity(1, 32, 64, tileWithCollision(true));
        TestPhysicsComponent physics = new TestPhysicsComponent(map, world);
        physics.attach(entity);
        physics.refreshPhysics();

        b2BodyId destroyedBody = physics.getBody();
        b2DestroyBody(destroyedBody);
        assertFalse(physics.hasBody());

        assertDoesNotThrow(physics::refreshPhysics);
        assertTrue(physics.hasBody());
        assertFalse(B2_ID_EQUALS(destroyedBody, physics.getBody()));
    }

    @Test
    void settersAndBox2dMotionNotifyEntityAndMapListenersAfterPhysics() {
        TiledMap map = new TiledMap(1, 1);
        map.setTileWidth(64);
        map.setTileHeight(64);
        var def = b2DefaultWorldDef();
        def.gravity = new b2Vec2();
        b2WorldId physicsWorld = b2CreateWorld(def);
        try {
            TiledWorld2d world = new TiledWorld2d("test", map, physicsWorld, 1, null);
            TiledObjectLayer layer = new TiledObjectLayer();
            map.addLayer(layer);
            TiledObjectEntity entity = new TiledObjectEntity(1, 32, 64, tileWithCollision(true));
            layer.add(entity);
            var mapListener = new PhysicsListener(world);
            var entityListener = new PhysicsListener(world);
            var physics = new TiledPhysicsComponent();
            Components.mount(map, mapListener).enable();
            Components.mount(entity, entityListener).enable();
            Components.mount(entity, physics).enable();
            map.getComponentManager().setParent(new AbstractComponentManager() {});
            entity.getComponentManager().setParent(map.getComponentManager());
            map.getComponentManager().update(world, map, null, null, 0f);
            entity.getComponentManager().update(world, map, layer, entity, 0f);
            b2BodyId body = physics.getBody();
            assertNotNull(body);
            assertEquals(0, mapListener.fixtures);
            world.dispatchPhysicsChanges();
            assertEquals(1, mapListener.fixtures);
            assertEquals(1, entityListener.fixtures);

            int before = mapListener.transforms;
            world.beginPhysicsStep();
            physics.setPhysicsWorldPosition(new Vector2f(3f, 4f));
            physics.setPhysicsWorldPosition(new Vector2f(5f, 6f));
            physics.setPhysicsWorldRotation(.5f);
            assertEquals(before, mapListener.transforms);
            world.endPhysicsStep();
            assertEquals(before, mapListener.transforms);
            world.dispatchPhysicsChanges();
            assertEquals(before + 1, mapListener.transforms);
            assertEquals(mapListener.transforms, entityListener.transforms);
            assertEquals(5f, mapListener.x, 0.0001f);
            assertEquals(6f, mapListener.y, 0.0001f);
            assertEquals(.5f, mapListener.angle, .001f);
            assertEquals(physics.getPhysicsWorldRotation(), mapListener.angle);
            physics.setPhysicsWorldPosition(new Vector2f(5f, 6f));
            world.dispatchPhysicsChanges();
            assertEquals(before + 1, mapListener.transforms);

            b2Body_SetType(body, b2_dynamicBody);
            physics.setLinearVelocity(new Vector2f(2f, 0f));
            world.beginPhysicsStep();
            b2World_Step(physicsWorld, .05f, 1);
            TiledWorld2dManagerComponent.queueBodyTransformEvents(world);
            world.endPhysicsStep();
            world.dispatchPhysicsChanges();
            assertEquals(before + 2, mapListener.transforms);
            assertEquals(mapListener.transforms, entityListener.transforms);
            assertTrue(mapListener.x > 5f);

            physics.setCollisionEnabled(false);
            world.dispatchPhysicsChanges();
            assertEquals(2, mapListener.fixtures);
            assertFalse(b2Body_IsEnabled(body));
            world.destroyPhysics(body);
            world.dispatchPhysicsChanges();
            assertEquals(3, mapListener.fixtures);
            assertFalse(mapListener.bodyValid);
            assertEquals(before + 2, mapListener.transforms);
        } finally {
            b2DestroyWorld(physicsWorld);
        }
    }

    private static final class PhysicsListener extends AbstractComponent implements TiledPhysicsLogicFragment {
        private final TiledWorld2d world;
        private int transforms, fixtures;
        private float x, y, angle;
        private boolean bodyValid;

        private PhysicsListener(TiledWorld2d world) {
            this.world = world;
        }

        @Override
        protected void onEnable(ComponentManager manager, boolean firstTime) {}

        @Override
        protected void onDisable(ComponentManager manager) {}

        @Override
        public void onPhysicsTransformChange(ComponentManager manager, TiledEntity entity, b2BodyId body,
                float x, float y, float angle) {
            assertFalse(world.isDuringPhysicsStep());
            transforms++;
            this.x = x;
            this.y = y;
            this.angle = angle;
        }

        @Override
        public void onPhysicsFixturesChange(ComponentManager manager, TiledEntity entity, b2BodyId body) {
            assertFalse(world.isDuringPhysicsStep());
            fixtures++;
            bodyValid = b2Body_IsValid(body);
        }
    }

    @Test
    void bodyDestructionRequestedDuringStepIsDeferredAndIdempotent() {
        TiledMap map = new TiledMap(1, 1);
        b2WorldId physicsWorld = b2CreateWorld(b2DefaultWorldDef());
        TiledWorld2d world = new TiledWorld2d("test", map, physicsWorld, 1, null);
        b2BodyId body = b2CreateBody(physicsWorld, b2DefaultBodyDef());

        world.beginPhysicsStep();
        world.destroyPhysics(body);
        world.destroyPhysics(body);
        assertTrue(b2Body_IsValid(body));

        assertDoesNotThrow(world::endPhysicsStep);
        assertFalse(b2Body_IsValid(body));
        b2DestroyWorld(physicsWorld);
    }

    @Test
    void worldLifecycleMutationIsDeferredUntilTheFrameUpdateEnds() {
        TiledWorld2dManagerComponent manager = new TiledWorld2dManagerComponent((String) null);
        AtomicBoolean executed = new AtomicBoolean();

        manager.beginWorldUpdate();
        manager.runAfterWorldUpdate(() -> executed.set(true));
        assertFalse(executed.get());

        manager.endWorldUpdate();
        assertTrue(executed.get());
    }

    @Test
    void stringPhysicsPropertiesUseTheirDeclaredBooleanValue() {
        TiledObjectEntity enabled = new TiledObjectEntity(1, 0, 0, 1, 1);
        enabled.putProperty("physics", "true");
        TiledObjectEntity disabled = new TiledObjectEntity(2, 0, 0, 1, 1);
        disabled.putProperty("physics", "false");

        assertTrue(Box2dHelper.isPhysicsEnabled(enabled));
        assertFalse(Box2dHelper.isPhysicsEnabled(disabled));
    }

    private static Tile tileWithCollision(boolean physicsEnabled) {
        Tile tile = new Tile(0, 0, 64, 64);
        tile.putProperty("physics", physicsEnabled);
        TiledObjectLayer collisions = new TiledObjectLayer();
        collisions.add(new TiledObjectEntity(2, 8, 8, 48, 16));
        tile.setCollisions(collisions);
        return tile;
    }

    private static final class TestPhysicsComponent extends TiledPhysicsComponent {
        private final TiledMap map;
        private final TiledWorld2d world;
        private TiledObjectEntity entity;

        private TestPhysicsComponent(TiledMap map, TiledWorld2d world) {
            this.map = map;
            this.world = world;
        }

        private void attach(TiledObjectEntity entity) {
            this.entity = entity;
            onAttached(entity.getComponentManager(), null, null);
        }

        @Override
        public <T> T getInstanceOf(Class<T> type) {
            if (type == TiledMap.class) return type.cast(map);
            if (type == TiledWorld2d.class) return type.cast(world);
            if (entity != null && type.isInstance(entity)) return type.cast(entity);
            if (type.isInstance(world.getCoordinateSystem())) return type.cast(world.getCoordinateSystem());
            return null;
        }

        @Override
        public NGEAppSettings getSettings() {
            return null;
        }
    }
}
