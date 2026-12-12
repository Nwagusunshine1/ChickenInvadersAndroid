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
    private val storage = GameStorage(context)
    private val profile = storage.load()
    private val hangar = HangarManager(profile) { storage.save(profile) }
    private val cloudSync: CloudSyncManager = LocalCloudSyncManager()
    private var selectedShip = 0
    private var selectedStage = 1
    private var lobbyTab = 0
    private var toastMessage = ""
    private var toastUntil = 0L
    private var magnetTime = 0f
    private var collectedCoins = 0
    private var collectedCards = 0
    private var runStage = 1
    private var reserveUsed = false
    private data class CoinDrop(var x: Float, var y: Float, var vx: Float, var vy: Float, val value: Int, var gem: Boolean = false)
    private val coins = ArrayList<CoinDrop>()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var backgroundGradient: LinearGradient? = null
    private val vanguardBitmap = BitmapFactory.decodeResource(context.resources, R.drawable.vanguard)
    private val playerRect = RectF()
    private val enemyPath = Path()
    private val bossPath = Path()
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
    private var mode = 0 // 0 lobby, 1 playing, 2 game over, 3 map, 4 pause, 5 settings, 6 hangar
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
        backgroundGradient = LinearGradient(
            0f, 0f, screenW, screenH,
            intArrayOf(0xff05091b.toInt(), 0xff111b3c.toInt(), 0xff25143c.toInt()),
            null, Shader.TileMode.CLAMP
        )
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
        if (mode == 1) drawWorld(canvas)
        canvas.restore()
        if (mode == 1) drawHud(canvas)
        if (mode != 1) drawOverlay(canvas)
        if (waveBanner > 0f && mode == 1) {
            text(canvas, if (boss != null) "BOSS INCOMING" else "WAVE $wave",
                screenW / 2f, screenH * .28f, screenW * .065f, CYAN, Paint.Align.CENTER)
        }
        if (mode == 1 || System.currentTimeMillis() < toastUntil) postInvalidateOnAnimation()
    }

    private fun update(dt: Float) {
        if (mode != 1) return
        elapsed += dt
        stars.forEach {
            it[1] += dt * it[3]
            if (it[1] > 1f) { it[1] = 0f; it[0] = random.nextFloat() }
        }
        waveBanner = (waveBanner - dt).coerceAtLeast(0f)
        screenShake = (screenShake - dt * 32f).coerceAtLeast(0f)
        shieldTime = (shieldTime - dt).coerceAtLeast(0f)
        rapidTime = (rapidTime - dt).coerceAtLeast(0f)
        magnetTime = (magnetTime - dt).coerceAtLeast(0f)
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
        for (coin in coins) {
            coin.vy += screenH * .15f * dt; coin.x += coin.vx * dt; coin.y += coin.vy * dt
            coin.vx *= (1f - dt * 1.4f).coerceAtLeast(0f)
            val magnet = screenW * if (coin.gem) .13f else .12f
            val dx = px - coin.x; val dy = py - coin.y; val d = kotlin.math.sqrt(dx*dx + dy*dy)
            if (d < magnet || magnetTime > 0f) { val pull = screenH * (if (magnetTime > 0f) 1f else 1f - d / magnet) * dt * 3f; coin.x += dx / max(1f,d) * pull; coin.y += dy / max(1f,d) * pull }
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
            if (wave > 5) completeStage()
        }
    }

    private fun completeStage() {
        if (mode != 1) return
        val starsEarned = if (lives >= 3) 3 else if (lives == 2) 2 else 1
        profile.stars[runStage] = max(profile.stars[runStage] ?: 0, starsEarned)
        val reward = 400 + starsEarned * 200
        profile.coins += reward
        if (runStage % 5 == 0) { profile.cards += 3; collectedCards += 3 }
        profile.bestScore = max(profile.bestScore, score)
        storage.save(profile); mode = 7
    }

    private fun addPlayerShot(x: Float, y: Float, vx: Float, damage: Int, kind: Int) {
        if (playerShots.size < 70) {
            playerShots.add(PlayerShot(x, y, vx, damage, kind))
        }
    }

    private fun addEnemyShot(x: Float, y: Float, vx: Float, vy: Float, heavy: Boolean) {
        if (enemyShots.size < 100) {
            enemyShots.add(EnemyShot(x, y, vx, vy, heavy))
        }
    }

    private fun firePlayerWeapon() {
        if (playerShots.size >= 70) return
        val y = py - screenH * .055f
        val damage = weapon.coerceIn(1, 4)
        when (shotMode) {
            4 -> {
                // Four independent lanes; this remains active until the run ends.
                addPlayerShot(px - screenW * .036f, y, -screenW * .24f, damage, 0)
                addPlayerShot(px - screenW * .012f, y, -screenW * .08f, damage, 0)
                addPlayerShot(px + screenW * .012f, y, screenW * .08f, damage, 0)
                addPlayerShot(px + screenW * .036f, y, screenW * .24f, damage, 0)
            }
            3 -> {
                // Triple Shot remains active until the run ends.
                addPlayerShot(px, y, 0f, damage, 0)
                addPlayerShot(px - screenW * .025f, y + 5f, -screenW * .18f, damage, 0)
                addPlayerShot(px + screenW * .025f, y + 5f, screenW * .18f, damage, 0)
            }
            else -> addPlayerShot(px, y, 0f, damage, 0)
        }
        val rank = profile.ranks[profile.activeShip] ?: 1
        val extraCannons = (rank - 1).coerceIn(0, 4)
        for (lane in 0 until extraCannons) {
            val side = if (lane % 2 == 0) -1f else 1f
            val spread = (lane / 2 + 1) * screenW * .021f
            addPlayerShot(px + side * spread, y + screenH*.005f, side * screenW * .1f, damage, 0)
        }
        profile.equippedDrones.forEachIndexed { index, id ->
            val offset = if(index == 0) -1f else 1f
            val x = px + offset * screenW * .095f
            val vx = if(id == "missile") offset * screenW * .08f else 0f
            addPlayerShot(x, py - screenH*.045f, vx, 1, 0)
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
            roll < .94f -> 5 // Quadruple Shot
            else -> 6       // Coin magnet
        }
    }

    private fun dropCoins(x: Float, y: Float, amount: Int, gem: Boolean) {
        val count = if (gem) 1 else amount
        repeat(count.coerceAtMost((100 - coins.size).coerceAtLeast(0))) { val a = random.nextFloat() * 6.28f; val v = screenW * (.18f + random.nextFloat() * .42f); coins.add(CoinDrop(x, y, cos(a)*v, sin(a)*v-screenH*.12f, if (gem) 1 else if (amount == 5) 5 else 1, gem)) }
    }

    private fun maybeDropPickup(x: Float, y: Float) {
        // Ordinary enemies have a fixed 45% booster drop chance.
        if (random.nextFloat() < .45f && pickups.size < 20) {
            pickups.add(Pickup(x, y, randomPickupType()))
        }
    }

    private fun maybeDropBossPickup(x: Float, y: Float) {
        // First boss: 50%; each additional defeated boss adds 3 percentage points, capped at 100%.
        val dropChance = (0.50f + bossesDefeated * 0.03f).coerceAtMost(1f)
        if (random.nextFloat() < dropChance && pickups.size < 20) {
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
        addEnemyShot(enemy.x, enemy.y, dx / length * speed * .45f, dy / length * speed, false)
    }

    private fun fireBoss(b: Enemy) {
        val speed = screenH * .27f
        for (offset in -2..2) {
            addEnemyShot(b.x + offset * screenW * .035f, b.y + screenH * .04f,
                offset * screenW * .08f, speed, true)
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
                    dropCoins(currentBoss.x, currentBoss.y, 12, true)
                    if (random.nextFloat() < .65f) { profile.cards++; collectedCards++; storage.save(profile) }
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
                            dropCoins(enemy.x, enemy.y, if (random.nextFloat() < .3f) 5 else 1, random.nextFloat() < .025f)
                            if (random.nextFloat() < .015f) { profile.cards++; collectedCards++; storage.save(profile) }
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
        for (i in coins.indices.reversed()) {
            val coin = coins[i]
            if (abs(coin.x - px) < screenW * .06f && abs(coin.y - py) < screenH * .055f) {
                if (coin.gem) profile.gems += coin.value else { profile.coins += coin.value; collectedCoins += coin.value }
                storage.save(profile); coins.removeAt(i)
            } else if (coin.y > screenH + 20f) coins.removeAt(i)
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
            6 -> magnetTime = 8f
        }
        score += 250
    }

    private fun damagePlayer() {
        if (shieldTime > 0f || invulnerable > 0f) return
        lives--
        invulnerable = 1.4f
        screenShake = 16f
        burst(px, py, RED, 24)
        if (lives <= 0 && !reserveUsed && profile.reserveShip != profile.activeShip) {
            reserveUsed = true; profile.activeShip=profile.reserveShip; lives=1; invulnerable=2f
            enemies.clear(); enemyShots.clear(); burst(px,py,CYAN,60); storage.save(profile)
        } else if (lives <= 0) {
            best = max(best, score); profile.bestScore=max(profile.bestScore,score)
            storage.save(profile); mode = 2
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
        for (i in coins.indices.reversed()) if (coins[i].y > screenH + 30f) coins.removeAt(i)
    }

    private fun burst(x: Float, y: Float, color: Int, amount: Int) {
        val allowed = amount.coerceAtMost((180 - particles.size).coerceAtLeast(0))
        repeat(allowed) {
            val angle = random.nextFloat() * 6.28318f
            val speed = screenH * (.035f + random.nextFloat() * .22f)
            particles.add(Particle(x, y, cos(angle) * speed, sin(angle) * speed,
                .25f + random.nextFloat() * .55f, color, 2f + random.nextFloat() * 5f))
        }
    }

    private val menuHangarBitmap by lazy {
        BitmapFactory.decodeResource(context.resources, R.drawable.nebula_hangar)
    }

    private fun drawBackground(c: Canvas) {
        if (mode == 0) {
            val bitmap = menuHangarBitmap
            if (bitmap != null) {
                val viewRatio = screenW / screenH.coerceAtLeast(1f)
                val imageRatio = bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1)
                val src = if (imageRatio > viewRatio) {
                    val cropWidth = (bitmap.height * viewRatio).toInt().coerceIn(1, bitmap.width)
                    val left = (bitmap.width - cropWidth) / 2
                    android.graphics.Rect(left, 0, left + cropWidth, bitmap.height)
                } else {
                    val cropHeight = (bitmap.width / viewRatio).toInt().coerceIn(1, bitmap.height)
                    val top = (bitmap.height - cropHeight) / 2
                    android.graphics.Rect(0, top, bitmap.width, top + cropHeight)
                }
                paint.color = Color.WHITE
                paint.alpha = 255
                c.drawBitmap(bitmap, src, android.graphics.RectF(0f, 0f, screenW, screenH), paint)
                paint.color = 0x99030A18.toInt()
                c.drawRect(0f, 0f, screenW, screenH, paint)
                paint.color = 0x55205D9C
                c.drawRect(0f, 0f, screenW, screenH * .58f, paint)
            }
        } else {
            paint.shader = backgroundGradient
            c.drawRect(0f, 0f, screenW, screenH, paint)
            paint.shader = null
            stars.forEach {
                paint.color = Color.argb(100 + (it[2] * 50).toInt().coerceIn(0, 120), 180, 220, 255)
                c.drawCircle(it[0] * screenW, it[1] * screenH, it[2], paint)
            }
            paint.color = 0x183b70ff
            c.drawCircle(screenW * .82f, screenH * .3f, screenW * .22f, paint)
        }
    }

    private fun drawWorld(c: Canvas) {
        enemies.forEach { drawEnemy(c, it) }
        boss?.let { drawBoss(c, it) }
        playerShots.forEach { shot ->
            paint.color = CYAN
            c.drawRoundRect(shot.x - screenW * .006f, shot.y - screenH * .035f,
                shot.x + screenW * .006f, shot.y + screenH * .012f, 8f, 8f, paint)
            paint.clearShadowLayer()
        }
        enemyShots.forEach { shot ->
            paint.color = if (shot.heavy) ORANGE else RED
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
                5 -> 0xffffd45e.toInt()
                else -> 0xff69ffd8.toInt()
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
                5 -> "Q"
                else -> "M"
            }
            text(c, pickupLabel, item.x, item.y + screenW * .011f,
                screenW * .028f, color, Paint.Align.CENTER)
        }
        coins.forEach { coin ->
            paint.color = if (coin.gem) 0xff61fff0.toInt() else 0xffffd456.toInt()
            c.drawCircle(coin.x, coin.y, screenW * if (coin.gem) .012f else .009f, paint)
            paint.clearShadowLayer()
        }
        particles.forEach {
            paint.color = Color.argb((it.life.coerceIn(0f, 1f) * 255).toInt(),
                Color.red(it.color), Color.green(it.color), Color.blue(it.color))
            c.drawCircle(it.x, it.y, it.size * (0.4f + it.life), paint)
        }
        drawPlayer(c)
        profile.equippedDrones.take(2).forEachIndexed { i, id ->
            val dx=if(i==0) -screenW*.095f else screenW*.095f
            val drone=ShipCatalog.drones.first { it.id==id }
            paint.color=drone.color
            c.drawCircle(px+dx,py+screenH*.015f,screenW*.018f,paint); paint.clearShadowLayer()
        }
    }

    private fun drawEnemy(c: Canvas, e: Enemy) {
        val size = screenW * when (e.type) { 2 -> .05f; 1 -> .043f; else -> .035f }
        val color = when (e.type) { 2 -> PURPLE; 1 -> ORANGE; else -> 0xffff547c.toInt() }
        paint.color = color
        val body = enemyPath.apply {
            reset()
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
        val path = bossPath.apply {
            reset()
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
        paint.color = 0xff314d7d.toInt()
        c.drawRoundRect(pad, screenH * .026f, pad + screenW * .105f, screenH * .095f, 16f, 16f, paint)
        text(c, "Ⅱ", pad + screenW * .052f, screenH * .074f, screenW * .045f, Color.WHITE, Paint.Align.CENTER)
        text(c, "SCORE", pad + screenW * .12f, screenH * .055f, screenW * .025f, 0xffa9c5e9.toInt())
        text(c, "%07d".format(score), pad + screenW * .025f, screenH * .09f, screenW * .044f, Color.WHITE)
        text(c, "WAVE $wave", screenW / 2f, screenH * .066f, screenW * .034f, CYAN, Paint.Align.CENTER)
        text(c, "+${collectedCoins} COINS", screenW / 2f, screenH * .103f, screenW * .024f, 0xffffd45e.toInt(), Paint.Align.CENTER)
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


    private fun drawPremiumMenu(c: Canvas) {
        val w = screenW
        val h = screenH
        val center = w / 2f
        val gold = 0xffffd36b.toInt()
        val muted = 0xffb7cce8.toInt()

        fun panel(left: Float, top: Float, right: Float, bottom: Float,
                  fill: Int = 0xd9142946.toInt(), edge: Int = 0xff3978a8.toInt()) {
            val r = RectF(left, top, right, bottom)
            paint.style = Paint.Style.FILL
            paint.color = fill
            c.drawRoundRect(r, 15f, 15f, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2f
            paint.color = edge
            c.drawRoundRect(r, 15f, 15f, paint)
            paint.style = Paint.Style.FILL
        }

        // Pilot and currency header.
        panel(w*.025f, h*.025f, w*.975f, h*.105f, 0xe90a1930.toInt(), 0xff547da8.toInt())
        text(c, profile.name, w*.055f, h*.061f, w*.034f, Color.WHITE)
        text(c, "PILOT  •  BEST ${profile.bestScore}", w*.055f, h*.087f,
            w*.021f, muted)
        text(c, "◉ ${profile.coins}", w*.55f, h*.062f, w*.027f, gold)
        text(c, "◆ ${profile.gems}", w*.77f, h*.062f, w*.027f, CYAN)
        panel(w*.87f, h*.035f, w*.96f, h*.092f, 0xff172d49.toInt(), gold)
        text(c, "⚙", w*.915f, h*.077f, w*.052f, Color.WHITE, Paint.Align.CENTER)

        // Game identity.
        text(c, "NEBULA STRIKE", center, h*.155f, w*.075f, Color.WHITE, Paint.Align.CENTER)
        text(c, "S P A C E   D E F E N D E R", center, h*.187f,
            w*.025f, CYAN, Paint.Align.CENTER)

        // Featured warship.
        drawPlayerPreview(c, center, h*.355f)
        val ship = ShipCatalog.ships.first { it.id == profile.activeShip }
        text(c, ship.name.uppercase(), center, h*.455f, w*.043f,
            ship.color, Paint.Align.CENTER)
        text(c, ship.skill, center, h*.488f, w*.025f, muted, Paint.Align.CENTER)

        // Daily reward.
        panel(w*.27f, h*.505f, w*.73f, h*.55f, 0xd92b2630.toInt(), 0xffb88a3e.toInt())
        text(c, "✦  DAILY REWARD  +250 COINS  ✦", center, h*.535f,
            w*.024f, gold, Paint.Align.CENTER)

        // Main navigation cards.
        fun menuCard(x: Float, y: Float, heading: String, sub: String, color: Int) {
            panel(x-w*.215f, y-h*.036f, x+w*.215f, y+h*.036f,
                0xe9142947.toInt(), color)
            text(c, heading, x, y-h*.003f, w*.031f, Color.WHITE, Paint.Align.CENTER)
            text(c, sub, x, y+h*.021f, w*.019f, muted, Paint.Align.CENTER)
        }

        menuCard(w*.27f, h*.605f, "CAMPAIGN", "100 MISSIONS", CYAN)
        menuCard(w*.73f, h*.605f, "BOSS CHALLENGE", "18 EPIC BOSSES", gold)
        menuCard(w*.27f, h*.705f, "ENDLESS", "SURVIVE THE SWARM", 0xffa47cff.toInt())
        menuCard(w*.73f, h*.705f, "HANGAR", "SELECT WARSHIP", 0xff48d9b0.toInt())

        // Bottom navigation.
        panel(w*.025f, h*.835f, w*.975f, h*.965f,
            0xed081426.toInt(), 0xff315b83.toInt())

        val navX = listOf(.10f, .30f, .50f, .70f, .90f)
        val navIcon = listOf("⌘", "▣", "☷", "★", "♛")
        val navName = listOf("TECH", "STORE", "MISSIONS", "AWARDS", "RANK")
        for (i in navX.indices) {
            val x = w * navX[i]
            text(c, navIcon[i], x, h*.895f, w*.047f,
                if (i == 2) CYAN else gold, Paint.Align.CENTER)
            text(c, navName[i], x, h*.935f, w*.019f,
                Color.WHITE, Paint.Align.CENTER)
        }
        text(c, "VERSION  •  SPACE DEFENDER", center, h*.982f,
            w*.016f, muted, Paint.Align.CENTER)
    }

    private fun drawOverlay(c: Canvas) {
        paint.color = if (mode == 0) 0x18030A18 else 0xe9080b20.toInt()
        c.drawRect(0f, 0f, screenW, screenH, paint)
        val center = screenW / 2f
        fun label(value: String, y: Float, size: Float, color: Int = Color.WHITE) = text(c, value, center, y, size, color, Paint.Align.CENTER)
        fun button(value: String, y: Float, width: Float = .72f, color: Int = CYAN) {
            val rect = RectF(center-screenW*width/2, y-screenH*.033f, center+screenW*width/2, y+screenH*.022f)
            paint.color = 0xff182448.toInt(); paint.style = Paint.Style.FILL; c.drawRoundRect(rect, 20f,20f,paint)
            paint.color = color; paint.style = Paint.Style.STROKE; paint.strokeWidth = 2f; c.drawRoundRect(rect,20f,20f,paint); paint.style=Paint.Style.FILL
            text(c,value,center,y+screenH*.008f,screenW*.037f,Color.WHITE,Paint.Align.CENTER)
        }
        when (mode) {
            0 -> drawPremiumMenu(c)
            3 -> {
                label("GALAXY MAP",screenH*.12f,screenW*.07f)
                label("Select a stage • bosses every 5 missions",screenH*.17f,screenW*.029f,0xffa9c5e9.toInt())
                for (i in 0 until 15) {
                    val stage=i+1; val col=i%3; val row=i/3
                    val x=screenW*(.2f+col*.3f); val y=screenH*(.27f+row*.105f)
                    paint.color=if(stage<=max(1,selectedStage+1)) 0xff24365f.toInt() else 0xff141a32.toInt()
                    c.drawCircle(x,y,screenW*.075f,paint); paint.color=if(stage==selectedStage) CYAN else 0xff66759b.toInt(); paint.style=Paint.Style.STROKE; paint.strokeWidth=3f;c.drawCircle(x,y,screenW*.075f,paint);paint.style=Paint.Style.FILL
                    text(c,if(stage%5==0) "♛" else "$stage",x,y+screenW*.014f,screenW*.04f,if(stage%5==0) ORANGE else Color.WHITE,Paint.Align.CENTER)
                    text(c,"★".repeat(profile.stars[stage]?:0),x,y+screenW*.105f,screenW*.022f,0xffffd45e.toInt(),Paint.Align.CENTER)
                }
                label("STAGE $selectedStage  ${if(selectedStage%5==0) "BOSS MISSION" else "ALIEN SECTOR"}",screenH*.81f,screenW*.036f)
                button("BOOSTERS: OFF   •   LAUNCH",screenH*.89f,.82f,GREEN)
                text(c,"‹ BACK",screenW*.1f,screenH*.08f,screenW*.035f,Color.WHITE)
            }
            4 -> {
                label("PAUSED",screenH*.30f,screenW*.08f)
                button("RESUME",screenH*.43f,.65f,GREEN)
                button("RESTART LEVEL",screenH*.53f,.72f)
                button("SOUND ${if(profile.sound) "ON" else "OFF"}   •   MUSIC ${if(profile.music) "ON" else "OFF"}",screenH*.63f,.86f,ORANGE)
                button("QUIT TO LOBBY",screenH*.73f,.72f,RED)
            }
            5 -> {
                label("SETTINGS",screenH*.24f,screenW*.075f)
                button("SOUND ${if(profile.sound) "ON" else "OFF"}",screenH*.40f,.76f,ORANGE)
                button("MUSIC ${if(profile.music) "ON" else "OFF"}",screenH*.50f,.76f,ORANGE)
                button("LINK ACCOUNT / CLOUD SAVE",screenH*.62f,.86f,CYAN)
                button("BACK TO LOBBY",screenH*.75f,.72f,GREEN)
                label("Guest profile saves on this device",screenH*.84f,screenW*.028f,0xffa9c5e9.toInt())
            }
            6 -> {
                label("WARSHIP HANGAR",screenH*.10f,screenW*.065f)
                val ship=ShipCatalog.ships[selectedShip]
                drawPlayerPreview(c,center,screenH*.22f)
                label("${ship.name}  ${"★".repeat(profile.ranks[ship.id]?:1)}",screenH*.32f,screenW*.041f,ship.color)
                label(ship.description,screenH*.36f,screenW*.028f,0xffb8c8eb.toInt())
                label("Skill: ${ship.skill}",screenH*.40f,screenW*.028f,ship.color)
                button("‹     ${ship.name}     ›",screenH*.48f,.9f)
                val owned=ship.id in profile.ships
                button(if(owned) "EQUIP WARSHIP" else "BUY  ${ship.coinCost} COINS  /  ${ship.gemCost} GEMS",screenH*.57f,.9f,GREEN)
                button("UPGRADE RANK  •  ${profile.cards} CARDS",screenH*.66f,.9f,ORANGE)
                button("SET AS RESERVE WARSHIP",screenH*.71f,.86f,ship.color)
                label("COMBAT DRONES  (EQUIP UP TO 2)",screenH*.75f,screenW*.03f)
                ShipCatalog.drones.forEachIndexed { i,d ->
                    val y=screenH*(.80f+i*.047f)
                    text(c,"${d.name}  ${if(d.id in profile.equippedDrones) "✓" else if(d.id in profile.drones) "EQUIP" else "${d.cost} C"}",center,y,screenW*.026f,d.color,Paint.Align.CENTER)
                }
                text(c,"‹ BACK",screenW*.1f,screenH*.08f,screenW*.035f,Color.WHITE)
            }
            7 -> {
                label("SECTOR CLEARED",screenH*.32f,screenW*.075f,GREEN)
                label("${"★".repeat(profile.stars[runStage]?:1)}",screenH*.44f,screenW*.085f,0xffffd45e.toInt())
                label("SCORE $score   •   +${400 + (profile.stars[runStage]?:1)*200} COINS",screenH*.52f,screenW*.032f,CYAN)
                label("SHIP CARDS +${if(runStage%5==0) 3 else collectedCards}",screenH*.57f,screenW*.03f,ORANGE)
                button("NEXT LEVEL",screenH*.69f,.72f,GREEN)
                button("LOBBY",screenH*.79f,.58f)
            }
            2 -> {
                label("MISSION FAILED",screenH*.34f,screenW*.075f)
                label("SCORE  %07d".format(score),screenH*.44f,screenW*.045f,CYAN)
                label("BEST   %07d".format(profile.bestScore),screenH*.50f,screenW*.034f,0xffc4d0e9.toInt())
                button("REVIVE ONCE",screenH*.63f,.78f,ORANGE)
                button("RETRY LEVEL",screenH*.73f,.72f,GREEN)
                button("LOBBY",screenH*.83f,.58f)
            }
        }
        if (System.currentTimeMillis() < toastUntil) label(toastMessage,screenH*.93f,screenW*.03f,ORANGE)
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
                    handleMenuTap(event.x, event.y)
                    performClick()
                    return true
                }
                if (event.x >= screenW * .045f && event.x <= screenW * .15f && event.y >= screenH * .025f && event.y <= screenH * .095f) {
                    mode = 4
                } else if (bombButton.contains(event.x, event.y)) {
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

    private fun handleMenuTap(x: Float, y: Float) {
        fun message(value: String) { toastMessage=value; toastUntil=System.currentTimeMillis()+2200 }
        when(mode) {
            0 -> {
                when {
                    y < screenH*.12f && x > screenW*.85f -> mode = 5
                    y < screenH*.12f && x > screenW*.48f -> message("Currency store coming soon")
                    y in screenH*.49f..screenH*.56f && x in screenW*.27f..screenW*.73f -> {
                        val reward = storage.claimDailyReward(profile)
                        message(if (reward > 0) "Daily reward collected: +$reward coins"
                            else "Daily reward already collected today")
                    }
                    y in screenH*.56f..screenH*.66f && x < screenW*.5f -> mode = 3
                    y in screenH*.56f..screenH*.66f && x >= screenW*.5f ->
                        message("Boss Challenge is coming soon")
                    y in screenH*.66f..screenH*.78f && x < screenW*.5f ->
                        message("Endless mode is coming soon")
                    y in screenH*.66f..screenH*.78f && x >= screenW*.5f -> {
                        mode = 6
                        selectedShip = ShipCatalog.ships.indexOfFirst {
                            it.id == profile.activeShip
                        }.coerceAtLeast(0)
                    }
                    y > screenH*.84f -> {
                        val slot = (x / screenW * 5f).toInt().coerceIn(0, 4)
                        when (slot) {
                            2 -> mode = 3
                            0 -> message("Tech Lab is coming soon")
                            1 -> message("Store is coming soon")
                            3 -> message("Achievements are coming soon")
                            4 -> message("Leaderboard is coming soon")
                        }
                    }
                }
            }
            3 -> if(y < screenH*.2f && x < screenW*.25f) mode=0 else if(y > screenH*.84f) { runStage=selectedStage; mode=1; startGame() } else if(y > screenH*.2f && y < screenH*.78f) {
                val col=((x/screenW-.05f)/.3f).toInt().coerceIn(0,2)
                val row=((y/screenH-.22f)/.105f).toInt().coerceIn(0,4)
                selectedStage=(row*3+col+1).coerceIn(1,15)
            }
            4 -> when {
                y < screenH*.48f -> { mode=1; lastFrame=System.nanoTime() }
                y < screenH*.58f -> { mode=1; startGame() }
                y < screenH*.68f -> { profile.sound=!profile.sound; profile.music=!profile.music; storage.save(profile) }
                else -> { mode=0; storage.save(profile) }
            }
            5 -> when {
                y < screenH*.46f -> profile.sound=!profile.sound
                y < screenH*.56f -> profile.music=!profile.music
                y < screenH*.68f -> cloudSync.linkAccount { ok, msg -> message(msg) }
                else -> mode=0
            }.also { storage.save(profile) }
            6 -> {
                val ship=ShipCatalog.ships[selectedShip]
                when {
                    y < screenH*.12f -> mode=0
                    y in (screenH*.44f..screenH*.52f) -> selectedShip=(selectedShip+(if(x<screenW/2) ShipCatalog.ships.size-1 else 1))%ShipCatalog.ships.size
                    y in (screenH*.53f..screenH*.61f) -> message(hangar.buyOrEquip(ship))
                    y in (screenH*.62f..screenH*.69f) -> message(hangar.upgrade(ship))
                    y in (screenH*.69f..screenH*.75f) -> { if(ship.id in profile.ships && ship.id != profile.activeShip) { profile.reserveShip=ship.id; storage.save(profile); message("${ship.name} assigned as reserve") } else message("Choose an owned ship different from your active ship") }
                    y > screenH*.77f -> { val i=((y/screenH-.79f)/.047f).toInt().coerceIn(0,2); message(hangar.toggleDrone(ShipCatalog.drones[i])) }
                }
            }
            2 -> when {
                y < screenH*.68f -> { lives=1; invulnerable=3f; mode=1; message("Revived with temporary invulnerability") }
                y < screenH*.78f -> { mode=1; startGame() }
                else -> mode=0
            }
            7 -> if (y < screenH*.75f) { selectedStage=(runStage%15)+1; runStage=selectedStage; startGame() } else mode=0
        }
        invalidate()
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
        coins.clear()
        particles.clear()
        boss = null
        reserveUsed = false
        collectedCoins = 0; collectedCards = 0
        bossesDefeated = 0
        score = 0
        lives = 3
        wave = 1
        weapon = 1
        bombs = 2
        shieldTime = 0f
        rapidTime = 0f
        magnetTime = 0f
        screenShake = 0f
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
        lastFrame = System.nanoTime()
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
