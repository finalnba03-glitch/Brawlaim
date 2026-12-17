package com.smith.brawlaim

import android.content.Context
import org.json.JSONObject

// brawlers_info.json from PylaAI (ranges are in 1920x1080 px).
object Brawlers {
    data class Info(
        val safeRange: Float,
        val attackRange: Float,
        val superRange: Float,
        val superType: String,
        val ignoreWallsAttack: Boolean,
        val ignoreWallsSuper: Boolean,
        val holdAttack: Float
    )

    private var map: Map<String, Info> = emptyMap()
    private var loaded = false

    fun ensure(ctx: Context) {
        if (loaded) return
        loaded = true
        try {
            val txt = ctx.assets.open("brawlers_info.json").bufferedReader().readText()
            val root = JSONObject(txt)
            val out = HashMap<String, Info>()
            val it = root.keys()
            while (it.hasNext()) {
                val name = it.next()
                val o = root.optJSONObject(name) ?: continue
                out[name.lowercase()] = Info(
                    safeRange = o.optDouble("safe_range", 250.0).toFloat(),
                    attackRange = o.optDouble("attack_range", 450.0).toFloat(),
                    superRange = o.optDouble("super_range", 450.0).toFloat(),
                    superType = o.optString("super_type", "damage"),
                    ignoreWallsAttack = o.optBoolean("ignore_walls_for_attacks", false),
                    ignoreWallsSuper = o.optBoolean("ignore_walls_for_supers", false),
                    holdAttack = o.optDouble("hold_attack", 0.0).toFloat()
                )
            }
            map = out
        } catch (_: Throwable) {
            map = emptyMap()
        }
    }

    fun get(name: String): Info? = map[name.lowercase()]
    val names: List<String> get() = map.keys.sorted()
    fun count(): Int = map.size
}
