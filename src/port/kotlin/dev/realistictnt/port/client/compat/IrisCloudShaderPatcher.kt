package dev.realistictnt.port.client.compat

import java.util.concurrent.ConcurrentHashMap

/**
 * Patches Iris-transformed fragment shaders for supported shaderpacks so cloud
 * density functions sample shifted coordinates and scale density around active
 * blast shockwaves.
 */
object IrisCloudShaderPatcher {
	data class PatchResult(
		val source: String,
		val patched: Boolean,
		val matchedRules: Set<String>,
	)

	private data class FunctionBody(
		val headerStart: Int,
		val bodyStart: Int,
		val bodyEnd: Int,
		val match: MatchResult,
	)

	private data class Edit(
		val start: Int,
		val end: Int,
		val replacement: String,
	)

	private data class RuleApplication(
		val ruleId: String,
		val earliestFunctionStart: Int,
		val edits: List<Edit>,
	)

	private fun interface PatchRule {
		fun apply(source: String): RuleApplication?
	}

	private const val PATCH_MARKER = "// realistic_tnt:iris_cloud_patch"
	private val formattingCodeRegex = Regex("§[0-9A-FK-ORa-fk-or]")
	private val zeroLiteralRegex = Regex("(?:0(?:\\.0*)?|\\.0+)f?")
	private val returnStmtRegex = Regex("""\breturn\s+([^;]+);""")

	// Pure GLSL 1.20+ compatible helpers; must be inserted after #version/#extension/uniforms
	// and immediately before the first patched function.
	private val glslHelperBlock = """
		$PATCH_MARKER
		uniform vec4 realisticTntWave0Pos;
		uniform vec4 realisticTntWave0Meta;
		uniform vec4 realisticTntWave1Pos;
		uniform vec4 realisticTntWave1Meta;
		uniform vec4 realisticTntWave2Pos;
		uniform vec4 realisticTntWave2Meta;

		float _rtntHash(vec2 p) {
		    return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453);
		}

		float _rtntNoise2(vec2 p) {
		    vec2 i = floor(p);
		    vec2 f = fract(p);
		    vec2 u = f * f * (3.0 - 2.0 * f);
		    float a = _rtntHash(i);
		    float b = _rtntHash(i + vec2(1.0, 0.0));
		    float c = _rtntHash(i + vec2(0.0, 1.0));
		    float d = _rtntHash(i + vec2(1.0, 1.0));
		    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
		}

		float _rtntFbm2(vec2 p) {
		    return 0.65 * _rtntNoise2(p) + 0.35 * _rtntNoise2(p * 2.13 + vec2(17.3, 9.7));
		}

		vec3 _rtntApplyWave(vec3 relPos, float yScale, vec4 wavePos, vec4 waveMeta, inout float densMult) {
		    float cfg = waveMeta.w;
		    float s = waveMeta.x;
		    float recovery = waveMeta.y;
		    if (cfg <= 0.001 || s <= 0.001 || recovery <= 0.001) {
		        return vec3(0.0);
		    }
		    // Pos.y carries the gap between the blast center and the vanilla cloud height, so every pack
		    // reacts like vanilla clouds whatever altitude or coordinate frame it draws its clouds in.
		    float base = s * 6.0;
		    // The hole keeps its size; the sweep (push + thinning) reaches further for big blasts, so the shock
		    // carries the low and mid clouds it visibly passes instead of only opening the sky overhead.
		    float reach = base * max(1.0, sqrt(s / 24.0));
		    vec3 delta = vec3(relPos.x - wavePos.x, 0.0, relPos.z - wavePos.z);
		    float dist = length(vec2(length(delta.xz), wavePos.y));
		    float front = wavePos.w;
		    float behind = front - dist;
		    if (behind <= 0.0 || dist >= reach) {
		        return vec3(0.0);
		    }
		    float age = max(waveMeta.z, 0.0);
		    float coast = 1.0 - exp(-age / max(4.0, sqrt(s) * 1.1));
		    float holeRadius = min(front * 0.82, base * 0.52 * (0.68 + 0.32 * coast));
		    float turb = _rtntFbm2(delta.xz / max(1.0, s * 0.42));
		    float edgeJitter = (turb - 0.5) * s * 0.45;
		    float softEdge = max(1.0, s * 0.42);
		    float holeMask = 1.0 - smoothstep(holeRadius - softEdge, holeRadius + softEdge, dist + edgeJitter);
		    float outerBand = smoothstep(holeRadius * 0.65, holeRadius + softEdge, dist) * (1.0 - smoothstep(reach * 0.72, reach, dist));
		    float wispyDissolve = outerBand * clamp(0.45 + 0.4 * coast, 0.0, 0.9) * smoothstep(0.15, 0.7, turb);
		    float healMask = smoothstep(0.0, 0.85, recovery + (turb - 0.5) * 0.45 * (1.0 - recovery));
		    float amp = clamp(min(cfg, 1.5), 0.0, 1.5);
		    float clearAmount = clamp((holeMask * 0.96 + wispyDissolve * 0.72) * healMask * min(amp, 1.0), 0.0, 1.0);
		    densMult *= (1.0 - clearAmount);
		    float outwardProgress = 1.0 - exp(-behind / max(1.0, s * 0.85));
		    float radialPushEnv = 1.0 - smoothstep(0.35 * reach, reach, dist);
		    float pushMag = s * 1.1 * radialPushEnv * outwardProgress * sqrt(recovery) * min(cfg, 2.0);
		    return (delta / max(length(delta.xz), 1.0)) * pushMag;
		}

		vec3 _rtntCloudShift(vec3 relPos, float yScale, out float densMult) {
		    densMult = 1.0;
		    if (realisticTntWave0Meta.w <= 0.001 && realisticTntWave1Meta.w <= 0.001 && realisticTntWave2Meta.w <= 0.001) {
		        return vec3(0.0);
		    }
		    vec3 shift = _rtntApplyWave(relPos, yScale, realisticTntWave0Pos, realisticTntWave0Meta, densMult);
		    shift += _rtntApplyWave(relPos, yScale, realisticTntWave1Pos, realisticTntWave1Meta, densMult);
		    shift += _rtntApplyWave(relPos, yScale, realisticTntWave2Pos, realisticTntWave2Meta, densMult);
		    densMult = clamp(densMult, 0.0, 1.05);
		    return shift;
		}
	""".trimIndent() + "\n\n"

	private val blissAltostratusHeader = Regex("""\bfloat\s+GetAltostratusDensity\s*\(\s*(?:in\s+)?vec3\s+(\w+)\s*\)\s*\{""")
	private val blissCumulusHeader = Regex("""\bfloat\s+GetCumulusDensity\s*\(\s*(?:in\s+)?int\s+\w+\s*,\s*(?:in\s+)?vec3\s+(\w+)\s*,\s*(?:in\s+)?int\s+\w+\s*,\s*(?:in\s+)?float\s+\w+\s*,\s*(?:in\s+)?float\s+\w+\s*\)\s*\{""")
	private val chocapicDensityHeader = Regex("""\bfloat\s+getCloudDensity\s*\(\s*(?:in\s+)?vec3\s+(\w+)\s*,\s*(?:in\s+)?int\s+\w+\s*\)\s*\{""")
	private val chocapicCirrusHeader = Regex("""\bfloat\s+cirrusClouds\s*\(\s*(?:in\s+)?vec3\s+(\w+)\s*\)\s*\{""")
	private val complementaryHeader = Regex("""\bvec4\s+GetVolumetricClouds\s*\([^)]+\)\s*\{""")
	private val complementaryUnboundCall = Regex("""\bfloat\s+cloudNoise\s*=\s*GetCloudNoise\s*\(\s*(\w+)\s*,\s*(\w+)\s*,\s*(\w+)\s*,\s*(\w+)\.y\s*\)\s*;""")
	private val complementaryReimaginedCall = Regex("""\bif\s*\(\s*GetCloudNoise\s*\(\s*(\w+)\s*,\s*(\w+)\s*,\s*(\w+)\s*\)\s*\)\s*\{""")
	private val complementaryReimaginedAlpha = Regex("""\bvolumetricClouds\.a\s*=\s*([^;]+);""")
	private val photonCumulusHeader = Regex("""\bfloat\s+clouds_cumulus_density\s*\(\s*(?:in\s+)?vec3\s+(\w+)\s*\)\s*\{""")
	private val photonAltocumulusHeader = Regex("""\bfloat\s+clouds_altocumulus_density\s*\(\s*(?:in\s+)?vec3\s+(\w+)\s*\)\s*\{""")
	private val photonCongestusHeader = Regex("""\bfloat\s+clouds_cumulus_congestus_density\s*\(\s*(?:in\s+)?vec3\s+(\w+)\s*\)\s*\{""")
	private val photonBlockyHeader = Regex("""\bfloat\s+blocky_clouds_density\s*\(\s*(?:in\s+)?vec3\s+(\w+)\s*,\s*(?:in\s+)?float\s+\w+\s*,\s*(?:in\s+)?float\s+\w+\s*\)\s*\{""")
	private val photonEyeScaleRegex1 = Regex("""(\d+(?:\.\d*)?f?)\s*\*\s*\(\s*eyeAltitude\s*-\s*\(?\s*(-?\d+(?:\.\d*)?f?)\s*\)?\s*\)""")
	private val photonEyeScaleRegex2 = Regex("""\(\s*[^;]*eyeAltitude\s*-\s*\(?\s*(-?\d+(?:\.\d*)?f?)\s*\)?\s*\)\s*(?:\.\w+\s*)?\*\s*(\d+(?:\.\d*)?f?)""")
	private val photonCamScaleRegex = Regex("""\bcameraPosition\.xz\s*\*\s*(\d+(?:\.\d*)?f?)""")
	private val photonShadowExtentRegex = Regex("""\bcloud_shadow_extent\s*=\s*256(?:\.0*)?f?\s*/\s*\(\s*(\d+(?:\.\d*)?f?)\s*/\s*10(?:\.0*)?f?\s*\)""")
	private val photonSeaLevelRegex = Regex("""\beyeAltitude\s*-\s*\(?\s*(-?\d+(?:\.\d*)?f?)\s*\)?""")
	private val sildur2dHeader = Regex("""\bvec3\s+funClouds2D\s*\([^)]+\)\s*\{""")
	private val sildur2dIntersection = Regex("""\bvec3\s+intersection\s*=\s*([^;]+);""")
	private val sildur2dCl = Regex("""\bfloat\s+cl\s*=\s*([^;]+);""")
	private val sildur3dHeader = Regex("""\bvec3\s+funClouds3D\s*\([^)]+\)\s*\{""")
	private val sildur3dSamplePos = Regex("""\bvec3\s+samplePos\s*=\s*progress_view\s*\*\s*([^+;]+)\s*\+\s*frameTimeCounter\s*\*\s*timeVec\s*;""")
	private val sildur3dCloud = Regex("""\bfloat\s+cloud\s*=\s*([^;]+);""")
	private val solasVolumetricHeader = Regex("""\bvoid\s+computeVolumetricClouds\s*\([^)]+\)\s*\{""")
	private val solasVolumetricCoord = Regex("""\bvec2\s+cloudCoord\s*=\s*rayPos\.xz\s*/\s*scale\s*;""")
	private val solasVolumetricNoise = Regex("""\bnoise\s*\*=\s*attenuation\s*\*\s*step\s*\(\s*xzNormalizedDistance\s*,\s*fadeEnd\s*\)\s*;""")
	private val solasPlanarHeader = Regex("""\bvoid\s+drawPlanarClouds\s*\([^)]+\)\s*\{""")
	private val solasPlanarBlock = Regex("""\bvec2\s+coord\s*=\s*([^;]+);\s*vec3\s+worldLightVec\s*=\s*([^;]+);\s*float\s+noise\s*=\s*(samplePlanarCloudNoise\s*\([^;]+)\s*;\s*float\s+lightingNoise\s*=\s*(samplePlanarCloudNoise\s*\([^;]+)\s*;""")
	private val astraLexHeader = Regex("""\bvec4\s+DrawCloud\s*\([^)]+\)\s*\{""")
	private val astraLexCoord = Regex("""\bvec2\s+coord\s*=\s*(cameraPosition\.xz\s*\*[^;]+);""")
	private val astraLexNoise = Regex("""\bnoise\s*=\s*noise\s*/\s*sqrt\s*\(\s*pow2\s*\(\s*noise\s*\)\s*\+\s*1(?:\.0*)?f?\s*\)\s*;""")

	private val rules: List<PatchRule> = listOf(
		densityFunctionRule("bliss_altostratus", blissAltostratusHeader, yScale = "0.02", horizontalOnlyShift = false),
		densityFunctionRule("bliss_cumulus", blissCumulusHeader, yScale = "0.12", horizontalOnlyShift = false),
		densityFunctionRule("chocapic_cloud_density", chocapicDensityHeader, yScale = "0.015", horizontalOnlyShift = false),
		densityFunctionRule("chocapic_cirrus", chocapicCirrusHeader, yScale = "0.005", horizontalOnlyShift = true),
		PatchRule { source -> patchComplementaryUnbound(source) },
		PatchRule { source -> patchComplementaryReimagined(source) },
		photonAtmosphereRule("photon_cumulus", photonCumulusHeader, yScale = "0.12"),
		photonAtmosphereRule("photon_altocumulus", photonAltocumulusHeader, yScale = "0.05"),
		photonAtmosphereRule("photon_congestus", photonCongestusHeader, yScale = "0.15"),
		densityFunctionRule("photon_blocky", photonBlockyHeader, yScale = "0.12", horizontalOnlyShift = true),
		PatchRule { source -> patchSildur2d(source) },
		PatchRule { source -> patchSildur3d(source) },
		PatchRule { source -> patchSolasVolumetric(source) },
		PatchRule { source -> patchSolasPlanar(source) },
		PatchRule { source -> patchAstraLex(source) },
	)

	private val patchedPackRules = ConcurrentHashMap<String, MutableSet<String>>()

	fun patchFragment(programName: String, fragmentSource: String): PatchResult {
		if (fragmentSource.isBlank() || containsPatchedMarker(fragmentSource)) {
			return PatchResult(fragmentSource, patched = false, matchedRules = emptySet())
		}

		val applications = rules.mapNotNull { it.apply(fragmentSource) }
		if (applications.isEmpty()) {
			return PatchResult(fragmentSource, patched = false, matchedRules = emptySet())
		}

		val allEdits = applications.flatMap { it.edits }
		val earliestStart = applications.minOf { it.earliestFunctionStart }
		if (allEdits.isEmpty()) {
			return PatchResult(fragmentSource, patched = false, matchedRules = emptySet())
		}

		// Apply body edits back-to-front (all sit after earliestStart), then insert helpers before the first patched function.
		val sb = StringBuilder(fragmentSource)
		for (edit in allEdits.sortedWith(compareByDescending<Edit> { it.start }.thenByDescending { it.end })) {
			sb.replace(edit.start, edit.end, edit.replacement)
		}
		sb.insert(earliestStart, glslHelperBlock)

		val matched = applications.map { it.ruleId }.toCollection(LinkedHashSet())
		return PatchResult(sb.toString(), patched = true, matchedRules = matched)
	}

	fun markPackPatched(packName: String?, rules: Set<String>) {
		val key = normalizePackKey(packName) ?: return
		if (rules.isEmpty()) return
		val entry = patchedPackRules.computeIfAbsent(key) { LinkedHashSet() }
		synchronized(entry) {
			entry.addAll(rules)
		}
	}

	fun clearPackState(packName: String?) {
		val key = normalizePackKey(packName) ?: return
		patchedPackRules.remove(key)
	}

	fun isPackNativelyPatched(packName: String?): Boolean {
		val key = normalizePackKey(packName) ?: return false
		val entry = patchedPackRules[key] ?: return false
		synchronized(entry) {
			return entry.isNotEmpty()
		}
	}

	fun patchedRulesFor(packName: String?): Set<String> {
		val key = normalizePackKey(packName) ?: return emptySet()
		val entry = patchedPackRules[key] ?: return emptySet()
		synchronized(entry) {
			return entry.toSet()
		}
	}

	fun containsPatchedMarker(fragmentSource: String?): Boolean {
		if (fragmentSource.isNullOrEmpty()) return false
		return fragmentSource.contains(PATCH_MARKER) || fragmentSource.contains("_rtntCloudShift")
	}

	private fun normalizePackKey(packName: String?): String? {
		if (packName.isNullOrBlank()) return null
		val cleaned = packName.replace(formattingCodeRegex, "").trim().lowercase()
		return cleaned.ifBlank { null }
	}

	private fun densityFunctionRule(
		ruleId: String,
		headerRegex: Regex,
		yScale: String,
		horizontalOnlyShift: Boolean,
	): PatchRule = PatchRule { source ->
		val bodies = findFunctionBodies(source, headerRegex)
		if (bodies.isEmpty()) return@PatchRule null
		val edits = mutableListOf<Edit>()
		for (fn in bodies) {
			val posParam = fn.match.groupValues[1]
			val shiftLine = if (horizontalOnlyShift) "$posParam.xz -= _rtntSh.xz;" else "$posParam -= _rtntSh;"
			val prologue = "\n    float _rtntDens;\n    vec3 _rtntSh = _rtntCloudShift($posParam - cameraPosition, $yScale, _rtntDens);\n    $shiftLine\n"
			edits += Edit(fn.bodyStart, fn.bodyStart, prologue)
			for (ret in findOutsideComments(source, fn.bodyStart, fn.bodyEnd, returnStmtRegex)) {
				val expr = ret.groupValues[1].trim()
				if (!zeroLiteralRegex.matches(expr)) {
					edits += Edit(ret.range.first, ret.range.last + 1, "return max(($expr) * _rtntDens, 0.0);")
				}
			}
		}
		RuleApplication(ruleId, bodies.minOf { it.headerStart }, edits)
	}

	private fun photonAtmosphereRule(
		ruleId: String,
		headerRegex: Regex,
		yScale: String,
	): PatchRule = PatchRule { source ->
		val bodies = findFunctionBodies(source, headerRegex)
		if (bodies.isEmpty()) return@PatchRule null
		val (cloudsScale, seaLevel) = extractPhotonCloudConstants(source)
		val edits = mutableListOf<Edit>()
		for (fn in bodies) {
			val posParam = fn.match.groupValues[1]
			val prologue = "\n    float _rtntDens;\n    vec3 _rtntRel = ($posParam - vec3(0.0, planet_radius + $cloudsScale * (eyeAltitude - ($seaLevel)), 0.0)) / $cloudsScale;\n    vec3 _rtntSh = _rtntCloudShift(_rtntRel, $yScale, _rtntDens);\n    $posParam.xz -= _rtntSh.xz * $cloudsScale;\n"
			edits += Edit(fn.bodyStart, fn.bodyStart, prologue)
			for (ret in findOutsideComments(source, fn.bodyStart, fn.bodyEnd, returnStmtRegex)) {
				val expr = ret.groupValues[1].trim()
				if (!zeroLiteralRegex.matches(expr)) {
					edits += Edit(ret.range.first, ret.range.last + 1, "return max(($expr) * _rtntDens, 0.0);")
				}
			}
		}
		RuleApplication(ruleId, bodies.minOf { it.headerStart }, edits)
	}

	private fun extractPhotonCloudConstants(source: String): Pair<String, String> {
		val eye1 = photonEyeScaleRegex1.find(source)
		if (eye1 != null) {
			return normalizeFloatLiteral(eye1.groupValues[1]) to normalizeFloatLiteral(eye1.groupValues[2])
		}
		val eye2 = photonEyeScaleRegex2.find(source)
		if (eye2 != null) {
			return normalizeFloatLiteral(eye2.groupValues[2]) to normalizeFloatLiteral(eye2.groupValues[1])
		}
		val scaleMatch = photonCamScaleRegex.find(source) ?: photonShadowExtentRegex.find(source)
		val scale = scaleMatch?.groupValues?.get(1)?.let(::normalizeFloatLiteral) ?: "10.0"
		val sea = photonSeaLevelRegex.find(source)?.groupValues?.get(1)?.let(::normalizeFloatLiteral) ?: "63.0"
		return scale to sea
	}

	private fun normalizeFloatLiteral(raw: String): String {
		val cleaned = raw.trim().removeSuffix("f")
		return if ('.' in cleaned || 'e' in cleaned || 'E' in cleaned) cleaned else "$cleaned.0"
	}

	private fun patchComplementaryUnbound(source: String): RuleApplication? {
		val bodies = findFunctionBodies(source, complementaryHeader)
		if (bodies.isEmpty()) return null
		val edits = mutableListOf<Edit>()
		var earliest = Int.MAX_VALUE
		for (fn in bodies) {
			val calls = findOutsideComments(source, fn.bodyStart, fn.bodyEnd, complementaryUnboundCall)
			if (calls.isEmpty()) continue
			earliest = minOf(earliest, fn.headerStart)
			for (call in calls) {
				val tracePos = call.groupValues[1]
				val alt = call.groupValues[2]
				val lxz = call.groupValues[3]
				val playerPos = call.groupValues[4]
				val replacement = """
					float _rtntDens;
					vec3 _rtntSh = _rtntCloudShift($playerPos, 0.12, _rtntDens);
					float cloudNoise = GetCloudNoise($tracePos - _rtntSh, $alt, $lxz, $playerPos.y - _rtntSh.y) * _rtntDens;
				""".trimIndent()
				edits += Edit(call.range.first, call.range.last + 1, replacement)
			}
		}
		return if (edits.isEmpty()) null else RuleApplication("complementary_unbound", earliest, edits)
	}

	private fun patchComplementaryReimagined(source: String): RuleApplication? {
		val bodies = findFunctionBodies(source, complementaryHeader)
		if (bodies.isEmpty()) return null
		val edits = mutableListOf<Edit>()
		var earliest = Int.MAX_VALUE
		for (fn in bodies) {
			val calls = findOutsideComments(source, fn.bodyStart, fn.bodyEnd, complementaryReimaginedCall)
			if (calls.isEmpty()) continue
			earliest = minOf(earliest, fn.headerStart)
			for (call in calls) {
				val tracePos = call.groupValues[1]
				val tracePosM = call.groupValues[2]
				val alt = call.groupValues[3]
				val relRegex = Regex("""\bvec3\s+(\w+)\s*=\s*${Regex.escape(tracePos)}\s*-\s*(\w+)\s*;""")
				val playerPosExpr = findOutsideComments(source, fn.bodyStart, call.range.first, relRegex)
					.lastOrNull()?.groupValues?.get(1) ?: "$tracePos - cameraPos"
				val replacement = """
					float _rtntDens;
					vec3 _rtntSh = _rtntCloudShift($playerPosExpr, 0.12, _rtntDens);
					if (_rtntDens > 0.04 && GetCloudNoise($tracePos - _rtntSh, $tracePosM, $alt)) {
				""".trimIndent()
				edits += Edit(call.range.first, call.range.last + 1, replacement)

				val ifBodyEnd = findMatchingBrace(source, call.range.last)
				if (ifBodyEnd > call.range.last) {
					for (alpha in findOutsideComments(source, call.range.last + 1, ifBodyEnd, complementaryReimaginedAlpha)) {
						val expr = alpha.groupValues[1].trim()
						edits += Edit(
							alpha.range.first,
							alpha.range.last + 1,
							"volumetricClouds.a = min(($expr) * smoothstep(0.04, 0.95, _rtntDens), 1.0);",
						)
					}
				}
			}
		}
		return if (edits.isEmpty()) null else RuleApplication("complementary_reimagined", earliest, edits)
	}

	private fun patchSildur2d(source: String): RuleApplication? {
		val bodies = findFunctionBodies(source, sildur2dHeader)
		if (bodies.isEmpty()) return null
		val edits = mutableListOf<Edit>()
		var earliest = Int.MAX_VALUE
		for (fn in bodies) {
			val inter = findOutsideComments(source, fn.bodyStart, fn.bodyEnd, sildur2dIntersection).firstOrNull() ?: continue
			val cl = findOutsideComments(source, fn.bodyStart, fn.bodyEnd, sildur2dCl).firstOrNull() ?: continue
			earliest = minOf(earliest, fn.headerStart)
			edits += Edit(
				inter.range.first,
				inter.range.last + 1,
				"""
				vec3 intersection = ${inter.groupValues[1].trim()};
				float _rtntDens;
				vec3 _rtntSh = _rtntCloudShift(intersection, 0.04, _rtntDens);
				intersection -= _rtntSh * 2.0;
				""".trimIndent(),
			)
			edits += Edit(
				cl.range.first,
				cl.range.last + 1,
				"float cl = clamp((${cl.groupValues[1].trim()}) * _rtntDens, 0.0, 1.0);",
			)
		}
		return if (edits.isEmpty()) null else RuleApplication("sildur_clouds_2d", earliest, edits)
	}

	private fun patchSildur3d(source: String): RuleApplication? {
		val bodies = findFunctionBodies(source, sildur3dHeader)
		if (bodies.isEmpty()) return null
		val edits = mutableListOf<Edit>()
		var earliest = Int.MAX_VALUE
		for (fn in bodies) {
			val sample = findOutsideComments(source, fn.bodyStart, fn.bodyEnd, sildur3dSamplePos).firstOrNull() ?: continue
			val cloud = findOutsideComments(source, fn.bodyStart, fn.bodyEnd, sildur3dCloud).firstOrNull() ?: continue
			earliest = minOf(earliest, fn.headerStart)
			val scaleExpr = sample.groupValues[1].trim()
			edits += Edit(
				sample.range.first,
				sample.range.last + 1,
				"""
				float _rtntDens;
				vec3 _rtntSh = _rtntCloudShift(progress_view - cameraPosition, 0.10, _rtntDens);
				vec3 samplePos = (progress_view - _rtntSh) * $scaleExpr + frameTimeCounter * timeVec;
				""".trimIndent(),
			)
			edits += Edit(
				cloud.range.first,
				cloud.range.last + 1,
				"float cloud = (${cloud.groupValues[1].trim()}) * _rtntDens;",
			)
		}
		return if (edits.isEmpty()) null else RuleApplication("sildur_clouds_3d", earliest, edits)
	}

	private fun patchSolasVolumetric(source: String): RuleApplication? {
		val bodies = findFunctionBodies(source, solasVolumetricHeader)
		if (bodies.isEmpty()) return null
		val edits = mutableListOf<Edit>()
		var earliest = Int.MAX_VALUE
		for (fn in bodies) {
			val coord = findOutsideComments(source, fn.bodyStart, fn.bodyEnd, solasVolumetricCoord).firstOrNull() ?: continue
			val noise = findOutsideComments(source, fn.bodyStart, fn.bodyEnd, solasVolumetricNoise).firstOrNull() ?: continue
			earliest = minOf(earliest, fn.headerStart)
			edits += Edit(
				coord.range.first,
				coord.range.last + 1,
				"""
				float _rtntDens;
				vec3 _rtntSh = _rtntCloudShift(worldPos, 0.12, _rtntDens);
				vec2 cloudCoord = (rayPos.xz - _rtntSh.xz) / scale;
				""".trimIndent(),
			)
			edits += Edit(
				noise.range.first,
				noise.range.last + 1,
				"noise = clamp(noise * attenuation * step(xzNormalizedDistance, fadeEnd) * _rtntDens, 0.0, 1.0);",
			)
		}
		return if (edits.isEmpty()) null else RuleApplication("solas_volumetric", earliest, edits)
	}

	private fun patchSolasPlanar(source: String): RuleApplication? {
		val bodies = findFunctionBodies(source, solasPlanarHeader)
		if (bodies.isEmpty()) return null
		val edits = mutableListOf<Edit>()
		var earliest = Int.MAX_VALUE
		for (fn in bodies) {
			val block = findOutsideComments(source, fn.bodyStart, fn.bodyEnd, solasPlanarBlock).firstOrNull() ?: continue
			earliest = minOf(earliest, fn.headerStart)
			val coordExpr = block.groupValues[1].trim()
			val lightExpr = block.groupValues[2].trim()
			val noiseCall = block.groupValues[3].trim()
			val lightingCall = block.groupValues[4].trim()
			edits += Edit(
				block.range.first,
				block.range.last + 1,
				"""
				float _rtntDens;
				vec3 _rtntNwp = normalize(worldPos);
				vec3 _rtntRel = (_rtntNwp / max(_rtntNwp.y, 0.04)) * max(450.0 - cameraPosition.y, 64.0);
				vec3 _rtntSh = _rtntCloudShift(_rtntRel, 0.05, _rtntDens);
				vec2 coord = ($coordExpr) - _rtntSh.xz * 0.0022;
				vec3 worldLightVec = $lightExpr;
				float noise = clamp(($noiseCall) * _rtntDens, 0.0, 1.0);
				float lightingNoise = clamp(($lightingCall) * _rtntDens, 0.0, 1.0);
				""".trimIndent(),
			)
		}
		return if (edits.isEmpty()) null else RuleApplication("solas_planar", earliest, edits)
	}

	private fun patchAstraLex(source: String): RuleApplication? {
		val bodies = findFunctionBodies(source, astraLexHeader)
		if (bodies.isEmpty()) return null
		val edits = mutableListOf<Edit>()
		var earliest = Int.MAX_VALUE
		for (fn in bodies) {
			val coord = findOutsideComments(source, fn.bodyStart, fn.bodyEnd, astraLexCoord).firstOrNull() ?: continue
			val noise = findOutsideComments(source, fn.bodyStart, fn.bodyEnd, astraLexNoise).firstOrNull() ?: continue
			earliest = minOf(earliest, fn.headerStart)
			val coordExpr = coord.groupValues[1].trim()
			edits += Edit(
				coord.range.first,
				coord.range.last + 1,
				"""
				float _rtntDens;
				vec3 _rtntRel = (wpos / max(wpos.y, 0.04)) * max(220.0 - cameraPosition.y, 64.0);
				vec3 _rtntSh = _rtntCloudShift(_rtntRel, 0.12, _rtntDens);
				vec2 coord = ($coordExpr) - _rtntSh.xz * 0.0025;
				""".trimIndent(),
			)
			edits += Edit(
				noise.range.first,
				noise.range.last + 1,
				"noise = clamp((noise / sqrt(pow2(noise) + 1.0)) * _rtntDens, 0.0, 0.99);",
			)
		}
		return if (edits.isEmpty()) null else RuleApplication("astralex_draw_cloud", earliest, edits)
	}

	private fun findFunctionBodies(source: String, headerRegex: Regex): List<FunctionBody> {
		val comments = commentRanges(source, 0, source.length)
		val out = mutableListOf<FunctionBody>()
		for (m in headerRegex.findAll(source)) {
			if (isInsideRanges(m.range.first, comments)) continue
			val braceOpen = m.range.last
			val braceClose = findMatchingBrace(source, braceOpen)
			if (braceClose > braceOpen) {
				out += FunctionBody(
					headerStart = m.range.first,
					bodyStart = braceOpen + 1,
					bodyEnd = braceClose,
					match = m,
				)
			}
		}
		return out
	}

	private fun findOutsideComments(source: String, start: Int, end: Int, regex: Regex): List<MatchResult> {
		if (start >= end) return emptyList()
		val comments = commentRanges(source, start, end)
		val slice = source.subSequence(start, end)
		return regex.findAll(slice).mapNotNull { m ->
			val absStart = start + m.range.first
			if (isInsideRanges(absStart, comments)) null else OffsetMatchResult(m, start)
		}.toList()
	}

	private fun findMatchingBrace(source: String, openBraceIndex: Int): Int {
		var depth = 0
		var i = openBraceIndex
		val n = source.length
		while (i < n) {
			val c = source[i]
			if (c == '/' && i + 1 < n) {
				val next = source[i + 1]
				if (next == '/') {
					val nl = source.indexOf('\n', i + 2)
					i = if (nl == -1) n else nl + 1
					continue
				} else if (next == '*') {
					val end = source.indexOf("*/", i + 2)
					i = if (end == -1) n else end + 2
					continue
				}
			}
			if (c == '{') {
				depth++
			} else if (c == '}') {
				depth--
				if (depth == 0) return i
			}
			i++
		}
		return -1
	}

	private fun commentRanges(source: String, start: Int, end: Int): List<IntRange> {
		val ranges = mutableListOf<IntRange>()
		var i = start
		while (i + 1 < end) {
			if (source[i] == '/' && source[i + 1] == '/') {
				val nl = source.indexOf('\n', i + 2)
				val stop = if (nl == -1 || nl >= end) end else nl + 1
				ranges += i until stop
				i = stop
				continue
			}
			if (source[i] == '/' && source[i + 1] == '*') {
				val close = source.indexOf("*/", i + 2)
				val stop = if (close == -1 || close + 2 > end) end else close + 2
				ranges += i until stop
				i = stop
				continue
			}
			i++
		}
		return ranges
	}

	private fun isInsideRanges(index: Int, ranges: List<IntRange>): Boolean {
		for (r in ranges) {
			if (index in r) return true
			if (r.first > index) break
		}
		return false
	}

	private class OffsetMatchResult(
		private val inner: MatchResult,
		private val offset: Int,
	) : MatchResult {
		override val range: IntRange = (inner.range.first + offset)..(inner.range.last + offset)
		override val value: String get() = inner.value
		override val groupValues: List<String> get() = inner.groupValues
		override val groups: MatchGroupCollection get() = inner.groups
		override val destructured: MatchResult.Destructured get() = inner.destructured
		override fun next(): MatchResult? = null
	}
}
