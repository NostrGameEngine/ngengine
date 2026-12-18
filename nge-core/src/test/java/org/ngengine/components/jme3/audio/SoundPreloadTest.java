package org.ngengine.components.jme3.audio;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.jme3.asset.AssetKey;
import com.jme3.audio.AudioBuffer;
import com.jme3.audio.AudioKey;
import com.jme3.audio.AudioRenderer;
import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import org.junit.jupiter.api.Test;
import org.ngengine.AsyncAssetManager;
import org.ngengine.runner.PassthroughRunner;

class SoundPreloadTest {
    @Test
    void coalescesPendingPlaybackAndCancelsItOnStop() {
        try (PendingAssets assets = new PendingAssets()) {
            AtomicInteger starts = new AtomicInteger();
            AudioRenderer renderer = (AudioRenderer) Proxy.newProxyInstance(
                AudioRenderer.class.getClassLoader(), new Class<?>[] {AudioRenderer.class}, (proxy, method, args) -> {
                    if ("playSource".equals(method.getName()) || "playSourceInstance".equals(method.getName())) {
                        starts.incrementAndGet();
                    }
                    return null;
                });
            Sound cancelled = sound(assets, renderer);
            cancelled.playWhenReady();
            cancelled.stop();
            assets.complete.run();
            assertEquals(0, starts.get());

            Sound playing = sound(assets, renderer);
            playing.playWhenReady();
            playing.playWhenReady();
            assertEquals(0, starts.get());
            assets.complete.run();
            assertEquals(1, starts.get());

            Sound effect = sound(assets, renderer);
            effect.playInstanceWhenReady();
            effect.playInstanceWhenReady();
            assertEquals(1, starts.get());
            assets.complete.run();
            assertEquals(2, starts.get());
            effect.playInstanceWhenReady();
            assertEquals(3, starts.get());

            Sound paused = sound(assets, renderer);
            paused.playInstanceWhenReady();
            paused.pause();
            assets.complete.run();
            assertEquals(3, starts.get());
        }
    }

    private static Sound sound(PendingAssets assets, AudioRenderer renderer) {
        Sound sound = new Sound(assets, new AudioKey("music.ogg", true, true));
        sound.setPositional(false);
        sound.setAudioRendererProvider(() -> renderer);
        sound.preload(new PassthroughRunner(), assets);
        return sound;
    }

    private static final class PendingAssets extends AsyncAssetManager {
        Runnable complete;

        PendingAssets() {
            super(null);
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T> void loadAssetAsync(AssetKey<T> key, BiConsumer<T, Throwable> callback) {
            complete = () -> callback.accept((T) new AudioBuffer(), null);
        }

        @Override
        public <T> T loadAsset(AssetKey<T> key) {
            throw new AssertionError("Playback must reuse the pending preload");
        }
    }
}
