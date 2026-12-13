package dev.realistictnt.port.client

import com.mojang.blaze3d.pipeline.TextureTarget
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.BufferUploader
import com.mojang.blaze3d.vertex.DefaultVertexFormat
import com.mojang.blaze3d.vertex.Tesselator
import com.mojang.blaze3d.vertex.VertexFormat
import dev.realistictnt.core.BlastConfig
import dev.realistictnt.core.BlastMath
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents
import net.fabricmc.fabric.api.client.rendering.v1.CoreShaderRegistrationCallback
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.ShaderInstance
import net.minecraft.resources.ResourceLocation
import org.joml.Matrix4f
import org.slf4j.LoggerFactory

/** One world-only pass after vanilla transparency composition, before hands and GUI. */
object WorldEffects {
    private var shader: ShaderInstance? = null
    private var scratch: TextureTarget? = null
    private val inverse = Matrix4f()
    private val log = LoggerFactory.getLogger("realistic_tnt")
    private val origins = arrayOf("Origin0", "Origin1", "Origin2")
    private val shapes = arrayOf("Shape0", "Shape1", "Shape2")
    private val tides = arrayOf("Tide0", "Tide1")
    private val crests = arrayOf("Crest0", "Crest1")

    fun register() {
        if (java.lang.Boolean.getBoolean("realistic_tnt.noPost")) return
        // GameRenderer owns each registered program and closes it on reload.
        CoreShaderRegistrationCallback.EVENT.register { registry ->
            registry.register(ResourceLocation.fromNamespaceAndPath("realistic_tnt", "world_effects"),
                DefaultVertexFormat.POSITION) { shader = it }
        }
        ClientBlastManager.shaderActiveProvider = { shader != null && !IrisCloudCompat.active() }
        WorldRenderEvents.END.register(::draw)
        ClientLifecycleEvents.CLIENT_STOPPING.register {
            scratch?.destroyBuffers()
            scratch = null
            shader = null
        }
    }

    private fun draw(ctx: WorldRenderContext) {
        val fx = shader ?: return
        val mc = Minecraft.getInstance()
        if (mc.isPaused || mc.level !== ctx.world()) return
        val key = ctx.world().dimension().location().toString()
        val winter = if (ctx.world().dimensionType().hasSkyLight() && NuclearWinterClient.isVisible(key))
            NuclearWinterClient.intensity(key).coerceIn(0f, 1f) else 0f
        val blasts = ClientBlastManager.hasActiveBlasts(key)
        val water = ClientBlastManager.hasActiveTsunamis(key) && BlastConfig.get().tsunamiShader
        if (!blasts && !water && winter == 0f) return
        if (IrisCloudCompat.active()) return
        val main = mc.mainRenderTarget
        val w = main.width
        val h = main.height
        // Fabulous ends with a full-screen blit into a cleared main target.
        // Its translucent layer still holds the depth copied by LevelRenderer
        // from the world. Never substitute the depth of the compositing quad.
        val depth = if (ctx.advancedTranslucency()) {
            ctx.worldRenderer().getTranslucentTarget() ?: return
        } else main
        if (w <= 0 || h <= 0 || main.colorTextureId <= 0) return
        if (depth.width != w || depth.height != h || depth.depthTextureId <= 0) return
        inverse.set(ctx.projectionMatrix()).mul(ctx.positionMatrix()).invert()
        if (!inverse.isFinite) return
        val camera = ctx.camera().position
        val slots = ClientBlastManager.activeSlots(key, camera.x, camera.y, camera.z)
        val waves = if (water) ClientBlastManager.activeTsunamis(key, 2) else emptyList()
        val tuning = BlastConfig.get()
        var visible = false
        for (i in origins.indices) {
            val center = slots[2*i]
            val shape = slots[2*i+1]
            val drift = slots[6+i]
            val size = shape[0].coerceIn(0f, 96f)
            val lifetime = (5f + size * .24f).coerceAtMost(22f)
            val live = size > 0f && center[3] in 0f..lifetime
            if (live) visible = true
            fx.getUniform(origins[i])?.set(center[0], center[1], center[2], center[3])
            fx.getUniform(shapes[i])?.set(if (live) size else 0f, shape[3]-1f, drift[0], drift[2])
        }
        if (!visible && waves.isEmpty() && winter == 0f) return
        for (i in tides.indices) {
            val entry = waves.getOrNull(i)
            if (entry == null) {
                fx.getUniform(crests[i])?.set(0f, 0f, 0f, 0f)
                continue
            }
            val (wave, _, fade) = entry
            fx.getUniform(tides[i])?.set((wave.cx-camera.x).toFloat(),
                (wave.seaLevel-camera.y).toFloat(), (wave.cz-camera.z).toFloat(), wave.shownCrest)
            fx.getUniform(crests[i])?.set(wave.peakHeight, wave.thickness, fade, wave.seed)
            for (j in 0..3) {
                val k = j*4
                val scale = wave.sectorScales
                val start = wave.sectorStartR
                fx.getUniform("Scale$i$j")?.set(scale[k], scale[k+1], scale[k+2], scale[k+3])
                fx.getUniform("Start$i$j")?.set(start[k], start[k+1], start[k+2], start[k+3])
            }
        }
        fx.getUniform("InverseViewProjection")?.set(inverse)
        fx.getUniform("Weather")?.set(winter, tuning.tntDistortion, tuning.tntFlash,
            BlastMath.visualSize(tuning.mushroomMinYield))
        fx.setSampler("Scene", main.colorTextureId)
        fx.setSampler("Depth", depth.depthTextureId)
        try {
            val output = scratch ?: TextureTarget(w, h, false, Minecraft.ON_OSX).also { scratch = it }
            if (output.width != w || output.height != h) output.resize(w, h, Minecraft.ON_OSX)
            // Never sample an attachment of the current draw target. Leave world depth untouched.
            output.bindWrite(true)
            RenderSystem.disableDepthTest()
            RenderSystem.depthMask(false)
            RenderSystem.disableBlend()
            RenderSystem.colorMask(true, true, true, true)
            try {
                fx.apply()
                val vertices = Tesselator.getInstance().begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION)
                vertices.addVertex(-1f, -1f, 0f)
                vertices.addVertex(3f, -1f, 0f)
                vertices.addVertex(-1f, 3f, 0f)
                BufferUploader.draw(vertices.buildOrThrow())
            } finally {
                fx.clear()
            }
            main.bindWrite(true)
            output.blitToScreen(w, h, true)
        } catch (e: RuntimeException) {
            shader = null
            log.error("World effects disabled until resource reload", e)
        } finally {
            main.bindWrite(true)
            RenderSystem.colorMask(true, true, true, true)
            RenderSystem.depthMask(true)
            RenderSystem.enableDepthTest()
            RenderSystem.disableBlend()
            RenderSystem.defaultBlendFunc()
        }
    }
}
