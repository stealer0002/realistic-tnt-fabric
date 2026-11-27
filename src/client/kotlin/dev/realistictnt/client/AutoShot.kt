package dev.realistictnt.client

import dev.realistictnt.RealisticTnt
import net.minecraft.client.Minecraft
import net.minecraft.client.Screenshot

/**
 * Debug-only test aid (Claude M17): with REALISTIC_TNT_AUTOSHOT set (or a file named `realistic_tnt_autoshot`
 * in the game directory, for dev runs where the environment does not reach the game JVM), the client
 * saves screenshots on a fixed
 * schedule after each blast and tsunami it hears of, so a dev run can be checked frame by frame
 * (shock ring against the real crater, shader wave against the real water) without anyone at the keys.
 * Off by default; never active in a normal game.
 */
object AutoShot {
	private val enabled: Boolean = System.getenv("REALISTIC_TNT_AUTOSHOT") != null ||
		java.io.File("realistic_tnt_autoshot").exists()

	private val BLAST_SHOTS = intArrayOf(4, 10, 18, 30, 50, 80, 140, 220, 340, 520, 800)
	private val WAVE_SHOTS = intArrayOf(10, 25, 40, 60, 90, 130, 180, 260)

	private val queue = ArrayList<Pair<Int, String>>()
	private var clock = 0

	fun onBlastSpawn(blastId: Long) {
		if (!enabled) return
		for (t in BLAST_SHOTS) queue.add(clock + t to "m17_blast${blastId}_t%03d".format(t))
	}

	fun onTsunamiSpawn(waveId: Int) {
		if (!enabled) return
		for (t in WAVE_SHOTS) queue.add(clock + t to "m17_wave${waveId}_t%03d".format(t))
	}

	fun onClientTick(client: Minecraft) {
		if (!enabled) return
		clock++
		if (queue.isEmpty()) return
		val due = queue.filter { it.first <= clock }
		if (due.isEmpty()) return
		queue.removeAll(due.toSet())
		for ((_, name) in due) {
			try {
				Screenshot.grab(client.gameDirectory, "$name.png", client.gameRenderer.mainRenderTarget(), 1) { msg ->
					RealisticTnt.LOGGER.info("[realistic_tnt] autoshot {}: {}", name, msg.string)
				}
			} catch (t: Throwable) {
				RealisticTnt.LOGGER.warn("[realistic_tnt] autoshot {} failed: {}", name, t.toString())
			}
		}
	}
}
