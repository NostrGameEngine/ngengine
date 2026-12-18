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

package org.ngengine.components.jme3;

import com.jme3.app.Application;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.ngengine.AsyncAssetManager;
import org.ngengine.components.Component;
import org.ngengine.components.ComponentManager;
import org.ngengine.components.fragments.AssetLoadingFragment;
import org.ngengine.components.fragments.AsyncAssetLoadingFragment;
import org.ngengine.components.fragments.MainViewPortFragment;
import org.ngengine.components.runners.ComponentLoader;
import org.ngengine.runner.MainThreadRunner;
import org.ngengine.runner.Runner;
import org.ngengine.store.DataStore;

/**
 * load components by connecting them to JME3 application resources.
 */
public class AppComponentLoader implements ComponentLoader {

    private static final Logger log = Logger.getLogger(AppComponentLoader.class.getName());

    private final Application app;
    private final AsyncAssetManager assetManager;
    private final Runner mainRunner;

    public AppComponentLoader(Application app) {
        this.app = app;
        this.mainRunner = MainThreadRunner.of(app);
        this.assetManager = AsyncAssetManager.of(app.getAssetManager(), app);
    }

    protected void preload(Object obj, Consumer<Throwable> finished) {
        preload(obj, finished, true);
    }

    private void preload(Object obj, Consumer<Throwable> finished, boolean retryTimeout) {
        try {
            app.getRenderManager().preload(obj, result -> {
                switch (result.outcome()) {
                    case TIMED_OUT:
                        // A cold start can stall the render loop past the fence deadline.
                        // Keep the original reservation until the next attempt finishes.
                        if (retryTimeout && result.failure() == null) {
                            try {
                                app.enqueue(() -> preload(obj, finished, false));
                            } catch (RuntimeException error) {
                                finished.accept(error);
                            }
                        } else {
                            finished.accept(result.failure() != null ? result.failure()
                                : new IllegalStateException("GPU preload: " + result.outcome()));
                        }
                        break;
                    case GPU_COMPLETE:
                    case UNSUPPORTED:
                    case NON_WAITABLE:
                    case UNSUPPORTED_INPUT:
                        finished.accept(null);
                        break;
                    default:
                        finished.accept(result.failure() != null ? result.failure()
                            : new IllegalStateException("GPU preload: " + result.outcome()));
                }
            });
        } catch (Exception e) {
            // Submission errors can be both delivered to the listener and rethrown.
            finished.accept(e);
        }
    }

    static final class LoadCompletion {
        private final AtomicInteger pending = new AtomicInteger(1);
        private final Runnable ready;
        LoadCompletion(Runnable ready) { this.ready = ready; }
        void reserve() {
            int current;
            do {
                current = pending.get();
                if (current == 0) throw new IllegalStateException("Asset loading has already finished");
            } while (!pending.compareAndSet(current, current + 1));
        }
        void done() { if (pending.decrementAndGet() == 0) ready.run(); }
    }

    @Override
    public int load(ComponentManager mng, Component fragment, Runnable markReady) {
        DataStore assetCache = mng.getDataStoreProvider().getCacheStore("assetCache");
        LoadCompletion load = new LoadCompletion(markReady);
        Consumer<Throwable> failed = error -> {
            log.log(Level.WARNING, "Asset load failed in " + fragment.getClass().getName(), error);
            if (fragment instanceof AsyncAssetLoadingFragment) {
                ((AsyncAssetLoadingFragment) fragment).onAssetLoadFailed(error);
            }
        };
        Consumer<Object> preload = obj -> {
            if (obj == null) return;
            load.reserve(); // Reserve on the caller, before the loader can return.
            AtomicBoolean delivered = new AtomicBoolean();
            Consumer<Throwable> finish = error -> {
                if (!delivered.compareAndSet(false, true)) return;
                try { if (error != null) failed.accept(error); }
                finally { load.done(); }
            };
            try {
                mainRunner.run(() -> preload(obj, finish));
            } catch (RuntimeException | Error error) {
                if (delivered.compareAndSet(false, true)) load.done();
                throw error; // The enclosing load will report the submission failure.
            }
        };
        try {
            if (fragment instanceof AssetLoadingFragment) {
                ((AssetLoadingFragment) fragment).loadAssets(mng, assetManager, assetCache, preload);
            }
            if (fragment instanceof AsyncAssetLoadingFragment) {
                AsyncAssetLoadingFragment f = (AsyncAssetLoadingFragment) fragment;
                load.reserve();
                assetManager.runInLoaderThread(f.prioritizeAssetLoad(), am -> {
                    f.loadAssetsAsync(mng, am, assetCache, preload);
                    return null;
                }, (unused, error) -> {
                    try { if (error != null) failed.accept(error); }
                    finally { load.done(); }
                });
            }
        } finally {
            load.done();
        }
        return 1; // The mount counts a fixed number of external callbacks, not a live AtomicInteger.
    }

    @Override
    public boolean canLoad(ComponentManager mng, Component fragment) {
        return (
            fragment instanceof AsyncAssetLoadingFragment ||
            fragment instanceof AssetLoadingFragment ||
            fragment instanceof MainViewPortFragment
        );
    }

    @Override
    public void unload(ComponentManager mng, Component fragment) {}
}
