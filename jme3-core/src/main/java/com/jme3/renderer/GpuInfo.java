/*
 * Copyright (c) 2009-2024 jMonkeyEngine
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are
 * met:
 *
 * * Redistributions of source code must retain the above copyright
 *   notice, this list of conditions and the following disclaimer.
 *
 * * Redistributions in binary form must reproduce the above copyright
 *   notice, this list of conditions and the following disclaimer in the
 *   documentation and/or other materials provided with the distribution.
 *
 * * Neither the name of 'jMonkeyEngine' nor the names of its contributors
 *   may be used to endorse or promote products derived from this software
 *   without specific prior written permission.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS
 * "AS IS" AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED
 * TO, THE IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR
 * PURPOSE ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT OWNER OR
 * CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL,
 * EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO,
 * PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR
 * PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF
 * LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING
 * NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
 * SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */
package com.jme3.renderer;

/** Immutable description of the current graphics context, not a performance classification. */
public final class GpuInfo {

    /** No active graphics context, for example when running headless. */
    public static final GpuInfo NONE = new GpuInfo("None", "No GPU", "None", "None", "None");

    private final String vendor;
    private final String renderer;
    private final String version;
    private final String glslVersion;
    private final String profile;

    /**
     * Creates a new GpuInfo instance.
     *
     * @param vendor The GPU vendor (e.g., "NVIDIA Corporation", "AMD", "Intel")
     * @param renderer The GPU renderer string (e.g., "GeForce GTX 1080")
     * @param version The OpenGL version string
     * @param glslVersion The GLSL version string
     * @param profile The OpenGL profile (e.g. "Core", "OpenGL ES", "WebGL")
     */
    public GpuInfo(String vendor, String renderer, String version, String glslVersion, String profile) {
        this.vendor = vendor != null ? vendor : "Unknown";
        this.renderer = renderer != null ? renderer : "Unknown";
        this.version = version != null ? version : "Unknown";
        this.glslVersion = glslVersion != null ? glslVersion : "Unknown";
        this.profile = profile != null ? profile : "Unknown";
    }

    /**
     * Gets the GPU vendor name.
     *
     * @return The vendor name (e.g., "NVIDIA Corporation", "AMD", "Intel")
     */
    public String getVendor() {
        return vendor;
    }

    /**
     * Gets the GPU renderer name.
     *
     * @return The renderer name (e.g., "GeForce GTX 1080", "Radeon RX 580")
     */
    public String getRenderer() {
        return renderer;
    }

    /**
     * Gets the OpenGL version string.
     *
     * @return The OpenGL version
     */
    public String getVersion() {
        return version;
    }

    /**
     * Gets the GLSL (OpenGL Shading Language) version string.
     *
     * @return The GLSL version
     */
    public String getGlslVersion() {
        return glslVersion;
    }

    /**
     * Gets the OpenGL profile being used.
     *
     * @return The context profile, or "Unknown"
     */
    public String getProfile() {
        return profile;
    }
}
