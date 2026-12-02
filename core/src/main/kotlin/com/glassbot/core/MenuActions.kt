package com.glassbot.core

/** グラスのタッチパッドで選ぶメニュー項目。 */
data class MenuItem(val label: String, val action: Action)

object MenuActions {

    /** 機器の種類ごとに、グラスで選べる操作を返す（よく使う順）。 */
    fun actionsFor(t: Target): List<MenuItem> {
        val items = when (t.kind) {
            Target.Kind.SCENE -> listOf(MenuItem("実行", Action.Run))
            Target.Kind.LIGHT -> buildList {
                add(MenuItem("ON", Action.On))
                add(MenuItem("OFF", Action.Off))
                if (t.source == Target.Source.PHYSICAL) {
                    add(MenuItem("明るさ 100%", Action.Brightness(100)))
                    add(MenuItem("明るさ 50%", Action.Brightness(50)))
                    add(MenuItem("明るさ 10%", Action.Brightness(10)))
                }
            }
            Target.Kind.AIR_CONDITIONER -> listOf(
                MenuItem("冷房 26℃", Action.Climate(26, AcMode.COOL)),
                MenuItem("暖房 22℃", Action.Climate(22, AcMode.HEAT)),
                MenuItem("除湿", Action.Climate(null, AcMode.DRY)),
                MenuItem("OFF", Action.Off),
            )
            Target.Kind.CURTAIN -> listOf(MenuItem("開ける", Action.Open), MenuItem("閉める", Action.Close))
            // 解錠はメニューにも出さない（安全のため）
            Target.Kind.LOCK -> listOf(MenuItem("施錠", Action.Lock))
            Target.Kind.SENSOR -> emptyList()
            else -> listOf(MenuItem("ON", Action.On), MenuItem("OFF", Action.Off))
        }
        val status = if (t.source == Target.Source.PHYSICAL) listOf(MenuItem("状態を見る", Action.Status)) else emptyList()
        return items + status
    }

    /** グラスの一覧に出す順番（シーン → 照明 → エアコン → …）。操作できない機器は除く。 */
    fun sortForMenu(targets: List<Target>): List<Target> =
        targets.filter { actionsFor(it).isNotEmpty() }
            .sortedWith(compareBy<Target> { it.kind.ordinal.let { o -> if (it.kind == Target.Kind.SCENE) -1 else o } }.thenBy { it.name })
}
