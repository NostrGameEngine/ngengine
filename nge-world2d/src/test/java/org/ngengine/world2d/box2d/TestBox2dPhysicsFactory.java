package org.ngengine.world2d.box2d;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.ngengine.box2d4j.b2Polygon;
import org.ngengine.box2d4j.b2Vec2;
import org.junit.jupiter.api.Test;
import org.ngengine.world2d.box2d.Box2dPhysicsFactory.PhysicsDef;
import org.ngengine.world2d.tiled.core.TiledBase;
import org.ngengine.world2d.tiled.core.TiledMap;
import org.ngengine.world2d.tiled.core.TiledObjectLayer;
import org.ngengine.world2d.tiled.core.entity.TiledObjectEntity;
import org.ngengine.world2d.tiled.core.entity.TiledTileEntity;
import org.ngengine.world2d.tiled.core.tileset.Tile;
import org.ngengine.world2d.tiled.core.tileset.Tileset;
import org.ngengine.world2d.tiled.enums.Orientation;
import org.ngengine.world2d.tiled.math2d.Point;
import org.ngengine.world2d.tiled.util.CoordinateSystem;

import com.jme3.math.Vector2f;

public class TestBox2dPhysicsFactory {

    @Test
    void tileFixtureUsesTheSamePivotAsTheImage() {
        TiledMap map = new TiledMap(7, 3);
        map.setOrientation(Orientation.ORTHOGONAL);
        map.setTileWidth(64);
        map.setTileHeight(32);
        Tileset set = new Tileset(24, 16, 0, 0);
        set.setObjectAlignment("topright");
        set.setTileOffset(3, -2);
        Tile tile = new Tile(0, 0, 24, 16);
        tile.setTileset(set);
        tile.setFlippedHorizontally(true);
        TiledObjectLayer shapes = new TiledObjectLayer();
        TiledObjectEntity rect = new TiledObjectEntity(2, 4, 2, 4, 4);
        rect.setRotation(90);
        shapes.add(rect);
        tile.setCollisions(shapes);
        TiledObjectEntity object = new TiledObjectEntity(1, 50, 80, tile);
        object.setWidth(48);
        object.setRotation(90);

        IdentityCoordinateSystem coords = new IdentityCoordinateSystem();
        PhysicsDef def = Box2dPhysicsFactory.createBody(coords, map, object);
        Box2dPhysicsFactory.createFixtures(def, coords, map, object);
        b2Polygon polygon = def.getFixtureDefs().get(0).getPolygon();
        // Child center (2,4) becomes (22,4) after reflection. Body rotation is separate.
        assertEquals(2f, polygon.centroid.x, 0.001f);
        assertEquals(2f, polygon.centroid.y, 0.001f);
        assertEquals(8f, width(polygon), 0.001f);
        assertEquals(4f, height(polygon), 0.001f);
    }

    @Test
    public void tileCollisionRectangleRotationAffectsFixtureVertices() {
        b2Polygon unrotated = collisionShapeForTileCollision(0);
        b2Polygon rotated = collisionShapeForTileCollision(90);

        assertEquals(40f, width(unrotated), 0.001f);
        assertEquals(10f, height(unrotated), 0.001f);
        assertEquals(10f, width(rotated), 0.001f);
        assertEquals(40f, height(rotated), 0.001f);
    }

    private b2Polygon collisionShapeForTileCollision(float rotationDegrees) {
        TiledMap map = new TiledMap(1, 1);
        map.setTileWidth(64);
        map.setTileHeight(64);

        Tile tile = new Tile(0, 0, 64, 64);
        TiledObjectLayer collisions = new TiledObjectLayer();
        TiledObjectEntity collision = new TiledObjectEntity(1, 8, 8, 40, 10);
        collision.setRotation(rotationDegrees);
        collisions.add(collision);
        tile.setCollisions(collisions);

        TiledTileEntity tileEntity = new TiledTileEntity(null, tile, 0, 0);
        PhysicsDef def = Box2dPhysicsFactory.createBody(new IdentityCoordinateSystem(), map, tileEntity);
        def = Box2dPhysicsFactory.createFixtures(def, new IdentityCoordinateSystem(), map, tileEntity);
        assertEquals(1, def.getFixtureDefs().size());
        return def.getFixtureDefs().get(0).getPolygon();
    }

    private float width(b2Polygon shape) {
        float min = Float.POSITIVE_INFINITY;
        float max = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < shape.count; i++) {
            min = Math.min(min, shape.vertices[i].x);
            max = Math.max(max, shape.vertices[i].x);
        }
        return max - min;
    }

    private float height(b2Polygon shape) {
        float min = Float.POSITIVE_INFINITY;
        float max = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < shape.count; i++) {
            min = Math.min(min, shape.vertices[i].y);
            max = Math.max(max, shape.vertices[i].y);
        }
        return max - min;
    }

    private static final class IdentityCoordinateSystem implements CoordinateSystem {
        @Override
        public void gridToWorldSpace(float x, float y, Vector2f out) {
            out.set(x, y);
        }

        @Override
        public void gridToTile(float x, float y, Point out) {
            out.set(Math.round(x), Math.round(y));
        }

        @Override
        public void tileToGridSpace(float x, float y, Vector2f out) {
            out.set(x, y);
        }

        @Override
        public void tileToWorldSpace(float x, float y, Vector2f out) {
            out.set(x, y);
        }

        @Override
        public void worldToGridSpace(float x, float y, Vector2f out) {
            out.set(x, y);
        }

        @Override
        public void worldToTile(float x, float y, Point out) {
            out.set(Math.round(x), Math.round(y));
        }

        @Override
        public void worldToPhysicsSpace(float x, float y, Vector2f out) {
            out.set(x, y);
        }

        @Override
        public void physicsToWorldSpace(float x, float y, Vector2f out) {
            out.set(x, y);
        }

        @Override
        public void physicsToWorldSpace(b2Vec2 physicsWorldCoords, Vector2f out) {
            out.set(physicsWorldCoords.x, physicsWorldCoords.y);
        }

        @Override
        public float getTopDownYIndex(TiledObjectEntity o) {
            return 0;
        }

        @Override
        public float getTopDownYIndex(float x, float y) {
            return y;
        }

        @Override
        public void getCollisionCenterInGridSpace(TiledObjectEntity parentTileObject,
                TiledObjectEntity collisionObject, Vector2f out) {
            getCenterInGridSpace(collisionObject, out);
        }

        @Override
        public void getCenterInGridSpace(TiledBase obj, Vector2f out) {
            out.set(0, 0);
        }
    }
}
