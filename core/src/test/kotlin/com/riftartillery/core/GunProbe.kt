package com.riftartillery.core

import org.junit.Test
import java.io.File
import kotlin.math.*

/** Diagnostic: every hitscan gun on every real map, aimed exactly like a player clicking on the enemy. */
class GunProbe {
    @Test fun report() {
        val guns = Weapon.entries.filter { it.kind == Kind.BEAM && sprayOf(it) == null && it != Weapon.DIGGER }
        val out = StringBuilder(); val blockers = mutableMapOf<String, Int>()
        for (w in guns) {
            var total = 0f; var tries = 0; var zero = 0
            for (arena in Arena.entries) for (gap in listOf(250f, 500f)) {
                val g = Game(arena, false, 7)
                val a = g.active; val t = g.fighters[2]; g.fighters[1].x = 60f // keep the ally out of the line of fire
                t.x = (a.x + gap).coerceIn(30f, WORLD_W - 30f); t.y = g.terrain.surface(t.x) - 18
                Game::class.java.getDeclaredField("wind").apply { isAccessible = true }.setFloat(g, 0f)
                // Clear line of sight check: skip setups where rock really is in the way.
                val sx = a.x; val sy = a.y - 5; val ex = t.x; val ey = t.y - 25; val d = hypot(ex - sx, ey - sy)
                if (g.terrain.ray(sx, sy, (ex - sx) / d, (ey - sy) / d, d - 20) != null) continue
                g.select(w); g.active.ammo[w] = 9; g.aimAt(ex, ey)
                val before = t.hp; g.fire(ex, ey); if (w == Weapon.SHOTGUN) g.fire(ex, ey)
                g.devices.filter { it.hp > 0 && hypot(it.x - (sx + ex) / 2, it.y - (sy + ey) / 2) < d / 2 }.forEach { blockers[it.kind.name] = (blockers[it.kind.name] ?: 0) + 1 }
                val dealt = before - t.hp; total += dealt; tries++; if (dealt <= 0f) zero++
            }
            out.appendLine("%-16s avg=%5.1f  misses=%d/%d".format(w.name, total / max(1, tries), zero, tries))
        }
        out.appendLine("devices near line of fire: $blockers")
        File("build/gun-probe.txt").writeText(out.toString())
    }
}
