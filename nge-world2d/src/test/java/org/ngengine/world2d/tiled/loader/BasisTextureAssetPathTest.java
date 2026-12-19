package org.ngengine.world2d.tiled.loader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import com.jme3.asset.AssetInfo;
import com.jme3.asset.AssetKey;
import com.jme3.asset.DesktopAssetManager;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.Set;
import org.junit.jupiter.api.Test;

class BasisTextureAssetPathTest {
    private final AssetKey<?> tileset = new AssetKey<>("tilesets/level.tsx");

    @Test
    void keepsLogicalPathWhenOnlyBasisSiblingExists() {
        var assets = assets("tilesets/atlas/items.png.basis");
        assertEquals("tilesets/atlas/items.png",
                Utils.toJmeTextureAssetPath(assets, tileset, "tilesets/atlas/items.png"));
        assertThrows(IllegalArgumentException.class,
                () -> Utils.toJmeAssetPath(assets, tileset, "tilesets/atlas/items.png"));
    }

    @Test
    void exactBasisSiblingWinsOverLegacyFlattenedPng() {
        var assets = assets("tilesets/atlas/items.png.basis", "tilesets/items.png");
        assertEquals("tilesets/atlas/items.png",
                Utils.toJmeTextureAssetPath(assets, tileset, "tilesets\\atlas\\items.png"));
    }

    @Test
    void resolvesFlattenedOriginalAndBasisNames() {
        assertEquals("tilesets/items.png", Utils.toJmeTextureAssetPath(assets("tilesets/items.png"),
                tileset, "tilesets/atlas/items.png"));
        assertEquals("tilesets/items.tga", Utils.toJmeTextureAssetPath(assets("tilesets/items.tga.basis"),
                tileset, "tilesets/atlas/items.tga"));
        assertThrows(IllegalArgumentException.class,
                () -> Utils.toJmeTextureAssetPath(assets(), tileset, "tilesets/missing.jpg"));
    }

    private static DesktopAssetManager assets(String... names) {
        var files = Set.of(names);
        return new DesktopAssetManager(false) {
            @Override
            public AssetInfo locateAsset(AssetKey<?> key) {
                if (!files.contains(key.getName())) return null;
                return new AssetInfo(this, key) {
                    @Override
                    public InputStream openStream() {
                        return new ByteArrayInputStream(new byte[0]);
                    }
                };
            }
        };
    }
}
