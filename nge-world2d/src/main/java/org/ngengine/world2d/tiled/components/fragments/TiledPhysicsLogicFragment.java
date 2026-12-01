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

package org.ngengine.world2d.tiled.components.fragments;

import org.ngengine.box2d4j.b2ContactBeginTouchEvent;
import org.ngengine.box2d4j.b2ContactEndTouchEvent;
import org.ngengine.box2d4j.b2BodyId;
import org.ngengine.components.ComponentManager;
import org.ngengine.components.fragments.Fragment;

import org.ngengine.world2d.tiled.core.TiledBase;
import org.ngengine.world2d.tiled.core.TiledEntity;
import org.ngengine.world2d.tiled.core.entity.TiledObjectEntity;
import jakarta.annotation.Nullable;

public interface TiledPhysicsLogicFragment extends Fragment{
    	/**
	 * Called when two fixtures begin to touch.
	 * @param contact
	 */
	default void beforeTiledPhysicsContact(
        ComponentManager mng,
        TiledBase entity,
        TiledBase collider,
        @Nullable TiledObjectEntity entityCollisionObject,
        @Nullable TiledObjectEntity colliderCollisionObject,
        b2ContactBeginTouchEvent contact
    ) {}
	
	/**
	 * Called when two fixtures cease to touch.
	 * @param contact
	 */
	default void afterTiledPhysicsContact(
        ComponentManager mng,
        TiledBase entity,
        TiledBase collider,
        @Nullable TiledObjectEntity entityCollisionObject,
        @Nullable TiledObjectEntity colliderCollisionObject,
        b2ContactEndTouchEvent contact
    ) {}

    /**
     * Called on the world update thread after the physics step, for both
     * simulated motion and explicit transforms. Multiple changes to a body
     * in the same step are reported with its final pose, in Box2D units/radians.
     * Components on either the entity or its map can receive this event.
     */
    default void onPhysicsTransformChange(
        ComponentManager manager, TiledEntity entity, b2BodyId body, float x, float y, float angle
    ) {}

    /**
     * Called in the same phase when fixtures are added, rebuilt, enabled,
     * disabled or removed. The body ID may already be invalid after removal.
     */
    default void onPhysicsFixturesChange(ComponentManager manager, TiledEntity entity, b2BodyId body) {}

}
