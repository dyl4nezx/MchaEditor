package com.dylnezx.matcha.animator.engine.effects

import com.dylnezx.matcha.animator.data.model.EffectModel
import com.dylnezx.matcha.animator.engine.effects.visual.VisualEffect
import java.util.concurrent.ConcurrentHashMap

/**
 * Caches [VisualEffect] instances (and therefore their lazily-compiled [android.graphics.RuntimeShader]s)
 * per `(scope, layerId, effectId)` so per-frame rendering updates uniforms in place rather than
 * allocating and recompiling AGSL shaders every frame.
 */
object EffectInstanceCache {
    private data class CacheKey(val scope: String, val layerId: String, val effectId: String)
    private data class CachedEntry(val type: String, val effect: VisualEffect)

    private val map = ConcurrentHashMap<CacheKey, CachedEntry>()

    fun get(scope: String, layerId: String, model: EffectModel): VisualEffect? {
        val key = CacheKey(scope, layerId, model.id)
        val existing = map[key]
        if (existing != null && existing.type == model.type) {
            return existing.effect
        }
        val created = EffectRegistry.getVisualEffect(model.type) ?: return null
        map[key] = CachedEntry(model.type, created)
        return created
    }

    fun clearScope(scope: String) {
        map.keys.removeIf { it.scope == scope }
    }

    fun clearAll() {
        map.clear()
    }
}
