package com.starforge.chickeninvaders

import android.content.Context
import android.content.SharedPreferences
import java.util.UUID

data class ShipConfig(val id: String, val name: String, val description: String, val coinCost: Int, val gemCost: Int, val cardCost: Int, val color: Int, val skill: String)
data class DroneConfig(val id: String, val name: String, val description: String, val cost: Int, val color: Int)

object ShipCatalog {
    val ships = listOf(
        ShipConfig("striker", "Star Striker", "Twin wing • rapid cyan lasers", 0, 0, 0, 0xff58eaff.toInt(), "Plasma Shockwave"),
        ShipConfig("viper", "Crimson Viper", "Delta interceptor • spread fire", 2500, 0, 0, 0xffff526f.toInt(), "Fire-rate Overdrive"),
        ShipConfig("falcon", "Thunder Falcon", "Heavy gunship • chain lightning", 8000, 150, 0, 0xffffcb56.toInt(), "EMP Storm"),
        ShipConfig("dreadnought", "Galaxy Dreadnought", "Capital cruiser • plasma wave", 25000, 500, 20, 0xffb56cff.toInt(), "Orbital Hyper-Beam")
    )
    val drones = listOf(
        DroneConfig("turret", "Auto-Turret Drone", "Adds a side laser", 1200, 0xff58eaff.toInt()),
        DroneConfig("missile", "Missile Pod Drone", "Launches seeking missiles", 2200, 0xffffa850.toInt()),
        DroneConfig("shield", "Shield Generator Drone", "Improves protection", 3000, 0xff8b89ff.toInt())
    )
}

data class PlayerProfile(val name: String, var coins: Int, var gems: Int, var cards: Int,
    val ships: MutableSet<String>, val drones: MutableSet<String>, val ranks: MutableMap<String, Int>,
    val stars: MutableMap<Int, Int>, var activeShip: String, var reserveShip: String,
    val equippedDrones: MutableList<String>, var sound: Boolean, var music: Boolean, var bestScore: Int)

interface CloudSyncManager {
    fun linkAccount(onResult: (Boolean, String) -> Unit)
    fun upload(profile: PlayerProfile, onResult: (Boolean, String) -> Unit)
    fun download(onResult: (PlayerProfile?, String?) -> Unit)
}

/** No-op adapter; replace with Play Games or Firebase without coupling game code to a provider. */
class LocalCloudSyncManager : CloudSyncManager {
    override fun linkAccount(onResult: (Boolean, String) -> Unit) = onResult(false, "Cloud save is not configured yet")
    override fun upload(profile: PlayerProfile, onResult: (Boolean, String) -> Unit) = onResult(false, "Cloud save is not configured yet")
    override fun download(onResult: (PlayerProfile?, String?) -> Unit) = onResult(null, "Cloud save is not configured yet")
}

class GameStorage(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("starfighter_profile", Context.MODE_PRIVATE)
    fun load(): PlayerProfile {
        val ships = prefs.getString("ships", "striker")!!.split(',').filter { it.isNotBlank() }.toMutableSet().apply { add("striker") }
        val drones = prefs.getString("drones", "")!!.split(',').filter { it.isNotBlank() }.toMutableSet()
        val ranks = ShipCatalog.ships.associate { it.id to prefs.getInt("rank_${it.id}", 1) }.toMutableMap()
        val stars = (1..15).associateWith { prefs.getInt("stars_$it", 0) }.toMutableMap()
        val equipped = prefs.getString("equipped", "")!!.split(',').filter { it in drones }.take(2).toMutableList()
        val active = prefs.getString("active", "striker")!!
        val playerName = prefs.getString("name", null) ?: "Player_%04d".format((UUID.randomUUID().hashCode() and 0xffff) % 10000).also { prefs.edit().putString("name", it).apply() }
        return PlayerProfile(playerName,
            prefs.getInt("coins", 500), prefs.getInt("gems", 10), prefs.getInt("cards", 0), ships, drones, ranks, stars,
            active.takeIf { it in ships } ?: "striker", prefs.getString("reserve", "striker")!!.takeIf { it in ships } ?: "striker",
            equipped, prefs.getBoolean("sound", true), prefs.getBoolean("music", true), prefs.getInt("best", 0))
    }
    fun claimDailyReward(profile: PlayerProfile): Int {
        val today = System.currentTimeMillis() / 86_400_000L
        val last = prefs.getLong("daily_day", -1L)
        if (last == today) return 0
        val streak = if (last == today - 1) (prefs.getInt("daily_streak", 0) + 1).coerceAtMost(6) else 0
        val reward = 250 + streak * 100
        prefs.edit().putLong("daily_day", today).putInt("daily_streak", streak).apply()
        profile.coins += reward
        save(profile)
        return reward
    }
    fun save(p: PlayerProfile) {
        val edit = prefs.edit().putString("name", p.name).putInt("coins", p.coins).putInt("gems", p.gems).putInt("cards", p.cards)
            .putString("ships", p.ships.joinToString(",")).putString("drones", p.drones.joinToString(","))
            .putString("equipped", p.equippedDrones.take(2).joinToString(",")).putString("active", p.activeShip)
            .putString("reserve", p.reserveShip).putBoolean("sound", p.sound).putBoolean("music", p.music).putInt("best", p.bestScore)
        p.ranks.forEach { (id, rank) -> edit.putInt("rank_$id", rank) }
        p.stars.forEach { (stage, count) -> edit.putInt("stars_$stage", count) }
        edit.apply()
    }
}

class HangarManager(private val profile: PlayerProfile, private val save: () -> Unit) {
    fun buyOrEquip(ship: ShipConfig): String {
        if (ship.id in profile.ships) { profile.activeShip = ship.id; save(); return "${ship.name} equipped" }
        if (profile.cards < ship.cardCost) return "Need ${ship.cardCost} ship cards"
        if (ship.gemCost > 0) {
            if (profile.coins >= ship.coinCost) profile.coins -= ship.coinCost
            else if (profile.gems >= ship.gemCost) profile.gems -= ship.gemCost
            else return "Need ${ship.coinCost} coins or ${ship.gemCost} gems"
        } else {
            if (profile.coins < ship.coinCost) return "Need ${ship.coinCost} coins"
            profile.coins -= ship.coinCost
        }
        profile.cards -= ship.cardCost
        profile.ships.add(ship.id); profile.activeShip = ship.id; save(); return "${ship.name} acquired"
    }
    fun upgrade(ship: ShipConfig): String {
        val rank = profile.ranks[ship.id] ?: 1
        if (rank >= 5) return "Maximum rank reached"
        val cost = rank * 900
        if (profile.coins < cost || profile.cards < rank * 2) return "Upgrade needs $cost coins and ${rank * 2} cards"
        profile.coins -= cost; profile.cards -= rank * 2; profile.ranks[ship.id] = rank + 1; save(); return "${ship.name} upgraded to ${rank + 1}★"
    }
    fun buyDrone(drone: DroneConfig): String {
        if (drone.id in profile.drones) return toggleDrone(drone)
        if (profile.coins < drone.cost) return "Need ${drone.cost} coins"
        profile.coins -= drone.cost; profile.drones.add(drone.id)
        if (profile.equippedDrones.size < 2) profile.equippedDrones.add(drone.id)
        save(); return "${drone.name} acquired"
    }
    fun toggleDrone(drone: DroneConfig): String {
        if (drone.id !in profile.drones) return buyDrone(drone)
        if (drone.id in profile.equippedDrones) profile.equippedDrones.remove(drone.id)
        else { if (profile.equippedDrones.size == 2) profile.equippedDrones.removeAt(0); profile.equippedDrones.add(drone.id) }
        save(); return "Drone loadout updated"
    }
}
