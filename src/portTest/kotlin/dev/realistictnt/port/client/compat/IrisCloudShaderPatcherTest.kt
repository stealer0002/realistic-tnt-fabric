package dev.realistictnt.port.client.compat

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipFile
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IrisCloudShaderPatcherTest {
	@AfterEach
	fun cleanupPackState() {
		listOf(
			"Bliss_v2.1.2_(Chocapic13_Shaders_edit).zip",
			"Chocapic13_V9.1_Extreme_beta_5.zip",
			"ComplementaryUnbound_r5.10.zip",
			"ComplementaryReimagined_r5.10.zip",
			"photon_v1.4.zip",
			"Sildur's Vibrant Shaders v2.02 Extreme.zip",
			"Solas-Shader-V3.9.zip",
			"§r§lAstra§4§lLex§r§l_By_LexBoosT_§4§lV93.0§r§l.zip",
			"AstraLex_By_LexBoosT_V93.0.zip",
		).forEach { IrisCloudShaderPatcher.clearPackState(it) }
	}

	private fun assertHelperBeforeFirstFunction(source: String, firstFnName: String) {
		val versionIdx = source.indexOf("#version")
		val camIdx = source.indexOf("uniform vec3 cameraPosition;")
		val markerIdx = source.indexOf("// realistic_tnt:iris_cloud_patch")
		val waveUniformIdx = source.indexOf("uniform vec4 realisticTntWave0Pos;")
		val helperIdx = source.indexOf("vec3 _rtntCloudShift(")
		val fnIdx = source.indexOf(firstFnName)
		assertTrue(markerIdx >= 0, "Expected patch marker")
		assertTrue(waveUniformIdx > markerIdx, "Expected wave uniforms after marker")
		assertTrue(helperIdx > waveUniformIdx, "Expected _rtntCloudShift after wave uniforms")
		assertTrue(fnIdx > helperIdx, "Expected helper block immediately before $firstFnName")
		if (versionIdx >= 0) assertTrue(markerIdx > versionIdx, "Expected #version above helper block")
		val extIdx = source.indexOf("#extension")
		if (extIdx >= 0) assertTrue(markerIdx > extIdx, "Expected #extension above helper block")
		val precIdx = source.indexOf("precision ")
		if (precIdx >= 0) assertTrue(markerIdx > precIdx, "Expected precision above helper block")
		if (camIdx >= 0) assertTrue(markerIdx > camIdx, "Expected cameraPosition above helper block")

		val helperEnd = source.indexOf("return shift;\n}", helperIdx).let { if (it >= 0) it + "return shift;\n}".length else fnIdx }
		val helperBlock = source.substring(markerIdx, helperEnd)
		assertHelperGlslContract(helperBlock)
	}

	private fun assertHelperGlslContract(helperBlock: String) {
		assertTrue(helperBlock.contains("_rtntHash("), "Expected _rtntHash in helper GLSL")
		assertTrue(helperBlock.contains("_rtntNoise2("), "Expected _rtntNoise2 in helper GLSL")
		assertTrue(helperBlock.contains("_rtntFbm2("), "Expected _rtntFbm2 in helper GLSL")
		assertTrue(helperBlock.contains("wispyDissolve"), "Expected wispyDissolve in helper GLSL")
		assertTrue(helperBlock.contains("outwardProgress"), "Expected outwardProgress in helper GLSL")
		assertTrue(helperBlock.contains("healMask"), "Expected healMask in helper GLSL")
		assertTrue(helperBlock.contains("densMult = clamp(densMult, 0.0, 1.05);"), "Expected clean 0.0..1.05 densMult clamp")
		assertFalse(helperBlock.contains("5.5 * width"), "Old 5.5 * width cutoff must be removed")
		assertFalse(helperBlock.contains("0.40 * rim"), "Old 0.40 * rim water crest must be removed")
		assertFalse(helperBlock.contains("pulse"), "Old 0 -> 1 -> 0 pulse must be removed")
		assertFalse(helperBlock.contains("texture"), "Helper GLSL must not contain texture fetches")
		val floatSuffixRegex = Regex("""(?:\d+\.\d*|\.\d+|\d+)f\b""")
		assertFalse(floatSuffixRegex.containsMatchIn(helperBlock), "Helper GLSL must be GLSL 1.20+ compatible with zero 'f' float suffixes")
	}

	@Test
	fun helperGlslUsesMonotonicVaporDispersalWithNoWaterCrestOrFloatSuffixes() {
		val minimal = """
			#version 120
			uniform vec3 cameraPosition;
			float cirrusClouds(vec3 pos) { return 0.5; }
		""".trimIndent()
		val res = IrisCloudShaderPatcher.patchFragment("deferred", minimal)
		assertTrue(res.patched)
		assertHelperBeforeFirstFunction(res.source, "cirrusClouds")
	}

	@Test
	fun patchesBlissCumulusAndAltostratusRawAndTransformed() {
		val raw = """
			#version 330 compatibility
			#extension GL_ARB_explicit_attrib_location : enable
			uniform vec3 cameraPosition;
			uniform sampler2D noisetex;
			float GetAltostratusDensity(vec3 pos){
				float large = 1.0 - texture2D(noisetex, (pos.xz + cloud_movement)/100000.).b;
				large = max(large + LAYER2_COVERAGE - 0.7, 0.0);
				float medium = 1.0 - texture2D(noisetex, (pos.xz - cloud_movement)/7500. + vec2(-large,1.0-large)/5.0).b;
				float shape = max(large - medium*0.4 * clamp(1.5-large,0.0,1.0),0.0);
				return shape*shape;
			}
			float GetCumulusDensity(int layer, in vec3 pos, in int LoD, float minHeight, float maxHeight){
				vec3 samplePos = pos*vec3(1.0,1./48.,1.0)/4;
				float coverageSP = cloudCov(layer, pos,samplePos, minHeight, maxHeight);
				// return coverageSP;
				if (coverageSP > 0.001) {
					if (LoD < 0) return max(coverageSP - 0.27*fbmAmount,0.0);
					return cloudVol(layer, pos,samplePos,coverageSP,LoD ,minHeight, maxHeight) ;
				} else return 0.0;
			}
		""".trimIndent()

		val res = IrisCloudShaderPatcher.patchFragment("deferred", raw)
		assertTrue(res.patched)
		assertEquals(setOf("bliss_altostratus", "bliss_cumulus"), res.matchedRules)
		assertHelperBeforeFirstFunction(res.source, "GetAltostratusDensity")
		assertTrue(res.source.contains("pos -= _rtntSh;"))
		assertTrue(res.source.contains("return max((shape*shape) * _rtntDens, 0.0);"))
		assertTrue(res.source.contains("// return coverageSP;"))
		assertTrue(res.source.contains("return 0.0;"))

		val transformed = "#version 330 core\nuniform vec3 cameraPosition;\n" +
			"float GetAltostratusDensity(vec3 pos) { float large = 1. - texture(noisetex, (pos.xz + cloud_movement) / 100000.0f).b; float shape = max(large, 0.); return shape * shape; }\n" +
			"float GetCumulusDensity(\n  int layer,\n  in vec3 pos,\n  in int LoD,\n  float minHeight,\n  float maxHeight\n) { vec3 samplePos = pos * vec3(1., 1. / 48., 1.) / 4.0f; float coverageSP = cloudCov(layer, pos, samplePos, minHeight, maxHeight); if (coverageSP > 0.001f) { if (LoD < 0) { return max(coverageSP - 0.27f * fbmAmount, 0.); } return cloudVol(layer, pos, samplePos, coverageSP, LoD, minHeight, maxHeight); } else { return 0.; } }"
		val res2 = IrisCloudShaderPatcher.patchFragment("composite1", transformed)
		assertTrue(res2.patched)
		assertEquals(setOf("bliss_altostratus", "bliss_cumulus"), res2.matchedRules)
		assertHelperBeforeFirstFunction(res2.source, "GetAltostratusDensity")
	}

	@Test
	fun patchesChocapicDensityAndCirrus() {
		val src = """
			#version 150
			uniform vec3 cameraPosition;
			float getCloudDensity(in vec3 pos, in int LoD){
				vec3 samplePos = pos*vec3(1.0,1./32.,1.0)/4 + frameTimeCounter*vec3(0.5,0.,0.5)*5.;
				float coverageSP = cloudCov(pos,samplePos);
				if (coverageSP > 0.001) {
					if (LoD < 0)
						return max(coverageSP - 0.27*(fbmAmount+rainStrength),0.0);
					return cloudVol(pos,samplePos,coverageSP, LoD);
				}
				else
					return 0.0;
			}
			float cirrusClouds(vec3 pos){
				vec2 pos2D = pos.xz/50000.0 + frameTimeCounter/200.;
				float cloud = texture(noisetex, pos2D).r;
				float weights = 1.0;
				return cloud/weights * float(abs(pos.y - 5500.0) < 200.0);
			}
		""".trimIndent()
		val res = IrisCloudShaderPatcher.patchFragment("deferred1", src)
		assertTrue(res.patched)
		assertEquals(setOf("chocapic_cloud_density", "chocapic_cirrus"), res.matchedRules)
		assertHelperBeforeFirstFunction(res.source, "getCloudDensity")
		assertTrue(res.source.contains("0.015"))
		assertTrue(res.source.contains("pos.xz -= _rtntSh.xz;"))
	}

	@Test
	fun patchesComplementaryUnboundAndReimagined() {
		val unbound = """
			#version 330 core
			uniform vec3 cameraPosition;
			vec4 GetVolumetricClouds(int cloudAltitude, float distanceThreshold, inout float cloudLinearDepth, float skyFade, float skyMult0, vec3 cameraPos, vec3 nPlayerPos, float lViewPosM, float VdotS, float VdotU, float dither) {
				vec4 volumetricClouds = vec4(0.0);
				vec3 tracePos = cameraPos + nPlayerPos * 10.0;
				for (int i = 0; i < 4; i++) {
					vec3 cloudPlayerPos = tracePos - cameraPos;
					float lTracePosXZ = length(cloudPlayerPos.xz);
					float cloudNoise = GetCloudNoise(tracePos, cloudAltitude, lTracePosXZ, cloudPlayerPos.y);
					if (cloudNoise > 0.00001) {
						volumetricClouds.a += cloudNoise;
					}
				}
				return volumetricClouds;
			}
		""".trimIndent()
		val resU = IrisCloudShaderPatcher.patchFragment("deferred1", unbound)
		assertTrue(resU.patched)
		assertEquals(setOf("complementary_unbound"), resU.matchedRules)
		assertHelperBeforeFirstFunction(resU.source, "GetVolumetricClouds")
		assertTrue(resU.source.contains("GetCloudNoise(tracePos - _rtntSh, cloudAltitude, lTracePosXZ, cloudPlayerPos.y - _rtntSh.y) * _rtntDens"))

		val reimagined = """
			#version 330 core
			uniform vec3 cameraPosition;
			vec4 GetVolumetricClouds(int cloudAltitude, float distanceThreshold, inout float cloudLinearDepth, float skyFade, float skyMult0, vec3 cameraPos, vec3 nPlayerPos, float lViewPosM, float VdotS, float VdotU, float dither) {
				vec4 volumetricClouds = vec4(0.0);
				vec3 tracePos = cameraPos + nPlayerPos * 10.0;
				for (int i = 0; i < 4; i++) {
					vec3 cloudPlayerPos = tracePos - cameraPos;
					vec3 tracePosM;
					if (GetCloudNoise(tracePos, tracePosM, cloudAltitude)) {
						volumetricClouds.a = sqrt(0.5 * 1.33333) * 1.0;
						break;
					}
				}
				volumetricClouds.a *= 0.5 + 0.5 * skyFade;
				return volumetricClouds;
			}
		""".trimIndent()
		val resR = IrisCloudShaderPatcher.patchFragment("composite", reimagined)
		assertTrue(resR.patched)
		assertEquals(setOf("complementary_reimagined"), resR.matchedRules)
		assertHelperBeforeFirstFunction(resR.source, "GetVolumetricClouds")
		assertTrue(resR.source.contains("if (_rtntDens > 0.04 && GetCloudNoise(tracePos - _rtntSh, tracePosM, cloudAltitude))"))
		assertTrue(resR.source.contains("volumetricClouds.a = min((sqrt(0.5 * 1.33333) * 1.0) * smoothstep(0.04, 0.95, _rtntDens), 1.0);"))
	}

	@Test
	fun patchesPhotonAllCloudLayers() {
		val d1 = """
			#version 330 core
			uniform vec3 cameraPosition;
			uniform float eyeAltitude;
			const float planet_radius = 6371e3;
			float clouds_altocumulus_density(vec3 pos) {
				float r = length(pos);
				if (r < 1.0) { return 0.0; }
				pos.xz += cameraPosition.xz * 10.0;
				float density = 0.5;
				return density;
			}
			float clouds_cumulus_density(vec3 pos) {
				float r = length(pos);
				if (r < 1.0) { return 0.0; }
				float density = 0.7;
				return density;
			}
			float clouds_cumulus_congestus_density(vec3 pos) {
				float r = length(pos);
				if (r < 1.0) { return 0.0; }
				float density = 0.4;
				return density;
			}
			void main() {
				vec3 ro = vec3(0.0, 10.0 * (eyeAltitude - 63.0) + planet_radius, 0.0);
			}
		""".trimIndent()
		val res1 = IrisCloudShaderPatcher.patchFragment("d1_clouds", d1)
		assertTrue(res1.patched)
		assertEquals(setOf("photon_cumulus", "photon_altocumulus", "photon_congestus"), res1.matchedRules)
		assertHelperBeforeFirstFunction(res1.source, "clouds_altocumulus_density")
		assertTrue(res1.source.contains("pos.xz -= _rtntSh.xz * 10.0;"))
		assertTrue(res1.source.contains("eyeAltitude - (63.0)"))
		assertFalse(res1.source.contains("CLOUDS_SCALE"))
		assertFalse(res1.source.contains("SEA_LEVEL"))

		val prepareCustom = """
			#version 330 core
			uniform vec3 cameraPosition;
			uniform float eyeAltitude;
			const float planet_radius = 6371e3;
			float clouds_cumulus_density(vec3 pos) {
				float density = 0.6;
				return density;
			}
			vec2 render_cloud_shadow_map(vec2 uv) {
				vec3 ray_origin = vec3(0.0, eyeAltitude - 4.0) * 5.0 + vec3(0.0, planet_radius, 0.0);
				return vec2(clouds_cumulus_density(ray_origin));
			}
		""".trimIndent()
		val resPrep = IrisCloudShaderPatcher.patchFragment("prepare", prepareCustom)
		assertTrue(resPrep.patched)
		assertEquals(setOf("photon_cumulus"), resPrep.matchedRules)
		assertTrue(resPrep.source.contains("pos.xz -= _rtntSh.xz * 5.0;"))
		assertTrue(resPrep.source.contains("eyeAltitude - (4.0)"))
		assertFalse(resPrep.source.contains("CLOUDS_SCALE"))
		assertFalse(resPrep.source.contains("SEA_LEVEL"))

		val d4 = """
			#version 330 core
			uniform vec3 cameraPosition;
			float blocky_clouds_density(vec3 world_pos, float altitude_fraction, float layer_offset) {
				world_pos.xz = abs(world_pos.xz + 3000.0 + layer_offset);
				float density = 0.5;
				return clamp01(density) * BLOCKY_CLOUDS_DENSITY;
			}
		""".trimIndent()
		val res4 = IrisCloudShaderPatcher.patchFragment("d4_deferred_shading", d4)
		assertTrue(res4.patched)
		assertEquals(setOf("photon_blocky"), res4.matchedRules)
		assertHelperBeforeFirstFunction(res4.source, "blocky_clouds_density")
		assertTrue(res4.source.contains("world_pos.xz -= _rtntSh.xz;"))
	}

	@Test
	fun patchesSildur2dAnd3d() {
		val src = """
			#version 150
			uniform vec3 cameraPosition;
			vec3 funClouds2D(vec3 fposition, vec3 color) {
				vec3 tpos = normalize(fposition);
				for (int i = 1; i < 22; i++) {
					vec3 intersection = tpos * (400.0 - 4.0 * i);
					vec2 coord1 = intersection.xz / 200000.0 + 0.05;
					float cl = max(0.5, 0.0);
					color = color * (1.0 - cl);
				}
				return color;
			}
			vec3 funClouds3D(in vec3 pos, in vec3 color, const int cloudIT, float dither, bool isReflection) {
				vec3 progress_view = cameraPosition;
				for (int i = 0; i < cloudIT; i++) {
					vec3 samplePos = progress_view * 0.175 + frameTimeCounter * timeVec;
					float cloud = (1.0 - pow(0.4, 0.2)) * 20.0;
					color = mix(color, vec3(1.0), 1.0 - exp(-cloud * 0.1));
				}
				return color;
			}
		""".trimIndent()
		val res = IrisCloudShaderPatcher.patchFragment("deferred", src)
		assertTrue(res.patched)
		assertEquals(setOf("sildur_clouds_2d", "sildur_clouds_3d"), res.matchedRules)
		assertHelperBeforeFirstFunction(res.source, "funClouds2D")
		assertTrue(res.source.contains("intersection -= _rtntSh * 2.0;"))
		assertTrue(res.source.contains("vec3 samplePos = (progress_view - _rtntSh) * 0.175 + frameTimeCounter * timeVec;"))
	}

	@Test
	fun patchesSolasVolumetricAndPlanar() {
		val src = """
			#version 330 core
			precision highp float;
			uniform vec3 cameraPosition;
			void computeVolumetricClouds(inout vec4 vc, in vec3 atmosphereColor, float z, float dither, inout float currentDepth) {
				vec3 rayPos = cameraPosition + vec3(0.0, 120.0, 0.0);
				vec3 worldPos = rayPos - cameraPosition;
				vec2 cloudCoord = rayPos.xz / scale;
				float sampleAltitude = 0.5;
				float attenuation = 1.0;
				float noise = CloudSample(cloudCoord, wind, sampleAltitude, thickness, amount, density);
				noise *= attenuation * step(xzNormalizedDistance, fadeEnd);
			}
			void drawPlanarClouds(inout vec4 pc, in vec3 atmosphereColor, in vec3 worldPos, in vec3 viewPos, in float VoU, in float caveFactor, inout float occlusion) {
				vec2 coord = cameraPosition.xz * 0.00025 * (0.5 - spaceFactor10k) + planeCoord.xz * 1.25 + frameTimeCounter * 0.005;
				vec3 worldLightVec = normalize(ToWorld(lightVec * 100000000.0));
				float noise = samplePlanarCloudNoise(coord);
				float lightingNoise = samplePlanarCloudNoise(coord + worldLightVec.xz * 0.025);
				pc = vec4(vec3(noise), noise);
			}
		""".trimIndent()
		val res = IrisCloudShaderPatcher.patchFragment("deferred1", src)
		assertTrue(res.patched)
		assertEquals(setOf("solas_volumetric", "solas_planar"), res.matchedRules)
		assertHelperBeforeFirstFunction(res.source, "computeVolumetricClouds")
		assertTrue(res.source.contains("vec2 cloudCoord = (rayPos.xz - _rtntSh.xz) / scale;"))
		assertTrue(res.source.contains("- _rtntSh.xz * 0.0022;"))
	}

	@Test
	fun patchesAstraLexDrawCloud() {
		val src = """
			#version 150
			uniform vec3 cameraPosition;
			vec4 DrawCloud(vec3 viewPos, float dither, vec3 lightCol, vec3 ambientCol, int sampleCount) {
				vec3 wpos = normalize((gbufferModelViewInverse * vec4(viewPos, 1.0)).xyz);
				float cloud = 0.0;
				for (int i = 1; i < sampleCount; i++) {
					vec3 planeCoord = wpos * 2.0;
					vec2 coord = cameraPosition.xz * 0.00025 + planeCoord.xz;
					float noise = CloudNoise(coord, wind);
					noise = CloudCoverage(noise, 0.0, 1.0, 0.0) * 0.5;
					noise = noise / sqrt(pow2(noise) + 1.0);
					cloud += noise;
				}
				return vec4(vec3(1.0), cloud);
			}
		""".trimIndent()
		val res = IrisCloudShaderPatcher.patchFragment("gbuffers_skybasic", src)
		assertTrue(res.patched)
		assertEquals(setOf("astralex_draw_cloud"), res.matchedRules)
		assertHelperBeforeFirstFunction(res.source, "DrawCloud")
		assertTrue(res.source.contains("- _rtntSh.xz * 0.0025;"))
		assertTrue(res.source.contains("noise = clamp((noise / sqrt(pow2(noise) + 1.0)) * _rtntDens, 0.0, 0.99);"))
	}

	@Test
	fun idempotentAndNoOpOnNonCloudShaders() {
		val nonCloud = """
			#version 330 core
			uniform vec3 cameraPosition;
			out vec4 fragColor;
			void main() {
				fragColor = vec4(1.0);
			}
		""".trimIndent()
		val noop = IrisCloudShaderPatcher.patchFragment("gbuffers_terrain", nonCloud)
		assertFalse(noop.patched)
		assertEquals(nonCloud, noop.source)
		assertTrue(noop.matchedRules.isEmpty())
		assertFalse(IrisCloudShaderPatcher.containsPatchedMarker(nonCloud))
		assertFalse(IrisCloudShaderPatcher.containsPatchedMarker(null))

		val cloudSrc = """
			#version 150
			uniform vec3 cameraPosition;
			float cirrusClouds(vec3 pos) { return 0.2; }
		""".trimIndent()
		val first = IrisCloudShaderPatcher.patchFragment("deferred1", cloudSrc)
		assertTrue(first.patched)
		assertTrue(IrisCloudShaderPatcher.containsPatchedMarker(first.source))

		val second = IrisCloudShaderPatcher.patchFragment("deferred1", first.source)
		assertFalse(second.patched)
		assertEquals(first.source, second.source)
		assertTrue(second.matchedRules.isEmpty())
	}

	@Test
	fun packStateTrackingNormalizesAndClearsSafely() {
		assertFalse(IrisCloudShaderPatcher.isPackNativelyPatched(null))
		assertFalse(IrisCloudShaderPatcher.isPackNativelyPatched("  "))
		IrisCloudShaderPatcher.markPackPatched("AstraLex", emptySet())
		assertFalse(IrisCloudShaderPatcher.isPackNativelyPatched("AstraLex"))

		IrisCloudShaderPatcher.markPackPatched("§r§lAstra§4§lLex§r§l_By_LexBoosT_§4§lV93.0§r§l.zip", setOf("astralex_draw_cloud"))
		assertTrue(IrisCloudShaderPatcher.isPackNativelyPatched("AstraLex_By_LexBoosT_V93.0.zip"))
		assertEquals(
			setOf("astralex_draw_cloud"),
			IrisCloudShaderPatcher.patchedRulesFor("AstraLex_By_LexBoosT_V93.0.zip"),
		)

		IrisCloudShaderPatcher.clearPackState(null)
		assertTrue(IrisCloudShaderPatcher.isPackNativelyPatched("AstraLex_By_LexBoosT_V93.0.zip"))
		IrisCloudShaderPatcher.clearPackState("AstraLex_By_LexBoosT_V93.0.zip")
		assertFalse(IrisCloudShaderPatcher.isPackNativelyPatched("AstraLex_By_LexBoosT_V93.0.zip"))
	}

	@Test
	fun patchesRealShaderpackFilesWhenPresent() {
		val packDir = listOf(Path.of("run/shaderpacks"), Path.of("../run/shaderpacks"))
			.firstOrNull { Files.isDirectory(it) } ?: return

		val expectations = listOf(
			Triple("Bliss_v2.1.2_(Chocapic13_Shaders_edit).zip", "shaders/lib/volumetricClouds.glsl", setOf("bliss_altostratus", "bliss_cumulus")),
			Triple("Chocapic13_V9.1_Extreme_beta_5.zip", "shaders/lib/volumetricClouds.glsl", setOf("chocapic_cloud_density", "chocapic_cirrus")),
			Triple("ComplementaryUnbound_r5.10.zip", "shaders/lib/atmospherics/clouds/unboundClouds.glsl", setOf("complementary_unbound")),
			Triple("ComplementaryReimagined_r5.10.zip", "shaders/lib/atmospherics/clouds/reimaginedClouds.glsl", setOf("complementary_reimagined")),
			Triple("photon_v1.4.zip", "shaders/include/sky/clouds/cumulus.glsl", setOf("photon_cumulus")),
			Triple("photon_v1.4.zip", "shaders/include/sky/clouds/altocumulus.glsl", setOf("photon_altocumulus")),
			Triple("photon_v1.4.zip", "shaders/include/sky/clouds/cumulus_congestus.glsl", setOf("photon_congestus")),
			Triple("photon_v1.4.zip", "shaders/include/sky/blocky_clouds.glsl", setOf("photon_blocky")),
			Triple("Sildur's Vibrant Shaders v2.02 Extreme.zip", "shaders/deferred.fsh", setOf("sildur_clouds_2d", "sildur_clouds_3d")),
			Triple("Solas-Shader-V3.9.zip", "shaders/lib/atmosphere/volumetricClouds.glsl", setOf("solas_volumetric")),
			Triple("Solas-Shader-V3.9.zip", "shaders/lib/atmosphere/planarClouds.glsl", setOf("solas_planar")),
		)

		val matchedAllRules = linkedSetOf<String>()
		for ((zipName, entryPath, expectedRules) in expectations) {
			val zipPath = packDir.resolve(zipName)
			if (!Files.exists(zipPath)) continue
			ZipFile(zipPath.toFile()).use { zip ->
				val entry = zip.getEntry(entryPath) ?: error("Missing $entryPath in $zipName")
				val content = zip.getInputStream(entry).bufferedReader().readText()
				val result = IrisCloudShaderPatcher.patchFragment(entryPath, content)
				assertTrue(result.patched, "Expected $zipName/$entryPath to be patched")
				assertEquals(expectedRules, result.matchedRules, "Rule mismatch for $zipName/$entryPath")
				matchedAllRules.addAll(result.matchedRules)
				val markerIdx = result.source.indexOf("// realistic_tnt:iris_cloud_patch")
				val shiftEndIdx = result.source.indexOf("return shift;\n}", markerIdx)
				assertTrue(markerIdx >= 0 && shiftEndIdx > markerIdx, "Missing helper block in $zipName/$entryPath")
				assertHelperGlslContract(result.source.substring(markerIdx, shiftEndIdx + "return shift;\n}".length))
				assertFalse(IrisCloudShaderPatcher.patchFragment(entryPath, result.source).patched, "Expected idempotency for $zipName/$entryPath")
			}
		}

		val astraZip = Files.list(packDir).use { stream ->
			stream.filter { it.fileName.toString().contains("Astra", ignoreCase = true) && it.toString().endsWith(".zip") }
				.findFirst()
				.orElse(null)
		}
		if (astraZip != null) {
			ZipFile(astraZip.toFile()).use { zip ->
				val entry = zip.getEntry("shaders/lib/atmospherics/ovclouds.glsl")
					?: error("Missing ovclouds.glsl in ${astraZip.fileName}")
				val content = zip.getInputStream(entry).bufferedReader().readText()
				val result = IrisCloudShaderPatcher.patchFragment("ovclouds", content)
				assertTrue(result.patched)
				assertEquals(setOf("astralex_draw_cloud"), result.matchedRules)
				matchedAllRules.addAll(result.matchedRules)
				val markerIdx = result.source.indexOf("// realistic_tnt:iris_cloud_patch")
				val shiftEndIdx = result.source.indexOf("return shift;\n}", markerIdx)
				assertTrue(markerIdx >= 0 && shiftEndIdx > markerIdx, "Missing helper block in AstraLex ovclouds.glsl")
				assertHelperGlslContract(result.source.substring(markerIdx, shiftEndIdx + "return shift;\n}".length))
			}
		}
		if (matchedAllRules.isNotEmpty()) {
			assertEquals(15, matchedAllRules.size, "Expected all 15 pack rules across shaderpack zips, got $matchedAllRules")
		}
	}
}
