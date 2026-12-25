/*
 * ModuleAutoMace —— 移植自 EHLiquidBounce26.2CN1.2.3 的 AutoMace
 *
 * 两种模式：
 *   HVH  —— 自动穿鞘翅、烟花爬升/俯冲，下降途中切回胸甲/重锤砸击；支持多目标连击
 *   GRIM（界面显示 Discarded Plan）—— 状态机版：起飞 → 爬升 → 俯冲 → 换胸甲砸击 → 恢复
 *
 * 原始的 ScheduleInventoryActionEvent 逻辑已适配为本项目的 inventoryPlan DSL。
 */
package net.ccbluex.liquidbounce.features.module.modules.combat

import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.EventManager
import net.ccbluex.liquidbounce.event.events.NotificationEvent
import net.ccbluex.liquidbounce.event.events.TargetChangeEvent
import net.ccbluex.liquidbounce.event.tickHandler
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.ccbluex.liquidbounce.features.module.ModuleCategories
import net.ccbluex.liquidbounce.integration.interop.protocol.rest.v1.game.PlayerData
import net.ccbluex.liquidbounce.utils.aiming.RotationManager
import net.ccbluex.liquidbounce.utils.aiming.RotationsValueGroup
import net.ccbluex.liquidbounce.utils.aiming.data.Rotation
import net.ccbluex.liquidbounce.utils.block.SwingMode
import net.ccbluex.liquidbounce.utils.client.notification
import net.ccbluex.liquidbounce.utils.combat.attackEntity
import net.ccbluex.liquidbounce.utils.combat.shouldBeAttacked
import net.ccbluex.liquidbounce.utils.entity.squaredBoxedDistanceTo
import net.ccbluex.liquidbounce.utils.inventory.ArmorItemSlot
import net.ccbluex.liquidbounce.utils.inventory.HotbarItemSlot
import net.ccbluex.liquidbounce.utils.inventory.InventoryAction
import net.ccbluex.liquidbounce.utils.inventory.PlayerInventoryConstraints
import net.ccbluex.liquidbounce.utils.inventory.Slots
import net.ccbluex.liquidbounce.utils.inventory.findClosestSlot
import net.ccbluex.liquidbounce.utils.inventory.inventoryPlan
import net.ccbluex.liquidbounce.utils.inventory.useHotbarSlotOrOffhand
import net.ccbluex.liquidbounce.utils.item.isChestArmor
import net.ccbluex.liquidbounce.utils.item.isGlider
import net.ccbluex.liquidbounce.utils.kotlin.Priority
import net.ccbluex.liquidbounce.utils.network.sendHeldItemChange
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.monster.Enemy
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Items
import net.minecraft.world.item.MaceItem
import kotlin.math.hypot
import kotlin.math.min

object ModuleAutoMace : ClientModule(
    "AutoMace",
    ModuleCategories.COMBAT,
    aliases = listOf("AutoMaceSlam", "MaceSlam", "MaceAura"),
) {

    // ============================== 设置 ==============================

    private val targetRange by float("TargetRange", 48f, 8f..128f, "m")
    private val hvhAttackRange by float("HVHAttackRange", 6f, 0f..8f, "m")
    private val hvhClimbHeight by float("HVHClimbHeight", 8f, 3f..25f, "m")
    private val grimClimbHeight by float("DiscardedPlanClimbHeight", 3f, 3f..25f, "m")
    private val cooldown by int("Cooldown", 2, 0..40, "ticks")
    private val rotate by boolean("Rotate", true)

    private val hvhRotations = tree(RotationsValueGroup(this, combatSpecific = true, name = "HVHRotations"))
    private val grimRotations = tree(RotationsValueGroup(this, combatSpecific = true, name = "DiscardedPlanRotations"))

    private val swingMode by enumChoice("SwingMode", SwingMode.DO_NOT_HIDE)
    private val mode by enumChoice("Mode", Mode.HVH)
    private val diveFirework by boolean("DiveFirework", true)
    private val multiAttack by boolean("MultiAttack", true)
    private val multiAttackTargets by int("MultiAttackTargets", 3, 1..8, "targets")
    private val autoElytra by boolean("AutoElytra", true)
    private val restoreChestplate by boolean("RestoreChestplate", true)
    private val autoFirework by boolean("AutoFirework", true)
    private val fireworkBoost by boolean("FireworkBoost", false)
    private val fireworkCooldown by int("FireworkCooldown", 12, 2..60, "ticks")
    private val autoSwitchMace by boolean("AutoSwitchMace", true)
    private val fastSwap by boolean("FastSwap", true)

    private val constraints = tree(PlayerInventoryConstraints())

    private val slotsToSearch = Slots.HotbarAndInventory
    private val fireworkSlots = Slots.OffhandWithHotbar

    // ============================== 状态 ==============================

    private var attackCooldown = 0
    private var fireworkTicks = 0
    private var swapCooldown = 0
    private var idleTicks = 0
    private var pendingElytra = false
    private var pendingChestplate = false
    private var pendingStrip = false
    private var strikeMode = false
    private var strikeTicks = 0
    private var climbing = false
    private var grimState = GrimState.IDLE
    private var grimTicks = 0
    private var lastGrimTarget: LivingEntity? = null
    private var lastTarget: LivingEntity? = null
    private var recovery = false
    private var recoveryStartY = 0.0
    private var takeoffCooldown = 0
    private var fireworkFlight = 0
    private var hudTarget: LivingEntity? = null
    private var hudRefresh = 0

    private val rotations
        get() = if (isHVH()) hvhRotations else grimRotations

    private val attackRange
        get() = if (isHVH()) hvhAttackRange else 3.0f

    private val climbHeight
        get() = if (isHVH()) hvhClimbHeight else grimClimbHeight

    private val minFall
        get() = if (isHVH()) 0.8f else 0.5f

    private fun isHVH() = mode == Mode.HVH
    private fun isGrim() = mode == Mode.GRIM
    private fun swapDelay() = 1

    // ============================== 生命周期 ==============================

    override fun onEnabled() {
        resetState()
        super.onEnabled()
    }

    override fun onDisabled() {
        resetState()
        super.onDisabled()
    }

    override suspend fun enabledEffect() {
        checkRequirementsOrDisable()
    }

    private fun hasMaceAvailable() = Slots.Hotbar.any { it.itemStack.item is MaceItem }

    private fun hasFireworkAvailable() = fireworkSlots.any { it.itemStack.item === Items.FIREWORK_ROCKET }

    private fun missingRequirement(): String? = when {
        !hasMaceAvailable() -> "重锤"
        !hasFireworkAvailable() -> "烟花"
        else -> null
    }

    private fun checkRequirementsOrDisable(): Boolean {
        if (!inGame) return true
        val missing = missingRequirement() ?: return true
        enabled = false
        notification("AutoMace", "缺少$missing，已关闭", NotificationEvent.Severity.ERROR)
        return false
    }

    private fun resetState() {
        attackCooldown = 0
        fireworkTicks = 0
        swapCooldown = 0
        idleTicks = 0
        pendingElytra = false
        pendingChestplate = false
        pendingStrip = false
        strikeMode = false
        strikeTicks = 0
        climbing = false
        grimState = GrimState.IDLE
        grimTicks = 0
        lastGrimTarget = null
        lastTarget = null
        recovery = false
        recoveryStartY = 0.0
        takeoffCooldown = 0
        fireworkFlight = 0
        hudTarget = null
        hudRefresh = 0
        EventManager.callEvent(TargetChangeEvent(null))
    }

    // ============================== 背包换装（HVH） ==============================

    /** FastSwap：把背包操作的各项延迟压到几乎为 0 */
    private fun applyFastConstraints() {
        if (!fastSwap) return
        for (value in constraints.inner) {
            when (value.name) {
                "StartDelay" -> value.setByString("0..0")
                "ClickDelay" -> value.setByString("0..1")
                "CloseDelay" -> value.setByString("0..0")
            }
        }
    }

    private val armorPlan = inventoryPlan(constraints) {
        if (isGrim() || swapCooldown > 0) return@inventoryPlan
        val chestStack = ArmorItemSlot.CHEST.itemStack
        when {
            pendingElytra && !chestStack.isGlider -> {
                val slot = slotsToSearch.findSlot { it.isGlider && !it.nextDamageWillBreak() }
                    ?: return@inventoryPlan
                applyFastConstraints()
                val actions = buildList {
                    add(InventoryAction.Click.performPickup(slot = slot))
                    add(InventoryAction.Click.performPickup(slot = ArmorItemSlot.CHEST))
                    if (!chestStack.isEmpty) {
                        add(InventoryAction.Click.performPickup(slot = slot))
                    }
                }
                perform(actions)
                pendingElytra = false
                swapCooldown = swapDelay()
            }

            pendingChestplate && chestStack.isGlider -> {
                val slot = slotsToSearch.findSlot { it.isChestArmor }
                    ?: return@inventoryPlan
                applyFastConstraints()
                val actions = buildList {
                    add(InventoryAction.Click.performPickup(slot = slot))
                    add(InventoryAction.Click.performPickup(slot = ArmorItemSlot.CHEST))
                    if (!chestStack.isEmpty) {
                        add(InventoryAction.Click.performPickup(slot = slot))
                    }
                }
                perform(actions)
                pendingChestplate = false
                swapCooldown = swapDelay()
            }

            pendingStrip && chestStack.isGlider -> {
                val emptySlot = Slots.Hotbar.findSlot { it.isEmpty } ?: return@inventoryPlan
                applyFastConstraints()
                perform(
                    InventoryAction.Click.performPickup(slot = ArmorItemSlot.CHEST),
                    InventoryAction.Click.performPickup(slot = emptySlot),
                )
                pendingStrip = false
                swapCooldown = swapDelay()
            }
        }
    }

    // ============================== GRIM 模式 ==============================

    private fun autoClimbPitch(): Float {
        return (-30.0f - (climbHeight - 3.0f) * 1.5f).coerceIn(-60f, -25f)
    }

    private fun handleGrimTick(target: LivingEntity?) {
        if (target == null) {
            if (!ArmorItemSlot.CHEST.itemStack.isGlider) {
                pendingElytra = true
                handleGrimArmorSwap()
            }
            grimState = GrimState.IDLE
            return
        }
        if (target !== lastGrimTarget) {
            lastGrimTarget = target
            grimState = GrimState.IDLE
            grimTicks = 0
        }
        grimTicks++
        if (!autoElytra) return

        when (grimState) {
            GrimState.IDLE -> {
                if (!ArmorItemSlot.CHEST.itemStack.isGlider) {
                    pendingElytra = true
                    handleGrimArmorSwap()
                    return
                }
                if (!player.isFallFlying) {
                    takeOff()
                    return
                }
                grimState = GrimState.CLIMB
                grimTicks = 0
            }

            GrimState.CLIMB -> {
                if (!ArmorItemSlot.CHEST.itemStack.isGlider) {
                    pendingElytra = true
                    handleGrimArmorSwap()
                    return
                }
                if (!player.isFallFlying) {
                    takeOff()
                    return
                }
                val yaw = rotationTo(target).yaw
                if (rotate) {
                    aim(Rotation(yaw, autoClimbPitch()), target)
                }
                if (player.y >= target.y + climbHeight) {
                    grimState = GrimState.DIVE
                    grimTicks = 0
                    return
                }
                if (!autoFirework || fireworkTicks != 0) return
                val firework = fireworkSlots.findSlot(Items.FIREWORK_ROCKET) ?: return
                useFirework(firework, 1, yaw, autoClimbPitch())
                fireworkTicks = fireworkCooldown
            }

            GrimState.DIVE -> {
                if (!player.isFallFlying) {
                    takeOff()
                    return
                }
                aimAt(target)
                if (target.boundingBox.distanceToSqr(player.eyePosition) > 9.0) return
                player.stopFallFlying()
                pendingChestplate = true
                grimState = GrimState.SWAP
                grimTicks = 0
            }

            GrimState.SWAP -> {
                if (grimTicks > 60) {
                    pendingElytra = true
                    pendingChestplate = false
                    grimState = GrimState.RECOVER
                    grimTicks = 0
                    return
                }
                if (ArmorItemSlot.CHEST.itemStack.isGlider) {
                    pendingChestplate = true
                    handleGrimArmorSwap()
                    if (grimTicks > 40) {
                        pendingElytra = true
                        grimState = GrimState.RECOVER
                        grimTicks = 0
                    }
                    return
                }
                pendingChestplate = false
                if (!ensureMace()) return
                aimAt(target)
                if (attackCooldown != 0 || !canAttackNow(target)) return
                attackEntity(target, swingMode, true)
                attackCooldown = cooldown
                pendingElytra = true
                grimState = GrimState.RECOVER
                grimTicks = 0
            }

            GrimState.RECOVER -> {
                if (player.onGround() && takeoffCooldown == 0) {
                    player.setJumping(true)
                    player.jumpFromGround()
                    player.setJumping(false)
                    takeoffCooldown = if (isGrim()) 2 else 6
                }
                pendingElytra = true
                handleGrimArmorSwap()
                if (ArmorItemSlot.CHEST.itemStack.isGlider) {
                    grimState = GrimState.CLIMB
                    grimTicks = 0
                }
            }
        }
    }

    /** GRIM 模式直接切快捷栏 + 用物品，瞬间换上鞘翅/胸甲 */
    private fun handleGrimArmorSwap(): Boolean {
        if (!(pendingElytra || pendingChestplate || pendingStrip)) return false
        if (swapCooldown > 0) return false
        val chestStack = ArmorItemSlot.CHEST.itemStack
        val slot = when {
            pendingElytra && !chestStack.isGlider ->
                Slots.Hotbar.findSlot { it.isGlider && !it.nextDamageWillBreak() }

            pendingChestplate && chestStack.isGlider ->
                Slots.Hotbar.findSlot { it.isChestArmor }

            else -> null
        } ?: return false

        val hotbarIndex = slot.hotbarIndex ?: return false
        if (player.isFallFlying) {
            player.stopFallFlying()
        }
        player.inventory.selectedSlot = hotbarIndex
        network.sendHeldItemChange((hotbarIndex))
        interaction.useItem(player, InteractionHand.MAIN_HAND)
        if (pendingElytra && ArmorItemSlot.CHEST.itemStack.isGlider) {
            pendingElytra = false
        }
        if (pendingChestplate && !ArmorItemSlot.CHEST.itemStack.isGlider) {
            pendingChestplate = false
        }
        swapCooldown = 1
        return true
    }

    // ============================== 通用动作 ==============================

    private fun useFirework(slot: HotbarItemSlot, ticksUntilReset: Int, yRot: Float, xRot: Float) {
        val hotbarIndex = slot.hotbarIndex
        if (!isGrim() || hotbarIndex == null) {
            useHotbarSlotOrOffhand(slot, ticksUntilReset, yRot, xRot)
            return
        }
        if (player.inventory.selectedSlot != hotbarIndex) {
            player.inventory.selectedSlot = hotbarIndex
            network.sendHeldItemChange(hotbarIndex)
        }
        interaction.useItem(player, InteractionHand.MAIN_HAND)
    }

    private fun prepareElytra(): Boolean {
        if (ArmorItemSlot.CHEST.itemStack.isGlider) {
            pendingElytra = false
            return true
        }
        val hasElytra = slotsToSearch.any {
            it.itemStack.isGlider && !it.itemStack.nextDamageWillBreak()
        }
        if (!hasElytra) {
            pendingElytra = false
            return true
        }
        pendingElytra = true
        return false
    }

    private fun takeOff(force: Boolean = false) {
        if (takeoffCooldown > 0) return
        if (player.onGround()) {
            player.setJumping(true)
            player.jumpFromGround()
            player.setJumping(false)
            takeoffCooldown = if (isGrim()) 2 else 6
            return
        }
        if (player.isInWater || player.isInLava) return
        val maxRise = if (isGrim()) 0.12 else -0.02
        if (!force && player.deltaMovement.y > maxRise) return
        player.startFallFlying()
        network.send(
            ServerboundPlayerCommandPacket(player, ServerboundPlayerCommandPacket.Action.START_FALL_FLYING)
        )
        takeoffCooldown = if (isGrim()) 2 else 6
    }

    private fun handleRecovery(target: LivingEntity?): Boolean {
        if (!autoElytra) {
            recovery = false
            return false
        }
        if (!prepareElytra()) return true
        if (!player.isFallFlying) {
            takeOff(true)
            return true
        }
        val recoveryBaseY = target?.y ?: recoveryStartY
        if (player.y < recoveryBaseY + climbHeight) {
            val yaw = if (target != null) {
                Rotation.lookingAt(
                    target.position().add(0.0, target.bbHeight / 2.0, 0.0),
                    player.eyePosition
                ).yaw
            } else {
                player.yRot
            }
            val climbRotation = Rotation(yaw, autoClimbPitch())
            if (rotate && target != null) {
                aim(climbRotation, target)
            }
            if (autoFirework && fireworkTicks == 0) {
                val firework = fireworkSlots.findSlot(Items.FIREWORK_ROCKET)
                if (firework != null) {
                    useFirework(firework, 1, climbRotation.yaw, climbRotation.pitch)
                    fireworkTicks = fireworkCooldown
                }
            }
            return true
        }
        recovery = false
        climbing = false
        return false
    }

    private fun updateTargetHud(target: LivingEntity?) {
        if (hudRefresh > 0) hudRefresh--
        if (target === hudTarget && hudRefresh > 0) return
        hudTarget = target
        hudRefresh = 5
        val data = (target as? Player)?.let { PlayerData.fromPlayer(it) }
        EventManager.callEvent(TargetChangeEvent(data))
    }

    private fun startStrike() {
        strikeMode = true
        strikeTicks = 0
        pendingElytra = false
        requestArmorSwap()
    }

    private fun requestArmorSwap() {
        val hasChestplate = slotsToSearch.any { it.itemStack.isChestArmor }
        if (hasChestplate) {
            pendingChestplate = true
            pendingStrip = false
        } else {
            pendingStrip = true
            pendingChestplate = false
        }
    }

    private fun handleStrike(target: LivingEntity) {
        strikeTicks++
        if (!isGrim() && strikeTicks > 12) {
            strikeMode = false
            pendingElytra = true
            swapCooldown = 0
            return
        }
        if (ArmorItemSlot.CHEST.itemStack.isGlider) {
            if (swapCooldown == 0) {
                requestArmorSwap()
            }
            if (rotate) aimAt(target)
            return
        }
        pendingChestplate = false
        pendingStrip = false
        if (!ensureMace()) return
        val rotation = rotationTo(target)
        if (rotate) {
            aim(rotation, target)
        }
        if (player.onGround() && !canAttackNow(target)) {
            strikeMode = false
            if (autoElytra) pendingElytra = true
            return
        }
        if (attackCooldown == 0 && canAttackNow(target)) {
            performAttack(target)
            strikeMode = false
            if (autoElytra) pendingElytra = true
        }
    }

    private fun canAttackNow(target: LivingEntity): Boolean {
        if (player.onGround()) return false
        if (player.isFallFlying) return false
        if (ArmorItemSlot.CHEST.itemStack.isGlider) return false
        if (player.fallDistance < minFall) return false
        if (target.boundingBox.distanceToSqr(player.eyePosition) > attackReachSq()) return false
        return player.hasLineOfSight(target)
    }

    private fun performAttack(target: LivingEntity) {
        attackEntity(target, swingMode, true)
        attackCooldown = if (isHVH()) 1 else cooldown
        if (isHVH() && multiAttack) {
            attackNearbyTargets(target)
        }
        if (autoElytra) {
            recovery = true
            recoveryStartY = player.y
            climbing = true
            strikeMode = false
            pendingElytra = true
            pendingChestplate = false
            pendingStrip = false
            swapCooldown = 0
            takeoffCooldown = 0
            fireworkTicks = 0
            fireworkFlight = 0
        }
    }

    private fun eyeDistanceSq(target: LivingEntity): Double {
        val targetCenter = target.position().add(0.0, target.bbHeight / 2.0, 0.0)
        return player.eyePosition.distanceToSqr(targetCenter)
    }

    private fun attackReachSq(): Double {
        val reach = if (isGrim()) 3.0 else attackRange + 0.1
        return reach * reach
    }

    private fun reachSq(): Double {
        val reach = if (isGrim()) 3.0 else attackRange + 0.1
        return reach * reach
    }

    private fun strikeStartDistanceSq(): Double {
        val distance = if (isGrim()) 3.0 else attackRange + 1.0
        return distance * distance
    }

    private fun ensureMace(): Boolean {
        if (player.mainHandItem.item is MaceItem) return true
        if (!autoSwitchMace) return false
        val slot = Slots.Hotbar.findClosestSlot(Items.MACE) ?: return false
        val hotbarIndex = slot.hotbarIndex ?: return false
        if (player.inventory.selectedSlot != hotbarIndex) {
            player.inventory.selectedSlot = hotbarIndex
            network.sendHeldItemChange(hotbarIndex)
        }
        return player.mainHandItem.item is MaceItem
    }

    private fun rotationTo(target: LivingEntity): Rotation {
        val aimPoint = target.position().add(0.0, target.bbHeight / 2.0, 0.0)
        return Rotation.lookingAt(aimPoint, player.eyePosition)
    }

    private fun aimAt(target: LivingEntity) = aim(rotationTo(target), target)

    private fun aim(rotation: Rotation, target: LivingEntity) {
        RotationManager.setRotationTarget(
            rotations.toRotationTarget(rotation, target),
            Priority.IMPORTANT_FOR_USAGE_2,
            this
        )
    }

    private fun attackNearbyTargets(primary: LivingEntity) {
        val max = (multiAttackTargets - 1).coerceAtLeast(0)
        if (max == 0) return
        val candidates = world.entitiesForRendering()
            .filterIsInstance<LivingEntity>()
            .filter { it !== player && it !== primary && it.isAlive && it.shouldBeAttacked() }
            .filter { eyeDistanceSq(it) <= reachSq() && player.hasLineOfSight(it) }
            .sortedBy { player.distanceToSqr(it) }
            .take(max)
        for (entity in candidates) {
            attackEntity(entity, swingMode, true)
        }
    }

    private fun findTarget(): LivingEntity? = findTarget(true) ?: findTarget(false)

    private fun findTarget(combatOnly: Boolean): LivingEntity? {
        var best: LivingEntity? = null
        var bestDistance = Double.MAX_VALUE
        val maxDistanceSq = (targetRange * targetRange).toDouble()
        for (entity in world.entitiesForRendering()) {
            if (entity !is LivingEntity || entity === player || !entity.isAlive || !entity.shouldBeAttacked()) {
                continue
            }
            if (combatOnly && entity !is Enemy && entity !is Player) continue
            val distance = player.distanceToSqr(entity)
            if (distance > maxDistanceSq || distance >= bestDistance) continue
            best = entity
            bestDistance = distance
        }
        return best
    }

    // ============================== Tick ==============================

    @Suppress("unused")
    private val tickHandler = tickHandler {
        if (attackCooldown > 0) attackCooldown--
        if (fireworkTicks > 0) fireworkTicks--
        if (swapCooldown > 0) swapCooldown--
        if (takeoffCooldown > 0) takeoffCooldown--
        if (fireworkFlight > 0) fireworkFlight--

        val target = findTarget()
        updateTargetHud(target)

        if (isGrim()) {
            handleGrimTick(target)
            return@tickHandler
        }

        if (recovery && handleRecovery(target)) {
            return@tickHandler
        }

        if (target == null) {
            idleTicks++
            lastTarget = null
            strikeMode = false
            if (autoElytra && !player.onGround() && prepareElytra()) {
                if (!player.isFallFlying) {
                    takeOff()
                }
                return@tickHandler
            }
            climbing = false
            pendingElytra = false
            pendingStrip = false
            if (idleTicks > 100 && restoreChestplate && ArmorItemSlot.CHEST.itemStack.isGlider) {
                pendingChestplate = true
            }
            return@tickHandler
        }

        idleTicks = 0
        if (target !== lastTarget) {
            lastTarget = target
            climbing = false
            strikeMode = false
        }

        if (strikeMode) {
            handleStrike(target)
            return@tickHandler
        }

        if (autoElytra && !prepareElytra()) {
            return@tickHandler
        }
        if (autoElytra && !player.isFallFlying) {
            takeOff()
            return@tickHandler
        }
        if (!ensureMace()) {
            return@tickHandler
        }

        val targetCenterY = target.y + target.bbHeight / 2.0
        val horizontalDistance = hypot(target.x - player.x, target.z - player.z)
        val playerCenterY = player.y + player.bbHeight / 2.0
        val rotation = rotationTo(target)
        val atClimbCeiling = playerCenterY >= targetCenterY + climbHeight

        if (fireworkBoost && autoElytra && player.isFallFlying && !climbing && atClimbCeiling &&
            horizontalDistance > attackRange + 1.0 && fireworkFlight == 0
        ) {
            val boostRotation = Rotation(rotation.yaw, autoClimbPitch())
            if (rotate) {
                aim(boostRotation, target)
            }
            val firework = fireworkSlots.findSlot(Items.FIREWORK_ROCKET)
            if (firework != null) {
                useFirework(firework, 1, boostRotation.yaw, boostRotation.pitch)
                fireworkFlight = 32
                fireworkTicks = 3
                return@tickHandler
            }
        }

        if (autoElytra && player.isFallFlying) {
            if (!climbing && playerCenterY < targetCenterY + 5.0) {
                climbing = true
            }
            if (climbing && autoFirework) {
                if (playerCenterY >= targetCenterY + climbHeight) {
                    climbing = false
                } else {
                    val climbRotation = Rotation(rotation.yaw, autoClimbPitch())
                    if (rotate) {
                        aim(climbRotation, target)
                    }
                    if (fireworkTicks == 0) {
                        val firework = fireworkSlots.findSlot(Items.FIREWORK_ROCKET)
                        if (firework != null) {
                            useFirework(firework, 1, climbRotation.yaw, climbRotation.pitch)
                            fireworkTicks = fireworkCooldown
                        }
                    }
                    return@tickHandler
                }
            }
        }

        if (rotate) {
            aim(rotation, target)
        }

        if (isHVH() && diveFirework && autoFirework && autoElytra && player.isFallFlying && !climbing &&
            player.y > target.y + 2.0 && horizontalDistance > attackRange + 1.0 && horizontalDistance <= 24.0 &&
            player.deltaMovement.y < -0.05 && fireworkTicks == 0
        ) {
            val diveRotation = Rotation(rotation.yaw, autoClimbPitch())
            if (rotate) {
                aim(diveRotation, target)
            }
            val firework = fireworkSlots.findSlot(Items.FIREWORK_ROCKET)
            if (firework != null) {
                useFirework(firework, 1, diveRotation.yaw, diveRotation.pitch)
                fireworkTicks = min(fireworkCooldown, 8)
                return@tickHandler
            }
        }

        if (autoElytra && player.isFallFlying && player.y > target.y + 1.0) {
            val d = if (isGrim()) 3.0 else attackRange + 1.0
            if (horizontalDistance <= d && target.squaredBoxedDistanceTo(player) <= strikeStartDistanceSq()) {
                startStrike()
                return@tickHandler
            }
        }

        if (!(autoElytra && player.isFallFlying) && canAttackNow(target) && attackCooldown == 0) {
            performAttack(target)
        }
    }

    // ============================== 枚举 ==============================

    private enum class GrimState {
        IDLE, CLIMB, DIVE, SWAP, RECOVER
    }

    private enum class Mode(override val tag: String) : Tagged {
        HVH("HVH"),
        GRIM("Discarded Plan"),
    }
}
