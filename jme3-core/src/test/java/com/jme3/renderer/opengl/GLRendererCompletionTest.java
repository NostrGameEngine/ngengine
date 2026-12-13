package com.jme3.renderer.opengl;

import static org.junit.jupiter.api.Assertions.*;
import com.jme3.renderer.Caps;
import com.jme3.renderer.GpuCompletion;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** Concrete renderer/GLExt composition, mocked native adapter only. */
class GLRendererCompletionTest {
    private static final class Calls {
        long next = 11; int result = GLExt.GL_TIMEOUT_EXPIRED, polls, creates; boolean failDelete;
        final List<Long> deleted = new ArrayList<>(); final List<Integer> flags = new ArrayList<>();
        final GL gl = proxy(GL.class);
        final GLExt ext = (GLExt) Proxy.newProxyInstance(GLExt.class.getClassLoader(), new Class<?>[]{GLExt.class}, (object, method, args) -> {
            switch (method.getName()) {
                case "glFenceSync": assertEquals(GLExt.GL_SYNC_GPU_COMMANDS_COMPLETE, args[0]); assertEquals(0, args[1]); creates++; return next++;
                case "glClientWaitSync": assertEquals(0L, args[2], "Every native poll must have a zero timeout"); polls++; flags.add((Integer) args[1]); return result;
                case "glDeleteSync": if (failDelete) throw new IllegalStateException("fixture deletion failure"); deleted.add((Long) args[0]); return null;
                default: return primitive(method.getReturnType());
            }
        });
        GLRenderer renderer(Caps cap) throws Exception {
            GLRenderer renderer = new GLRenderer(gl, ext, null); renderer.getCaps().add(cap);
            // Model only successful renderer initialization, without starting any native context.
            Field owner = GLRenderer.class.getDeclaredField("completionOwner"); owner.setAccessible(true); owner.set(renderer, Thread.currentThread());
            return renderer;
        }
    }
    private static Object primitive(Class<?> type) {
        if (type == boolean.class) return false; if (type == int.class) return 0;
        if (type == long.class) return 0L; if (type == float.class) return 0f; return null;
    }
    @SuppressWarnings("unchecked") private static <T> T proxy(Class<T> type) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (object, method, args) -> primitive(method.getReturnType()));
    }

    @Test void onlySignaledZeroTimePollAcknowledgesCompletionAndFlushIsOnce() throws Exception {
        Calls calls = new Calls(); GLRenderer renderer = calls.renderer(Caps.OpenGL32);
        assertTrue(renderer.supportsGpuCompletion()); GpuCompletion ticket = renderer.insertGpuCompletion();
        assertEquals(GpuCompletion.State.PENDING, ticket.poll()); assertEquals(GpuCompletion.State.PENDING, ticket.poll());
        calls.result = GLExt.GL_CONDITION_SATISFIED; assertEquals(GpuCompletion.State.COMPLETE, ticket.poll());
        assertEquals(List.of(1, 0, 0), calls.flags); assertEquals(3, calls.polls);
        ticket.close(); ticket.close(); assertEquals(List.of(11L), calls.deleted);
    }

    @Test void parallelPreloadLinksOnceAndDoesNotReadStatusBeforeCompletion() throws Exception {
        int[] calls = new int[4];
        GL api = (GL) Proxy.newProxyInstance(GL.class.getClassLoader(), new Class<?>[]{GL.class}, (p, method, args) -> {
            switch (method.getName()) {
                case "glCreateShader": return 7;
                case "glCreateProgram": return 11;
                case "glLinkProgram": calls[0]++; break;
                case "glGetShader": fail("premature compile status query"); break;
                case "glGetProgram":
                    int pname = (int) args[1];
                    if (pname == 0x91B1) ((java.nio.IntBuffer) args[2]).put(0, calls[1]++ == 0 ? 0 : 1);
                    else if (pname == GL.GL_LINK_STATUS) {
                        assertTrue(calls[1] >= 2); calls[2]++;
                        ((java.nio.IntBuffer) args[2]).put(0, GL.GL_TRUE);
                    }
                    break;
                case "glUseProgram": calls[3]++; break;
            }
            return primitive(method.getReturnType());
        });
        GLRenderer renderer = new GLRenderer(api, proxy(GLExt.class), null);
        Field extensions = GLRenderer.class.getDeclaredField("extensions");
        extensions.setAccessible(true);
        extensions.set(renderer, new java.util.HashSet<>(List.of("GL_KHR_parallel_shader_compile")));
        com.jme3.shader.Shader shader = new com.jme3.shader.Shader();
        shader.addSource(com.jme3.shader.Shader.ShaderType.Vertex, "test", "void main() {}", "", "GLSL100");
        assertTrue(renderer.preloadShader(shader));
        assertTrue(renderer.preloadShader(shader));
        assertFalse(renderer.isShaderReady(shader));
        assertTrue(renderer.isShaderReady(shader));
        assertTrue(renderer.isShaderReady(shader));
        assertArrayEquals(new int[]{1, 2, 1, 0}, calls);
    }
    @Test void legacyIsUnsupportedAndEs3UsesTheSameObjectSyncContract() throws Exception {
        Calls calls = new Calls(); GLRenderer legacy = calls.renderer(Caps.OpenGL20);
        assertFalse(legacy.supportsGpuCompletion()); assertEquals(GpuCompletion.State.UNSUPPORTED, legacy.insertGpuCompletion().poll());
        assertEquals(0, calls.creates);
        GLRenderer es = calls.renderer(Caps.OpenGLES30); GpuCompletion ticket = es.insertGpuCompletion();
        calls.result = GLExt.GL_ALREADY_SIGNALED; assertEquals(GpuCompletion.State.COMPLETE, ticket.poll()); ticket.close();
    }

    @Test void webGlChecksTheLinkInsteadOfSynchronizingEveryCompile() {
        List<String> queries = new ArrayList<>();
        GL api = (GL) Proxy.newProxyInstance(GL.class.getClassLoader(), new Class<?>[]{GL.class}, (p, method, args) -> {
            switch (method.getName()) {
                case "glCreateShader": return 7;
                case "glCreateProgram": return 11;
                case "glCompileShader": queries.add("compile"); break;
                case "glLinkProgram": queries.add("link"); break;
                case "glGetShader": fail("WebGL should not query individual compile status"); break;
                case "glGetProgram":
                    assertEquals(GL.GL_LINK_STATUS, args[1]);
                    queries.add("link status");
                    ((java.nio.IntBuffer) args[2]).put(0, GL.GL_TRUE);
                    break;
            }
            return primitive(method.getReturnType());
        });
        GLRenderer renderer = new GLRenderer(api, proxy(GLExt.class), null);
        renderer.getCaps().add(Caps.WebGL);
        com.jme3.shader.Shader shader = new com.jme3.shader.Shader();
        shader.addSource(com.jme3.shader.Shader.ShaderType.Vertex, "test", "void main() {}", "", "GLSL100");
        renderer.updateShaderData(shader);
        assertEquals(List.of("compile", "link", "link status"), queries);
        assertFalse(shader.isUpdateNeeded());
    }
    @Test void contextResetInvalidatesWithoutDeletingReusedNativeHandles() throws Exception {
        Calls calls = new Calls(); GLRenderer renderer = calls.renderer(Caps.OpenGL32); GpuCompletion old = renderer.insertGpuCompletion();
        Object oldContext = renderer.gpuCompletionContext();
        renderer.resetGLObjects(); assertNotSame(oldContext, renderer.gpuCompletionContext()); assertEquals(GpuCompletion.State.INVALIDATED, old.poll()); assertTrue(calls.deleted.isEmpty());
        calls.next = 11; GpuCompletion fresh = renderer.insertGpuCompletion(); old.close(); assertTrue(calls.deleted.isEmpty());
        fresh.close(); assertEquals(List.of(11L), calls.deleted);
        assertEquals(0, calls.polls, "Invalidated handles cannot query their replacement context");
    }
    @Test void deletionFailureRetainsBoundedOwnershipAndCleanupRetries() throws Exception {
        Calls calls = new Calls(); GLRenderer renderer = calls.renderer(Caps.OpenGL32); GpuCompletion first = renderer.insertGpuCompletion();
        calls.failDelete = true; assertThrows(IllegalStateException.class, first::close);
        for (int index = 1; index < 64; index++) renderer.insertGpuCompletion();
        assertEquals(GpuCompletion.State.FAILED, renderer.insertGpuCompletion().poll()); assertEquals(64, calls.creates);
        calls.failDelete = false; renderer.cleanup(); assertEquals(64, calls.deleted.size()); assertFalse(renderer.supportsGpuCompletion());
        assertEquals(GpuCompletion.State.CLOSED, first.poll());
    }
    @Test void failedWaitAndForeignThreadCannotManufactureCompletion() throws Exception {
        Calls calls = new Calls(); GLRenderer renderer = calls.renderer(Caps.OpenGL32); GpuCompletion ticket = renderer.insertGpuCompletion();
        AtomicReference<Throwable> refused = new AtomicReference<>();
        Thread foreign = new Thread(() -> { try { ticket.poll(); } catch (Throwable failure) { refused.set(failure); } });
        foreign.setDaemon(true); foreign.start(); foreign.join(1000); assertFalse(foreign.isAlive());
        assertInstanceOf(IllegalStateException.class, refused.get()); assertEquals(0, calls.polls);
        calls.result = GLExt.GL_WAIT_FAILED; assertEquals(GpuCompletion.State.FAILED, ticket.poll()); ticket.close();
        assertEquals(1, calls.polls); assertEquals(List.of(11L), calls.deleted);
    }
}
