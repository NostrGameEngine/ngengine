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

package org.ngengine.world2d.tiled.loader;

import com.jme3.asset.AssetKey;
import com.jme3.asset.AssetManager;
import org.ngengine.world2d.tiled.xml.XmlNode;

import java.util.ArrayList;
import java.util.List;

/**
 * desc:
 *
 * @author yanmaoyuan
 */
public final class Utils {
    private Utils() {
    }

    /**
     * Utilities method to correct the asset path.
     *
     * @param assetManager the asset manager
     * @param key          the asset key
     * @param src          the source path
     * @return the corrected asset path
     */
    public static String toJmeAssetPath(AssetManager assetManager, AssetKey<?> key, String src) {
        return resolveAssetPath(assetManager, key, src, false);
    }

    /**
     * Resolve the logical Tiled image name even when only its encoded sibling
     * is shipped. Keep the logical name so the texture loader can select a
     * 2D Basis asset or a pre-sliced texture array as appropriate.
     */
    public static String toJmeTextureAssetPath(AssetManager assetManager, AssetKey<?> key, String src) {
        return resolveAssetPath(assetManager, key, src, true);
    }

    private static String resolveAssetPath(AssetManager assetManager, AssetKey<?> key, String src,
            boolean allowBasisSibling) {
        String path = src.replace('\\', '/');
        if (hasAsset(assetManager, path, allowBasisSibling)) {
            return path;
        }

        // Preserve the legacy flattened layout fallback used for older projects.
        String fallback = key.getFolder() + path.substring(path.lastIndexOf('/') + 1);
        if (!fallback.equals(path) && hasAsset(assetManager, fallback, allowBasisSibling)) {
            return fallback;
        }
        throw new IllegalArgumentException("Can't locate asset: " + src);
    }

    private static boolean hasAsset(AssetManager assetManager, String path, boolean allowBasisSibling) {
        return assetManager.locateAsset(new AssetKey<>(path)) != null
                || (allowBasisSibling && assetManager.locateAsset(new AssetKey<>(path + ".basis")) != null);
    }

    public static XmlNode getChildByTag(XmlNode node, String tag) {
        for (XmlNode child : node.getChildNodes()) {
            if (tag.equals(child.getNodeName())) {
                return child;
            }
        }
        return null;
    }

    public static List<XmlNode> getChildrenByTag(XmlNode node, String tag) {
        List<XmlNode> children = new ArrayList<>();
        for (XmlNode child : node.getChildNodes()) {
            if (tag.equals(child.getNodeName())) {
                children.add(child);
            }
        }
        return children;
    }

    public static String getAttributeValue(XmlNode node, String attributeName) {
        return node.getAttribute(attributeName);
    }

    public static String getAttribute(XmlNode node, String attributeName, String def) {
        final String attr = getAttributeValue(node, attributeName);
        if (attr != null) {
            return attr;
        } else {
            return def;
        }
    }

    public static int getAttribute(XmlNode node, String attributeName, int def) {
        final String attr = getAttributeValue(node, attributeName);
        if (attr != null) {
            return Integer.parseInt(attr);
        } else {
            return def;
        }
    }

    public static double getDoubleAttribute(XmlNode node, String attributeName, double def) {
        final String attr = getAttributeValue(node, attributeName);
        if (attr != null) {
            return Double.parseDouble(attr);
        } else {
            return def;
        }
    }
}