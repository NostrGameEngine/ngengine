package com.jme3.renderer;

/** Vertical clipping interval in GUI camera units, shared by drawing and pointer picking. */
public interface GuiClip {
    boolean isClipping();
    float clipBottom();
    float clipTop();
}
