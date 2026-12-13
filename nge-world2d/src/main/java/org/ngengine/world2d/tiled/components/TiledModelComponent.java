package org.ngengine.world2d.tiled.components;

import com.jme3.scene.Spatial;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.ngengine.AsyncAssetManager;
import org.ngengine.components.AbstractComponent;
import org.ngengine.components.ComponentManager;
import org.ngengine.components.Component;
import org.ngengine.components.fragments.AsyncAssetLoadingFragment;
import org.ngengine.store.DataStore;
import org.ngengine.world2d.TiledViewRenderComponent;
import org.ngengine.world2d.tiled.components.fragments.TiledEntityRenderFragment;

/** Per-entity model prototype; each point of view gets its own scene graph. */
public final class TiledModelComponent extends AbstractComponent implements AsyncAssetLoadingFragment {
    private final String path;
    private final boolean viewModel;
    private final List<TiledEntityRenderFragment> renderFragments = new ArrayList<>();
    private volatile Spatial prototype;
    private Spatial firstView;
    private boolean ready;
    private Throwable failure;

    TiledModelComponent(String path, List<Component> components) {
        this.path = path;
        boolean hasView = false;
        // Snapshot on the update thread; do not walk the live manager from the loader.
        for (Component component : components) {
            if (component instanceof TiledViewRenderComponent) hasView = true;
            if (component instanceof TiledEntityRenderFragment)
                renderFragments.add((TiledEntityRenderFragment) component);
        }
        viewModel = hasView;
    }
    public String getPath() { return path; }
    @Override public boolean prioritizeAssetLoad() { return viewModel; }
    public boolean isReady() { return ready; }
    public Throwable getFailure() { return failure; }
    /** Called by a viewport on the render thread; the first view gets the exact preloaded model. */
    public Spatial instantiate() {
        if (!ready) return null;
        if (firstView == null) return prototype.clone();
        Spatial result = firstView;
        firstView = null;
        return result;
    }

    @Override public void loadAssetsAsync(ComponentManager manager, AsyncAssetManager assets,
            DataStore cache, Consumer<Object> preload) {
        Spatial model = assets.loadModel(path);
        for (TiledEntityRenderFragment fragment : renderFragments) fragment.prepareTiledModel(model);
        model.updateGeometricState();
        // Keep a pristine source for additional views; do not clone the first animated rig in a frame.
        prototype = model.clone();
        firstView = model;
        preload.accept(model);
    }

    @Override public void onAssetLoadFailed(Throwable error) { failure = error; }
    @Override protected void onEnable(ComponentManager manager, boolean first) {
        ready = prototype != null && failure == null;
    }
    @Override protected void onDisable(ComponentManager manager) { ready = false; }
}
