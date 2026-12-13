package com.jme3.renderer;

import com.jme3.light.LightList;
import com.jme3.material.Material;
import com.jme3.material.MaterialDef;
import com.jme3.material.TechniqueDef;
import com.jme3.material.logic.TechniqueDefLogic;
import com.jme3.scene.Geometry;
import com.jme3.scene.Node;
import com.jme3.scene.VertexBuffer;
import com.jme3.scene.shape.Box;
import com.jme3.shader.DefineList;
import com.jme3.shader.Shader;
import com.jme3.shader.VarType;
import com.jme3.system.NullRenderer;
import com.jme3.texture.Image;
import com.jme3.texture.Texture;
import com.jme3.texture.Texture2D;
import com.jme3.texture.image.ColorSpace;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Real manager/material/mesh paths; only renderer/tickets are CPU doubles. */
class RenderManagerPreloadListenerTest {
    private static final class Ticket implements GpuCompletion {
        State state = State.PENDING;
        RuntimeException pollFailure;
        Runnable onPoll;
        int polls, closes, closeFailures;
        boolean closed;

        @Override public State poll() {
            polls++;
            if (pollFailure != null) throw pollFailure;
            if (onPoll != null) onPoll.run();
            return closed ? State.CLOSED : state;
        }

        @Override public void close() {
            closes++;
            if (closeFailures-- > 0) throw new IllegalStateException("declared cleanup failure");
            closed = true;
        }
    }

    private static final class Backend extends NullRenderer {
        final List<String> events = new ArrayList<>();
        final ArrayDeque<GpuCompletion> tickets = new ArrayDeque<>();
        Object context = new Object();
        boolean supported = true, nullTicket;
        boolean deferShader, linkComplete;
        int linkPolls;
        RuntimeException uploadFailure, insertFailure, contextFailure;
        TextureUnitException checkedUploadFailure;
        Runnable onTexture, onContext;
        int inserts, contextReads, supportReads, textures, buffers, shaders;

        @Override public EnumSet<Caps> getCaps() { return EnumSet.allOf(Caps.class); }
        @Override public Object gpuCompletionContext() {
            contextReads++;
            if (contextFailure != null) throw contextFailure;
            if (onContext != null) onContext.run();
            return context;
        }
        @Override public boolean supportsGpuCompletion() { supportReads++; return supported; }
        @Override public GpuCompletion insertGpuCompletion() {
            events.add("fence"); inserts++;
            if (insertFailure != null) throw insertFailure;
            return nullTicket ? null : tickets.removeFirst();
        }
        @Override public void setTexture(int unit, Texture texture) throws TextureUnitException {
            events.add("texture"); textures++;
            if (checkedUploadFailure != null) throw checkedUploadFailure;
            if (uploadFailure != null) throw uploadFailure;
            if (onTexture != null) onTexture.run();
        }
        @Override public void setShader(Shader shader) { events.add("shader"); shaders++; }
        @Override public boolean preloadShader(Shader shader) { setShader(shader); return deferShader; }
        @Override public boolean isShaderReady(Shader shader) { linkPolls++; return linkComplete; }
        @Override public void updateBufferData(VertexBuffer buffer) { events.add("buffer"); buffers++; }
    }

    private static final class Fixture {
        final Backend backend = new Backend();
        final AtomicLong clock = new AtomicLong(100);
        final RenderManager manager = new RenderManager(backend, clock::get);
        final List<PreloadResult> results = new ArrayList<>();
        final Texture2D texture = new Texture2D(new Image(Image.Format.RGBA8, 1, 1,
                ByteBuffer.allocateDirect(4), ColorSpace.Linear));
        final Material material;
        final Geometry geometry;

        Fixture() {
            manager.setPreferredLightMode(TechniqueDef.LightMode.Disable);
            TechniqueDef technique = new TechniqueDef(TechniqueDef.DEFAULT_TECHNIQUE_NAME, 1);
            technique.setLightMode(TechniqueDef.LightMode.Disable);
            technique.setLogic(new TechniqueDefLogic() {
                private final Shader shader = new Shader();
                @Override public Shader makeCurrent(com.jme3.asset.AssetManager assets, RenderManager manager,
                        EnumSet<Caps> caps, LightList lights, DefineList defines) { return shader; }
                @Override public void render(RenderManager manager, Shader shader, Geometry geometry,
                        LightList lights, Material.BindUnits units) { }
            });
            MaterialDef definition = new MaterialDef(null, "preload-listener925");
            definition.addMaterialParamTexture(VarType.Texture2D, "ColorMap", ColorSpace.Linear, null);
            definition.addTechniqueDef(technique);
            material = new Material(definition);
            material.setTexture("ColorMap", texture);
            geometry = new Geometry("prepared-mesh", new Box(1, 1, 1));
            geometry.setMaterial(material);
        }

        Ticket ticket() {
            Ticket ticket = new Ticket(); backend.tickets.add(ticket); return ticket;
        }
    }

    private static void assertRetired(RenderManager.PreloadRequest request) throws Exception {
        assertTrue(request.isDone());
        for (String name : List.of("listener", "ticket", "context")) {
            Field field = request.getClass().getDeclaredField(name); field.setAccessible(true);
            assertNull(field.get(request), "Completed request must release " + name);
        }
    }

    @Test void nullListenerPreservesActualLegacyDispatchWithoutAnyFenceWork() throws Exception {
        Fixture f = new Fixture();
        assertNull(f.manager.preload(f.texture, null));
        f.manager.preload(f.material, null);
        f.manager.preload(f.geometry, null);
        f.manager.preload(null, null);
        f.manager.preload(new Object(), null);
        Fixture legacy = new Fixture();
        legacy.manager.preload(legacy.texture);
        legacy.manager.preload(legacy.material);
        legacy.manager.preload(legacy.geometry);
        assertEquals(legacy.backend.events, f.backend.events,
                "Optional null listener must preserve the real legacy submission path");
        assertTrue(f.backend.textures > 0);
        assertEquals(2, f.backend.shaders);
        assertTrue(f.backend.buffers > 0, "Complete prepared geometry buffers must traverse the legacy API");
        assertEquals(0, f.backend.inserts);
        assertEquals(0, f.backend.contextReads);
        assertEquals(0, f.backend.supportReads);
    }

    @Test void unsupportedNullAndEmptyTreesCompleteImmediatelyWithoutInventingUploads() throws Exception {
        Fixture f = new Fixture(); Node empty = new Node(); empty.attachChild(new Node());
        for (Object input : new Object[]{null, new Object(), empty, new Texture2D()}) {
            RenderManager.PreloadRequest request = f.manager.preload(input, f.results::add);
            assertRetired(request);
        }
        assertEquals(4, f.results.size());
        assertEquals(List.of(PreloadResult.Outcome.UNSUPPORTED_INPUT, PreloadResult.Outcome.UNSUPPORTED_INPUT,
                PreloadResult.Outcome.NON_WAITABLE, PreloadResult.Outcome.NON_WAITABLE),
                f.results.stream().map(PreloadResult::outcome).collect(java.util.stream.Collectors.toList()));
        assertFalse(f.results.get(0).submitted()); assertFalse(f.results.get(1).submitted());
        assertTrue(f.results.get(2).submitted(), "An empty tree's ordinary preload returns without GPU work");
        assertFalse(f.results.get(3).submitted());
        assertTrue(f.results.stream().noneMatch(PreloadResult::gpuComplete));
        assertTrue(f.backend.events.isEmpty()); assertEquals(0, f.backend.inserts);
    }

    @Test void fullSpatialPreloadTraversesMaterialsAndBuffersBeforeOneFence() throws Exception {
        Fixture f = new Fixture(); Ticket ticket = f.ticket(); Node scene = new Node(); scene.attachChild(f.geometry);
        RenderManager.PreloadRequest request = f.manager.preload(scene, f.results::add);
        assertFalse(request.isDone()); assertTrue(f.results.isEmpty());
        assertTrue(f.backend.textures > 0); assertTrue(f.backend.shaders > 0); assertTrue(f.backend.buffers > 0);
        assertEquals("fence", f.backend.events.get(f.backend.events.size() - 1));
        assertEquals(1, f.backend.inserts); assertEquals(1, ticket.polls);
        f.manager.render(0f, false); assertEquals(2, ticket.polls); assertTrue(f.results.isEmpty());
        ticket.state = GpuCompletion.State.COMPLETE;
        f.manager.render(0f, false); f.manager.render(0f, false); request.close();
        assertEquals(1, f.results.size()); assertTrue(f.results.get(0).gpuComplete());
        assertTrue(f.results.get(0).submitted()); assertEquals(1, ticket.closes); assertRetired(request);
    }

    @Test void bothFenceAndShaderLinkMustCompleteBeforeTheListenerRuns() throws Exception {
        Fixture f = new Fixture();
        f.backend.deferShader = true;
        Ticket ticket = f.ticket();
        ticket.state = GpuCompletion.State.COMPLETE;
        RenderManager.PreloadRequest request = f.manager.preload(f.geometry, f.results::add);
        assertEquals(0, f.backend.linkPolls);
        assertFalse(request.isDone());
        f.manager.render(0f, false);
        assertEquals(0, f.backend.linkPolls, "Do not query link status in the submission frame");
        f.manager.render(0f, false);
        assertEquals(1, f.backend.linkPolls);
        assertFalse(request.isDone());
        f.backend.linkComplete = true;
        f.manager.render(0f, false);
        f.manager.render(0f, false);
        assertTrue(request.isDone());
        assertEquals(1, f.results.size());
        assertTrue(f.results.get(0).gpuComplete());
    }

    @Test void unsupportedRendererStillSubmitsAndNeverAcknowledgesGpuCompletion() throws Exception {
        Fixture f = new Fixture(); f.backend.supported = false;
        RenderManager.PreloadRequest request = f.manager.preload(f.texture, f.results::add);
        assertEquals(List.of("texture"), f.backend.events);
        assertEquals(PreloadResult.Outcome.UNSUPPORTED, f.results.get(0).outcome());
        assertTrue(f.results.get(0).submitted()); assertFalse(f.results.get(0).gpuComplete());
        assertEquals(0, f.backend.inserts); assertRetired(request);
    }
}
