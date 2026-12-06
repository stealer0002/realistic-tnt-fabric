package dev.realistictnt.client

import dev.realistictnt.CinematicEndPayload
import dev.realistictnt.StukaEntity
import dev.realistictnt.core.CineMath
import dev.realistictnt.core.CinePhase
import dev.realistictnt.core.CinePlan
import dev.realistictnt.core.CinematicDirector
import dev.realistictnt.core.CinematicShots
import dev.realistictnt.core.SceneSample
import dev.realistictnt.core.V3
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.CollisionContext
import org.joml.Matrix4f
import org.joml.Vector4f
import java.util.concurrent.CopyOnWriteArrayList
import java.util.function.Consumer
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max

/**
 * Client side of the cinematic strike camera. While [isActive] the camera is detached from the body and
 * follows the [CinematicDirector]'s shots, driven by real frame delta time (`dt` in seconds) and
 * live client-side entity & blast positions.
 *
 * The body is frozen (no movement, look or clicks) and stays where it is. The camera returns on a
 * key press, a screen, damage, a level change, a disconnect or the server's stop.
 */
object CinematicClient {
	/** Per-rendered-frame telemetry emitted once each world render completes. */
	data class FrameTelemetry(
		@JvmField val eye: V3,
		@JvmField val yaw: Double,
		@JvmField val pitch: Double,
		@JvmField val fov: Double,
		@JvmField val subjectPos: V3,
		@JvmField val lookAt: V3,
		@JvmField val phase: CinePhase,
		@JvmField val isCutFrame: Boolean,
		@JvmField val dt: Double,
		@JvmField val cutFadeAlpha: Double,
		@JvmField val detonationFlashAlpha: Double,
		@JvmField val projMatrix: Matrix4f,
		@JvmField val viewRotationMatrix: Matrix4f,
		@JvmField val leadEntityId: Int,
		@JvmField val activeBlastSize: Double,
		@JvmField val activeBlastAgeSecs: Double,
	) {
		/** Projects a world-space point into clip space using this frame's view rotation and projection. */
		fun projectWorldPoint(worldPos: V3): Vector4f {
			val v = Vector4f(
				(worldPos.x - eye.x).toFloat(),
				(worldPos.y - eye.y).toFloat(),
				(worldPos.z - eye.z).toFloat(),
				1.0f,
			)
			viewRotationMatrix.transform(v)
			projMatrix.transform(v)
			return v
		}
	}

	private data class PendingTelemetry(
		val eye: V3,
		val yaw: Double,
		val pitch: Double,
		val fov: Double,
		val subjectPos: V3,
		val lookAt: V3,
		val phase: CinePhase,
		val isCutFrame: Boolean,
		val dt: Double,
		val cutFadeAlpha: Double,
		val detonationFlashAlpha: Double,
		val leadEntityId: Int,
		val activeBlastSize: Double,
		val activeBlastAgeSecs: Double,
	)

	private var director: CinematicDirector? = null
	private var prev = SceneSample()
	private var cur = SceneSample()
	private var ticks = 0
	private var shiftHeldAtStart = false
	private var detonatedSeen = false
	private var detonationElapsedSecs = 0.0
	private var lift = 0.0
	private var liftInitialized = false
	private var lastFrameNanos = 0L
	private var fov = 70.0
	private var cutFade = 0.0
	private var detonationFlash = 0.0
	private var currentPhaseValue: CinePhase? = null
	private var currentSubject: V3? = null
	private var hadPrevFrame = false
	private var hadLiveSubject = false
	private var prevChunkLoaded = false
	private var lastHurtTime = 0
	private var lastFramePose: DoubleArray? = null
	private var pendingTelemetry: PendingTelemetry? = null
	private var lastTelemetrySnapshot: FrameTelemetry? = null
	private val lastProj = Matrix4f()
	private val frameListeners = CopyOnWriteArrayList<Consumer<FrameTelemetry>>()

	@JvmStatic
	fun isActive(): Boolean = director != null

	@JvmStatic
	fun cutFadeAlpha(): Double = cutFade

	@JvmStatic
	fun detonationFlashAlpha(): Double = detonationFlash

	@JvmStatic
	fun currentPhase(): CinePhase? = currentPhaseValue

	@JvmStatic
	fun currentSubjectPos(): V3? = currentSubject

	@JvmStatic
	fun lastTelemetry(): FrameTelemetry? = lastTelemetrySnapshot

	@JvmStatic
	fun lastProjMatrix(): Matrix4f = Matrix4f(lastProj)

	@JvmStatic
	fun addFrameListener(listener: Consumer<FrameTelemetry>) {
		frameListeners.addIfAbsent(listener)
	}

	@JvmStatic
	fun removeFrameListener(listener: Consumer<FrameTelemetry>) {
		frameListeners.remove(listener)
	}

	@JvmStatic
	fun clearFrameListeners() {
		frameListeners.clear()
	}

	@JvmStatic
	fun onLevelProjection(proj: Matrix4f) {
		lastProj.set(proj)
	}

	@JvmStatic
	fun onFrameRendered(proj: Matrix4f, viewRotation: Matrix4f) {
		lastProj.set(proj)
		if (director == null) {
			pendingTelemetry = null
			return
		}
		val pending = pendingTelemetry ?: return
		pendingTelemetry = null
		val telemetry = FrameTelemetry(
			eye = pending.eye,
			yaw = pending.yaw,
			pitch = pending.pitch,
			fov = pending.fov,
			subjectPos = pending.subjectPos,
			lookAt = pending.lookAt,
			phase = pending.phase,
			isCutFrame = pending.isCutFrame,
			dt = pending.dt,
			cutFadeAlpha = pending.cutFadeAlpha,
			detonationFlashAlpha = pending.detonationFlashAlpha,
			projMatrix = Matrix4f(proj),
			viewRotationMatrix = Matrix4f(viewRotation),
			leadEntityId = pending.leadEntityId,
			activeBlastSize = pending.activeBlastSize,
			activeBlastAgeSecs = pending.activeBlastAgeSecs,
		)
		lastTelemetrySnapshot = telemetry
		for (listener in frameListeners) {
			listener.accept(telemetry)
		}
	}

	fun start(plan: CinePlan) {
		director = CinematicDirector(plan)
		prev = SceneSample()
		cur = SceneSample()
		ticks = 0
		shiftHeldAtStart = Minecraft.getInstance().options.keyShift.isDown
		// A press from before the cinematic must not skip it.
		while (RealisticTntClient.skipCinematicKey.consumeClick()) { /* drain */ }
		detonatedSeen = false
		detonationElapsedSecs = 0.0
		lift = 0.0
		liftInitialized = false
		lastFrameNanos = 0L
		fov = 64.0
		cutFade = 0.0
		detonationFlash = 0.0
		currentPhaseValue = null
		currentSubject = null
		hadPrevFrame = false
		hadLiveSubject = false
		prevChunkLoaded = false
		lastHurtTime = 0
		lastFramePose = null
		pendingTelemetry = null
		lastTelemetrySnapshot = null
	}

	fun onSync(sample: SceneSample) {
		if (director == null) return
		prev = cur
		cur = sample
	}

	/** Ends the camera; [notifyServer] true when the player asked to leave (the server then drops its anchor). */
	@JvmStatic
	fun end(notifyServer: Boolean) {
		if (director == null) return
		director = null
		shiftHeldAtStart = false
		detonatedSeen = false
		detonationElapsedSecs = 0.0
		lift = 0.0
		liftInitialized = false
		lastFrameNanos = 0L
		cutFade = 0.0
		detonationFlash = 0.0
		currentPhaseValue = null
		currentSubject = null
		hadPrevFrame = false
		hadLiveSubject = false
		prevChunkLoaded = false
		lastFramePose = null
		pendingTelemetry = null
		if (notifyServer && ClientPlayNetworking.canSend(CinematicEndPayload.TYPE)) {
			ClientPlayNetworking.send(CinematicEndPayload())
		}
	}

	/** Server said the cinematic is over. */
	fun onServerStop() = end(false)

	/** Start of each client tick: the leave keys. Returns true when the K key was consumed. */
	fun onStartTick(mc: Minecraft, menuKeyClicked: () -> Boolean): Boolean {
		if (director == null) return false
		ticks++
		if (!mc.options.keyShift.isDown) {
			shiftHeldAtStart = false
		}
		val player = mc.player
		val menuKey = menuKeyClicked()
		var skipKey = false
		while (RealisticTntClient.skipCinematicKey.consumeClick()) skipKey = true
		val leave = menuKey || skipKey ||
			mc.gui.screen() != null ||
			player == null || !player.isAlive ||
			(player.hurtTime > 0 && player.hurtTime > lastHurtTime) ||
			(!shiftHeldAtStart && mc.options.keyShift.isDown)
		lastHurtTime = player?.hurtTime ?: 0
		if (leave) end(true)
		return menuKey
	}

	private fun lerp(a: V3?, b: V3?, t: Double): V3? = if (a != null && b != null) a.lerp(b, t) else b

	private fun wrapDeg(d: Double): Double {
		var r = d % 360.0
		if (r > 180.0) r -= 360.0
		if (r < -180.0) r += 360.0
		return r
	}

	private fun resolveLiveEntity(level: ClientLevel, id: Int, partialTick: Float): V3? {
		if (id < 0) return null
		val entity = level.getEntity(id)?.takeIf { !it.isRemoved } ?: return null
		val pos = entity.getPosition(partialTick)
		return V3(pos.x, pos.y, pos.z)
	}

	private fun resolveFormationCenter(level: ClientLevel, plan: CinePlan, partialTick: Float): V3? {
		if (plan.formation <= 1 || CinematicShots.known(plan.id) != CinematicShots.SC500) return null
		var sx = 0.0
		var sy = 0.0
		var sz = 0.0
		var count = 0
		for (entity in level.entitiesForRendering()) {
			if (entity is StukaEntity && !entity.isRemoved) {
				val pos = entity.getPosition(partialTick)
				val dx = pos.x - plan.target.x
				val dz = pos.z - plan.target.z
				if (dx * dx + dz * dz <= 4000.0 * 4000.0) {
					sx += pos.x
					sy += pos.y
					sz += pos.z
					count++
				}
			}
		}
		return if (count > 0) V3(sx / count, sy / count, sz / count) else null
	}

	private fun buildLiveSample(level: ClientLevel, plan: CinePlan, partialTick: Float): Pair<SceneSample, ClientBlastManager.LiveBlastInfo?> {
		val liveLead = resolveLiveEntity(level, cur.leadId, partialTick) ?: cur.lead
		val livePayload = resolveLiveEntity(level, cur.payloadId, partialTick) ?: cur.payload
		val liveFormation = resolveFormationCenter(level, plan, partialTick) ?: cur.formationCenter

		val dim = level.dimension().identifier().toString()
		val liveBlast = ClientBlastManager.liveBlast(cur.blastId, dim)
			?: if (cur.detonated) ClientBlastManager.latestBlast(dim) else null
		val liveEffect = liveBlast?.center ?: cur.effect

		val sample = SceneSample(
			lead = liveLead,
			payload = livePayload,
			effect = liveEffect,
			released = cur.released,
			detonated = cur.detonated,
			effectAge = cur.effectAge,
			pending = cur.pending,
			leadId = cur.leadId,
			payloadId = cur.payloadId,
			blastId = cur.blastId,
			formationCenter = liveFormation,
		)
		return sample to liveBlast
	}

	private fun isCellBlocked(level: ClientLevel, pos: BlockPos): Boolean {
		if (!level.isInWorldBounds(pos) || !level.hasChunk(pos.x shr 4, pos.z shr 4)) return false
		val state = level.getBlockState(pos)
		return state.isSolidRender || !state.getCollisionShape(level, pos).isEmpty
	}

	private fun isEyeBlocked(level: ClientLevel, x: Double, y: Double, z: Double): Boolean {
		val mpos = BlockPos.MutableBlockPos()
		val yChecks = doubleArrayOf(y - 0.15, y, y + 0.25)
		val xyOffsets = doubleArrayOf(-0.25, 0.0, 0.25)
		for (dy in yChecks) {
			val by = floor(dy).toInt()
			for (ox in xyOffsets) {
				for (oz in xyOffsets) {
					if (ox != 0.0 && oz != 0.0) continue
					mpos.set(floor(x + ox).toInt(), by, floor(z + oz).toInt())
					if (isCellBlocked(level, mpos)) return true
				}
			}
		}
		return false
	}

	private fun sampleGroundHeight(level: ClientLevel, x: Double, z: Double): Double? {
		val offsets = doubleArrayOf(-1.2, 0.0, 1.2)
		var maxGround: Double? = null
		for (ox in offsets) {
			for (oz in offsets) {
				val bx = floor(x + ox).toInt()
				val bz = floor(z + oz).toInt()
				if (level.hasChunk(bx shr 4, bz shr 4)) {
					val h = level.getHeight(Heightmap.Types.MOTION_BLOCKING, bx, bz).toDouble()
					maxGround = if (maxGround == null) h else max(maxGround, h)
				}
			}
		}
		return maxGround
	}

	private fun applyTerrainClearance(
		mc: Minecraft,
		level: ClientLevel,
		rawEye: V3,
		lookAt: V3,
		subjectPos: V3,
		dt: Double,
		isCut: Boolean,
	): Pair<V3, Boolean> {
		val x = rawEye.x
		val z = rawEye.z
		var targetY = rawEye.y
		val eyeChunkLoaded = level.hasChunk(floor(x).toInt() shr 4, floor(z).toInt() shr 4)

		val groundY = sampleGroundHeight(level, x, z)
		if (groundY != null) {
			targetY = max(targetY, groundY + 2.2)
		}

		// Raycast from subject toward camera eye so terrain ridges / trees between them lift the lens cleanly.
		var startY = subjectPos.y
		val subjPos = BlockPos.MutableBlockPos(floor(subjectPos.x).toInt(), floor(startY).toInt(), floor(subjectPos.z).toInt())
		if (isCellBlocked(level, subjPos)) {
			startY += 1.25
		}
		val rayStart = Vec3(subjectPos.x, startY, subjectPos.z)
		val rayEnd = Vec3(x, targetY, z)
		if (rayStart.distanceToSqr(rayEnd) > 1.0) {
			val ctx = mc.player?.let {
				ClipContext(rayStart, rayEnd, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, it)
			} ?: ClipContext(rayStart, rayEnd, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty())
			val hit = level.clip(ctx)
			if (hit.type == HitResult.Type.BLOCK) {
				val hp = hit.blockPos
				val hitGround = if (level.hasChunk(hp.x shr 4, hp.z shr 4)) {
					level.getHeight(Heightmap.Types.MOTION_BLOCKING, hp.x, hp.z).toDouble()
				} else {
					hp.y + 1.0
				}
				val clearHitY = max(hitGround, hp.y + 1.0) + 2.2
				if (clearHitY - rawEye.y <= 28.0) {
					targetY = max(targetY, clearHitY)
				}
			}
		}

		val wantLift = max(0.0, targetY - rawEye.y)
		val distToLook = max(12.0, rawEye.distance(lookAt))
		val maxUpStep = distToLook * 1.15 * dt
		if (isCut || !liftInitialized) {
			lift = wantLift
			liftInitialized = true
		} else if (wantLift > lift) {
			val expLift = wantLift + (lift - wantLift) * exp(-dt / 0.25)
			lift = kotlin.math.min(expLift, lift + maxUpStep)
		} else {
			lift = wantLift + (lift - wantLift) * exp(-dt / 0.65)
		}

		var y = rawEye.y + lift
		val preClampY = y
		var guard = 0
		val maxSteps = ((level.maxY - level.minY) * 2).coerceAtLeast(512)
		while (guard++ < maxSteps && y < level.maxY && isEyeBlocked(level, x, y, z)) {
			y += 0.5
		}
		val chunkJustLoaded = hadPrevFrame && !prevChunkLoaded && eyeChunkLoaded
		prevChunkLoaded = eyeChunkLoaded
		var emergencySnap = false
		if (y > preClampY) {
			val pop = y - preClampY
			if (chunkJustLoaded && pop > 2.0) {
				lift = max(wantLift, y - rawEye.y)
				y = rawEye.y + lift
				emergencySnap = true
			} else {
				lift = y - rawEye.y
			}
		}
		return V3(x, y, z) to emergencySnap
	}

	/** Pose for this frame as [x, y, z, yaw, pitch] (and the field of view in [fov]), or null when inactive. */
	@JvmStatic
	fun frame(partialTick: Float): DoubleArray? {
		val dir = director ?: return null
		val mc = Minecraft.getInstance()
		val level = mc.level ?: return null

		if (mc.isPaused && lastFramePose != null) {
			lastFrameNanos = System.nanoTime()
			return lastFramePose
		}

		val now = System.nanoTime()
		val dt = if (lastFrameNanos == 0L) 1.0 / 60.0 else ((now - lastFrameNanos) / 1.0e9).coerceIn(1.0e-4, 0.05)
		lastFrameNanos = now

		val (liveSample, liveBlast) = buildLiveSample(level, dir.plan, partialTick)
		val hasLiveNow = liveSample.lead != null || liveSample.payload != null ||
			liveSample.effect != null || liveSample.formationCenter != null
		val firstLiveSnap = hadPrevFrame && !hadLiveSubject && hasLiveNow
		if (hasLiveNow) hadLiveSubject = true
		hadPrevFrame = true

		val pose = dir.step(liveSample, dt, effectAgeSecsOverride = liveBlast?.ageSecs)
		val (clearedEye, emergencySnap) = applyTerrainClearance(mc, level, pose.eye, pose.lookAt, pose.subjectPos, dt, pose.isCutFrame || firstLiveSnap)
		val isCut = pose.isCutFrame || firstLiveSnap || emergencySnap
		val rawAimYaw = CineMath.yawTo(pose.eye, pose.lookAt)
		val rawAimPitch = CineMath.pitchTo(pose.eye, pose.lookAt)
		val shakeYaw = wrapDeg(pose.yaw - rawAimYaw)
		val shakePitch = pose.pitch - rawAimPitch
		val finalYaw = CineMath.yawTo(clearedEye, pose.lookAt) + shakeYaw
		val finalPitch = (CineMath.pitchTo(clearedEye, pose.lookAt) + shakePitch).coerceIn(-89.9, 89.9)

		fov = pose.fov
		cutFade = pose.cutFadeAlpha
		detonationFlash = pose.detonationFlashAlpha
		currentPhaseValue = pose.phase
		currentSubject = pose.subjectPos

		if (liveSample.detonated) {
			if (!detonatedSeen) {
				detonatedSeen = true
				detonationElapsedSecs = if (liveSample.effectAge > 0) liveSample.effectAge / 20.0 else 0.0
			} else {
				detonationElapsedSecs += dt
			}
		}
		val blastSize = liveBlast?.size ?: dir.plan.size
		val blastAgeSecs = liveBlast?.ageSecs ?: if (liveSample.detonated) detonationElapsedSecs else 0.0

		pendingTelemetry = PendingTelemetry(
			eye = clearedEye,
			yaw = finalYaw,
			pitch = finalPitch,
			fov = fov,
			subjectPos = pose.subjectPos,
			lookAt = pose.lookAt,
			phase = pose.phase,
			isCutFrame = isCut,
			dt = dt,
			cutFadeAlpha = cutFade,
			detonationFlashAlpha = detonationFlash,
			leadEntityId = liveSample.leadId,
			activeBlastSize = blastSize,
			activeBlastAgeSecs = blastAgeSecs,
		)

		val out = doubleArrayOf(clearedEye.x, clearedEye.y, clearedEye.z, finalYaw, finalPitch)
		lastFramePose = out
		return out
	}

	@JvmStatic
	fun currentFov(): Float = fov.toFloat()

	/** Where the viewer is: the camera while a cinematic runs (for sounds and effect distances), else null. */
	fun viewerPos(): V3? {
		if (director == null) return null
		val c = Minecraft.getInstance().gameRenderer.mainCamera().position()
		return V3(c.x, c.y, c.z)
	}
}
