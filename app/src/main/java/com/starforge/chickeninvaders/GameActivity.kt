package com.starforge.chickeninvaders

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

class GameActivity : Activity() {
    private lateinit var gameView: CluckdownView
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        gameView = CluckdownView(this)
        setContentView(gameView)
    }
    override fun onPause() {
        gameView.pauseRendering()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        gameView.resumeRendering()
    }

}

private data class PlayerShot(var x: Float, var y: Float, val vx: Float, val damage: Int, val kind: Int)
private data class Enemy(
    var x: Float, var y: Float, val type: Int, var hp: Int,
    val phase: Float, val speed: Float, var fireClock: Float = 0f
)
private data class EnemyShot(var x: Float, var y: Float, var vx: Float, var vy: Float, val heavy: Boolean)
private data class Pickup(var x: Float, var y: Float, val type: Int, var spin: Float = 0f)
private data class Particle(var x: Float, var y: Float, var vx: Float, var vy: Float, var life: Float, val color: Int, val size: Float)

private class CluckdownView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val vanguardBitmap = BitmapFactory.decodeResource(context.resources, R.drawable.vanguard)
    private val playerRect = RectF()
    private val random = Random(System.nanoTime())
    private val stars = Array(115) {
        floatArrayOf(random.nextFloat(), random.nextFloat(), 0.5f + random.nextFloat() * 1.8f,
            0.12f + random.nextFloat() * 0.5f)
    }
    private val playerShots = ArrayList<PlayerShot>()
    private val enemies = ArrayList<Enemy>()
    private val enemyShots = ArrayList<EnemyShot>()
    private val pickups = ArrayList<Pickup>()
    private val particles = ArrayList<Particle>()

    private var screenW = 1f
    private var screenH = 1f
    private var px = 0f
    private var py = 0f
    private var targetX = 0f
    private var targetY = 0f
    private var dragging = false
    private var lastFrame = 0L
    private var elapsed = 0f
    private var spawnClock = 0f
    private var waveInProgress = false
    private var fireClock = 0f
    private var score = 0
    private var best = 0
    private var lives = 3
    private var wave = 1
    private var weapon = 1 // Permanent weapon-power level for the current run
    private var shotMode = 1 // 1 = single, 3 = triple, 4 = quadruple; resets only when the run ends
    private var bombs = 2
    private var shieldTime = 0f
    private var rapidTime = 0f
    private var invulnerable = 0f
    private var boss: Enemy? = null
    private var bossMaxHp = 1
    private var bossesDefeated = 0 // Increases boss booster drop chance by 3% per boss in each run
    private var mode = 0 // 0 title, 1 playing, 2 game over
    private var waveBanner = 0f
    private var screenShake = 0f
    private var bombButton = RectF()
    private var touchBomb = false
    private var renderingEnabled = true

    init {
        isFocusable = true
        paint.isFilterBitmap = true
    }

    fun pauseRendering() {
        renderingEnabled = false
    }

    fun resumeRendering() {
        lastFrame = 0L
        renderingEnabled = true
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        screenW = w.toFloat()
        screenH = h.toFloat()
        px = screenW / 2f
        py = screenH * 0.82f
        targetX = px
        targetY = py
        bombButton.set(screenW - screenW * 0.19f, screenH * 0.82f,
            screenW - screenW * 0.045f, screenH * 0.91f)
    }

    override fun onDraw(canvas: Canvas) {
        if (!renderingEnabled) return
        super.onDraw(canvas)
        val now = System.nanoTime()
        val dt = if (lastFrame == 0L) 0f else ((now - lastFrame) / 1_000_000_000f).coerceIn(0f, 0.035f)
        lastFrame = now
        update(dt)
        canvas.save()
        if (screenShake > 0f) {
            canvas.translate((random.nextFloat() - .5f) * screenShake, (random.nextFloat() - .5f) * screenShake)
        }
        drawBackground(canvas)
        drawWorld(canvas)
        canvas.restore()
        drawHud(canvas)
        if (mode != 1) drawOverlay(canvas)
        if (waveBanner > 0f && mode == 1) {
            text(canvas, if (boss != null) "BOSS INCOMING" else "WAVE $wave",
                screenW / 2f, screenH * .28f, screenW * .065f, CYAN, Paint.Align.CENTER)
        }
        postInvalidateOnAnimation()
    }

    private fun update(dt: Float) {
        elapsed += dt
        stars.forEach {
            it[1] += dt * it[3]
            if (it[1] > 1f) { it[1] = 0f; it[0] = random.nextFloat() }
        }
        if (mode != 1) return
        waveBanner = (waveBanner - dt).coerceAtLeast(0f)
        screenShake = (screenShake - dt * 32f).coerceAtLeast(0f)
        shieldTime = (shieldTime - dt).coerceAtLeast(0f)
        rapidTime = (rapidTime - dt).coerceAtLeast(0f)
        invulnerable = (invulnerable - dt).coerceAtLeast(0f)

        if (dragging) {
            px += (targetX - px) * min(1f, dt * 15f)
            py += (targetY - py) * min(1f, dt * 15f)
        }
        px = px.coerceIn(screenW * .07f, screenW * .93f)
        py = py.coerceIn(screenH * .43f, screenH * .91f)

        fireClock -= dt
        val fireRate = if (rapidTime > 0f) .085f else .17f
        if (fireClock <= 0f) {
            fireClock = fireRate
            firePlayerWeapon()
        }

        if (boss == null && enemies.isEmpty() && !waveInProgress) {
            spawnClock -= dt
            if (spawnClock <= 0f) {
                if (wave % 5 == 0) spawnBoss() else spawnFormation()
                waveInProgress = true
            }
        }

        for (enemy in enemies) {
            enemy.y += enemy.speed * dt
            enemy.x += sin(elapsed * 1.5f + enemy.phase) * screenW * .12f * dt
            enemy.fireClock -= dt
            if (enemy.fireClock <= 0f && enemy.y > screenH * .08f) {
                enemy.fireClock = max(.65f, 1.8f - wave * .035f) + random.nextFloat() * .7f
                fireEnemy(enemy)
            }
        }
        boss?.let { b ->
            if (b.y < screenH * .17f) b.y += screenH * .12f * dt
            b.x = screenW / 2f + sin(elapsed * .7f) * screenW * .28f
            b.fireClock -= dt
            if (b.fireClock <= 0f) {
                b.fireClock = .72f
                fireBoss(b)
            }
        }

        for (shot in playerShots) {
            shot.x += shot.vx * dt
            shot.y -= screenH * 1.05f * dt
        }
        for (shot in enemyShots) {
            shot.x += shot.vx * dt
            shot.y += shot.vy * dt
        }
        for (drop in pickups) {
            drop.y += screenH * .13f * dt
            drop.spin += dt * 3f
        }
        for (particle in particles) {
            particle.x += particle.vx * dt
            particle.y += particle.vy * dt
            particle.vy += screenH * .12f * dt
            particle.life -= dt
        }

        collide()
        removeExpired()
        if (waveInProgress && enemies.isEmpty() && boss == null) {
            waveInProgress = false
            wave++
            waveBanner = 1.7f
            spawnClock = 1.25f
            if (wave % 3 == 0 && lives < 5) lives++
        }
    }

    private fun firePlayerWeapon() {
        val y = py - screenH * .055f
        val damage = weapon.coerceIn(1, 4)
        when (shotMode) {
            4 -> {
                // Four independent lanes; this remains active until the run ends.
                playerShots.add(PlayerShot(px - screenW * .036f, y, -screenW * .24f, damage, 0))
                playerShots.add(PlayerShot(px - screenW * .012f, y, -screenW * .08f, damage, 0))
                playerShots.add(PlayerShot(px + screenW * .012f, y, screenW * .08f, damage, 0))
                playerShots.add(PlayerShot(px + screenW * .036f, y, screenW * .24f, damage, 0))
            }
            3 -> {
                // Triple Shot remains active until the run ends.
                playerShots.add(PlayerShot(px, y, 0f, damage, 0))
                playerShots.add(PlayerShot(px - screenW * .025f, y + 5f, -screenW * .18f, damage, 0))
                playerShots.add(PlayerShot(px + screenW * .025f, y + 5f, screenW * .18f, damage, 0))
            }
            else -> playerShots.add(PlayerShot(px, y, 0f, damage, 0))
        }
    }

    private fun randomPickupType(): Int {
        // All six pickup types can drop from defeated ordinary enemies.
        val roll = random.nextFloat()
        return when {
            roll < .25f -> 0 // Weapon power
            roll < .43f -> 1 // Shield
            roll < .61f -> 2 // Rapid Fire
            roll < .78f -> 3 // Health
            roll < .92f -> 4 // Triple Shot
            else -> 5        // Quadruple Shot (rarest)
        }
    }

    private fun maybeDropPickup(x: Float, y: Float) {
        // Ordinary enemies have a fixed 45% booster drop chance.
        if (random.nextFloat() < .45f) {
            pickups.add(Pickup(x, y, randomPickupType()))
        }
    }

    private fun maybeDropBossPickup(x: Float, y: Float) {
        // First boss: 50%; each additional defeated boss adds 3 percentage points, capped at 100%.
        val dropChance = (0.50f + bossesDefeated * 0.03f).coerceAtMost(1f)
        if (random.nextFloat() < dropChance) {
            pickups.add(Pickup(x, y, randomPickupType()))
        }
        bossesDefeated++
    }

    private fun spawnFormation() {
        val count = min(7, 3 + wave / 2)
        val spacing = screenW * .115f
        val start = screenW / 2f - (count - 1) * spacing / 2f
        repeat(count) { i ->
            val type = when {
                wave >= 4 && random.nextFloat() < .22f -> 2
                wave >= 2 && random.nextFloat() < .35f -> 1
                else -> 0
            }
            val hp = when (type) { 2 -> 4 + wave / 3; 1 -> 2; else -> 1 }
            enemies.add(Enemy(start + i * spacing, screenH * (.12f + random.nextFloat() * .08f),
                type, hp, random.nextFloat() * 6.28f,
                screenH * (.055f + min(wave, 30) * .002f),
                .6f + random.nextFloat() * 1.5f))
        }
    }

    private fun spawnBoss() {
        val hp = 300 + ((wave / 5) - 1) * 150
        bossMaxHp = hp
        boss = Enemy(screenW / 2f, screenH * .20f, 3, hp, 0f, screenH * .1f, .5f)
        waveBanner = 2f
    }

    private fun fireEnemy(enemy: Enemy) {
        val dx = px - enemy.x
        val dy = py - enemy.y
        val length = max(1f, kotlin.math.sqrt(dx * dx + dy * dy))
        val speed = screenH * .25f
        enemyShots.add(EnemyShot(enemy.x, enemy.y, dx / length * speed * .45f, dy / length * speed, false))
    }

    private fun fireBoss(b: Enemy) {
        val speed = screenH * .27f
        for (offset in -2..2) {
            enemyShots.add(EnemyShot(b.x + offset * screenW * .035f, b.y + screenH * .04f,
                offset * screenW * .08f, speed, true))
        }
    }

    private fun collide() {
        for (i in playerShots.indices.reversed()) {
            val shot = playerShots[i]
            var hit = false
            val currentBoss = boss
            if (currentBoss != null && abs(shot.x - currentBoss.x) < screenW * .16f &&
                abs(shot.y - currentBoss.y) < screenH * .075f) {
                currentBoss.hp -= shot.damage
                hit = true
                if (currentBoss.hp <= 0) {
                    score += 5000 + wave * 300
                    burst(currentBoss.x, currentBoss.y, ORANGE, 70)
                    boss = null
                    bombs = min(5, bombs + 1)
                    maybeDropBossPickup(currentBoss.x, currentBoss.y)
                    screenShake = 18f
                }
            } else {
                for (j in enemies.indices.reversed()) {
                    val enemy = enemies[j]
                    val radius = if (enemy.type == 2) .055f else .04f
                    if (abs(shot.x - enemy.x) < screenW * radius &&
                        abs(shot.y - enemy.y) < screenH * .035f) {
                        enemy.hp -= shot.damage
                        hit = true
                        burst(enemy.x, enemy.y, CYAN, 3)
                        if (enemy.hp <= 0) {
                            score += (if (enemy.type == 2) 300 else if (enemy.type == 1) 180 else 100) * wave
                            burst(enemy.x, enemy.y, if (enemy.type == 2) PURPLE else ORANGE, 18)
                            maybeDropPickup(enemy.x, enemy.y)
                            enemies.removeAt(j)
                        }
                        break
                    }
                }
            }
            if (hit || shot.y < -20f || shot.x < -20f || shot.x > screenW + 20f) playerShots.removeAt(i)
        }

        for (i in enemyShots.indices.reversed()) {
            val shot = enemyShots[i]
            if (abs(shot.x - px) < screenW * .045f && abs(shot.y - py) < screenH * .035f) {
                enemyShots.removeAt(i)
                damagePlayer()
            }
        }
        for (i in enemies.indices.reversed()) {
            val e = enemies[i]
            if (abs(e.x - px) < screenW * .045f && abs(e.y - py) < screenH * .04f) {
                enemies.removeAt(i)
                burst(e.x, e.y, ORANGE, 16)
                damagePlayer()
            } else if (e.y > screenH * 1.08f) enemies.removeAt(i)
        }
        boss?.let {
            if (abs(it.x - px) < screenW * .13f && abs(it.y - py) < screenH * .08f) damagePlayer()
        }
        for (i in pickups.indices.reversed()) {
            val item = pickups[i]
            if (abs(item.x - px) < screenW * .065f && abs(item.y - py) < screenH * .06f) {
                applyPickup(item.type)
                burst(item.x, item.y, GREEN, 14)
                pickups.removeAt(i)
            } else if (item.y > screenH + 20f) pickups.removeAt(i)
        }
    }

    private fun applyPickup(type: Int) {
        when (type) {
            0 -> weapon = min(4, weapon + 1) // Permanent damage upgrade for this run
            1 -> shieldTime = 10f
            2 -> rapidTime = 10f
            3 -> lives = min(5, lives + 1) // Health pickup restores one life
            4 -> shotMode = max(shotMode, 3) // Triple Shot cannot downgrade Quadruple Shot
            5 -> shotMode = 4 // Quadruple Shot has priority over Triple Shot
        }
        score += 250
    }

    private fun damagePlayer() {
        if (shieldTime > 0f || invulnerable > 0f) return
        lives--
        invulnerable = 1.4f
        screenShake = 16f
        burst(px, py, RED, 24)
        if (lives <= 0) {
            best = max(best, score)
            mode = 2
        }
    }

    private fun useBomb() {
        if (mode != 1 || bombs <= 0) return
        bombs--
        enemyShots.clear()
        enemies.clear()
        boss?.let {
            it.hp -= 24
            burst(it.x, it.y, CYAN, 45)
            if (it.hp <= 0) {
                score += 5000
                maybeDropBossPickup(it.x, it.y)
                boss = null
            }
        }
        burst(px, py - screenH * .25f, CYAN, 55)
        screenShake = 22f
    }

    private fun removeExpired() {
        for (i in playerShots.indices.reversed()) if (playerShots[i].y < -30f) playerShots.removeAt(i)
        for (i in enemyShots.indices.reversed()) {
            val s = enemyShots[i]
            if (s.y > screenH + 30f || s.x < -30f || s.x > screenW + 30f) enemyShots.removeAt(i)
        }
        for (i in particles.indices.reversed()) if (particles[i].life <= 0f) particles.removeAt(i)
    }

    private fun burst(x: Float, y: Float, color: Int, amount: Int) {
        repeat(amount) {
            val angle = random.nextFloat() * 6.28318f
            val speed = screenH * (.035f + random.nextFloat() * .22f)
            particles.add(Particle(x, y, cos(angle) * speed, sin(angle) * speed,
                .25f + random.nextFloat() * .55f, color, 2f + random.nextFloat() * 5f))
        }
    }

    private fun drawBackground(c: Canvas) {
        paint.shader = LinearGradient(0f, 0f, screenW, screenH,
            intArrayOf(0xff05091b.toInt(), 0xff111b3c.toInt(), 0xff25143c.toInt()),
            null, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, screenW, screenH, paint)
        paint.shader = null
        stars.forEach {
            paint.color = Color.argb(100 + (it[2] * 50).toInt().coerceIn(0, 120), 180, 220, 255)
            c.drawCircle(it[0] * screenW, it[1] * screenH, it[2], paint)
        }
        paint.color = 0x183b70ff
        c.drawCircle(screenW * .82f, screenH * .3f, screenW * .22f, paint)
    }

    private fun drawWorld(c: Canvas) {
        enemies.forEach { drawEnemy(c, it) }
        boss?.let { drawBoss(c, it) }
        playerShots.forEach { shot ->
            paint.color = CYAN
            paint.setShadowLayer(14f, 0f, 0f, CYAN)
            c.drawRoundRect(shot.x - screenW * .006f, shot.y - screenH * .035f,
                shot.x + screenW * .006f, shot.y + screenH * .012f, 8f, 8f, paint)
            paint.clearShadowLayer()
        }
        enemyShots.forEach { shot ->
            paint.color = if (shot.heavy) ORANGE else RED
            paint.setShadowLayer(10f, 0f, 0f, paint.color)
            c.drawCircle(shot.x, shot.y, if (shot.heavy) screenW * .012f else screenW * .008f, paint)
            paint.clearShadowLayer()
        }
        pickups.forEach { item ->
            val color = when (item.type) {
                0 -> CYAN
                1 -> BLUE
                2 -> ORANGE
                3 -> GREEN
                4 -> PURPLE
                else -> 0xffffd45e.toInt()
            }
            paint.color = color
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 3f
            c.save()
            c.rotate(item.spin * 40f, item.x, item.y)
            c.drawRoundRect(item.x - screenW * .023f, item.y - screenW * .023f,
                item.x + screenW * .023f, item.y + screenW * .023f, 9f, 9f, paint)
            c.restore()
            paint.style = Paint.Style.FILL
            val pickupLabel = when (item.type) {
                0 -> "W"
                1 -> "S"
                2 -> "R"
                3 -> "+"
                4 -> "T"
                else -> "Q"
            }
            text(c, pickupLabel, item.x, item.y + screenW * .011f,
                screenW * .028f, color, Paint.Align.CENTER)
        }
        particles.forEach {
            paint.color = Color.argb((it.life.coerceIn(0f, 1f) * 255).toInt(),
                Color.red(it.color), Color.green(it.color), Color.blue(it.color))
            c.drawCircle(it.x, it.y, it.size * (0.4f + it.life), paint)
        }
        drawPlayer(c)
    }

    private fun drawEnemy(c: Canvas, e: Enemy) {
        val size = screenW * when (e.type) { 2 -> .05f; 1 -> .043f; else -> .035f }
        val color = when (e.type) { 2 -> PURPLE; 1 -> ORANGE; else -> 0xffff547c.toInt() }
        paint.color = color
        paint.setShadowLayer(12f, 0f, 0f, color)
        val body = Path().apply {
            moveTo(e.x, e.y + size)
            lineTo(e.x - size, e.y - size * .45f)
            lineTo(e.x - size * .45f, e.y - size * .25f)
            lineTo(e.x, e.y - size * .8f)
            lineTo(e.x + size * .45f, e.y - size * .25f)
            lineTo(e.x + size, e.y - size * .45f)
            close()
        }
        c.drawPath(body, paint)
        paint.clearShadowLayer()
        paint.color = Color.WHITE
        c.drawCircle(e.x - size * .25f, e.y - size * .12f, size * .09f, paint)
        c.drawCircle(e.x + size * .25f, e.y - size * .12f, size * .09f, paint)
        if (e.hp > 1) {
            paint.color = 0xff25314e.toInt()
            c.drawRoundRect(e.x - size, e.y - size * 1.3f, e.x + size, e.y - size * 1.12f, 5f, 5f, paint)
            paint.color = GREEN
            c.drawRoundRect(e.x - size, e.y - size * 1.3f,
                e.x - size + 2f * size * (e.hp.toFloat() / (if (e.type == 2) 5f else 2f)).coerceIn(0f, 1f),
                e.y - size * 1.12f, 5f, 5f, paint)
        }
    }

    private fun drawBoss(c: Canvas, b: Enemy) {
        val half = screenW * .17f
        val top = b.y - screenH * .055f
        val bottom = b.y + screenH * .055f
        paint.color = PURPLE
        paint.setShadowLayer(18f, 0f, 0f, PURPLE)
        val path = Path().apply {
            moveTo(b.x - half, b.y)
            lineTo(b.x - half * .72f, top)
            lineTo(b.x, top - screenH * .035f)
            lineTo(b.x + half * .72f, top)
            lineTo(b.x + half, b.y)
            lineTo(b.x + half * .62f, bottom)
            lineTo(b.x, bottom - screenH * .01f)
            lineTo(b.x - half * .62f, bottom)
            close()
        }
        c.drawPath(path, paint)
        paint.clearShadowLayer()
        paint.color = 0xffffd45e.toInt()
        c.drawCircle(b.x - half * .4f, b.y, screenW * .018f, paint)
        c.drawCircle(b.x + half * .4f, b.y, screenW * .018f, paint)
        val bar = screenW * .55f
        paint.color = 0xff252b4b.toInt()
        c.drawRoundRect(screenW / 2f - bar / 2f, screenH * .13f,
            screenW / 2f + bar / 2f, screenH * .145f, 8f, 8f, paint)
        text(c, "BOSS HP ${b.hp} / $bossMaxHp", screenW / 2f,
            screenH * .12f, screenW * .027f, Color.WHITE, Paint.Align.CENTER)
        paint.color = RED
        val ratio = (b.hp.toFloat() / bossMaxHp).coerceIn(0f, 1f)
        c.drawRoundRect(screenW / 2f - bar / 2f, screenH * .13f,
            screenW / 2f - bar / 2f + bar * ratio, screenH * .145f, 8f, 8f, paint)
    }

    private fun drawPlayer(c: Canvas) {
        val size = screenW * .055f

        playerRect.set(
            px - size * 1.15f,
            py - size * 1.15f,
            px + size * 1.15f,
            py + size * 1.15f
        )
        c.drawBitmap(vanguardBitmap, null, playerRect, paint)

        if (shieldTime > 0f) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 4f
            paint.color = BLUE
            c.drawCircle(px, py, size * 1.5f, paint)
            paint.style = Paint.Style.FILL
            paint.color = Color.WHITE
        }
    }

    private fun drawHud(c: Canvas) {
        val pad = screenW * .045f
        paint.color = 0xcc111b39.toInt()
        c.drawRoundRect(pad, screenH * .025f, screenW - pad, screenH * .105f, 22f, 22f, paint)
        text(c, "SCORE", pad + screenW * .025f, screenH * .055f, screenW * .025f, 0xffa9c5e9.toInt())
        text(c, "%07d".format(score), pad + screenW * .025f, screenH * .09f, screenW * .044f, Color.WHITE)
        text(c, "WAVE $wave", screenW / 2f, screenH * .066f, screenW * .034f, CYAN, Paint.Align.CENTER)
        text(c, "♥ ${"●".repeat(lives.coerceAtLeast(0))}", screenW - pad - screenW * .02f,
            screenH * .072f, screenW * .034f, RED, Paint.Align.RIGHT)
        text(c, "WEAPON $weapon  SHOT x$shotMode", pad + screenW * .025f, screenH * .135f,
            screenW * .026f, CYAN)
        text(c, "BOMBS $bombs", screenW - pad - screenW * .02f, screenH * .135f,
            screenW * .026f, ORANGE, Paint.Align.RIGHT)
        paint.color = 0x993b4a70.toInt()
        c.drawRoundRect(bombButton, 18f, 18f, paint)
        paint.color = ORANGE
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3f
        c.drawCircle(bombButton.centerX(), bombButton.centerY(), screenW * .033f, paint)
        paint.style = Paint.Style.FILL
        text(c, "B", bombButton.centerX(), bombButton.centerY() + screenW * .012f,
            screenW * .035f, Color.WHITE, Paint.Align.CENTER)
        if (rapidTime > 0f) text(c, "RAPID ${rapidTime.toInt()}s", screenW / 2f,
            screenH * .17f, screenW * .027f, ORANGE, Paint.Align.CENTER)
        if (shieldTime > 0f) text(c, "SHIELD ${shieldTime.toInt()}s", screenW / 2f,
            screenH * .205f, screenW * .027f, BLUE, Paint.Align.CENTER)
    }

    private fun drawOverlay(c: Canvas) {
        paint.color = 0xdd05091b.toInt()
        c.drawRect(0f, 0f, screenW, screenH, paint)
        if (mode == 0) {
            text(c, "GALACTIC", screenW / 2f, screenH * .32f, screenW * .105f, Color.WHITE, Paint.Align.CENTER)
            text(c, "CLUCKDOWN", screenW / 2f, screenH * .42f, screenW * .085f, ORANGE, Paint.Align.CENTER)
            text(c, "STARFIGHTER ASSAULT", screenW / 2f, screenH * .48f,
                screenW * .032f, CYAN, Paint.Align.CENTER)
            drawPlayerPreview(c, screenW / 2f, screenH * .62f)
            text(c, "DRAG TO MOVE  •  AUTO FIRE", screenW / 2f, screenH * .73f,
                screenW * .03f, 0xffd6e4ff.toInt(), Paint.Align.CENTER)
            text(c, "TAP ANYWHERE TO START", screenW / 2f, screenH * .84f,
                screenW * .038f, GREEN, Paint.Align.CENTER)
        } else {
            text(c, "MISSION FAILED", screenW / 2f, screenH * .36f,
                screenW * .075f, Color.WHITE, Paint.Align.CENTER)
            text(c, "SCORE  %07d".format(score), screenW / 2f, screenH * .46f,
                screenW * .045f, CYAN, Paint.Align.CENTER)
            text(c, "BEST   %07d".format(best), screenW / 2f, screenH * .52f,
                screenW * .034f, 0xffc4d0e9.toInt(), Paint.Align.CENTER)
            text(c, "TAP TO RETRY", screenW / 2f, screenH * .72f,
                screenW * .04f, GREEN, Paint.Align.CENTER)
        }
    }

    private fun drawPlayerPreview(c: Canvas, x: Float, y: Float) {
        val oldX = px; val oldY = py
        px = x; py = y
        drawPlayer(c)
        px = oldX; py = oldY
    }

    private fun text(c: Canvas, value: String, x: Float, y: Float, size: Float,
                     color: Int, align: Paint.Align = Paint.Align.LEFT) {
        paint.typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
        paint.textSize = size
        paint.textAlign = align
        paint.color = color
        paint.setShadowLayer(7f, 0f, 2f, 0xaa000000.toInt())
        c.drawText(value, x, y, paint)
        paint.clearShadowLayer()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (mode != 1) {
                    startGame()
                    return true
                }
                if (bombButton.contains(event.x, event.y)) {
                    touchBomb = true
                    useBomb()
                } else {
                    dragging = true
                    targetX = event.x
                    targetY = event.y
                }
                performClick()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (mode == 1 && dragging) {
                    targetX = event.getX(0)
                    targetY = event.getY(0)
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                touchBomb = false
                return true
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun startGame() {
        playerShots.clear()
        enemies.clear()
        enemyShots.clear()
        pickups.clear()
        particles.clear()
        boss = null
        bossesDefeated = 0
        score = 0
        lives = 3
        wave = 1
        weapon = 1
        bombs = 2
        shieldTime = 0f
        rapidTime = 0f
        shotMode = 1
        invulnerable = 0f
        spawnClock = .6f
        waveInProgress = false
        fireClock = 0f
        waveBanner = 1.5f
        px = screenW / 2f
        py = screenH * .82f
        targetX = px
        targetY = py
        dragging = false
        mode = 1
    }

    companion object {
        private const val CYAN = 0xff59eaff.toInt()
        private const val BLUE = 0xff628bff.toInt()
        private const val ORANGE = 0xffffb34f.toInt()
        private const val PURPLE = 0xffb56cff.toInt()
        private const val GREEN = 0xff62ffb0.toInt()
        private const val RED = 0xffff587c.toInt()
    }
}
