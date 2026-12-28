package com.maxrave.simpmusic.extras

import com.maxrave.common.SponsorBlockType
import com.maxrave.domain.manager.DataStoreManager
import kotlinx.coroutines.flow.first

/**
 * Musica Pr: ajustes que ya no se muestran y por eso tienen un valor fijo. Se revisan en cada inicio,
 * porque un respaldo restaurado puede traer otro valor que el usuario no tendría cómo cambiar.
 */
object HiddenSettings {
    // Sin categorías elegidas SponsorBlock no salta nada. Intros y finales no van: pueden ser música.
    private val SKIPPED =
        listOf(
            SponsorBlockType.SPONSOR,
            SponsorBlockType.SELF_PROMOTION,
            SponsorBlockType.INTERACTION,
            SponsorBlockType.MUSIC_OFF_TOPIC,
        )

    suspend fun apply(store: DataStoreManager) {
        if (store.enableLiquidGlass.first() == DataStoreManager.TRUE) store.setEnableLiquidGlass(false)
        if (store.getSponsorBlockCategories().isEmpty()) {
            store.setSponsorBlockCategories(SKIPPED.mapTo(arrayListOf()) { it.value })
        }
        if (store.sponsorBlockEnabled.first() != DataStoreManager.TRUE) store.setSponsorBlockEnabled(true)
    }
}
