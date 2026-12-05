package dev.entel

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

class EntelClient : ClientModInitializer {
    private val groups = linkedMapOf(
        "Combat" to listOf("AutoAttack", "AutoTotem"),
        "Movement" to listOf("Sprint", "AutoJump", "SafeWalk", "AutoSneak", "NoJumpDelay", "AutoSwim"),
        "Render" to listOf("Fullbright", "Coordinates", "SpeedHUD", "DirectionHUD", "HealthHUD"),
        "Player" to listOf("AutoRespawn", "AutoUse", "AntiAFK"),
        "World" to listOf("BaseFinder", "Scaffold")
    )
    private val modules = groups.values.flatten().associateWith { false }.toMutableMap()
    private val config = Path.of("config", "entel.properties")
    private val reported = hashSetOf<String>()
    private var ticks = 0
    private var vg = 0L
    private var failed = false
    private lateinit var guiKey: KeyMapping
    private fun enabled(name: String) = modules[name] == true

    override fun onInitializeClient() {
        guiKey = KeyBindingHelper.registerKeyBinding(KeyMapping("key.entelclient.gui", GLFW.GLFW_KEY_RIGHT_SHIFT,
            KeyMapping.Category.register(Identifier.fromNamespaceAndPath("entelclient", "controls"))))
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
            val rh = ((h - 64) / 6).coerceIn(12, 27)
            val ch = ((h - 48) / names.size).coerceIn(12, 27)
            val window = Minecraft.getInstance().window
            val down = GLFW.glfwGetMouseButton(window.handle(), GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS
            val click = down && !mouseHeld
            mouseHeld = down
            names.indices.forEach { i ->
                if (click && mx in (x + 8) until (x + side) && my in (y + 45 + i * ch) until (y + 45 + (i + 1) * ch - 2)) category = i
            }
            val selected = groups.getValue(names[category])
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
