package com.smith.brawlaim

import android.graphics.Bitmap
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

// Port of PylaAI play.py engine + universal_smart_v5 playstyle logic.
object Play {

    data class Action(
        val mvx: Float = 0f,
        val mvy: Float = 0f,
        val fire: Boolean = false,
        val aimDx: Float = 0f,
        val aimDy: Float = 0f,
        val useSuper: Boolean = false,
        val useGadget: Boolean = false,
        val useHyper: Boolean = false,
        val archetype: String = ""
    )

    private const val JOYSTICK_RADIUS = 100f
    private const val PLAYER_HIT_RADIUS_1080 = 53f

    // persistent_data
    private var timeSinceHoldingAttack: Long? = null
    private var lastGadgetUse = 0L
    private var lastFire = 0L
    private var lastMoveChange = 0L
    private var lastMovement = ""
    private var lastSuperCheck = 0L
    private var lastGadgetCheck = 0L
    private var lastHyperCheck = 0L
    private var superReady = false
    private var gadgetReady = false
    private var hyperReady = false

    // unstuck
    private var unstuckToggled = false
    private var unstuckStarted = 0L
    private var unstuckFixedX = 0f
    private var unstuckFixedY = 0f
    private var unsuckLastKey: Int? = null
    private var unstuckSign = 1
    private var unstuckStep = 1
    private var lastDiffMoveTime = 0L

    private const val MIN_MOVE_DELAY_MS = 100L
    private const val UNSTUCK_DELAY_MS = 2400L
    private const val UNSTUCK_HOLD_MS = 1400L

    fun reset() {
        timeSinceHoldingAttack = null
        lastGadgetUse = 0L
        lastFire = 0L
        superReady = false; gadgetReady = false; hyperReady = false
    }

    fun tick(frame: Bitmap, now: Long): Action {
        val world = Config.world
        val w = frame.width.toFloat()
        val h = frame.height.toFloat()
        val scale = h / 1080f
        val pr = PLAYER_HIT_RADIUS_1080 * scale
        val player = world.player ?: EBox(w / 2f - pr, h / 2f - pr, w / 2f + pr, h / 2f + pr, 0.5f, 0)
        val px = player.cx
        val py = player.cy

        val info = Brawlers.get(Config.brawler)
        val safeRange = (info?.safeRange ?: 250f) * scale
        val attackRange = (info?.attackRange ?: 450f) * scale
        val superRange = (info?.superRange ?: 450f) * scale
        val superType = info?.superType ?: "damage"
        val ignoreWallsAttack = info?.ignoreWallsAttack ?: false
        val ignoreWallsSuper = info?.ignoreWallsSuper ?: true

        val walls = world.walls
        val archetype = detectArchetype(info, attackRange, safeRange)

        // ability readiness from pixels (every 100 ms)
        if (now - lastSuperCheck > 100) {
            lastSuperCheck = now
            superReady = countHsvCrop(frame, floatArrayOf(1460f, 830f, 1560f, 930f), 17f, 27f, 170f, 255f, 200f, 255f) > 1800f * scale * scale
            gadgetReady = countHsvCrop(frame, floatArrayOf(1580f, 930f, 1700f, 1050f), 57f, 62f, 219f, 255f, 165f, 255f) > 1300f * scale * scale
            hyperReady = countHsvCrop(frame, floatArrayOf(1350f, 940f, 1450f, 1050f), 137f, 179f, 158f, 255f, 159f, 255f) > 1800f * scale * scale
            Config.superReady = superReady
            Config.gadgetReady = gadgetReady
            Config.hyperReady = hyperReady
        }

        // targets = enemies + enemy spawnables
        val targets = world.enemies + world.enemySpawnables
        val closest = findClosestTarget(targets, px, py, walls, ignoreWallsAttack)

        // poison gas avoidance
        val gasMove = avoidPoisonGas(frame, player, scale, now)
        var mvx = 0f
        var mvy = 0f
        var fire = false
        var aimDx = 0f
        var aimDy = 0f
        var useSuper = false
        var useGadget = false
        var useHyper = false

        if (closest != null) {
            val (ex, ey, edist) = closest
            if (Config.modeAim()) {
                // super
                if (superReady && (edist <= superRange || superType == "spawnable" || superType == "other")) {
                    useSuper = true
                    if (hyperReady) { useHyper = true }
                    superReady = false
                }
                // attack
                if (edist <= attackRange && (ignoreWallsAttack || !wallsBlockLoS(px, py, ex, ey, walls))) {
                    if (gadgetReady && now - lastGadgetUse > 3000 && timeSinceHoldingAttack == null) {
                        useGadget = true; lastGadgetUse = now; gadgetReady = false
                    }
                    if (Config.autoFire && now - lastFire >= Config.fireIntervalMs) {
                        fire = true
                        lastFire = now
                        // prediction toward target
                        val dx = ex - px
                        val dy = ey - py
                        val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
                        val flight = dist / Config.bulletSpeed.coerceAtLeast(1f) + Config.latencyMs / 1000f
                        var vx = Config.enemyVx; var vy = Config.enemyVy
                        val vmag = hypot(vx.toDouble(), vy.toDouble()).toFloat()
                        if (vmag > 900f) { vx = vx / vmag * 900f; vy = vy / vmag * 900f }
                        val lead = flight.coerceIn(0f, 0.6f)
                        val tx = ex + vx * lead
                        val ty = ey + vy * lead
                        aimDx = tx - px
                        aimDy = ty - py
                        Config.aimInfo = "tgt=${tx.toInt()},${ty.toInt()} p=${px.toInt()},${py.toInt()} d=${edist.toInt()}"
                    }
                }
            }
        }

        if (gasMove != null) {
            mvx = gasMove.first; mvy = gasMove.second
        } else if (closest == null) {
            // no enemy: follow teammate if far, else forward
            val tm = world.teammates.minByOrNull { hypot((it.cx - px).toDouble(), (it.cy - py).toDouble()) }
            if (tm != null && hypot((tm.cx - px).toDouble(), (tm.cy - py).toDouble()) > 3 * 54f * scale) {
                val m = moveToward(px, py, tm.cx, tm.cy, walls, scale)
                mvx = m.first; mvy = m.second
            } else {
                val fwd = 0f to -JOYSTICK_RADIUS
                if (!isBlocked(px, py, fwd.first, fwd.second, walls, scale)) { mvx = 0f; mvy = -1f }
                else { val m = randomSafe(px, py, walls, scale, now); mvx = m.first; mvy = m.second }
            }
        } else {
            val (ex, ey, edist) = closest
            var cmd = when (archetype) {
                "ASSASSIN" -> if (edist > attackRange * 0.40f) moveToward(px, py, ex, ey, walls, scale) else strafe(px, py, ex, ey, walls, scale, now)
                "TANK" -> if (edist > attackRange * 0.25f) moveToward(px, py, ex, ey, walls, scale) else strafe(px, py, ex, ey, walls, scale, now)
                "SNIPER" -> {
                    val minSafe = attackRange * 0.35f
                    val idealFar = attackRange * 0.75f
                    when {
                        edist < minSafe -> moveAway(px, py, ex, ey, walls, scale)
                        edist <= idealFar -> strafe(px, py, ex, ey, walls, scale, now)
                        else -> moveToward(px, py, ex, ey, walls, scale)
                    }
                }
                "LOBS" -> {
                    val ideal = attackRange * 0.55f
                    when {
                        edist < attackRange * 0.45f -> moveAway(px, py, ex, ey, walls, scale)
                        edist > ideal -> moveToward(px, py, ex, ey, walls, scale)
                        else -> strafe(px, py, ex, ey, walls, scale, now)
                    }
                }
                else -> { // RANGED
                    val minSafe = max(safeRange * 0.50f, attackRange * 0.30f)
                    val idealFar = attackRange * 0.60f
                    when {
                        edist < minSafe -> moveAway(px, py, ex, ey, walls, scale)
                        edist <= idealFar -> strafe(px, py, ex, ey, walls, scale, now)
                        else -> moveToward(px, py, ex, ey, walls, scale)
                    }
                }
            }
            // dodge mode: if enemy is closing/close, prefer away
            if (Config.modeDodge() && edist < Config.dodgeDist * scale) {
                val closing = -(Config.enemyVx * (ex - px) + Config.enemyVy * (ey - py)) / max(edist, 1f)
                if (edist < Config.keepMinDist * scale || closing > 120f) {
                    val away = moveAway(px, py, ex, ey, walls, scale)
                    cmd = away
                }
            }
            if (isBlocked(px, py, cmd.first, cmd.second, walls, scale)) {
                cmd = if (edist < safeRange) {
                    firstUnblocked(
                        px, py, walls, scale,
                        listOf(
                            moveAway(px, py, ex, ey, walls, scale),
                            strafe(px, py, ex, ey, walls, scale, now),
                            randomSafe(px, py, walls, scale, now)
                        ), cmd
                    )
                } else {
                    firstUnblocked(
                        px, py, walls, scale,
                        listOf(
                            moveToward(px, py, ex, ey, walls, scale),
                            strafe(px, py, ex, ey, walls, scale, now),
                            randomSafe(px, py, walls, scale, now)
                        ), cmd
                    )
                }
            }
            mvx = cmd.first; mvy = cmd.second
        }

        // normalize movement
        val ml = hypot(mvx.toDouble(), mvy.toDouble()).toFloat()
        if (ml > 0.001f) { mvx /= ml; mvy /= ml } else { mvx = 0f; mvy = 0f }

        // unstuck: if movement unchanged too long, rotate direction
        val key = movementKey(mvx, mvy)
        if (key == null) {
            unstuckToggled = false; unsuckLastKey = null; unstuckSign = 1; unstuckStep = 1; lastDiffMoveTime = now
        } else {
            if (unstuckToggled) {
                if (now - unstuckStarted > UNSTUCK_HOLD_MS) {
                    unstuckToggled = false; unsuckLastKey = key; lastDiffMoveTime = now
                } else {
                    mvx = unstuckFixedX; mvy = unstuckFixedY
                }
            } else {
                if (unsuckLastKey != key) { unsuckLastKey = key; unstuckSign = 1; unstuckStep = 1; lastDiffMoveTime = now }
                if (now - lastDiffMoveTime > UNSTUCK_DELAY_MS) {
                    unstuckSign *= -1
                    val ang = unstuckSign * unstuckStep * (Math.PI / 4.0)
                    val rx = (mvx * cos(ang) - mvy * sin(ang)).toFloat()
                    val ry = (mvx * sin(ang) + mvy * cos(ang)).toFloat()
                    if (unstuckSign > 0) { unstuckStep++; if (unstuckStep > 4) unstuckStep = 1 }
                    unstuckFixedX = rx; unstuckFixedY = ry
                    unstuckToggled = true; unstuckStarted = now
                    mvx = rx; mvy = ry
                }
            }
        }

        // minimum movement delay (anti jitter)
        val mstr = "%.1f,%.1f".format(mvx, mvy)
        if (mstr != lastMovement && now - lastMoveChange < MIN_MOVE_DELAY_MS) {
            mvx = lastVx; mvy = lastVy
        } else if (mstr != lastMovement) {
            lastMovement = mstr; lastMoveChange = now; lastVx = mvx; lastVy = mvy
        }

        return Action(mvx, mvy, fire, aimDx, aimDy, useSuper, useGadget, useHyper, archetype)
    }

    private var lastVx = 0f
    private var lastVy = 0f

    private fun detectArchetype(info: Brawlers.Info?, attackRange: Float, safeRange: Float): String {
        val ar = info?.attackRange ?: 400f
        val sr = info?.safeRange ?: 200f
        val wallIgnore = info?.ignoreWallsAttack ?: false
        if (wallIgnore) return "LOBS"
        if (ar <= 256f) return "ASSASSIN"
        if (sr == 0f && ar <= 350f) return "TANK"
        if (ar >= 600f) return "SNIPER"
        return "RANGED"
    }

    private data class Target(val x: Float, val y: Float, val d: Float)

    private fun findClosestTarget(
        targets: List<EBox>, px: Float, py: Float, walls: List<EBox>, ignoreWalls: Boolean
    ): Target? {
        var bestHittable: Target? = null
        var bestUnhittable: Target? = null
        for (t in targets) {
            val ex = t.cx; val ey = t.cy
            val d = hypot((ex - px).toDouble(), (ey - py).toDouble()).toFloat()
            val hittable = ignoreWalls || !wallsBlockLoS(px, py, ex, ey, walls)
            if (hittable) {
                if (bestHittable == null || d < bestHittable.d) bestHittable = Target(ex, ey, d)
            } else if (bestUnhittable == null || d < bestUnhittable.d) {
                bestUnhittable = Target(ex, ey, d)
            }
        }
        return bestHittable ?: bestUnhittable
    }

    private fun wallsBlockLoS(x1: Float, y1: Float, x2: Float, y2: Float, walls: List<EBox>): Boolean {
        for (w in walls) {
            if (segIntersectsRect(x1, y1, x2, y2, w.x1, w.y1, w.x2, w.y2)) return true
        }
        return false
    }

    private fun segIntersectsRect(ax: Float, ay: Float, bx: Float, by: Float, rx1: Float, ry1: Float, rx2: Float, ry2: Float): Boolean {
        // Liang-Barsky
        var t0 = 0f; var t1 = 1f
        val dx = bx - ax; val dy = by - ay
        val p = floatArrayOf(-dx, dx, -dy, dy)
        val q = floatArrayOf(ax - rx1, rx2 - ax, ay - ry1, ry2 - ay)
        for (i in 0 until 4) {
            if (p[i] == 0f) {
                if (q[i] < 0f) return false
            } else {
                val r = q[i] / p[i]
                if (p[i] < 0f) { if (r > t1) return false; if (r > t0) t0 = r }
                else { if (r < t0) return false; if (r < t1) t1 = r }
            }
        }
        return t0 <= t1
    }

    private fun pointRectDistSq(px: Float, py: Float, rx1: Float, ry1: Float, rx2: Float, ry2: Float): Float {
        val dx = max(max(rx1 - px, 0f), px - rx2)
        val dy = max(max(ry1 - py, 0f), py - ry2)
        return dx * dx + dy * dy
    }

    // Pyla walls_block_swept_circle
    private fun isBlocked(px: Float, py: Float, mx: Float, my: Float, walls: List<EBox>, scale: Float): Boolean {
        if (walls.isEmpty()) return false
        val radius = ceil(PLAYER_HIT_RADIUS_1080 * scale)
        val ex = px + mx
        val ey = py + my
        val rSq = radius * radius
        val minX = min(px, ex); val maxX = max(px, ex)
        val minY = min(py, ey); val maxY = max(py, ey)
        for (w in walls) {
            val ex1 = w.x1 - radius; val ey1 = w.y1 - radius
            val ex2 = w.x2 + radius; val ey2 = w.y2 + radius
            if (maxX < ex1 || minX > ex2 || maxY < ey1 || minY > ey2) continue
            if (!segIntersectsRect(px, py, ex, ey, ex1, ey1, ex2, ey2)) continue
            val startD = pointRectDistSq(px, py, w.x1, w.y1, w.x2, w.y2)
            val endD = pointRectDistSq(ex, ey, w.x1, w.y1, w.x2, w.y2)
            if (startD <= rSq && endD > startD) continue
            return true
        }
        return false
    }

    private fun normalizeMove(dx: Float, dy: Float): Pair<Float, Float> {
        val len = hypot(dx.toDouble(), dy.toDouble()).toFloat()
        if (len <= 0.0001f) return 0f to 0f
        val sx = dx / len; val sy = dy / len
        return sx to sy
    }

    private fun firstUnblocked(
        px: Float, py: Float, walls: List<EBox>, scale: Float,
        moves: List<Pair<Float, Float>>, fallback: Pair<Float, Float>?
    ): Pair<Float, Float> {
        for (m in moves) {
            if (!isBlocked(px, py, m.first, m.second, walls, scale)) return m
        }
        if (fallback != null) return fallback
        return moves.firstOrNull() ?: (0f to 0f)
    }

    private fun moveToward(px: Float, py: Float, tx: Float, ty: Float, walls: List<EBox>, scale: Float): Pair<Float, Float> {
        val dx = tx - px; val dy = ty - py
        val full = normalizeMove(dx, dy)
        val xo = normalizeMove(dx, 0f)
        val yo = normalizeMove(0f, dy)
        return firstUnblocked(px, py, walls, scale, listOf(full, xo, yo), full)
    }

    private fun moveAway(px: Float, py: Float, tx: Float, ty: Float, walls: List<EBox>, scale: Float): Pair<Float, Float> {
        val dx = px - tx; val dy = py - ty
        val full = normalizeMove(dx, dy)
        val xo = normalizeMove(dx, 0f)
        val yo = normalizeMove(0f, dy)
        return firstUnblocked(px, py, walls, scale, listOf(full, xo, yo), full)
    }

    private fun strafe(px: Float, py: Float, tx: Float, ty: Float, walls: List<EBox>, scale: Float, now: Long): Pair<Float, Float> {
        val dx = tx - px; val dy = ty - py
        val side = if (((now / 1000) / 2) % 2 == 0L) 1f else -1f
        val sx = -dy * side; val sy = dx * side
        val full = normalizeMove(sx, sy)
        val rev = normalizeMove(-sx, -sy)
        return firstUnblocked(px, py, walls, scale, listOf(full, rev), full)
    }

    private fun randomSafe(px: Float, py: Float, walls: List<EBox>, scale: Float, now: Long): Pair<Float, Float> {
        val opts = listOf(
            0f to -1f, 0f to 1f, -1f to 0f, 1f to 0f,
            normalizeMove(1f, -1f), normalizeMove(-1f, -1f),
            normalizeMove(1f, 1f), normalizeMove(-1f, 1f)
        ).shuffled(java.util.Random(now))
        return firstUnblocked(px, py, walls, scale, opts, opts[0])
    }

    private fun movementKey(mx: Float, my: Float): Int? {
        if (mx == 0f && my == 0f) return null
        val ang = Math.toDegrees(atan2(my.toDouble(), mx.toDouble())).toInt()
        val oct = ((ang + 22) / 45)
        return oct
    }

    // -------- poison gas via RGB->HSV mask around player (Pyla constants) --------
    private fun avoidPoisonGas(frame: Bitmap, player: EBox, scale: Float, now: Long): Pair<Float, Float>? {
        val radius = PLAYER_HIT_RADIUS_1080 * scale
        val cx = player.cx
        val cy = player.cy - radius
        val px1 = (cx - radius).coerceAtLeast(0f); val py1 = (cy - radius).coerceAtLeast(0f)
        val px2 = (cx + radius).coerceAtMost(frame.width.toFloat())
        val py2 = (cy + radius).coerceAtMost(frame.height.toFloat())
        val pw = max(px2 - px1, 1f); val ph = max(py2 - py1, 1f)
        val minX = (px1 - pw * 1.5f).coerceAtLeast(0f).toInt()
        val maxX = (px2 + pw * 1.5f).coerceAtMost(frame.width.toFloat()).toInt()
        val minY = (py1 - ph * 1.5f).coerceAtLeast(0f).toInt()
        val maxY = (py2 + ph * 1.5f).coerceAtMost(frame.height.toFloat()).toInt()
        if (minX >= maxX || minY >= maxY) return null
        val roiW = maxX - minX; val roiH = maxY - minY
        val localPx = (cx - minX).coerceIn(0f, roiW.toFloat()).toInt()
        val localPy = (cy - minY).coerceIn(0f, roiH.toFloat()).toInt()
        var up = 0; var down = 0; var left = 0; var right = 0
        val step = 2
        var yy = 0
        while (yy < roiH) {
            var xx = 0
            while (xx < roiW) {
                val c = frame.getPixel(minX + xx, minY + yy)
                if (isPoison(c)) {
                    if (yy < localPy) up++; else down++
                    if (xx < localPx) left++; else right++
                }
                xx += step
            }
            yy += step
        }
        val thr = 7000 / (step * step)
        val upV = if (up > thr) up else 0
        val downV = if (down > thr) down else 0
        val leftV = if (left > thr) left else 0
        val rightV = if (right > thr) right else 0
        if (upV == 0 && downV == 0 && leftV == 0 && rightV == 0) return null
        var x = 0f; var y = 0f
        if (upV > 0 || downV > 0) y = if (upV > downV) JOYSTICK_RADIUS else -JOYSTICK_RADIUS
        if (leftV > 0 || rightV > 0) x = if (leftV > rightV) JOYSTICK_RADIUS else -JOYSTICK_RADIUS
        val move = normalizeMove(x, y)
        return move
    }

    private fun hsv(r: Int, g: Int, b: Int): Triple<Int, Int, Int> {
        val maxv = max(r, max(g, b))
        val minv = min(r, min(g, b))
        val v = maxv
        val s = if (maxv == 0) 0 else ((maxv - minv) * 255) / maxv
        var h = 0
        if (maxv != minv) {
            val d = (maxv - minv).toDouble()
            h = when (maxv) {
                r -> (((g - b) / d) * 60).toInt()
                g -> ((((b - r) / d) + 2) * 60).toInt()
                else -> ((((r - g) / d) + 4) * 60).toInt()
            }
            if (h < 0) h += 360
        }
        return Triple(h / 2, s, v)
    }

    private fun isPoison(c: Int): Boolean {
        val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
        val (h, s, v) = hsv(r, g, b)
        return h in 30..57 && s in 90..114 && v in 221..235
    }

    private fun countHsvCrop(
        frame: Bitmap, area: FloatArray,
        hLo: Float, hHi: Float, sLo: Float, sHi: Float, vLo: Float, vHi: Float
    ): Float {
        val sx = frame.width / 1920f
        val sy = frame.height / 1080f
        val x1 = (area[0] * sx).toInt().coerceIn(0, frame.width - 1)
        val y1 = (area[1] * sy).toInt().coerceIn(0, frame.height - 1)
        val x2 = (area[2] * sx).toInt().coerceIn(0, frame.width)
        val y2 = (area[3] * sy).toInt().coerceIn(0, frame.height)
        var cnt = 0
        var yy = y1
        while (yy < y2) {
            var xx = x1
            while (xx < x2) {
                val c = frame.getPixel(xx, yy)
                val (h, s, v) = hsv((c shr 16) and 0xFF, (c shr 8) and 0xFF, c and 0xFF)
                if (h >= hLo && h <= hHi && s >= sLo && s <= sHi && v >= vLo && v <= vHi) cnt++
                xx++
            }
            yy++
        }
        return cnt.toFloat()
    }
}
