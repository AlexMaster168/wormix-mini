package com.riftartillery.core

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

/** Gameplay-feel regressions: does the weapon actually hit, does the rope swing, does aim mean what it shows. */
class FeelTest {
    private fun flat(distance: Float = 400f): Game {
        val g = Game(againstBot = false); g.devices.clear(); g.terrain.solid.fill(false); g.terrain.armor.fill(0)
        for (y in 1000 until WORLD_H) g.terrain.solid.fill(true, y * WORLD_W, (y + 1) * WORLD_W)
        val xs = floatArrayOf(300f, 100f, 300f + distance, 2700f)
        g.fighters.forEach { it.x = xs[it.id]; it.y = 982f; it.grounded = true; it.vx = 0f; it.vy = 0f }
        Game::class.java.getDeclaredField("wind").apply { isAccessible = true }.setFloat(g, 0f)
        return g
    }

    /** Aim the way a player would: sweep the preview until it lands closest to the enemy. */
    private fun aimByPreview(g: Game) {
        val t = g.fighters[2]; var best = Float.MAX_VALUE; var ba = -45f; var bp = .65f
        for (a in -85..-5) for (p in 10..100 step 2) {
            g.angle = a.toFloat(); g.power = p / 100f
            val d = g.trajectory().minOfOrNull { hypot(it.first - t.x, it.second - (t.y - 25)) } ?: continue
            if (d < best) { best = d; ba = a.toFloat(); bp = p / 100f }
        }
        g.angle = ba; g.power = bp
    }

    private fun damageDealt(w: Weapon, distance: Float, aim: (Game) -> Unit): Float {
        val g = flat(distance); val t = g.fighters[2]; g.select(w); g.active.ammo[w] = 9; aim(g)
        val before = t.hp
        assertTrue("$w fires", g.fire(t.x, t.y - 25))
        repeat(60 * 12) { if (g.turn == 1) g.update() }
        return before - t.hp
    }

    @Test fun previewGuidedShotsHit() {
        for (w in listOf(Weapon.ROCKET, Weapon.GRENADE, Weapon.HE_ROCKET, Weapon.STICKY, Weapon.TRIPLE_ROCKET)) {
            assertTrue("$w must hit at 500px when aimed by its own preview", damageDealt(w, 500f, ::aimByPreview) > 25f)
            // Long range needs the full arc: that is what the aim sight gadget is for.
            assertTrue("$w must hit at 900px with the aim sight", damageDealt(w, 900f) { it.active.aimAssist = true; aimByPreview(it) } > 25f)
        }
    }

    @Test fun streamWeaponsReachAndHurtAtMidRange() {
        for (w in listOf(Weapon.FLAME, Weapon.HEAVY_FLAMER, Weapon.FIRE_LANCE, Weapon.ACID_SPRAYER, Weapon.VENOM_SPRAYER, Weapon.FROST_THROWER))
            assertTrue("$w must hurt at 400px", damageDealt(w, 400f, ::aimByPreview) > 8f)
    }

    @Test fun streamSetsTargetsOnFireAndLeavesBurningGround() {
        val hit = flat(400f); hit.select(Weapon.FLAME); hit.angle = -20f; hit.power = .6f; hit.fire()
        repeat(120) { hit.update() }
        assertTrue("Target burns", hit.fighters[2].effects[Effect.BURN.ordinal] > 0)
        val ground = flat(1500f); ground.select(Weapon.FLAME); ground.angle = 25f; ground.power = .5f; ground.fire()
        repeat(120) { ground.update() }
        assertTrue("Ground burns", ground.hazards.any { it.effect == Effect.BURN })
    }

    @Test fun creaturesExplodeOnReachingTheEnemy() {
        for (w in listOf(Weapon.SHEEP, Weapon.SKUNK, Weapon.MOLE)) {
            val g = flat(500f); g.select(w); g.angle = 0f; val before = g.fighters[2].hp
            assertTrue(g.fire())
            var exploded = -1
            for (i in 0 until 60 * 9) { g.update(); if (g.shots.none { it.weapon == w } && exploded < 0) exploded = i }
            assertTrue("$w reaches the enemy before its fuse", exploded in 0 until (w.fuse * 60).toInt() - 10)
            assertTrue("$w hurts", g.fighters[2].hp < before)
        }
    }

    @Test fun boarRunsOnTheSurfaceInsteadOfTunnellingDown() {
        val g = flat(800f); g.select(Weapon.BOAR); g.angle = 0f; assertTrue(g.fire())
        repeat(90) { g.update() }
        val boar = g.shots.first { it.weapon == Weapon.BOAR }
        assertTrue("Boar stays near the surface (y=${boar.y})", boar.y < 1012f)
        assertTrue(boar.x > 600f)
    }

    @Test fun poisonWorksAgainstTheDefaultCyborgAndMutantSquad() {
        for (race in listOf(Race.CYBORG, Race.MUTANT)) {
            val g = flat(400f); val t = g.fighters[2]; t.race = race
            val before = t.hp
            g.hazards += Hazard(t.x, t.y, 60f, Effect.POISON, 3, 0)
            repeat(120) { g.update() }
            assertTrue("$race takes poison damage", t.hp < before)
        }
    }

    @Test fun standingInFireHurtsInRealTimeButIsCappedPerTurn() {
        val g = flat(400f); val t = g.fighters[2]; val before = t.hp
        g.hazards += Hazard(t.x, t.y, 60f, Effect.BURN, 3, 0)
        repeat(60) { g.update() }
        assertTrue("Burns within a second", t.hp < before)
        repeat(60 * 40) { if (g.turn == 1) g.update() }
        assertTrue("Capped per turn", before - t.hp <= HAZARD_TURN_CAP + .01f)
    }

    @Test fun aimVectorSetsAngleAndPowerTogether() {
        val g = flat(); g.select(Weapon.ROCKET)
        g.aimVector(100f, -100f); assertEquals(-45f, g.angle, .01f); assertEquals(hypot(100f, 100f) / AIM_FULL_LENGTH, g.power, .001f)
        g.aimVector(-1000f, 0f); assertEquals(180f, abs(g.angle), .01f); assertEquals(1f, g.power, 0f)
        g.select(Weapon.SNIPER); val p = g.power; g.aimVector(50f, 0f); assertEquals(p, g.power, 0f)
    }

    @Test fun previewShowsWhereTheShotLands() {
        val g = flat(900f); g.select(Weapon.ROCKET); g.angle = -45f; g.power = .7f
        val end = g.trajectory().last()
        g.fire(); var landing: Pair<Float, Float>? = null
        repeat(400) { if (g.shots.isNotEmpty()) landing = g.shots[0].x to g.shots[0].y; g.update() }
        val previewReachesGround = g.terrain.at(end.first, end.second) || end.second >= 990f
        if (previewReachesGround) assertTrue(hypot(end.first - landing!!.first, end.second - landing!!.second) < 12f)
    }

    @Test fun ropeSwingsWithoutWinchingAndJumpDetaches() {
        val g = flat(); g.active.x = 600f; g.active.y = 982f
        g.terrain.addGirder(600f, 500f, 0f, 240f); g.angle = -90f
        assertTrue(g.rope()); g.reel = -1f; repeat(60) { g.update() }; g.reel = 0f
        val length = g.anchor!!.length
        g.move = 1f; repeat(40) { g.update() }; g.move = 0f
        assertTrue("Swing moves sideways (x=${g.active.x})", g.active.x > 640f)
        assertEquals("Swinging does not reel", length, g.anchor!!.length, 0f)
        g.jump(); assertNull(g.anchor); assertTrue(g.active.vy < 0f)
    }

    @Test fun repulsorDoesNotPushThroughWalls() {
        val g = flat(200f); g.select(Weapon.REPULSOR); g.angle = 0f
        for (y in 800 until 1000) for (x in 380..400) g.terrain.solid[y * WORLD_W + x] = true
        g.fire(); assertEquals(0f, g.fighters[2].vx, 0f)
    }

    @Test fun botMissesSometimes() {
        var hits = 0; var shots = 0
        for (seed in 1..12) {
            val g = Game(againstBot = true, seed = seed); g.devices.clear()
            repeat(60 * 70) { if (g.turn <= 2) g.update() }
            shots++; if (g.fighters.filter { it.team == 0 }.any { it.hp < it.maxHp }) hits++
        }
        assertTrue("Bot should not be a perfect aimbot: $hits/$shots", hits < shots)
    }

    @Test fun freezeRootsTheVictimForTwoOfItsOwnTurnsButAllowsShooting() {
        val g = flat(400f); val victim = g.fighters[2]
        g.applyWeaponEffect(Weapon.CRYO, victim)
        g.skip() // attacker ends; victim's team moves
        assertEquals(victim.id, g.active.id)
        for (turn in 1..2) {
            assertTrue("Frozen on own turn $turn", g.frozen)
            val x = g.active.x; g.move = 1f; repeat(60) { g.update() }; g.move = 0f; g.jump(); repeat(30) { g.update() }
            assertEquals("Cannot walk or jump on turn $turn", x, g.active.x, 1f)
            assertFalse(g.rope())
            g.select(Weapon.SNIPER); assertTrue("Can still shoot", g.fire())
            repeat(60 * 8) { if (g.active.id == victim.id) g.update() }
            while (g.active.id != victim.id) g.skip()
        }
        assertFalse("Thawed on the third turn", g.frozen)
        val x = g.active.x; g.move = 1f; repeat(60) { g.update() }
        assertTrue(g.active.x > x + 50f)
    }

    @Test fun drillDigsStraightDownUnderground() {
        val g = flat(); g.select(Weapon.DIGGER); assertTrue(g.fire())
        repeat(30) { g.update() }
        val startY = g.active.y; val startX = g.active.x
        g.reel = 1f; repeat(120) { g.update() }; g.reel = 0f
        assertTrue("Dug down (y ${g.active.y} from $startY)", g.active.y > startY + 150f)
        assertEquals("Straight down", startX, g.active.x, 6f)
        assertFalse("Tunnel behind is open", g.terrain.at(startX, startY + 60f))
        g.move = 1f; repeat(60) { g.update() }
        assertTrue("Then sideways underground", g.active.x > startX + 60f && g.active.y > startY + 100f)
    }

    @Test fun gunsHitOnEveryRealMapWhenTheLineOfFireIsClear() {
        val guns = listOf(Weapon.SNIPER, Weapon.AK47, Weapon.LASER, Weapon.RAILGUN, Weapon.GAUSS, Weapon.HAND_CANNON, Weapon.HEAVY_SNIPER, Weapon.CROSSBOW)
        for (w in guns) {
            var tries = 0; var hits = 0
            for (arena in Arena.entries) for (gap in listOf(250f, 500f)) {
                val g = Game(arena, false, 7); val a = g.active; val t = g.fighters[2]; g.fighters[1].x = 60f
                t.x = a.x + gap; t.y = g.terrain.surface(t.x) - 18
                val sx = a.x; val sy = a.y - 20; val ex = t.x; val ey = t.y - 25; val d = hypot(ex - sx, ey - sy)
                if (g.terrain.ray(sx, sy, (ex - sx) / d, (ey - sy) / d, d - 20) != null) continue
                g.select(w); g.active.ammo[w] = 9; g.aimAt(ex, ey)
                val before = t.hp; g.fire(); tries++; if (t.hp < before) hits++
            }
            assertTrue("$w: $hits/$tries with a clear line", tries >= 8 && hits == tries)
        }
    }

    @Test fun gunSightStopsOnTheEnemy() {
        val g = flat(400f); g.select(Weapon.SNIPER); g.angle = 0f; g.fighters[2].y = g.active.y
        val end = g.trajectory().last()
        assertEquals(g.fighters[2].x, end.first, 20f)
    }

    @Test fun shurikenThrowsAFanOfEightBlades() {
        val g = flat(150f); g.select(Weapon.SHURIKEN); g.angle = 0f
        g.fighters[2].y = 982f; val before = g.fighters[2].hp
        assertTrue(g.fire()); assertEquals(8, g.beams.size)
        assertTrue("Point blank, most blades hit", before - g.fighters[2].hp > 30f)
    }
}
