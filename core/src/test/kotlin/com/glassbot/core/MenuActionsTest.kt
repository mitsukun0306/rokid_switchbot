package com.glassbot.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MenuActionsTest {
    private fun t(name: String, kind: Target.Kind, src: Target.Source = Target.Source.PHYSICAL) =
        Target(name, name, kind, src, "")

    @Test fun lockMenuNeverOffersUnlock() {
        val items = MenuActions.actionsFor(t("玄関", Target.Kind.LOCK))
        assertTrue(items.none { it.action == Action.Unlock })
        assertEquals(listOf(Action.Lock, Action.Status), items.map { it.action })
    }

    @Test fun infraredLightHasNoBrightnessOrStatus() {
        val items = MenuActions.actionsFor(t("和室", Target.Kind.LIGHT, Target.Source.INFRARED))
        assertEquals(listOf(Action.On, Action.Off), items.map { it.action })
    }

    @Test fun scenesFirstAndUnusableDevicesHidden() {
        val sorted = MenuActions.sortForMenu(
            listOf(
                t("照明B", Target.Kind.LIGHT),
                t("おやすみ", Target.Kind.SCENE, Target.Source.SCENE),
                t("ハブ", Target.Kind.SENSOR, Target.Source.INFRARED),
                t("照明A", Target.Kind.LIGHT),
            )
        )
        assertEquals(listOf("おやすみ", "照明A", "照明B"), sorted.map { it.name })
    }
}
