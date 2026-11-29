package com.riftartillery.core

import kotlin.math.*

/** Shared by Android (versionName) and the Windows bridge catalog. */
const val GAME_VERSION = "0.6.0"

/** Drag/pointer distance (world px) that maps to 100% power. */
const val AIM_FULL_LENGTH = 360f
/** Seconds of flight shown by the default trajectory preview; the aim sight shows the whole arc. */
const val PREVIEW_STEPS = 110
const val PREVIEW_STEPS_ASSIST = 420
/** Real-time hazard damage per fighter per turn, so nobody melts in a puddle for a whole minute. */
const val HAZARD_TURN_CAP = 30f
private const val SPRAY_GRAVITY = .55f
private const val HAZARD_TICK = .5f
private const val MAX_HAZARDS = 200

/**
 * Stream weapons: a real jet of droplets that flies with gravity and wind,
 * burns/poisons what it touches and leaves puddles where it lands.
 */
data class Spray(val speed: Float, val spread: Float, val drops: Int, val life: Float,
                 val effect: Effect, val puddle: Float, val carve: Float)

fun sprayOf(w: Weapon): Spray? = when (w) {
    Weapon.FLAME -> Spray(560f, .10f, 16, 1.1f, Effect.BURN, 26f, 4f)
    Weapon.HEAVY_FLAMER -> Spray(620f, .16f, 22, 1.2f, Effect.BURN, 32f, 5f)
    Weapon.FROST_THROWER -> Spray(580f, .10f, 16, 1.1f, Effect.FREEZE, 28f, 0f)
    Weapon.FIRE_LANCE -> Spray(820f, .03f, 14, 1.0f, Effect.BURN, 22f, 6f)
    Weapon.VENOM_SPRAYER -> Spray(540f, .12f, 18, 1.3f, Effect.POISON, 30f, 0f)
    Weapon.ACID_SPRAYER -> Spray(520f, .10f, 16, 1.2f, Effect.CORROSION, 26f, 12f)
    else -> null
}

/** True when power changes how far the weapon flies (projectiles and streams). */
fun weaponUsesPower(w: Weapon): Boolean = sprayOf(w) != null || w.speed > 0f && w.kind in setOf(Kind.IMPACT, Kind.BOUNCE)

/** Launch speed used by the real shot, the preview and the bot alike. */
internal fun launchSpeed(w: Weapon): Float = sprayOf(w)?.speed ?: w.speed
internal fun gravityScale(w: Weapon): Float = if (sprayOf(w) != null) SPRAY_GRAVITY else 1f

internal fun Game.fireSpray(p: Spray) {
    val f = active; val r = angle * PI.toFloat() / 180f
    val x = f.x + cos(r) * 23; val y = f.y - 5 + sin(r) * 23
    val base = p.speed * (.2f + .8f * power.coerceIn(0f, 1f))
    repeat(p.drops) { i ->
        val a = r + (roll() - .5f) * p.spread * 2
        val v = base * (.9f + roll() * .2f)
        // Negative age = droplet still "in the nozzle": released one by one as a stream.
        shots += Shot(x, y, cos(a) * v, sin(a) * v, weapon, f.id, p.life, true).also { it.age = -i * .035f }
    }
    burst(x, y, 8, 0)
}

/** Returns true when the droplet is spent. */
internal fun Game.updateSpray(s: Shot, p: Spray, dt: Float): Boolean {
    if (s.age < 0f) {
        fighters.getOrNull(s.owner)?.let { o -> val r = angle * PI.toFloat() / 180f
            if (o.id == active.id) { s.x = o.x + cos(r) * 23; s.y = o.y - 5 + sin(r) * 23 } }
        return false
    }
    s.fuse -= dt
    if (s.fuse <= 0f) return true
    s.vx += wind * 2.8f * dt; s.vy += arena.gravity * SPRAY_GRAVITY * dt
    val steps = max(1, ceil(hypot(s.vx, s.vy) * dt / 3).toInt())
    repeat(steps) {
        val nx = s.x + s.vx * dt / steps; val ny = s.y + s.vy * dt / steps
        val victim = fighters.firstOrNull { (it.alive || it.reviveIn > 0) && it.id != s.owner && hitsFighter(it, nx, ny) }
        if (victim != null) {
            hurt(victim, s.weapon.damage / p.drops, s.weapon.damageType, s.owner)
            applyWeaponEffect(s.weapon, victim)
            victim.vx += sign(s.vx) * 12f
            burst(nx, ny, 2, if (p.effect == Effect.BURN) 0 else 2)
            return true
        }
        if (terrain.at(nx, ny)) {
            addPuddle(nx, ny, p.effect, p.puddle, s.owner)
            if (p.carve > 0f) terrain.carve(nx, ny, p.carve)
            return true
        }
        if (ny > waterLevel || nx !in 0f..WORLD_W.toFloat()) return true
        s.x = nx; s.y = ny
    }
    return false
}

internal fun Game.addPuddle(x: Float, y: Float, effect: Effect, radius: Float, owner: Int) {
    val near = hazards.firstOrNull { it.effect == effect && hypot(it.x - x, it.y - y) < radius * .8f }
    if (near != null) { near.turns = max(near.turns, 2); return }
    if (hazards.size >= MAX_HAZARDS) return
    hazards += Hazard(x, y - 4, radius, effect, 2, owner)
}

/** Fire, poison and acid hurt while you stand in them, not only at the start of a turn. */
internal fun Game.tickHazards(dt: Float) {
    hazardClock += dt
    if (hazardClock < HAZARD_TICK) return
    hazardClock -= HAZARD_TICK
    for (f in fighters) {
        if (!f.alive) continue
        val touching = hazards.filter { hypot(it.x - f.x, it.y - f.y) < it.radius }
        for (effect in touching.map { it.effect }.distinct()) {
            val (amount, type) = when (effect) {
                Effect.BURN -> 6f to DamageType.FIRE
                Effect.POISON -> 4f to DamageType.POISON
                Effect.CORROSION -> 4f to DamageType.ACID
                Effect.FREEZE -> 0f to DamageType.EXPLOSION
                else -> continue
            }
            if (effect != Effect.FREEZE || f.race != Race.DEMON) f.effects[effect.ordinal] = max(f.effects[effect.ordinal], 1)
            val budget = hazardBudget.getOrElse(f.id) { 0f }
            val dealt = min(amount, budget)
            if (dealt <= 0f) continue
            hazardBudget[f.id] = budget - dealt
            hurt(f, dealt, type, touching.first { it.effect == effect }.owner)
        }
    }
}

/**
 * Creatures walk along the surface, climb small steps, hop over walls,
 * and blow up when they reach a fighter. Returns true when the creature should explode.
 */
internal fun Game.updateWalker(s: Shot, dt: Float): Boolean {
    val w = s.weapon
    val dir = if (s.vx >= 0f) 1f else -1f
    val reach = if (w == Weapon.MOLE) 60f else 24f
    val victim = fighters.firstOrNull { (it.alive || it.reviveIn > 0) && it.id != s.owner && abs(it.x - s.x) < 24 && s.y in it.y - 70..it.y + reach }
    if (victim != null) {
        if (w != Weapon.BOAR) return true
        if (s.attachedTo != victim.id) {
            hurt(victim, 25f, DamageType.MELEE, s.owner)
            victim.vx += dir * 260f; victim.vy = -220f; victim.grounded = false; s.attachedTo = victim.id
        }
    }
    if (s.fuse <= 0f) return true
    if (w == Weapon.SKUNK && (s.age * 5).toInt() != (max(0f, s.age - dt) * 5).toInt() && hazards.size < MAX_HAZARDS)
        hazards += Hazard(s.x, s.y, 50f, Effect.POISON, 4, s.owner)
    if (w == Weapon.MOLE) {
        // Probe beyond the tunnel it carves itself, otherwise its own hole looks like open air.
        val soilAhead = terrain.at(s.x + dir * 20, s.y); val soilBelow = terrain.at(s.x, s.y + 14)
        if (s.flying) {
            if (!soilAhead && !soilBelow) return true // dug through and popped out into the open
            terrain.carve(s.x + dir * 8, s.y - 4, 16f)
            s.x += dir * w.speed * dt; s.vy = 0f
            return false
        }
        if (terrain.at(s.x, s.y + 4)) { s.flying = true; s.vy = 0f; return false }
        s.vy += arena.gravity * dt; s.x += dir * w.speed * .6f * dt; s.y += s.vy * dt
        return false
    }
    s.vy += arena.gravity * 1.6f * dt
    val steps = max(1, ceil(max(w.speed * dt, abs(s.vy * dt)) / 2f).toInt())
    for (i in 0 until steps) {
        val ny = s.y + s.vy * dt / steps
        if (terrain.at(s.x, ny + 6)) s.vy = 0f else s.y = ny
        val nx = s.x + dir * w.speed * dt / steps
        if (!terrain.at(nx, s.y + 6)) { s.x = nx; continue }
        val climb = (1..10).firstOrNull { !terrain.at(nx, s.y + 6 - it) }
        if (climb != null) { s.x = nx; s.y -= climb; continue }
        if (w == Weapon.BOAR) terrain.carve(nx + dir * 10, s.y - 6, 22f)
        else if (terrain.at(s.x, s.y + 8)) {
            s.bounces++; s.vy = -330f
            if (s.bounces % 4 == 0) s.vx = -s.vx // stuck against a cliff: turn around
        }
        break
    }
    s.vx = (if (s.vx >= 0f) 1f else -1f) * w.speed
    return false
}

/**
 * Only things meant to be shot stop a bullet. Before, every med station, portal, jump pad
 * and crate on the line of fire silently ate the shot, so guns "missed" most of the time.
 */
private val shootable = setOf(DeviceKind.BARREL, DeviceKind.GENERATOR, DeviceKind.ACID_BARREL, DeviceKind.SHOCK_BARREL,
    DeviceKind.TURRET, DeviceKind.ARC_TURRET, DeviceKind.MINE, DeviceKind.SPIDER, DeviceKind.MAGNET,
    DeviceKind.AIRDROP_AMMO, DeviceKind.AIRDROP_MED, DeviceKind.AIRDROP_ARMOR, DeviceKind.AIRDROP_RARE)
internal fun Game.blocksBullets(d: Device, shooter: Fighter): Boolean {
    if (d.hp <= 0f || d.kind !in shootable) return false
    if (d.kind.airdrop && d.timer > 0f) return false // still being prepared, not on the map yet
    val owner = fighters.getOrNull(d.owner)
    return owner == null || owner.team != shooter.team
}

/** Hitscan guns: straight sight line from the chest to the first rock or fighter. */
internal fun Game.gunSight(): List<Pair<Float, Float>> {
    val r = angle * PI.toFloat() / 180f; val dx = cos(r); val dy = sin(r)
    val f = active
    return buildList {
        var d = 25f
        while (d < 1400f) {
            val x = f.x + dx * d; val y = f.y - 20 + dy * d
            if (x !in 0f..WORLD_W.toFloat() || y > waterLevel || terrain.at(x, y)) { add(x to y); break }
            if (fighters.any { it.alive && it.id != f.id && hitsFighter(it, x, y) }) { add(x to y); break }
            if ((d.toInt() / 3) % 6 == 0) add(x to y)
            d += 3f
        }
    }
}
internal val Weapon.isHitscanGun get() = kind == Kind.BEAM && sprayOf(this) == null && this !in setOf(Weapon.DIGGER, Weapon.SONIC, Weapon.REPULSOR)
