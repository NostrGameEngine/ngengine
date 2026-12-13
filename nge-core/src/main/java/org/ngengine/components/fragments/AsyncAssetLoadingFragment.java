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

package org.ngengine.components.fragments;

import java.util.function.Consumer;
import org.ngengine.AsyncAssetManager;
import org.ngengine.components.ComponentManager;
import org.ngengine.store.DataStore;

/**
 * A fragment that can load assets asynchronously using the provided AssetManager. This is useful for
 * components that need to load assets without blocking the main thread.
 */
public interface AsyncAssetLoadingFragment extends Fragment {
    /** Whether a pending visual handoff depends on this asset. Ordinary loads stay FIFO. */
    default boolean prioritizeAssetLoad() { return false; }

    /** Called on the application thread before activation on a load or GPU preload failure. */
    default void onAssetLoadFailed(Throwable error) {}
    /**
     * This method is called from the asset loader thread and can be used to load and transform assets
     * asynchronously, without blocking the main thread.
     *
     * The component remains pending until this method returns and all preloads it requested have
     * reported completion. Call the consumer before returning; do not retain it for later callbacks.
     * Without GPU completion support an ordinary preload is submitted without waiting for a fence.
     *
     * <p>
     * <strong>Thread Safety Warning:</strong> This method executes on a background thread. You must not
     * modify the live scene graph or access shared mutable objects from this method. Configure only
     * isolated assets here, then pass them to the component's activation method using fields.
     * </p>
     *
     * @param mng the ComponentManager instance
     * @param assetManager
     *            the AsyncAssetManager instance to use for loading assets
     * @param assetCache
     *            the DataStore instance to use for caching loaded assets
     * @param preload
     *            a consumer that can be called for each assets to preload. It will start uploading the asset to the gpu
     *            as soon as possible.
     */
    void loadAssetsAsync(ComponentManager mng, AsyncAssetManager assetManager, DataStore assetCache, Consumer<Object> preload);
}
