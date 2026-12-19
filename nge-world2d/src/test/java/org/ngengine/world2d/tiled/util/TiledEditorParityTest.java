package org.ngengine.world2d.tiled.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.jme3.math.Vector2f;
import com.jme3.scene.VertexBuffer;
import java.nio.FloatBuffer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.ngengine.world2d.tiled.core.TiledMap;
import org.ngengine.world2d.tiled.core.entity.TiledObjectEntity;
import org.ngengine.world2d.tiled.core.tileset.Tile;
import org.ngengine.world2d.tiled.core.tileset.Tileset;
import org.ngengine.world2d.tiled.enums.FillMode;
import org.ngengine.world2d.tiled.enums.Orientation;
import org.ngengine.world2d.tiled.enums.TileRenderSize;
import org.ngengine.world2d.tiled.math2d.Point;
import org.ngengine.world2d.tiled.renderer.factory.DefaultMeshFactory;

class TiledEditorParityTest {

    @Test
    void isometricDepthUsesEditorProjectionNotRawObjectY() {
        TiledMap map = new TiledMap(5, 5);
        map.setTileWidth(64);
        map.setTileHeight(32);
        map.setOrientation(Orientation.ISOMETRIC);
        TiledCoordinateSystem coordinates = TiledCoordinateSystem.create(map, 32);
        coordinates.setLayerDistance(160);

        // Tiled's editor sorts these by projected Y, unlike its command-line rasterizer.
        assertEquals(new Vector2f(165, 62.5f), coordinates.gridToWorldSpace(65, 60));
        assertEquals(new Vector2f(157, 61.5f), coordinates.gridToWorldSpace(60, 63));
        assertEquals(new Vector2f(65, 60), coordinates.worldToGridSpace(165, 62.5f));
        assertEquals(62.5f, coordinates.getTopDownYIndex(65, 60), 0.0001f);
        assertEquals(61.5f, coordinates.getTopDownYIndex(60, 63), 0.0001f);
    }

    // Tiled 1.12.2: tileToScreen(0,0), (2,1), (-1,-2) and floor(screenToTile(79,35)).
    @ParameterizedTest
    @CsvSource({
        "ORTHOGONAL,y,odd,   0, 0, 128,32, -64,-64, 1,1",
        "ISOMETRIC, y,odd,  96, 0, 128,48, 128,-48, 0,1",
        "STAGGERED, x,odd,   0, 0,  64,32, -32,-48, 1,0",
        "STAGGERED, x,even,  0,16,  64,48, -32,-64, 2,0",
        "STAGGERED, y,odd,   0, 0, 160,16, -64,-32, 0,1",
        "STAGGERED, y,even, 32, 0, 128,16, -32,-32, 1,1",
        "HEXAGONAL, x,odd,   0, 0,  76,32, -38,-48, 1,0",
        "HEXAGONAL, x,even,  0,16,  76,48, -38,-64, 1,1",
        "HEXAGONAL, y,odd,   0, 0, 160,22, -64,-44, 0,1",
        "HEXAGONAL, y,even, 32, 0, 128,22, -32,-44, 1,1"
    })
    void projectedGrid(Orientation orientation, String axis, String index, int x0, int y0,
            int x1, int y1, int x2, int y2, int hitX, int hitY) {
        TiledMap map = new TiledMap(7, 3);
        map.setTileWidth(64);
        map.setTileHeight(32);
        map.setOrientation(orientation);
        map.setStaggerAxis(axis);
        map.setStaggerIndex(index);
        map.setHexSideLength(orientation == Orientation.HEXAGONAL ? 12 : 0);
        TiledCoordinateSystem coordinates = TiledCoordinateSystem.create(map, 32);

        assertEquals(new Vector2f(x0, y0), coordinates.tileToWorldSpace(0, 0));
        assertEquals(new Vector2f(x1, y1), coordinates.tileToWorldSpace(2, 1));
        assertEquals(new Vector2f(x2, y2), coordinates.tileToWorldSpace(-1, -2));
        assertEquals(new Point(hitX, hitY), coordinates.worldToTile(79, 35));
    }

    // Top-left of the opaque 24x16 object, relative to its anchor in tmxrasterizer 1.12.2.
    @ParameterizedTest
    @CsvSource({
        "unspecified,  0,-16", "topleft,    0,  0", "top,         -12,  0",
        "topright,   -24,  0", "left,       0, -8", "center,      -12, -8",
        "right,      -24, -8", "bottomleft, 0,-16", "bottom,      -12,-16",
        "bottomright,-24,-16"
    })
    void tileObjectOrigins(String alignment, int left, int top) {
        Tileset set = new Tileset(24, 16, 0, 0);
        set.setFillMode(FillMode.STRETCH);
        set.setObjectAlignment(alignment);
        Tile tile = new Tile(0, 0, 24, 16);
        tile.setTileset(set);
        TiledObjectEntity object = new TiledObjectEntity(1, 32, 96, tile);

        for (Orientation orientation : Orientation.values()) {
            TiledMap map = new TiledMap(7, 3);
            map.setOrientation(orientation);
            map.setTileWidth(64);
            map.setTileHeight(32);
            boolean iso = orientation == Orientation.ISOMETRIC;
            int x = iso && alignment.equals("unspecified") ? -12 : left;
            FloatBuffer vertices = new DefaultMeshFactory(map).tile(object).getFloatBuffer(VertexBuffer.Type.Position);
            assertEquals(x, vertices.get(0));
            assertEquals(top, vertices.get(2));
            assertEquals(x + 24, vertices.get(6));
            assertEquals(top + 16, vertices.get(8));

            TiledCoordinateSystem coordinates = TiledCoordinateSystem.create(map, 32);
            Vector2f center = coordinates.getCenterInGridSpace(object);
            // Tiled pixelToScreen(32, 96) gives (32, 64) in this isometric map.
            assertEquals(new Vector2f(32 + x + 12, (iso ? 64 : 96) + top + 8),
                    coordinates.gridToWorldSpace(center.x, center.y), orientation.name());
            TiledObjectEntity marker = new TiledObjectEntity(2, 4, 2, 4, 4);
            coordinates.getCollisionCenterInGridSpace(object, marker, center);
            assertEquals(new Vector2f(32 + x + 6, (iso ? 64 : 96) + top + 4),
                    coordinates.gridToWorldSpace(center.x, center.y), orientation.name());
        }
    }

    @Test
    void oddIsometricWidthUsesIntegralMapOrigin() {
        TiledMap map = new TiledMap(7, 3);
        map.setOrientation(Orientation.ISOMETRIC);
        map.setTileWidth(65);
        map.setTileHeight(33);
        TiledCoordinateSystem coordinates = TiledCoordinateSystem.create(map, 32);
        assertEquals(new Vector2f(97, 0), coordinates.tileToWorldSpace(0, 0));
        assertEquals(new Vector2f(129.5f, 49.5f), coordinates.tileToWorldSpace(2, 1));
        assertEquals(new Vector2f(66, 33), coordinates.worldToGridSpace(129.5f, 49.5f));
        assertEquals(new Point(2, 1), coordinates.worldToTile(129.5f, 49.5f));
    }

    @ParameterizedTest
    @CsvSource({"x,odd,-8,52,-1,1", "x,even,6,-3,0,-1", "y,odd,6,-13,0,-1", "y,even,-8,132,0,7"})
    void staggeredEdges(String axis, String index, int x, int y, int tx, int ty) {
        TiledMap map = new TiledMap(7, 3);
        map.setOrientation(Orientation.STAGGERED);
        map.setTileWidth(64);
        map.setTileHeight(32);
        map.setStaggerAxis(axis);
        map.setStaggerIndex(index);
        assertEquals(new Point(tx, ty), TiledCoordinateSystem.create(map, 32).worldToTile(x, y));
    }

    @ParameterizedTest
    @CsvSource({"TILE,STRETCH,128,80,24,16", "GRID,STRETCH,128,64,64,32",
            "GRID,PRESERVE_ASPECT_FIT,136,64,48,32"})
    void cellPlacement(TileRenderSize mode, FillMode fill, int x, int y, int width, int height) {
        Tileset set = new Tileset(24, 16, 0, 0);
        set.setTileRenderSize(mode);
        set.setFillMode(fill);
        Tile tile = new Tile(0, 0, 24, 16);
        tile.setTileset(set);
        for (Orientation orientation : new Orientation[] {Orientation.ORTHOGONAL, Orientation.ISOMETRIC}) {
            TiledMap map = new TiledMap(5, 5);
            map.setOrientation(orientation);
            map.setTileWidth(64);
            map.setTileHeight(32);
            Vector2f pos = TiledCoordinateSystem.create(map, 32).tileToWorldSpace(2, 2);
            FloatBuffer vertices = new DefaultMeshFactory(map).newTileMesh(tile)
                    .getFloatBuffer(VertexBuffer.Type.Position);
            assertEquals(x, pos.x + vertices.get(0));
            assertEquals(y, pos.y + vertices.get(2));
            assertEquals(x + width, pos.x + vertices.get(6));
            assertEquals(y + height, pos.y + vertices.get(8));
        }
    }

    // Rasterized center of a 4x4 marker at (4,4) in each of the eight TMX flip combinations.
    @ParameterizedTest
    @CsvSource({"0,58,54", "8,70,54", "4,58,58", "12,70,58",
            "2,58,46", "10,62,46", "6,58,58", "14,62,58"})
    void rectangularTileFlips(int flags, int x, int y) {
        TiledMap map = new TiledMap(7, 3);
        map.setTileWidth(64);
        map.setTileHeight(32);
        map.setOrientation(Orientation.ISOMETRIC);
        TiledCoordinateSystem coordinates = TiledCoordinateSystem.create(map, 32);
        Tile tile = new Tile(0, 0, 24, 16);
        tile.setGid((flags << 28) | 1);
        TiledObjectEntity object = new TiledObjectEntity(1, 48, 80, tile);
        TiledObjectEntity marker = new TiledObjectEntity(2, 4, 4, 4, 4);
        Vector2f center = new Vector2f();
        coordinates.getCollisionCenterInGridSpace(object, marker, center);
        assertEquals(new Vector2f(x, y), coordinates.gridToWorldSpace(center.x, center.y));
    }

    @Test
    void scaledOffsetRotatesAroundObjectAnchor() {
        TiledMap map = new TiledMap(7, 3);
        map.setTileWidth(64);
        map.setTileHeight(32);
        map.setOrientation(Orientation.ISOMETRIC);
        TiledCoordinateSystem coordinates = TiledCoordinateSystem.create(map, 32);
        Tileset set = new Tileset(24, 16, 0, 0);
        set.setTileOffset(3, -2);
        Tile tile = new Tile(0, 0, 24, 16);
        tile.setTileset(set);
        tile.setFlippedHorizontally(true);
        tile.setFlippedVertically(true);
        TiledObjectEntity object = new TiledObjectEntity(1, 48, 80, tile);
        object.setWidth(48);
        object.setRotation(90);
        Vector2f center = coordinates.getCenterInGridSpace(object);
        assertEquals(new Vector2f(74, 70), coordinates.gridToWorldSpace(center.x, center.y));
        coordinates.getCollisionCenterInGridSpace(object, new TiledObjectEntity(2, 4, 2, 4, 4), center);
        assertEquals(new Vector2f(70, 82), coordinates.gridToWorldSpace(center.x, center.y));
    }

    // Center of a 4x4 marker at (4,2) on a 24x16 tile anchored at screen (32,64).
    @ParameterizedTest
    @CsvSource({"0,26,52", "2147483648,38,52", "1073741824,26,60"})
    void isometricMarkerAfterFlips(long flags, int x, int y) {
        TiledMap map = new TiledMap(7, 3);
        map.setTileWidth(64);
        map.setTileHeight(32);
        map.setOrientation(Orientation.ISOMETRIC);
        TiledCoordinateSystem coordinates = TiledCoordinateSystem.create(map, 32);
        Tile tile = new Tile(0, 0, 24, 16);
        tile.setGid((int) flags | 1);
        TiledObjectEntity object = new TiledObjectEntity(1, 32, 96, tile);
        TiledObjectEntity marker = new TiledObjectEntity(2, 4, 2, 4, 4);
        Vector2f center = new Vector2f();
        coordinates.getCollisionCenterInGridSpace(object, marker, center);
        assertEquals(new Vector2f(x, y), coordinates.gridToWorldSpace(center.x, center.y));
    }
}
