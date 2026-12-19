package org.ngengine.world2d.tiled;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.jme3.asset.AssetInfo;
import com.jme3.asset.AssetKey;
import com.jme3.asset.DesktopAssetManager;
import com.jme3.texture.Texture;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.ngengine.world2d.tiled.loader.TilesetLoader;

class TilesetAtlasMetadataTest {
    @Test
    void filtersAreOptionalAndInvalidValuesInherit() {
        var loader = new TilesetLoader(new DesktopAssetManager(false), new AssetKey<>("test.tsx"));
        String xml = "<tileset name='test' tilewidth='16' tileheight='16'>"
                + "<properties><property name='nge.minFilter' value='Trilinear'/>"
                + "<property name='nge.magFilter' value='nearest'/></properties></tileset>";
        var tileset = loader.load(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
        assertEquals(Texture.MinFilter.Trilinear, tileset.getMinFilter());
        assertEquals(Texture.MagFilter.Nearest, tileset.getMagFilter());
        xml = xml.replace("Trilinear", "invalid").replace("nge.magFilter", "other");
        tileset = loader.load(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
        assertNull(tileset.getMinFilter());
        assertNull(tileset.getMagFilter());
    }

    @Test
    void atlasMetadataDoesNotOpenTheAtlas() {
        var assets = new DesktopAssetManager(false) {
            @Override
            public AssetInfo locateAsset(AssetKey<?> key) {
                throw new AssertionError("Atlas pixels are not required: " + key);
            }
        };
        var loader = new TilesetLoader(assets, new AssetKey<>("characters.tsx"));
        String xml = "<tileset name='characters' tilewidth='16' tileheight='16' columns='2' tilecount='2'>"
                + "<properties><property name='nge.atlas.metadataOnly' type='bool' value='true'/></properties>"
                + "<image source='editor-only.png' width='32' height='16'/>"
                + "<tile id='1' type='idle'>"
                + "<objectgroup><object id='1' x='0' y='0' width='8' height='8'/></objectgroup>"
                + "</tile></tileset>";
        var tileset = loader.load(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));

        assertEquals(2, tileset.size());
        assertNull(tileset.getImage().getTexture());
        assertNull(tileset.getImage().getTextureArray());
        assertEquals(1, tileset.findByClass("idle").getId());
        assertEquals(16, tileset.findByClass("idle").getWidth());
        assertNotNull(tileset.findByClass("idle").getCollisions());
    }
}
