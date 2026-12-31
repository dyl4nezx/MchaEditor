package com.dylnezx.matcha.animator.ui.editor.effects

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.dylnezx.matcha.animator.data.model.EffectModel
import java.util.UUID

/**
 * Global clipboard for copying and pasting effects stacks between layers.
 */
object EffectsClipboard {
    var copiedEffects: List<EffectModel>? by mutableStateOf(null)
        private set

    fun copy(effects: List<EffectModel>) {
        if (effects.isEmpty()) return
        copiedEffects = effects.map { it.copy() }
    }

    fun copySingle(effect: EffectModel) {
        copiedEffects = listOf(effect.copy())
    }

    fun hasEffects(): Boolean = !copiedEffects.isNullOrEmpty()

    fun paste(): List<EffectModel> {
        val current = copiedEffects ?: return emptyList()
        val baseTime = System.currentTimeMillis()
        return current.mapIndexed { index, effect ->
            effect.copy(
                id = "effect_${baseTime}_${index}_${UUID.randomUUID().toString().take(6)}"
            )
        }
    }

    fun clear() {
        copiedEffects = null
    }
}
