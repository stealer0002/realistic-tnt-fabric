package dev.realistictnt.port

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.BufferUploader
import com.mojang.blaze3d.vertex.DefaultVertexFormat
import com.mojang.blaze3d.vertex.Tesselator
import com.mojang.blaze3d.vertex.VertexFormat
import net.fabricmc.api.ClientModInitializer
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientWorldEvents
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents
import net.minecraft.client.renderer.GameRenderer
import org.lwjgl.opengl.GL11
import org.lwjgl.opengl.GL14
import java.util.UUID
import kotlin.math.*

class WaveClient : ClientModInitializer {
    private data class Active(val wave: Wave, val tick: Long)
    private val active = linkedMapOf<UUID, Active>()

    override fun onInitializeClient() {
        ClientPlayNetworking.registerGlobalReceiver(Wave.TYPE) { wave, context ->
            val world = context.client().level ?: return@registerGlobalReceiver
            if (!wave.power.isFinite() || wave.power <= 0f) return@registerGlobalReceiver
            active.putIfAbsent(wave.id, Active(wave, world.gameTime))
            if (active.size > 64) active.remove(active.keys.first())
            if (ClientPlayNetworking.canSend(Receipt.TYPE)) ClientPlayNetworking.send(Receipt(wave.id))
        }
        ClientPlayConnectionEvents.DISCONNECT.register { _, _ -> active.clear() }
        ClientWorldEvents.AFTER_CLIENT_WORLD_CHANGE.register { _, _ -> active.clear() }
        WorldRenderEvents.LAST.register(::render)
    }

    // LAST already has camera rotation applied. Draw in world space against the active depth
    // attachment, without copying depth textures or retaining an Iris framebuffer across reloads.
    private fun render(ctx: WorldRenderContext) {
        if (active.isEmpty()) return
        val tick = ctx.world().gameTime
        active.values.removeIf { tick - it.tick !in 0L..40L }
        if (active.isEmpty()) return
        val partial = ctx.tickCounter().getGameTimeDeltaPartialTick(false)
        val camera = ctx.camera().position
        val buffer = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR)
        for ((wave, start) in active.values) {
            val age = (tick - start + partial) / 20f
            val radius = age * 42f
            val limit = (wave.power * 8f).coerceIn(12f, 84f)
            if (radius >= limit) continue
            val center = wave.center.subtract(camera)
            val opacity = (190 * (1f - radius / limit)).toInt()
            val width = min(radius, 0.35f + radius * 0.045f)
            fun vertex(i: Int, r: Float, height: Float, alpha: Int) {
                buffer.addVertex(center.x.toFloat() + r * cosines[i], center.y.toFloat() + height,
                    center.z.toFloat() + r * sines[i]).setColor(211, 237, 255, alpha)
            }
            for (i in 0 until SEGMENTS) {
                // A sloping translucent front with a sharp crest and a wider fading wake.
                for (side in 0..1) {
                    val edge = radius + width * (if (side == 0) -1f else 0.25f)
                    vertex(i, edge, 0f, 0)
                    vertex(i + 1, edge, 0f, 0)
                    vertex(i + 1, radius, width, opacity)
                    vertex(i, radius, width, opacity)
                }
            }
        }
        val mesh = buffer.build() ?: return
        val depth = GL11.glIsEnabled(GL11.GL_DEPTH_TEST)
        val mask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK)
        val cull = GL11.glIsEnabled(GL11.GL_CULL_FACE)
        val blend = GL11.glIsEnabled(GL11.GL_BLEND)
        val srcRGB = GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB)
        val dstRGB = GL11.glGetInteger(GL14.GL_BLEND_DST_RGB)
        val srcAlpha = GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA)
        val dstAlpha = GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA)
        val previous = RenderSystem.getShader()
        try {
            RenderSystem.enableDepthTest()
            RenderSystem.depthMask(false)
            RenderSystem.disableCull()
            RenderSystem.enableBlend()
            RenderSystem.defaultBlendFunc()
            RenderSystem.setShader(GameRenderer::getPositionColorShader)
            BufferUploader.drawWithShader(mesh)
        } finally {
            RenderSystem.setShader { previous }
            RenderSystem.depthMask(mask)
            if (!depth) RenderSystem.disableDepthTest()
            if (cull) RenderSystem.enableCull()
            RenderSystem.blendFuncSeparate(srcRGB, dstRGB, srcAlpha, dstAlpha)
            if (!blend) RenderSystem.disableBlend()
        }
    }

    companion object {
        private const val SEGMENTS = 96
        private val cosines = FloatArray(SEGMENTS + 1) { cos(it * 2 * PI / SEGMENTS).toFloat() }
        private val sines = FloatArray(SEGMENTS + 1) { sin(it * 2 * PI / SEGMENTS).toFloat() }
    }
}
