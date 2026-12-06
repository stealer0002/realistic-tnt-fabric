package dev.realistictnt.client

import java.util.Arrays
import kotlin.math.max

/**
 * Lightweight client-side performance profiler for measuring frame rate, render-pass timings,
 * client tick overhead, falling-entity peaks, and GPU/texture allocations per QA window.
 */
object ClientPerfProfiler {
	data class ClientPerfSnapshot(
		@JvmField val frames: Long,
		@JvmField val avgFps: Double,
		@JvmField val minFps: Double,
		@JvmField val onePercentLowFps: Double,
		@JvmField val avgFrameMs: Double,
		@JvmField val worstFrameMs: Double,
		@JvmField val p99FrameMs: Double,
		@JvmField val avgRenderMs: Double,
		@JvmField val maxRenderMs: Double,
		@JvmField val shockwaveCalls: Long,
		@JvmField val avgShockwaveMs: Double,
		@JvmField val maxShockwaveMs: Double,
		@JvmField val blastTickCalls: Long,
		@JvmField val avgClientBlastTickMs: Double,
		@JvmField val maxClientBlastTickMs: Double,
		@JvmField val exploredMapCalls: Long,
		@JvmField val avgExploredMapMs: Double,
		@JvmField val maxExploredMapMs: Double,
		@JvmField val holoPanelCalls: Long,
		@JvmField val avgHoloPanelMs: Double,
		@JvmField val maxHoloPanelMs: Double,
		@JvmField val peakFallingEntities: Int,
		@JvmField val shockwaveAllocCount: Long,
		@JvmField val mapUploadCount: Long,
	)

	private const val MAX_FRAME_SAMPLES = 32768

	private var prevFrameStartNanos: Long = 0L
	private var currentRenderStartNanos: Long = 0L

	private var frameCount: Long = 0L
	private var frameIntervalTotalNs: Long = 0L
	private var worstFrameIntervalNs: Long = 0L
	private val frameIntervalSamplesNs = LongArray(MAX_FRAME_SAMPLES)
	private var frameSampleCount: Int = 0
	private var frameSampleCursor: Int = 0

	private var renderBodyCount: Long = 0L
	private var renderBodyTotalNs: Long = 0L
	private var renderBodyMaxNs: Long = 0L

	private var shockwaveCalls: Long = 0L
	private var shockwaveTotalNs: Long = 0L
	private var shockwaveMaxNs: Long = 0L

	private var blastTickCalls: Long = 0L
	private var blastTickTotalNs: Long = 0L
	private var blastTickMaxNs: Long = 0L

	private var exploredMapCalls: Long = 0L
	private var exploredMapTotalNs: Long = 0L
	private var exploredMapMaxNs: Long = 0L

	private var holoPanelCalls: Long = 0L
	private var holoPanelTotalNs: Long = 0L
	private var holoPanelMaxNs: Long = 0L

	private var peakFallingEntities: Int = 0
	private var shockwaveAllocCount: Long = 0L
	private var mapUploadCount: Long = 0L

	@JvmStatic
	@Synchronized
	fun resetWindow() {
		prevFrameStartNanos = 0L
		currentRenderStartNanos = 0L
		frameCount = 0L
		frameIntervalTotalNs = 0L
		worstFrameIntervalNs = 0L
		frameSampleCount = 0
		frameSampleCursor = 0
		renderBodyCount = 0L
		renderBodyTotalNs = 0L
		renderBodyMaxNs = 0L
		shockwaveCalls = 0L
		shockwaveTotalNs = 0L
		shockwaveMaxNs = 0L
		blastTickCalls = 0L
		blastTickTotalNs = 0L
		blastTickMaxNs = 0L
		exploredMapCalls = 0L
		exploredMapTotalNs = 0L
		exploredMapMaxNs = 0L
		holoPanelCalls = 0L
		holoPanelTotalNs = 0L
		holoPanelMaxNs = 0L
		peakFallingEntities = 0
		shockwaveAllocCount = 0L
		mapUploadCount = 0L
	}

	@JvmStatic
	fun onFrameStart() {
		val now = System.nanoTime()
		currentRenderStartNanos = now
		val prev = prevFrameStartNanos
		prevFrameStartNanos = now
		if (prev > 0L) {
			val delta = max(1L, now - prev)
			frameCount++
			frameIntervalTotalNs += delta
			if (delta > worstFrameIntervalNs) worstFrameIntervalNs = delta
			frameIntervalSamplesNs[frameSampleCursor] = delta
			frameSampleCursor = (frameSampleCursor + 1) % MAX_FRAME_SAMPLES
			if (frameSampleCount < MAX_FRAME_SAMPLES) frameSampleCount++
		}
	}

	@JvmStatic
	fun onFrameEnd() {
		val start = currentRenderStartNanos
		if (start <= 0L) return
		val elapsed = max(0L, System.nanoTime() - start)
		renderBodyCount++
		renderBodyTotalNs += elapsed
		if (elapsed > renderBodyMaxNs) renderBodyMaxNs = elapsed
	}

	@JvmStatic
	fun recordShockwaveNs(ns: Long) {
		val safe = max(0L, ns)
		shockwaveCalls++
		shockwaveTotalNs += safe
		if (safe > shockwaveMaxNs) shockwaveMaxNs = safe
	}

	@JvmStatic
	fun recordShockwaveAlloc() {
		shockwaveAllocCount++
	}

	@JvmStatic
	fun recordClientBlastTickNs(ns: Long) {
		val safe = max(0L, ns)
		blastTickCalls++
		blastTickTotalNs += safe
		if (safe > blastTickMaxNs) blastTickMaxNs = safe
	}

	@JvmStatic
	fun recordExploredMapNs(ns: Long) {
		val safe = max(0L, ns)
		exploredMapCalls++
		exploredMapTotalNs += safe
		if (safe > exploredMapMaxNs) exploredMapMaxNs = safe
	}

	@JvmStatic
	fun recordHoloPanelNs(ns: Long) {
		val safe = max(0L, ns)
		holoPanelCalls++
		holoPanelTotalNs += safe
		if (safe > holoPanelMaxNs) holoPanelMaxNs = safe
	}

	@JvmStatic
	fun recordMapUpload() {
		mapUploadCount++
	}

	@JvmStatic
	fun recordFallingCount(count: Int) {
		if (count > peakFallingEntities) peakFallingEntities = count
	}

	@JvmStatic
	@Synchronized
	fun snapshot(): ClientPerfSnapshot {
		val avgFrameMs = if (frameCount > 0L) (frameIntervalTotalNs / 1.0e6) / frameCount else 0.0
		val worstFrameMs = worstFrameIntervalNs / 1.0e6
		val p99FrameMs = computeP99Ms()
		val avgFps = if (avgFrameMs > 0.0) 1000.0 / avgFrameMs else 0.0
		val minFps = if (worstFrameMs > 0.0) 1000.0 / worstFrameMs else 0.0
		val onePercentLowFps = if (p99FrameMs > 0.0) 1000.0 / p99FrameMs else 0.0

		return ClientPerfSnapshot(
			frames = frameCount,
			avgFps = avgFps,
			minFps = minFps,
			onePercentLowFps = onePercentLowFps,
			avgFrameMs = avgFrameMs,
			worstFrameMs = worstFrameMs,
			p99FrameMs = p99FrameMs,
			avgRenderMs = if (renderBodyCount > 0L) (renderBodyTotalNs / 1.0e6) / renderBodyCount else 0.0,
			maxRenderMs = renderBodyMaxNs / 1.0e6,
			shockwaveCalls = shockwaveCalls,
			avgShockwaveMs = if (shockwaveCalls > 0L) (shockwaveTotalNs / 1.0e6) / shockwaveCalls else 0.0,
			maxShockwaveMs = shockwaveMaxNs / 1.0e6,
			blastTickCalls = blastTickCalls,
			avgClientBlastTickMs = if (blastTickCalls > 0L) (blastTickTotalNs / 1.0e6) / blastTickCalls else 0.0,
			maxClientBlastTickMs = blastTickMaxNs / 1.0e6,
			exploredMapCalls = exploredMapCalls,
			avgExploredMapMs = if (exploredMapCalls > 0L) (exploredMapTotalNs / 1.0e6) / exploredMapCalls else 0.0,
			maxExploredMapMs = exploredMapMaxNs / 1.0e6,
			holoPanelCalls = holoPanelCalls,
			avgHoloPanelMs = if (holoPanelCalls > 0L) (holoPanelTotalNs / 1.0e6) / holoPanelCalls else 0.0,
			maxHoloPanelMs = holoPanelMaxNs / 1.0e6,
			peakFallingEntities = peakFallingEntities,
			shockwaveAllocCount = shockwaveAllocCount,
			mapUploadCount = mapUploadCount,
		)
	}

	private fun computeP99Ms(): Double {
		if (frameSampleCount <= 0) return 0.0
		val copy = frameIntervalSamplesNs.copyOf(frameSampleCount)
		Arrays.sort(copy)
		val idx = ((frameSampleCount - 1) * 99) / 100
		return copy[idx] / 1.0e6
	}
}
