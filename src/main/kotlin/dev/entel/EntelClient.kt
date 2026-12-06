package dev.entel.v013

import net.fabricmc.api.ClientModInitializer
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper
import net.minecraft.client.Minecraft
import net.minecraft.client.KeyMapping
import net.minecraft.client.gui.GuiGraphics
import net.minecraft.client.gui.screens.Screen
import net.minecraft.resources.Identifier
import net.minecraft.network.chat.Component
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.InteractionHand
import net.minecraft.world.item.BlockItem
import net.minecraft.world.item.Items
import net.minecraft.world.inventory.ClickType
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.Vec3
import org.lwjgl.glfw.GLFW
import org.lwjgl.nanovg.NanoVG.*
import org.lwjgl.nanovg.NanoVGGL3.*
import org.lwjgl.nanovg.NVGColor
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties
import java.util.Locale
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.core.component.DataComponents
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket
import kotlin.math.*

class EntelClient : ClientModInitializer {
    private val groups = linkedMapOf(
        "Combat" to listOf("AutoAttack", "AutoTotem", "KillAura", "AimAssist", "TriggerBot", "AutoClicker", "AutoArmor", "AutoGapple", "Criticals"),
        "Movement" to listOf("Sprint", "AutoJump", "SafeWalk", "AutoSneak", "NoJumpDelay", "AutoSwim", "Flight", "Speed", "Spider", "Jesus", "NoFall", "Step", "HighJump", "AutoWalk", "BunnyHop", "FastFall", "Parkour", "AntiKnockback"),
        "Render" to listOf("Fullbright", "Coordinates", "SpeedHUD", "DirectionHUD", "HealthHUD", "PlayerESP", "MobESP", "Zoom", "Radar", "HackList", "DurabilityHUD"),
        "Player" to listOf("AutoRespawn", "AutoUse", "AntiAFK", "AutoEat", "ChestStealer", "AutoTool", "AutoFish", "AutoDrop"),
        "World" to listOf("BaseFinder", "Scaffold", "FastPlace", "FastBreak", "AutoMine", "Nuker", "Tower")
    )
    private val modules = groups.values.flatten().associateWith { false }.toMutableMap()
    private val config = Path.of("config", "entel-v013.properties")
    private val reported = hashSetOf<String>()
    private var ticks = 0
    private var oldFov: Int? = null
    private var oldFlight: Boolean? = null
    private var forcedWalk = false
    private var eatingSlot: Int? = null
    private var lastHealth = 20f
    private var lastPlayer: Player? = null
    private val glowing = mutableMapOf<Entity, Boolean>()
    private var fishCastTick = 0
    private var actionTick = 0
    private var vg = 0L
    private var failed = false
    private lateinit var guiKey: KeyMapping
    private fun enabled(name: String) = modules[name] == true

    override fun onInitializeClient() {
        guiKey = KeyBindingHelper.registerKeyBinding(KeyMapping("key.entelclient_v013.gui", GLFW.GLFW_KEY_INSERT,
            KeyMapping.Category.register(Identifier.fromNamespaceAndPath("entelclient_v013", "controls"))))
        runCatching {
            val props = Properties()
            if (Files.exists(config)) Files.newInputStream(config).use { props.load(it) }
            modules.keys.forEach { modules[it] = props.getProperty(it, "false").toBoolean() }
        }
        ClientTickEvents.END_CLIENT_TICK.register { tick(it) }
    }

    private fun save() {
        runCatching {
            Files.createDirectories(config.parent)
            val props = Properties()
            modules.forEach { (name, state) -> props.setProperty(name, state.toString()) }
            Files.newOutputStream(config).use { props.store(it, "Entel Client") }
        }.onFailure { System.err.println("[Entel] Config save failed: " + it) }
    }

    private fun tick(c: Minecraft) {
        while (guiKey.consumeClick()) if (c.screen == null) c.setScreen(Menu())
        val p = c.player ?: return
        val level = c.level ?: return
        val gm = c.gameMode
        extraTick(c)
        if (enabled("Sprint") && c.options.keyUp.isDown() && !p.isShiftKeyDown()) p.setSprinting(true)
        if (enabled("AutoRespawn") && p.isDeadOrDying()) p.respawn()
        if (enabled("Fullbright")) p.addEffect(MobEffectInstance(MobEffects.NIGHT_VISION, 300, 0, false, false, false))
        if (c.screen == null) {
            if (enabled("Scaffold")) scaffold(c)
            if (enabled("AutoJump") && p.onGround() && c.options.keyUp.isDown()) p.jumpFromGround()
            if (enabled("SafeWalk") && p.onGround() && level.isEmptyBlock(BlockPos.containing(p.x + p.deltaMovement.x * 2, p.y - 0.5, p.z + p.deltaMovement.z * 2))) p.setShiftKeyDown(true)
            val entity = c.crosshairPickEntity
            if (enabled("AutoAttack") && entity != null && p.getAttackStrengthScale(0f) >= 1f && gm != null) {
                gm.attack(p, entity)
                p.swing(InteractionHand.MAIN_HAND)
            }
            val hit = c.hitResult
            if (enabled("AutoUse") && gm != null && p.mainHandItem.item is BlockItem && hit is BlockHitResult && p.tickCount % 4 == 0) gm.useItemOn(p, InteractionHand.MAIN_HAND, hit)
            if (enabled("AntiAFK") && p.tickCount % 600 == 0 && p.onGround()) p.jumpFromGround()
        }
        if (enabled("AutoSneak")) p.setShiftKeyDown(true)
        if (enabled("AutoSwim") && p.isInWater()) p.setSprinting(true)
        if (enabled("NoJumpDelay") && p.onGround() && c.options.keyJump.isDown()) p.jumpFromGround()
        if (enabled("AutoTotem") && gm != null && p.offhandItem.isEmpty) {
            for (i in 0 until 36) {
                if (p.inventory.getItem(i).`is`(Items.TOTEM_OF_UNDYING)) {
                    gm.handleInventoryMouseClick(p.inventoryMenu.containerId, if (i < 9) i + 36 else i, 40, ClickType.SWAP, p)
                    break
                }
            }
        }
        val hud = mutableListOf<String>()
        if (enabled("Coordinates")) hud.add(p.blockPosition().toShortString())
        if (enabled("SpeedHUD")) hud.add(String.format(Locale.ROOT, "%.1f b/s", p.deltaMovement.horizontalDistance() * 20))
        if (enabled("DirectionHUD")) hud.add(p.direction.getName())
        if (enabled("HealthHUD")) hud.add("HP " + p.health.toInt())
        if (extraHud.isNotEmpty()) hud.add(extraHud)
        if (hud.isNotEmpty()) p.displayClientMessage(Component.literal(hud.joinToString(" | ")), true)
        if (enabled("BaseFinder")) {
            val center = p.blockPosition()
            val cx = (center.x shr 4) shl 4
            val cz = (center.z shr 4) shl 4
            val y = level.minY + Math.floorMod(++ticks, level.height.coerceAtLeast(1))
            val pos = BlockPos.MutableBlockPos()
            for (x in cx until cx + 16) for (z in cz until cz + 16) {
                pos.set(x, y, z)
                val b = level.getBlockState(pos).block
                if (b == Blocks.CHEST || b == Blocks.BARREL || b == Blocks.CRAFTING_TABLE || b == Blocks.FURNACE || b == Blocks.GLASS || b == Blocks.ENDER_CHEST) {
                    val loc = "$x $y $z"
                    if (reported.add(loc)) p.displayClientMessage(Component.literal("[Entel] Suspicious block: $loc"), false)
                }
            }
        }
    }

    private fun extraTick(c: Minecraft) {
        val p = c.player ?: return
        val level = c.level ?: return
        val gm = c.gameMode ?: return
        actionTick++
        if (lastPlayer !== p) {
            lastPlayer = p
            oldFlight = null
            eatingSlot = null
            lastHealth = p.health
            glowing.clear()
        }
        val active = c.screen == null
        val move = c.options.keyUp.isDown() || c.options.keyDown.isDown() || c.options.keyLeft.isDown() || c.options.keyRight.isDown()
        val velocity = p.deltaMovement
        if (enabled("Flight")) {
            if (oldFlight == null) oldFlight = p.abilities.flying
            p.abilities.flying = true
        } else if (oldFlight != null) {
            p.abilities.flying = oldFlight == true && p.abilities.mayfly
            oldFlight = null
        }
        if (enabled("Zoom")) {
            if (oldFov == null) oldFov = c.options.fov().get()
            c.options.fov().set(30)
        } else oldFov?.let { c.options.fov().set(it); oldFov = null }
        if (active && enabled("AutoWalk")) {
            c.options.keyUp.setDown(true)
            forcedWalk = true
        } else if (forcedWalk) {
            c.options.keyUp.setDown(false)
            forcedWalk = false
        }
        if (active && enabled("Speed") && move && p.onGround() && !p.isShiftKeyDown()) {
            val speed = velocity.horizontalDistance()
            if (speed > 0.01 && speed < 0.38) {
                val mult = minOf(1.4, 0.38 / speed)
                p.setDeltaMovement(velocity.x * mult, velocity.y, velocity.z * mult)
            }
        }
        if (active && enabled("Spider") && p.horizontalCollision && move) p.setDeltaMovement(velocity.x, 0.2, velocity.z)
        if (active && enabled("Jesus") && p.isInWater() && !c.options.keyShift.isDown()) p.setDeltaMovement(velocity.x, 0.12, velocity.z)
        if (active && enabled("Step") && p.horizontalCollision && p.onGround() && move) p.jumpFromGround()
        if (active && enabled("HighJump") && p.onGround() && c.options.keyJump.isDown()) p.setDeltaMovement(velocity.x, 0.72, velocity.z)
        if (active && enabled("BunnyHop") && p.onGround() && move) p.jumpFromGround()
        if (active && enabled("FastFall") && !p.onGround() && velocity.y < -0.1 && !p.isInWater() && !p.abilities.flying) p.setDeltaMovement(velocity.x, maxOf(-1.5, velocity.y - 0.25), velocity.z)
        if (active && enabled("Parkour") && p.onGround() && move && level.isEmptyBlock(BlockPos.containing(p.x + velocity.x * 3, p.y - 0.5, p.z + velocity.z * 3))) p.jumpFromGround()
        if (enabled("AntiKnockback") && p.health < lastHealth) p.setDeltaMovement(velocity.x * 0.15, velocity.y * 0.15, velocity.z * 0.15)
        lastHealth = p.health
        if (enabled("NoFall") && p.fallDistance > 2.5 && !p.abilities.flying) {
            p.connection.send(ServerboundMovePlayerPacket.StatusOnly(true, p.horizontalCollision))
            p.resetFallDistance()
        }
        val needsEntities = listOf("KillAura", "AimAssist", "PlayerESP", "MobESP", "Radar").any { enabled(it) }
        val nearby = if (needsEntities) level.getEntitiesOfClass(LivingEntity::class.java, p.boundingBox.inflate(24.0)) { it !== p && it.isAlive } else emptyList()
        val target = if (enabled("KillAura") || enabled("AimAssist")) nearby.filter { p.distanceTo(it) <= 3.8f && p.hasLineOfSight(it) }.minByOrNull { p.distanceTo(it) } else null
        if (active && target != null) {
            val dx = target.x - p.x
            val dy = target.eyeY - p.eyeY
            val dz = target.z - p.z
            val yaw = Math.toDegrees(atan2(dz, dx)).toFloat() - 90f
            val pitch = -Math.toDegrees(atan2(dy, hypot(dx, dz))).toFloat()
            val amount = if (enabled("KillAura")) 1f else 0.22f
            val diff = ((yaw - p.yRot + 540f) % 360f) - 180f
            p.yRot += diff * amount
            p.xRot = (p.xRot + (pitch - p.xRot) * amount).coerceIn(-90f, 90f)
        }
        val attackTarget = if (enabled("KillAura")) target else c.crosshairPickEntity
        val attacking = enabled("KillAura") || enabled("TriggerBot") || (enabled("AutoClicker") && c.options.keyAttack.isDown()) || (enabled("Criticals") && c.options.keyAttack.isDown())
        if (active && attacking && attackTarget != null && p.getAttackStrengthScale(0f) >= 1f) {
            if (enabled("Criticals") && p.onGround()) {
                p.connection.send(ServerboundMovePlayerPacket.Pos(p.x, p.y + 0.0625, p.z, false, p.horizontalCollision))
                p.connection.send(ServerboundMovePlayerPacket.Pos(p.x, p.y, p.z, false, p.horizontalCollision))
            }
            gm.attack(p, attackTarget)
            p.swing(InteractionHand.MAIN_HAND)
        }
        val desiredGlow = nearby.filter { if (it is Player) enabled("PlayerESP") else enabled("MobESP") }.toSet()
        glowing.keys.toList().filter { it !in desiredGlow }.forEach { it.setGlowingTag(glowing.remove(it) == true) }
        desiredGlow.forEach { e -> if (!glowing.containsKey(e)) glowing[e] = e.isCurrentlyGlowing; e.setGlowingTag(true) }
        if (active && enabled("AutoTool") && c.options.keyAttack.isDown() && c.hitResult is BlockHitResult) {
            val hit = c.hitResult as BlockHitResult
            val state = level.getBlockState(hit.blockPos)
            val best = (0 until 9).maxByOrNull { p.inventory.getItem(it).getDestroySpeed(state) }
            if (best != null && p.inventory.getItem(best).getDestroySpeed(state) > p.mainHandItem.getDestroySpeed(state)) p.inventory.setSelectedSlot(best)
        }
        if (active && actionTick % 5 == 0 && enabled("AutoArmor") && p.containerMenu === p.inventoryMenu) {
            for (i in 0 until 36) {
                val item = p.inventory.getItem(i)
                val equip = item.get(DataComponents.EQUIPPABLE) ?: continue
                val slot = equip.slot()
                if (slot !in listOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)) continue
                if (!p.getItemBySlot(slot).isEmpty) continue
                gm.handleInventoryMouseClick(p.inventoryMenu.containerId, if (i < 9) i + 36 else i, 0, ClickType.QUICK_MOVE, p)
                break
            }
        }
        if (active && !p.isUsingItem) {
            eatingSlot?.let { p.inventory.setSelectedSlot(it); eatingSlot = null }
            val gapple = enabled("AutoGapple") && p.health <= 10f
            val hungry = enabled("AutoEat") && p.foodData.foodLevel <= 16
            if (gapple || hungry) {
                val food = (0 until 9).firstOrNull {
                    val stack = p.inventory.getItem(it)
                    if (gapple) stack.`is`(Items.GOLDEN_APPLE) || stack.`is`(Items.ENCHANTED_GOLDEN_APPLE)
                    else stack.has(DataComponents.FOOD) && !stack.`is`(Items.ROTTEN_FLESH) && !stack.`is`(Items.POISONOUS_POTATO) && !stack.`is`(Items.SPIDER_EYE)
                }
                if (food != null && actionTick % 5 == 0) {
                    eatingSlot = p.inventory.getSelectedSlot()
                    p.inventory.setSelectedSlot(food)
                    gm.useItem(p, InteractionHand.MAIN_HAND)
                }
            }
        }
        if (enabled("ChestStealer") && actionTick % 3 == 0) {
            val chest = p.containerMenu as? ChestMenu
            if (chest != null) {
                val index = (0 until chest.rowCount * 9).firstOrNull { chest.getSlot(it).hasItem() }
                if (index != null) gm.handleInventoryMouseClick(chest.containerId, index, 0, ClickType.QUICK_MOVE, p)
            }
        }
        if (active && enabled("AutoDrop") && actionTick % 20 == 0 && p.mainHandItem.`is`(Items.COBBLESTONE)) p.drop(true)
        if (active && enabled("AutoFish") && p.mainHandItem.`is`(Items.FISHING_ROD)) {
            val hook = p.fishing
            if (hook == null && actionTick - fishCastTick > 20) {
                gm.useItem(p, InteractionHand.MAIN_HAND)
                fishCastTick = actionTick
            } else if (hook != null && hook.deltaMovement.y < -0.07 && hook.isInWater() && actionTick - fishCastTick > 20) {
                gm.useItem(p, InteractionHand.MAIN_HAND)
                fishCastTick = actionTick
            }
        }
        if (active && enabled("FastPlace") && c.options.keyUse.isDown() && c.hitResult is BlockHitResult && p.mainHandItem.item is BlockItem) {
            gm.useItemOn(p, InteractionHand.MAIN_HAND, c.hitResult as BlockHitResult)
        }
        if (active && (enabled("AutoMine") || (enabled("FastBreak") && c.options.keyAttack.isDown())) && c.hitResult is BlockHitResult) {
            val hit = c.hitResult as BlockHitResult
            if (gm.continueDestroyBlock(hit.blockPos, hit.direction)) p.swing(InteractionHand.MAIN_HAND)
        }
        if (active && enabled("Nuker") && actionTick % 3 == 0) {
            val center = p.blockPosition()
            val targetBlock = BlockPos.betweenClosed(center.offset(-2, 0, -2), center.offset(2, 2, 2))
                .filter { !level.isEmptyBlock(it) && level.getBlockState(it).getDestroySpeed(level, it) >= 0 && it != center }
                .map { it.immutable() }.minByOrNull { it.distSqr(center) }
            if (targetBlock != null) { gm.continueDestroyBlock(targetBlock, Direction.UP); p.swing(InteractionHand.MAIN_HAND) }
        }
        if (active && enabled("Tower") && c.options.keyJump.isDown() && p.mainHandItem.item is BlockItem) {
            if (p.onGround()) p.jumpFromGround()
            val under = BlockPos.containing(p.x, p.y - 0.5, p.z)
            if (level.isEmptyBlock(under) && !level.isEmptyBlock(under.below())) {
                val support = under.below()
                gm.useItemOn(p, InteractionHand.MAIN_HAND, BlockHitResult(Vec3.atCenterOf(support).add(0.0, 0.5, 0.0), Direction.UP, support, false))
            }
        }
        val overlay = mutableListOf<String>()
        if (enabled("Radar")) overlay.add("Players: " + nearby.filterIsInstance<Player>().sortedBy { p.distanceTo(it) }.take(3).joinToString(", ") { it.name.string + " " + p.distanceTo(it).toInt() + "m" })
        if (enabled("HackList")) overlay.add(modules.filterValues { it }.keys.joinToString(", "))
        if (enabled("DurabilityHUD") && p.mainHandItem.isDamageableItem) overlay.add("Durability " + (p.mainHandItem.maxDamage - p.mainHandItem.damageValue))
        extraHud = overlay.joinToString(" | ")
    }

    private var extraHud = ""

    private fun scaffold(c: Minecraft) {
        val p = c.player ?: return
        val level = c.level ?: return
        val gm = c.gameMode ?: return
        if (!c.options.keyUp.isDown() && !c.options.keyDown.isDown() && !c.options.keyLeft.isDown() && !c.options.keyRight.isDown()) return
        val target = BlockPos.containing(p.x, p.y - 0.5, p.z)
        if (!level.getBlockState(target).canBeReplaced()) return
        val offhand = p.offhandItem.item is BlockItem
        val hand = if (offhand) InteractionHand.OFF_HAND else InteractionHand.MAIN_HAND
        val old = p.inventory.getSelectedSlot()
        val slot = if (offhand) -1 else (0 until 9).firstOrNull { p.inventory.getItem(it).item is BlockItem } ?: return
        for (dir in Direction.entries) {
            val support = target.relative(dir)
            if (level.getBlockState(support).canBeReplaced()) continue
            val face = dir.opposite
            val hit = Vec3.atCenterOf(support).add(face.stepX * 0.5, face.stepY * 0.5, face.stepZ * 0.5)
            if (slot >= 0) p.inventory.setSelectedSlot(slot)
            try {
                if (gm.useItemOn(p, hand, BlockHitResult(hit, face, support, false)).consumesAction()) p.swing(hand)
            } finally {
                if (slot >= 0) p.inventory.setSelectedSlot(old)
            }
            break
        }
    }

    private fun rounded(x: Number, y: Number, w: Number, h: Number, radius: Number, argb: Long) {
        NVGColor.calloc().use { color ->
            nvgRGBA((argb shr 16).toByte(), (argb shr 8).toByte(), argb.toByte(), (argb shr 24).toByte(), color)
            nvgBeginPath(vg)
            nvgRoundedRect(vg, x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat(), radius.toFloat())
            nvgFillColor(vg, color)
            nvgFill(vg)
        }
    }

    private inner class Menu : Screen(Component.literal("Entel Client")) {
        private var category = 0
        private var page = 0
        private var mouseHeld = false
        private val animation = hashMapOf<String, Float>()
        override fun isPauseScreen() = false

        override fun render(g: GuiGraphics, mx: Int, my: Int, delta: Float) {
            val names = groups.keys.toList()
            val w = minOf(500, width - 16)
            val h = minOf(245, height - 12)
            val x = (width - w) / 2
            val y = (height - h) / 2
            val side = minOf(110, w / 3)
            val right = x + side + 12
            val rw = w - side - 24
            val rh = ((h - 85) / 6).coerceIn(12, 27)
            val ch = ((h - 48) / names.size).coerceIn(12, 27)
            val window = Minecraft.getInstance().window
            val down = GLFW.glfwGetMouseButton(window.handle(), GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS
            val click = down && !mouseHeld
            mouseHeld = down
            names.indices.forEach { i ->
                if (click && mx in (x + 8) until (x + side) && my in (y + 45 + i * ch) until (y + 45 + (i + 1) * ch - 2)) { if (category != i) page = 0; category = i }
            }
            val all = groups.getValue(names[category])
            val pages = (all.size + 5) / 6
            if (click && my in (y + h - 23) until (y + h - 5)) {
                if (mx in right until right + 40) page = (page - 1).coerceAtLeast(0)
                if (mx in (right + rw - 40) until (right + rw)) page = (page + 1).coerceAtMost(pages - 1)
            }
            val selected = all.drop(page * 6).take(6)
            selected.forEachIndexed { j, n ->
                val yy = y + 47 + j * (rh + 2)
                if (click && mx in right until right + rw && my in yy until yy + rh) {
                    modules[n] = !enabled(n)
                    save()
                }
            }
            if (!failed) try {
                if (vg == 0L) vg = nvgCreate(NVG_ANTIALIAS or NVG_STENCIL_STROKES)
                check(vg != 0L) { "NanoVG context unavailable" }
                nvgBeginFrame(vg, width.toFloat(), height.toFloat(), window.width.toFloat() / width)
                rounded(0, 0, width, height, 0, 0xAA080811)
                rounded(x, y, w, h, 12, 0xFF14141F)
                rounded(x + 4, y + 4, side, h - 8, 10, 0xFF202031)
                rounded(right, y + 12, rw, 24, 7, 0xFF38265B)
                names.indices.forEach { i ->
                    rounded(x + 8, y + 45 + i * ch, side - 8, ch - 2, 6, if (i == category) 0xFF7046B8 else 0xFF29293A)
                }
                selected.forEachIndexed { j, n ->
                    val yy = y + 47 + j * (rh + 2)
                    val on = enabled(n)
                    val target = if (on) 1f else 0f
                    val a = animation.getOrDefault(n, target).let { it + (target - it) * 0.18f }
                    animation[n] = a
                    rounded(right, yy, rw, rh, 6, if (mx in right until right + rw && my in yy until yy + rh) 0xFF343449 else 0xFF242434)
                    rounded(right + rw - 34, yy + rh / 2f - 6, 26, 12, 6, if (on) 0xFF9868EF else 0xFF4B4B5C)
                    rounded(right + rw - 32 + a * 14, yy + rh / 2f - 4, 8, 8, 4, 0xFFF4EFFF)
                }
                nvgEndFrame(vg)
            } catch (e: Throwable) {
                failed = true
                System.err.println("[Entel] NanoVG unavailable: $e")
            }
            if (failed) {
                g.fill(x, y, x + w, y + h, 0xFF14141F.toInt())
                names.indices.forEach { i ->
                    g.fill(x + 8, y + 45 + i * ch, x + side, y + 45 + (i + 1) * ch - 2, (if (i == category) 0xFF7046B8 else 0xFF29293A).toInt())
                }
            }
            g.drawString(font, "< Prev", right, y + h - 18, -1)
            g.drawString(font, "Next >", right + rw - 34, y + h - 18, -1)
            g.drawCenteredString(font, "${page + 1}/$pages", right + rw / 2, y + h - 18, -1)
            g.drawCenteredString(font, "ENTEL CLIENT", x + w / 2, y + 20, 0xFFE0CCFF.toInt())
            names.forEachIndexed { i, n -> g.drawString(font, n, x + 15, y + 45 + i * ch + (ch - 8) / 2, -1) }
            selected.forEachIndexed { j, n ->
                val yy = y + 47 + j * (rh + 2)
                g.drawString(font, n, right + 8, yy + maxOf(2, (rh - 8) / 2), (if (enabled(n)) 0xFFC4A5FF else 0xFFE0E0E8).toInt())
                if (failed) g.drawString(font, if (enabled(n)) "ON" else "OFF", right + rw - 28, yy + 3, -1)
            }
        }
    }
}
