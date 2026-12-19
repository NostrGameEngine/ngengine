package org.ngengine.world2d.tiled.util;

import com.jme3.math.Vector2f;
import org.ngengine.world2d.tiled.core.TiledMap;
import org.ngengine.world2d.tiled.core.entity.TiledObjectEntity;
import org.ngengine.world2d.tiled.core.tileset.Tile;
import org.ngengine.world2d.tiled.core.tileset.Tileset;
import org.ngengine.world2d.tiled.enums.FillMode;
import org.ngengine.world2d.tiled.enums.Orientation;
import org.ngengine.world2d.tiled.enums.TileRenderSize;
import org.ngengine.world2d.tiled.renderer.TileObjectAlignment;

/** Reusable placement of tile artwork relative to the projected cell or object pivot. */
public final class TilePlacement {
    public final Vector2f size = new Vector2f();
    public final Vector2f origin = new Vector2f();
    public final Vector2f offset = new Vector2f();
    private Tile tile;
    private boolean transpose;
    private float hexRotation;

    public TilePlacement cell(TiledMap map, Tile tile) {
        boolean grid = tile.getTileset() != null && tile.getTileset().getTileRenderSize() == TileRenderSize.GRID;
        // The left edge belongs to the cell, even when the image is wider or narrower.
        origin.set(map.getOrientation() == Orientation.ISOMETRIC ? -(map.getTileWidth() / 2) : 0,
                map.getTileHeight());
        return fit(map.getOrientation(), tile, grid ? map.getTileWidth() : tile.getWidth(),
                grid ? map.getTileHeight() : tile.getHeight());
    }

    public TilePlacement object(Orientation orientation, TiledObjectEntity object, Tile tile) {
        float width = (float) object.getWidth();
        float height = (float) object.getHeight();
        TileObjectAlignment.origin(orientation, tile, width, height, origin);
        return fit(orientation, tile, width, height);
    }

    private TilePlacement fit(Orientation orientation, Tile tile, float width, float height) {
        this.tile = tile;
        Tileset set = tile.getTileset();
        float sx = tile.getWidth() > 0 ? width / tile.getWidth() : 0;
        float sy = tile.getHeight() > 0 ? height / tile.getHeight() : 0;
        size.set(width, height);
        if (set != null && set.getFillMode() == FillMode.PRESERVE_ASPECT_FIT) {
            sx = sy = Math.min(sx, sy);
            size.set(tile.getWidth() * sx, tile.getHeight() * sy);
            origin.addLocal((width - size.x) * 0.5f, (size.y - height) * 0.5f);
        }
        if (set == null) {
            offset.set(0, 0);
        } else {
            offset.set(set.getTileOffset()).multLocal(sx, sy);
        }

        boolean hex = orientation == Orientation.HEXAGONAL;
        transpose = !hex && tile.isFlippedAntiDiagonally();
        hexRotation = hex ? (tile.isFlippedAntiDiagonally() ? 60 : 0) + (tile.isRotatedHexagonal120() ? 120 : 0) : 0;
        if (transpose) {
            float shift = (height - width) * 0.5f;
            float correction = shift + (size.x - size.y) * 0.5f;
            origin.addLocal(correction, correction);
            size.set(size.y, size.x);
        }
        return this;
    }

    /** Source pixels to local screen pixels. Parent rotation belongs to the spatial or physics body. */
    public void transform(float x, float y, Vector2f out) {
        float u = tile.getWidth() > 0 ? x / tile.getWidth() : 0;
        float v = tile.getHeight() > 0 ? y / tile.getHeight() : 0;
        float tx = transpose ? v : u;
        float ty = transpose ? u : v;
        if (tile.isFlippedHorizontally()) tx = 1 - tx;
        if (tile.isFlippedVertically()) ty = 1 - ty;
        out.set((tx - 0.5f) * size.x, (ty - 0.5f) * size.y);
        rotate(out, hexRotation);
        out.addLocal(origin.x + offset.x + size.x * 0.5f, origin.y + offset.y - size.y * 0.5f);
    }

    public void marker(TiledObjectEntity marker, double parentDegrees, Vector2f out) {
        out.set((float) marker.getWidth() * 0.5f, (float) marker.getHeight() * 0.5f);
        rotate(out, marker.getRotation());
        transform((float) marker.getX() + out.x, (float) marker.getY() + out.y, out);
        rotate(out, parentDegrees);
    }

    public static void rotate(Vector2f point, double degrees) {
        if (degrees == 0) return;
        double angle = Math.toRadians(degrees);
        float cos = (float) Math.cos(angle);
        float sin = (float) Math.sin(angle);
        point.set(point.x * cos - point.y * sin, point.x * sin + point.y * cos);
    }
}
