package com.jme3.renderer.opengl;

import com.jme3.renderer.GpuInfo;
import com.jme3.system.NullRenderer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GpuInfoTest extends UpstreamFrameBufferTestSupport {
    @Test
    void cachesTheInitializedContext() {
        GpuInfo info = renderer.getGpuInfo();
        assertSame(info, renderer.getGpuInfo());
        assertEquals("Recording GL", info.getVendor());
        assertEquals("Recording GL", info.getRenderer());
        assertEquals("2.1", info.getVersion());
        assertEquals("1.20", info.getGlslVersion());
        assertEquals("Compatibility", info.getProfile());
    }

    @Test
    void distinguishesHeadlessFromUnknownDriverStrings() {
        assertSame(GpuInfo.NONE, new NullRenderer().getGpuInfo());
        assertEquals("No GPU", GpuInfo.NONE.getRenderer());
        assertEquals("Unknown", new GpuInfo(null, null, null, null, null).getRenderer());
    }
}
