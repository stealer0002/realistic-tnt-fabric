# Realistic TNT — Java Edition (Fabric 26.3)

Port completo de mecânicas e efeitos do [stealer0002/horizon-realistic-tnt](https://github.com/stealer0002/horizon-realistic-tnt) para **Minecraft 26.3 (Fabric + Kotlin)**.

## Funcionalidades implementadas
- **Blocos e itens:** 7 blocos de TNT valorada (`tnt_x2` a `tnt_x1000000`), receitas, loot tables, aba criativa e detonador remoto (`realistic_tnt:detonator`) com vínculo via `minecraft:custom_data` (até 64 TNTs, fusível fixo de 100 ticks).
- **Comando `/tnt <n>`:** op nível 2, `1..200000`, alcance de 128 blocos.
- **Mecânica de explosão e destruição:** escalonamento ilimitado por raiz cúbica, fusão de massas de TNT (`MAX_FOLD`), fusão de explosões próximas (`MERGE_TICKS`), escavação progressiva de cratera em anéis, borda (`rim`), deslizamento (`slump`), cozimento térmico (`Heat`/`scorch`), fogo (`ignite`), detritos voadores (`FallingBlockEntity` com teto `MAX_FALLING`), impactos secundários, onda de choque (dano e empurrão) e destruição persistente sob demanda para chunks que estavam descarregados em megablasts (`DeferredBlastData` + attachment por chunk `realistic_tnt:applied_blasts`).
- **Fusíveis estendidos:** contagem regressiva na actionbar e retenção de chunks via ticket customizado `realistic_tnt:fuse`.
- **Rede S2C + Efeitos Base (Camada 1 — `src/client`):**
  - Partículas client-side sem limite de 32 blocos (`burst`, `plume`, `dust_ring`, `smoke_trails`, `crumbs` e puffs de impacto/deslizamento/ejecta).
  - Áudio 3D atrasado pela velocidade da onda de choque (15 eventos `.ogg` em 4 tiers), zumbido (`blast.ringing`), abafamento temporário (`muffle`) de sons externos e supressão do `minecraft:entity.generic.explode` redundante.
  - Tremor de câmera per-frame no impacto inicial e na chegada da onda de choque (`CameraShakeMixin`).
- **Pós-processamento nativo 26.3 (Camada 2 — RenderPearl):**
  - Shader GLSL 330 (`assets/realistic_tnt/shaders/post/shockwave.fsh`) executado via `RenderPipeline` + `CommandEncoder` + `RenderPass` em `GameRenderer.renderLevel` após a passagem do mundo e antes da mão/HUD 3D.
  - Até 3 explosões simultâneas (`WAVE_SLOTS = 3`), bola de fogo e nuvem cogumelo volumétricas com oclusão pelo buffer de profundidade Reverse-Z do `mainRenderTarget`, anel de condensação de Wilson, saia de poeira, refração da onda de choque com aberração cromática, clarão no terreno e flash/pós-imagem.
  - Custo zero de GPU quando não há explosões ativas, e fallback gracioso para Camada 1 caso o pipeline não possa ser inicializado.

## Configuração (`config/realistic_tnt.conf`)
Além dos parâmetros de destruição e fusível (`ESCAPE_SPEED`, `MAX_FOLD`, `HOLD_CHUNKS`, `BREAKS_AT`, `SCORCH`, `FIRE`, `KNOCKBACK`, `MAX_FALLING`, `DEFERRED_CHUNKS`), o mod suporta:
- `LIFT_YIELD` (`> 0`, padrão `4.0`) — rendimento mínimo de TNT para que a onda de choque arranque blocos do cenário além da cratera.
- `DEBRIS_PERCENT` (`0` a `100`, padrão `5`) — porcentagem de blocos quebrados arremessados em explosões `big` (explosões na superfície arremessam apenas blocos leves e levantam bastante poeira; explosões enterradas também lançam terra e rochas).
- `LIFT_THROWS` (`>= 0`, padrão `20`) — máximo de blocos lançados no ar por avanço do anel de onda de choque.
- `MAX_THROW_SPEED` (`> 0` até `3.9`, padrão `1.6`) — teto de velocidade em blocos/tick para blocos arremessados pela explosão e pelo `lift`.
- `MUSHROOM_MIN_YIELD` (`> 0`, padrão `1000.0`) — rendimento mínimo em TNT a partir do qual o cogumelo e o anel de condensação começam a surgir.
- `MUSHROOM_FULL_YIELD` (`> 0`, padrão `5000.0`) — rendimento em TNT no qual o cogumelo e o anel de condensação atingem 100% da força.
- `CLOUD_PUSH_MIN_YIELD` (`> 0`, padrão `1000.0`) — rendimento mínimo em TNT (escala atômica) para que a onda de choque empurre e abra clareira nas nuvens volumétricas do céu.
- `TSUNAMI` (`true` ou `false`, padrão `true`) — gera tsunamis direcionais quando explosões ocorrem dentro ou perto de corpos d'água profundos (com arrebentação na costa, espuma, dano e erosão costeira).
- `TSUNAMI_MIN_YIELD` (`> 0`, padrão `10.0`) — rendimento mínimo em TNT necessário para formar tsunami.
- `TSUNAMI_MAX_HEIGHT` (`2` a `64`, padrão `18`) — altura máxima da crista do tsunami acima do nível da água.
- `TSUNAMI_FLOOD` (`true` ou `false`, padrão `true`) — deixa alagamentos reais na zona costeira onde o tsunami passa (bacias alagadas, poças e enxurrada recuando).
- `TSUNAMI_SHADER` (`true` ou `false`, padrão `true`) — renderiza o tsunami volumetricamente com crista enrolando, espuma branca, brilho turquesa subsuperficial e névoa de spray.
- `VOLUMETRIC_CLOUDS` (`true` ou `false`, padrão `true`) — substitui as nuvens quadradas do Overworld por nuvens 3D volumétricas Worley/FBM com sombras solares; a onda de choque empurra e abre clareiras duradouras que acompanham o vento e só reformam lentamente com novas nuvens após uma longa espera.
- `DEFERRED_CHUNKS` (`true` ou `false`, padrão `true`) — aplica automaticamente a cratera, borda, chamuscado, remoção de superfície e fogo quando chunks anteriormente descarregados de explosões gigantes são carregados pela primeira vez (inclusive após reiniciar o servidor/mundo).
- `TNT_FLASH` (`0.0` a `2.0`, padrão `1.0`) — `0` desliga totalmente o clarão na tela e a pós-imagem (fotossensibilidade).
- `TNT_DISTORTION` (`0.0` a `2.0`, padrão `1.0`) — intensidade da refração da onda de choque e distorção de calor.
- `TNT_DETAIL` (`0`, `1` ou `2`, padrão `1`) — qualidade do raymarching (`0` rápido, `1` balanceado, `2` fino).

## Notas técnicas (Spike Gráfico 26.3)
- **Entrega de uniforms:** feita diretamente via UBO `std140` em `MappableRingBuffer` associado a um `RenderPipeline` com `ShaderManager` indexando `assets/realistic_tnt/shaders/post/shockwave.fsh`.
- **Oclusão por profundidade:** o `depthTexture` do `mainRenderTarget` em 26.3 já é criado com `USAGE_TEXTURE_BINDING` (`15`) e usa **Reverse-Z** (`0.0` no céu/fundo limpo, `1.0` no plano próximo), tratado diretamente na reconstrução de posição em view space.
- **Compatibilidade com Shaderpacks / Iris:** este passe atua sobre o framebuffer vanilla antes do HUD; com mods que substituem o pipeline de mundo (como Sodium + Iris com shaderpacks ativos), a Camada 1 (partículas, áudio, tremor e destruição) continua integralmente funcional caso o framebuffer principal divirja do fluxo vanilla.

## Pendente (Fases 4 e 5)
- Benchmark sistemático de performance / perfis e suíte de testes de integração (`GameTest`).
- Capturas reais do jogo, divulgação completa de uso de IA e empacotamento para publicação.
