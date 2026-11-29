package com.riftartillery.core

import org.junit.Test
import java.io.File
import kotlin.math.*

/**
 * Diagnostic: every weapon on flat ground, no wind, enemy at a fixed distance.
 * Tries the best ballistic aim (via the game's own trajectory preview), direct aim,
 * and passes the enemy as the click target. Reports the best damage dealt.
 */
class WeaponAccuracyProbe {
    private fun game(distance: Float): Game {
        val g = Game(againstBot = false); g.devices.clear(); g.terrain.solid.fill(false); g.terrain.armor.fill(0)
        for (y in 1000 until WORLD_H) g.terrain.solid.fill(true, y * WORLD_W, (y + 1) * WORLD_W)
        val xs = floatArrayOf(300f, 100f, 300f + distance, 2700f)
        g.fighters.forEach { it.x = xs[it.id]; it.y = 982f; it.grounded = true; it.vx = 0f; it.vy = 0f }
        Game::class.java.getDeclaredField("wind").apply { isAccessible = true }.setFloat(g, 0f)
        return g
    }

    private fun bestBallistic(g: Game, tx: Float, ty: Float): Pair<Float, Float> {
        var best = Float.MAX_VALUE; var ba = -45f; var bp = .65f
        for (a in -85..-5) for (p in 10..100 step 2) {
            g.angle = a.toFloat(); g.power = p / 100f
            val d = g.trajectory().minOfOrNull { hypot(it.first - tx, it.second - ty) } ?: continue
            if (d < best) { best = d; ba = a.toFloat(); bp = p / 100f }
        }
        return ba to bp
    }

    private fun trial(w: Weapon, distance: Float, angle: Float?, power: Float?): Float {
        val g = game(distance); val target = g.fighters[2]; val tx = target.x; val ty = target.y - 25
        g.select(w); g.active.ammo[w] = 9
        if (angle != null) g.angle = angle
        if (power != null) g.power = power
        val hp0 = target.hp
        var fired = 0
        repeat(4) { if (g.phase == Phase.AIM && g.fire(tx, ty)) fired++ }
        if (fired == 0) return Float.NaN
        repeat(60 * 12) { if (g.phase == Phase.AIM && g.turn == 1) g.fire(tx, ty); if (g.turn == 1) g.update() }
        return hp0 - target.hp
    }

    @Test fun report() {
        val out = StringBuilder()
        for (distance in listOf(400f, 900f)) {
            out.appendLine("=== distance $distance ===")
            for (w in Weapon.entries) {
                val g = game(distance); val t = g.fighters[2]
                g.select(w)
                val (ba, bp) = if (w.speed > 0f) bestBallistic(g, t.x, t.y - 25) else (-1f to 1f)
                val direct = atan2((t.y - 25) - (g.active.y - 5), t.x - g.active.x) * 180f / PI.toFloat()
                val results = listOf(
                    "ballistic" to trial(w, distance, ba, bp),
                    "direct" to trial(w, distance, direct, 1f),
                    "flat" to trial(w, distance, 0f, 1f)
                )
                val best = results.filter { !it.second.isNaN() }.maxByOrNull { it.second }
                out.appendLine("%-22s %-10s %-8s dmg=%6.1f  (%s)".format(w.name, w.kind, w.category,
                    best?.second ?: Float.NaN, results.joinToString { "${it.first}=${"%.0f".format(it.second)}" }))
            }
        }
        File("build/weapon-accuracy.txt").writeText(out.toString())
    }
}
