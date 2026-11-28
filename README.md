<p align="center">
  <img src="src/main/resources/assets/realistic_tnt/icon.png" alt="Realistic TNT" width="180" />
</p>

# Realistic TNT (Fabric)

**Realistic TNT** overhauls Minecraft explosions with physically inspired craters, synchronized visual and audio shockwaves, real-water tsunamis, tiered high-yield TNT blocks, and a tactical remote detonator — engineered to keep massive detonations smooth at 20 TPS.

> Java Edition (Fabric + Kotlin) port of [stealer0002/horizon-realistic-tnt](https://github.com/stealer0002/horizon-realistic-tnt).

---

## Key Features

### Progressive Craters & Unlimited Scaling
- **7 Tiered TNT Blocks:** `TNT x2`, `x10`, `x100`, `x1,000`, `x10,000`, `x100,000`, and `x1,000,000` (with crafting recipes, loot tables, and a dedicated creative tab).
- **Cluster & Blast Fusion:** Nearby TNT blocks and overlapping blasts automatically merge using cube-root mass scaling.
- **Multi-Stage Destruction:** Progressive crater carving, raised rims, wall slumping, thermal scorching/cooking (`blackstone`, `glass`, `coarse_dirt`), surface lift, flying debris, and secondary fires.
- **Deferred Megablasts:** Chunks that were unloaded during huge explosions automatically receive their crater, rim, scorch, and fire when loaded later — even after a server restart.
- **Smooth Performance:** Adaptive tick budgeting and chunk batching keep huge explosions (even `100,000+` TNT) smooth without freezing the server.

### Synchronized Shockwaves, Shaders & 3D Audio
- **Native Post-Processing Shader:** Refractive shockwave distortion, Wilson condensation ring, volumetric fireball & mushroom cloud on huge yields, dust skirt, and configurable flash/afterimage *(zero GPU overhead when no blast is active)*.
- **True Server–Client Sync:** The visible shockwave ring, damage, knockback, camera shake, delayed 3D boom/crack audio (15 custom sounds across 4 tiers), ear ringing, and temporary sound muffling all arrive together.
- **Photosensitivity Option:** Set `TNT_FLASH=0` in `config/realistic_tnt.conf` to completely disable screen flash and afterimages.

### Real-Water Directional Tsunamis
- Explosions in or near deep water generate real directional tsunami waves with an opaque foamy water surface shader, coastal flooding, filled basins, runoff, and shoreline erosion.

### Tactical Remote Detonator & Commands
- **Unlimited-Range Remote Detonator:** Link up to **64 TNTs** and detonate remotely from any distance. Features an animated GPS antenna with distance/lethality LED safety colors and a tactical HUD (accounting for difficulty, HP, fall, fire, and rim risks).
- **Extended Fuses:** Massive TNT stacks stretch their fuse with a live actionbar countdown and automatic chunk-holding tickets.
- **Operator Command:** `/tnt <n>` (`1–200,000`, up to 128 blocks away, OP level 2).

---

## Requirements
- **Minecraft:** `26.3` (Java Edition)
- **Mod Loader:** **Fabric Loader** `>= 0.20.1`
- **Java:** `25+`
- **Required Dependencies:**
  - [Fabric API](https://www.curseforge.com/minecraft/mc-mods/fabric-api) (`>= 0.167.0+26.3`)
  - [Fabric Language Kotlin](https://www.curseforge.com/minecraft/mc-mods/fabric-language-kotlin) (`>= 1.14.2+kotlin.2.4.21`)
- **Side:** Required on **both Client and Server**.

---

## Configuration (`config/realistic_tnt.conf`)
Customize debris percentage, lift thresholds, mushroom cloud yield scaling, tsunami height/flooding/shader toggles, deferred chunk destruction, flash intensity (`TNT_FLASH`), shockwave distortion (`TNT_DISTORTION`), and shader quality (`TNT_DETAIL`).

For technical architecture notes and the port changelog, see [docs/DEVLOG.md](docs/DEVLOG.md).

---

## Credits & License
- Original mod by **stealer0002** ([horizon-realistic-tnt](https://github.com/stealer0002/horizon-realistic-tnt))
- Java Edition / Fabric port by **Gemini 4 Neon**
- Licensed under the **MIT License** ([LICENSE](LICENSE))
