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

package org.ngengine.world2d.box2d;

import java.util.ArrayList;
import java.util.List;

import org.ngengine.box2d4j.b2BodyDef;
import org.ngengine.box2d4j.b2BodyId;
import org.ngengine.box2d4j.b2Circle;
import org.ngengine.box2d4j.b2Hull;
import org.ngengine.box2d4j.b2Polygon;
import org.ngengine.box2d4j.b2ShapeDef;
import org.ngengine.box2d4j.b2ShapeId;
import org.ngengine.box2d4j.b2Vec2;
import org.ngengine.platform.NGEUtils;
import org.ngengine.world2d.PropertiesKeys.phy;

import com.jme3.math.Vector2f;
import com.jme3.util.TempVars;

import org.ngengine.world2d.tiled.core.TiledEntity;
import org.ngengine.world2d.tiled.core.TiledMap;
import org.ngengine.world2d.tiled.core.entity.TiledObjectEntity;
import org.ngengine.world2d.tiled.core.entity.TiledTileEntity;
import org.ngengine.world2d.tiled.core.tileset.Tile;
import org.ngengine.world2d.tiled.enums.ObjectShape;
import org.ngengine.world2d.tiled.enums.Orientation;
import org.ngengine.world2d.tiled.util.CoordinateSystem;
import org.ngengine.world2d.tiled.util.TilePlacement;

import static org.ngengine.box2d4j.B2.*;

public class Box2dPhysicsFactory {


    /**
     * Build physics definition (a BodyDef + list of FixtureDefs) for a Tiled entity.
     *
     * @param coords coordinate conversion helper
     * @param map    tiled map (used for tile size/orientation)
     * @param entity tile cell or map object
     * @return a PhysicsDef wrapping the body def and its fixtures (may be empty)
     */
    public static PhysicsDef createBody(CoordinateSystem coords, TiledMap map, TiledEntity entity) {
        b2BodyDef bodyDef = b2DefaultBodyDef();
        bodyDef.type = parseBodyType(entity.getPropertyOrDefault(phy.type, "STATIC"));
        bodyDef.userData = new Box2dUserData(entity, null);
        bodyDef.isBullet = NGEUtils.safeBool(entity.getPropertyOrDefault(phy.bullet, 0.0));
        bodyDef.fixedRotation = NGEUtils.safeBool(entity.getPropertyOrDefault(phy.fixedRotation, 1.0));
        bodyDef.linearDamping = (float) NGEUtils.safeDouble(entity.getPropertyOrDefault(phy.linearDamping, 0.0));
        bodyDef.angularDamping = (float) NGEUtils.safeDouble(entity.getPropertyOrDefault(phy.angularDamping, 0.0));
        bodyDef.gravityScale = (float) NGEUtils.safeDouble(entity.getPropertyOrDefault(phy.gravityScale, 1.0));

        PhysicsDef physicsDef = new PhysicsDef(bodyDef);
        return physicsDef;
    }

      /**
     * Build physics definition (a BodyDef + list of FixtureDefs) for a Tiled entity.
     *
     * @param coords coordinate conversion helper
     * @param map    tiled map (used for tile size/orientation)
     * @param entity tile cell or map object
     * @return a PhysicsDef wrapping the body def and its fixtures (may be empty)
     */
    public static PhysicsDef createFixtures(
        PhysicsDef physicsDef,
        CoordinateSystem coords, TiledMap map, TiledEntity entity
    ) {
         
        physicsDef.fixtureDefs.clear();
        Tile tile;
        TilePlacement placement = new TilePlacement();
        if (entity instanceof TiledTileEntity) {
            tile = ((TiledTileEntity) entity).getTile();
            if (tile == null) return physicsDef;
            placement.cell(map, tile);
        } else if (entity instanceof TiledObjectEntity) {
            TiledObjectEntity object = (TiledObjectEntity) entity;
            if (object.getShape() != ObjectShape.TILE) {
                addFixtureLocal(coords, map, object, entity, physicsDef, null);
                return physicsDef;
            }
            tile = object.getTile();
            if (tile == null) return physicsDef;
            placement.object(map.getOrientation(), object, tile);
        } else {
            return physicsDef;
        }

        if (tile.getCollisions() != null && placement.size.x > 0 && placement.size.y > 0) {
            for (TiledObjectEntity collision : tile.getCollisions().getObjects()) {
                if (Box2dHelper.isPhysicsEnabled(collision)) {
                    addFixtureLocal(coords, map, collision, entity, physicsDef, placement);
                }
            }
        }
        return physicsDef;
    }


    public static class PhysicsDef {
        private final b2BodyDef bodyDef;
        private final List<PhysicsShapeDef> fixtureDefs = new ArrayList<>();

        public PhysicsDef(b2BodyDef bodyDef) {
            this.bodyDef = bodyDef;
        }

        public b2BodyDef getBodyDef() {
            return bodyDef;
        }

        public List<PhysicsShapeDef> getFixtureDefs() {
            return fixtureDefs;
        }
    }

    public static final class PhysicsShapeDef {
        private final b2ShapeDef shapeDef;
        private final b2Polygon polygon;
        private final b2Circle circle;

        private PhysicsShapeDef(b2ShapeDef shapeDef, b2Polygon polygon, b2Circle circle) {
            this.shapeDef = shapeDef;
            this.polygon = polygon;
            this.circle = circle;
        }

        public b2ShapeDef getShapeDef() {
            return shapeDef;
        }

        b2Polygon getPolygon() {
            return polygon;
        }

        public b2ShapeId createShape(b2BodyId bodyId) {
            return polygon != null
                    ? b2CreatePolygonShape(bodyId, shapeDef, polygon)
                    : b2CreateCircleShape(bodyId, shapeDef, circle);
        }
    }


    /**
     * Convert an isometric delta in world units to a screen-space delta, writing into {@code out}.
     */
    private static void isoDelta(CoordinateSystem coords, float dx, float dy, Vector2f out) {
        try (TempVars vars = TempVars.get()) {
            Vector2f s0 = vars.vect2d;
            Vector2f s1 = vars.vect2d2;
            coords.gridToWorldSpace(0f, 0f, s0);
            coords.gridToWorldSpace(dx, dy, s1);
            out.x = s1.x - s0.x;
            out.y = s1.y - s0.y;
        }
    }

    /**
     * Build a fixture for the given object, applying scaling, offsets, flips and iso transforms.
     *
     */
    private static void addFixtureLocal(CoordinateSystem coords, TiledMap map,
            TiledObjectEntity obj, TiledEntity entity, PhysicsDef def, TilePlacement placement) {
        b2ShapeDef fixtureDef = b2DefaultShapeDef();


        // Density / mass 
        Object d = obj.getProperty(phy.density);
        if (d == null) d = obj.getProperty(phy.mass);
        if (d == null) d = entity.getProperty(phy.density);
        if (d == null) d = entity.getProperty(phy.mass);
        if (d == null) d = 1.0;
        fixtureDef.density = (float) NGEUtils.safeDouble(d);

        // Friction
        d = obj.getProperty(phy.friction);
        if (d == null) d = entity.getProperty(phy.friction);
        if (d == null) d = 0.5f;
        fixtureDef.material.friction = (float) NGEUtils.safeDouble(d);

        // Restitution
        d = obj.getProperty(phy.restitution);
        if (d == null) d = entity.getProperty(phy.restitution);
        if (d == null) d = 0.0f;
        fixtureDef.material.restitution = (float) NGEUtils.safeDouble(d);

        // Sensor flag
        d = obj.getProperty(phy.sensor);
        if (d == null) d = entity.getProperty(phy.sensor);
        if (d == null) d = false;
        fixtureDef.isSensor = NGEUtils.safeBool(d);
        fixtureDef.enableContactEvents = true;
        fixtureDef.enableSensorEvents = true;

        // Link back to the source entity/object
        fixtureDef.userData = new Box2dUserData(entity, obj);

        float width = (float) obj.getWidth();
        float height = (float) obj.getHeight();
        if (isDegenerateCollisionObject(obj, width, height)) return;

        boolean polygon = obj.getShape() == ObjectShape.POLYGON;
        boolean ellipse = obj.getShape() == ObjectShape.ELLIPSE;
        boolean project = placement == null && map.getOrientation() == Orientation.ISOMETRIC;
        int count = polygon ? Math.min(obj.getPoints().size(), B2_MAX_POLYGON_VERTICES) : ellipse ? 8 : 4;
        b2Vec2[] vertices = new b2Vec2[count];
        Vector2f point = new Vector2f();
        for (int i = 0; i < count; i++) {
            if (polygon) {
                point.set(obj.getPoints().get(i));
            } else if (ellipse) {
                double angle = 2 * Math.PI * i / count;
                point.set(width * 0.5f * (1 + (float) Math.cos(angle)),
                        height * 0.5f * (1 + (float) Math.sin(angle)));
            } else {
                point.set(i == 1 || i == 2 ? width : 0, i >= 2 ? height : 0);
            }

            // Rotate the child in source pixels before the parent scales or reflects it.
            // The body transform already includes the parent's rotation.
            if (placement != null) {
                TilePlacement.rotate(point, obj.getRotation());
                placement.transform((float) obj.getX() + point.x, (float) obj.getY() + point.y, point);
            } else {
                point.addLocal(-width * 0.5f, -height * 0.5f);
                if (project) isoDelta(coords, point.x, point.y, point);
            }
            vertices[i] = new b2Vec2();
            coords.worldToPhysicsSpace(point, vertices[i]);
        }

        if (polygon) {
            def.getFixtureDefs().add(polygonDef(fixtureDef, vertices));
            return;
        }
        if (ellipse && !project) {
            b2Vec2 a = vertices[0];
            b2Vec2 b = vertices[2];
            b2Vec2 center = new b2Vec2((a.x + vertices[4].x) * 0.5f, (a.y + vertices[4].y) * 0.5f);
            float rx = b2Distance(center, a);
            float ry = b2Distance(center, b);
            float dot = (a.x - center.x) * (b.x - center.x) + (a.y - center.y) * (b.y - center.y);
            if (Math.abs(rx - ry) <= 1e-5f * rx && Math.abs(dot) <= 1e-5f * rx * ry) {
                def.getFixtureDefs().add(new PhysicsShapeDef(fixtureDef, null, new b2Circle(center, rx)));
                return;
            }
        }
        // A reflection reverses winding. Box2D expects a counter-clockwise convex loop.
        b2Vec2 a = vertices[0];
        b2Vec2 b = vertices[1];
        b2Vec2 c = vertices[2];
        if ((b.x - a.x) * (c.y - a.y) < (b.y - a.y) * (c.x - a.x)) {
            java.util.Collections.reverse(java.util.Arrays.asList(vertices));
        }
        def.getFixtureDefs().add(convexPolygonDef(fixtureDef, vertices));
    }

    private static PhysicsShapeDef polygonDef(b2ShapeDef shapeDef, b2Vec2[] vertices) {
        b2Hull hull = b2ComputeHull(vertices, vertices.length);
        if (hull.count < 3) {
            throw new IllegalArgumentException("A Box2D polygon requires at least three non-collinear vertices");
        }
        return new PhysicsShapeDef(shapeDef, b2MakePolygon(hull, 0f), null);
    }

    /**
     * Creates a Box2D polygon from vertices that are already known to form a
     * convex, counter-clockwise loop. Rectangles and sampled ellipses meet that
     * contract, so recomputing their hull is both unnecessary and less portable
     * on ahead-of-time JavaScript runtimes.
     */
    private static PhysicsShapeDef convexPolygonDef(b2ShapeDef shapeDef, b2Vec2[] vertices) {
        if (vertices.length < 3 || vertices.length > B2_MAX_POLYGON_VERTICES) {
            throw new IllegalArgumentException("A Box2D polygon requires between three and "
                    + B2_MAX_POLYGON_VERTICES + " vertices");
        }
        b2Hull hull = new b2Hull();
        hull.count = vertices.length;
        for (int i = 0; i < vertices.length; i++) {
            hull.points[i].set(vertices[i]);
        }
        return new PhysicsShapeDef(shapeDef, b2MakePolygon(hull, 0f), null);
    }

    private static int parseBodyType(Object value) {
        String type = NGEUtils.safeString(value).toUpperCase();
        switch (type) {
            case "DYNAMIC":
                return b2_dynamicBody;
            case "KINEMATIC":
                return b2_kinematicBody;
            case "STATIC":
                return b2_staticBody;
            default:
                throw new IllegalArgumentException("Unsupported Box2D body type: " + type);
        }
    }

    private static boolean isDegenerateCollisionObject(TiledObjectEntity obj, float w, float h) {
        if (obj.getShape() == ObjectShape.POLYGON) {
            List<Vector2f> points = obj.getPoints();
            return points == null || points.size() < 3;
        }
        return Math.abs(w) < 1e-6f || Math.abs(h) < 1e-6f;
    }

}
