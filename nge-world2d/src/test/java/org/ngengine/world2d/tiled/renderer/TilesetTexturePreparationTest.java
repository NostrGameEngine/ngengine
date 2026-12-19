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
 * 3. Neither the name of the copyright holder nor the names of its contributors
 *    may be used to endorse or promote products derived from this software without
 *    specific prior written permission.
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
 * Nostr Game Engine is a fork of the jMonkeyEngine, which is licensed under the
 * BSD 3-Clause License.
 */
package org.ngengine.world2d.tiled.renderer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.jme3.renderer.Caps;
import com.jme3.asset.AssetManager;
import com.jme3.material.MatParam;
import com.jme3.material.Material;
import com.jme3.scene.Node;
import com.jme3.system.JmeSystem;
import com.jme3.texture.Image;
import com.jme3.texture.Texture;
import com.jme3.texture.Texture2D;
import com.jme3.texture.TextureArray;
import com.jme3.texture.image.ColorSpace;
import com.jme3.util.BufferUtils;
import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.ngengine.world2d.tiled.animation.Frame;
import org.ngengine.world2d.tiled.core.TiledMap;
import org.ngengine.world2d.tiled.core.entity.TiledImageEntity;
import org.ngengine.world2d.tiled.core.entity.TiledObjectEntity;
import org.ngengine.world2d.tiled.core.tileset.Tile;
import org.ngengine.world2d.tiled.core.tileset.Tileset;
import org.ngengine.world2d.tiled.renderer.factory.DefaultMaterialFactory;
import org.ngengine.world2d.tiled.renderer.factory.DefaultSpriteFactory;

public class TilesetTexturePreparationTest {

    @Test
    public void changingFiltersKeepsThePreparedArrayAndResolvesEachOverrideIndependently() {
        MapRenderer renderer = renderer();
        Tileset tileset = atlasTileset();
        TextureArray array = renderer.getPreferredTilesetSource(tileset).textureArray;
        renderer.setDefaultMagFilter(Texture.MagFilter.Nearest);
        assertEquals(Texture.MagFilter.Nearest, array.getMagFilter());
        tileset.setMagFilter(Texture.MagFilter.Bilinear);
        renderer.setDefaultMinFilter(Texture.MinFilter.NearestNoMipMaps);
        assertEquals(Texture.MinFilter.NearestNoMipMaps, array.getMinFilter());
        assertEquals(Texture.MagFilter.Bilinear, array.getMagFilter());
        tileset.setMagFilter(null);
        tileset.setMinFilter(Texture.MinFilter.BilinearNoMipMaps);
        assertSame(array, renderer.getPreferredTilesetSource(tileset).textureArray);
        assertEquals(Texture.MagFilter.Nearest, array.getMagFilter());
        assertEquals(Texture.MinFilter.BilinearNoMipMaps, array.getMinFilter());
        tileset.setMinFilter(null);
        renderer.setDefaultMinFilter(null);
        renderer.setDefaultMagFilter(null);
        assertEquals(Texture.MinFilter.Trilinear, array.getMinFilter());
        assertEquals(Texture.MagFilter.Bilinear, array.getMagFilter());
    }

    @Test
    public void sharedAtlasHasIndependentSamplerStateEvenInTheSameBatch() {
        MapRenderer renderer = renderer();
        renderer.setPreferTextureArraysForTilesets(false);
        renderer.setDefaultMagFilter(Texture.MagFilter.Nearest);
        Tileset a = atlasTileset();
        Tileset b = atlasTileset();
        b.setImage(a.getImage());
        b.setMagFilter(Texture.MagFilter.Bilinear);
        Texture first = renderer.getPreferredTilesetSource(a).texture;
        Texture second = renderer.getPreferredTilesetSource(b).texture;
        assertNotSame(first.getImage(), second.getImage());
        assertSame(first.getImage().getData(0), second.getImage().getData(0));
        assertEquals(Texture.MagFilter.Nearest, first.getMagFilter());
        assertEquals(Texture.MagFilter.Bilinear, second.getMagFilter());
        assertEquals(Texture.MagFilter.Bilinear, a.getImage().getTexture().getMagFilter());
    }

    @Test
    public void atlasIsSplitIntoMipmappedLayersByDefault() {
        Tileset tileset = atlasTileset();
        MapRenderer renderer = renderer();

        InstancedTilesetSource source = renderer.getInstancedTilesetSource(tileset);

        assertTrue(renderer.isPreferTextureArraysForTilesets());
        assertTrue(source.arrayBased);
        assertEquals(0, source.getLayer(0));
        assertEquals(1, source.getLayer(1));
        assertEquals(4, source.imageWidth);
        assertEquals(4, source.imageHeight);
        assertEquals(2, source.textureArray.getImage().getData().size());
        assertEquals(64, source.textureArray.getImage().getData(0).get(0) & 0xff,
                "Tiled top-left atlas coordinates must be converted to raw bottom-up rows");
        assertEquals(0, source.textureArray.getImage().getData(1).get(0) & 0xff);
        assertEquals(Texture.MinFilter.Trilinear, source.textureArray.getMinFilter());
        assertEquals(Texture.MagFilter.Bilinear, source.textureArray.getMagFilter());
    }

    @Test
    public void disabledPreferenceKeepsAtlasOnBleedSafeLegacyFiltering() {
        Tileset tileset = atlasTileset();
        MapRenderer renderer = renderer();
        renderer.setPreferTextureArraysForTilesets(false);

        InstancedTilesetSource source = renderer.getInstancedTilesetSource(tileset);

        assertFalse(source.arrayBased);
        assertEquals(Texture.MinFilter.BilinearNoMipMaps, source.texture.getMinFilter());
        assertEquals(Texture.MagFilter.Bilinear, source.texture.getMagFilter());
    }

    @Test
    public void prebuiltArrayDoesNotLoadTheAtlasFallback() {
        Tileset tileset = new Tileset(4, 4, 0, 0);
        TiledImageEntity image = new TiledImageEntity("atlas", null, "png", 4, 8);
        image.setTextureArray(new TextureArray(Arrays.asList(
                rgbaImage(4, 4, (byte) 1), rgbaImage(4, 4, (byte) 2))));
        AtomicInteger fallbackLoads = new AtomicInteger();
        image.setTextureSupplier(() -> {
            fallbackLoads.incrementAndGet();
            return atlasTexture();
        });
        tileset.setImage(image);
        tileset.addTile(new Tile(0, 0, 4, 4));
        tileset.addTile(new Tile(0, 4, 4, 4));

        MapRenderer renderer = renderer();
        InstancedTilesetSource source = renderer.getPreferredTilesetSource(tileset);

        assertTrue(source.arrayBased);
        assertEquals(0, fallbackLoads.get());
        renderer.setDefaultMagFilter(Texture.MagFilter.Nearest);
        assertEquals(Texture.MagFilter.Nearest, source.textureArray.getMagFilter());
        assertNull(source.texture);

        AssetManager assets = JmeSystem.newAssetManager(
                TilesetTexturePreparationTest.class.getResource("/com/jme3/asset/Desktop.cfg"));
        DefaultMaterialFactory materials = new DefaultMaterialFactory(assets);
        renderer.setSpriteFactory(new DefaultSpriteFactory(null, materials));
        Material preview = materials.newMaterial();

        renderer.applyTileMaterial(preview, tileset.getTile(1));

        assertSame(source.textureArray, preview.getParam(MaterialConst.COLOR_ARRAY).getValue());
        assertEquals(1f, preview.getParam(MaterialConst.TILE_LAYER).getValue());
        assertNull(preview.getParam(MaterialConst.COLOR_MAP));
        assertEquals(0, fallbackLoads.get(), "The placement preview must not decode the original atlas");

        renderer.setPreferTextureArraysForTilesets(false);
        renderer.applyTileMaterial(preview, tileset.getTile(1));

        assertNull(preview.getParam(MaterialConst.COLOR_ARRAY));
        assertEquals(1, fallbackLoads.get());
        Texture fallback = (Texture) preview.getParam(MaterialConst.COLOR_MAP).getValue();
        assertSame(image.getTexture().getImage(), fallback.getImage());
        assertEquals(Texture.MagFilter.Nearest, fallback.getMagFilter());
    }

    @Test
    public void collectionWithDifferentLayoutsIsNormalizedOnce() {
        Tileset tileset = new Tileset(4, 4, 0, 0);
        tileset.addTile(collectionTile(2, 2, Image.Format.RGB8, 2 * 2 * 3));
        tileset.addTile(collectionTile(4, 4, Image.Format.RGBA8, 4 * 4 * 4));
        MapRenderer renderer = renderer();

        InstancedTilesetSource preferred = renderer.getPreferredTilesetSource(tileset);
        assertFalse(preferred.arrayBased,
                "preference alone must not normalize heterogeneous collection images");

        InstancedTilesetSource source = renderer.getInstancedTilesetSource(tileset);

        assertEquals(preferred, source);
        assertTrue(source.arrayBased);
        assertEquals(Image.Format.RGBA8, source.textureArray.getImage().getFormat());
        assertEquals(4, source.imageWidth);
        assertEquals(4, source.imageHeight);
        assertEquals(Texture.MinFilter.Trilinear, source.textureArray.getMinFilter());
    }

    @Test
    public void compatibleCompressedCollectionUsesOriginalBlocksAndMips() {
        Tileset tileset = new Tileset(4, 4, 0, 0);
        tileset.addTile(compressedCollectionTile((byte) 1));
        tileset.addTile(compressedCollectionTile((byte) 2));
        MapRenderer renderer = renderer();
        renderer.setRendererCapabilities(EnumSet.of(Caps.TextureArray, Caps.TextureCompressionS3TC));

        InstancedTilesetSource source = renderer.getInstancedTilesetSource(tileset);

        assertTrue(source.arrayBased);
        assertEquals(Image.Format.DXT1, source.textureArray.getImage().getFormat());
        assertEquals(2, source.textureArray.getImage().getData().size());
        assertEquals(Texture.MinFilter.Trilinear, source.textureArray.getMinFilter());
    }

    @Test
    public void unsupportedBackendLeavesCollectionAvailableForMultidraw() {
        Tileset tileset = new Tileset(4, 4, 0, 0);
        Tile tile = collectionTile(4, 4, Image.Format.RGBA8, 4 * 4 * 4);
        tileset.addTile(tile);
        MapRenderer renderer = renderer();
        renderer.setRendererCapabilities(Collections.<Caps>emptySet());

        InstancedTilesetSource source = renderer.getInstancedTilesetSource(tileset);

        assertFalse(source.arrayBased);
        assertNotNull(source.arrayFailureReason);
        AssetManager assets = JmeSystem.newAssetManager(
                TilesetTexturePreparationTest.class.getResource("/com/jme3/asset/Desktop.cfg"));
        DefaultMaterialFactory materials = new DefaultMaterialFactory(assets);
        Material preview = materials.newMaterial();
        renderer.setDefaultMagFilter(Texture.MagFilter.Nearest);
        renderer.applyRenderedTileMaterial(materials, preview, tile, null);
        Texture texture = (Texture) preview.getParam(MaterialConst.COLOR_MAP).getValue();
        assertEquals(Texture.MinFilter.Trilinear, texture.getMinFilter());
        assertEquals(Texture.MagFilter.Nearest, texture.getMagFilter());
    }

    @Test
    public void instancedRecordUsesRenderedAnimationLayerWithoutSwappingLogicalTile() {
        Tileset tileset = atlasTileset();
        Tile firstFrame = tileset.getTile(0);
        Tile logicalTile = tileset.getTile(1);
        logicalTile.addAnimation("Default", Arrays.asList(
                new Frame(0, 100), new Frame(1, 100)));
        TiledObjectEntity entity = new TiledObjectEntity(1, 0, 0, logicalTile);
        MapRenderer renderer = renderer();
        InstancedTilesetSource source = renderer.getInstancedTilesetSource(tileset);
        InstancedTileBatch batch = new InstancedTileBatch(renderer, "animated", 0, false);

        entity.updateTileAnimation(0f);
        batch.beginUpdate();
        batch.putObject(entity, logicalTile, entity.getRenderedTile(), source, 0f, 0f, 0f);

        assertSame(logicalTile, entity.getTile());
        assertSame(firstFrame, entity.getRenderedTile());
        assertEquals(0f, batch.records.get(0).tileDataX);

        entity.updateTileAnimation(0.101f);
        batch.beginUpdate();
        batch.putObject(entity, logicalTile, entity.getRenderedTile(), source, 0f, 0f, 0f);

        assertSame(logicalTile, entity.getRenderedTile());
        assertEquals(1f, batch.records.get(0).tileDataX);
    }

    @Test
    public void multidrawAnimationUpdatesOnlyTheExistingArrayLayerParameter() {
        Tileset tileset = atlasTileset();
        Tile firstFrame = tileset.getTile(0);
        Tile logicalTile = tileset.getTile(1);
        logicalTile.addAnimation("Default", Arrays.asList(
                new Frame(0, 100), new Frame(1, 100)));
        TiledObjectEntity entity = new TiledObjectEntity(1, 0, 0, logicalTile);
        MapRenderer renderer = renderer();
        AssetManager assets = JmeSystem.newAssetManager(
                TilesetTexturePreparationTest.class.getResource("/com/jme3/asset/Desktop.cfg"));
        DefaultMaterialFactory materials = new DefaultMaterialFactory(assets);
        Material material = materials.newMaterial();

        entity.updateTileAnimation(0f);
        renderer.applyRenderedTileMaterial(materials, material, logicalTile, entity.getRenderedTile());
        MatParam arrayParam = material.getParam(MaterialConst.COLOR_ARRAY);
        MatParam layerParam = material.getParam(MaterialConst.TILE_LAYER);

        assertSame(firstFrame, entity.getRenderedTile());
        assertNotNull(arrayParam);
        assertEquals(0f, layerParam.getValue());
        assertNull(material.getParam(MaterialConst.COLOR_MAP));

        entity.updateTileAnimation(0.101f);
        renderer.applyRenderedTileMaterial(materials, material, logicalTile, entity.getRenderedTile());

        assertSame(arrayParam, material.getParam(MaterialConst.COLOR_ARRAY));
        assertSame(layerParam, material.getParam(MaterialConst.TILE_LAYER));
        assertEquals(1f, material.getParam(MaterialConst.TILE_LAYER).getValue());
        assertNull(material.getParam(MaterialConst.COLOR_MAP));
    }

    private static MapRenderer renderer() {
        TiledMap map = new TiledMap(1, 1);
        map.setTileWidth(4);
        map.setTileHeight(4);
        return new OrthogonalRenderer(map, 4, new Node("test"));
    }

    private static Tileset atlasTileset() {
        Tileset tileset = new Tileset(4, 4, 0, 0);
        Texture2D texture = atlasTexture();
        TiledImageEntity image = new TiledImageEntity("atlas", null, "png", 4, 8);
        image.setTexture(texture);
        tileset.setImage(image);
        tileset.addTile(new Tile(0, 0, 4, 4));
        tileset.addTile(new Tile(0, 4, 4, 4));
        return tileset;
    }

    private static Texture2D atlasTexture() {
        ByteBuffer data = BufferUtils.createByteBuffer(4 * 8 * 4);
        for (int i = 0; i < data.capacity(); i++) {
            data.put((byte) i);
        }
        data.flip();
        return new Texture2D(new Image(
                Image.Format.RGBA8, 4, 8, data, ColorSpace.sRGB));
    }

    private static Image rgbaImage(int width, int height, byte value) {
        ByteBuffer data = BufferUtils.createByteBuffer(width * height * 4);
        while (data.hasRemaining()) {
            data.put(value);
        }
        data.flip();
        return new Image(Image.Format.RGBA8, width, height, data, ColorSpace.sRGB);
    }

    private static Tile collectionTile(int width, int height, Image.Format format, int bytes) {
        ByteBuffer data = BufferUtils.createByteBuffer(bytes);
        while (data.hasRemaining()) {
            data.put((byte) 0x7f);
        }
        data.flip();
        TiledImageEntity tiledImage = new TiledImageEntity(
                "collection", null, "generated", width, height);
        tiledImage.setTexture(new Texture2D(new Image(format, width, height, data, ColorSpace.sRGB)));
        Tile tile = new Tile(0, 0, width, height);
        tile.setImage(tiledImage);
        return tile;
    }

    private static Tile compressedCollectionTile(byte value) {
        int[] mipSizes = { 8, 8, 8 };
        ByteBuffer data = BufferUtils.createByteBuffer(24);
        while (data.hasRemaining()) {
            data.put(value);
        }
        data.flip();
        Image image = new Image(Image.Format.DXT1, 4, 4, data, mipSizes, ColorSpace.Linear);
        TiledImageEntity tiledImage = new TiledImageEntity(
                "compressed", null, "dds", 4, 4);
        tiledImage.setTexture(new Texture2D(image));
        Tile tile = new Tile(0, 0, 4, 4);
        tile.setImage(tiledImage);
        return tile;
    }
}
