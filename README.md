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
- `TSUNAMI` (`true` ou `false`, padrão `true`) — gera tsunamis direcionais quando explosões ocorrem dentro ou perto de corpos d'água profundos (com arrebentação na costa, espuma, dano e erosão costeira).
- `TSUNAMI_MIN_YIELD` (`> 0`, padrão `10.0`) — rendimento mínimo em TNT necessário para formar tsunami.
- `TSUNAMI_MAX_HEIGHT` (`2` a `64`, padrão `18`) — altura máxima da crista do tsunami acima do nível da água.
- `TSUNAMI_FLOOD` (`true` ou `false`, padrão `true`) — deixa alagamentos reais na zona costeira onde o tsunami passa (bacias alagadas, poças e enxurrada recuando).
- `TSUNAMI_SHADER` (`true` ou `false`, padrão `true`) — renderiza o tsunami volumetricamente com crista enrolando, espuma branca, brilho turquesa subsuperficial e névoa de spray.
- `VOLUMETRIC_CLOUDS` e `CLOUD_PUSH_MIN_YIELD`: **removidas no Claude M18.** As nuvens volumétricas do céu saíram do mod a pedido do usuário. Arquivos de configuração antigos com essas chaves continuam carregando, e as chaves são ignoradas.
- `DEFERRED_CHUNKS` (`true` ou `false`, padrão `true`) — aplica automaticamente a cratera, borda, chamuscado, remoção de superfície e fogo quando chunks anteriormente descarregados de explosões gigantes são carregados pela primeira vez (inclusive após reiniciar o servidor/mundo).
- `TNT_FLASH` (`0.0` a `2.0`, padrão `1.0`) — `0` desliga totalmente o clarão na tela e a pós-imagem (fotossensibilidade).
- `TNT_DISTORTION` (`0.0` a `2.0`, padrão `1.0`) — intensidade da refração da onda de choque e distorção de calor.
- `TNT_DETAIL` (`0`, `1` ou `2`, padrão `1`) — qualidade do raymarching (`0` rápido, `1` balanceado, `2` fino).

## Notas técnicas (Spike Gráfico 26.3)
- **Entrega de uniforms:** feita diretamente via UBO `std140` em `MappableRingBuffer` associado a um `RenderPipeline` com `ShaderManager` indexando `assets/realistic_tnt/shaders/post/shockwave.fsh`.
- **Oclusão por profundidade:** o `depthTexture` do `mainRenderTarget` em 26.3 já é criado com `USAGE_TEXTURE_BINDING` (`15`) e usa **Reverse-Z** (`0.0` no céu/fundo limpo, `1.0` no plano próximo), tratado diretamente na reconstrução de posição em view space.
- **Compatibilidade com Shaderpacks / Iris:** este passe atua sobre o framebuffer vanilla antes do HUD; com mods que substituem o pipeline de mundo (como Sodium + Iris com shaderpacks ativos), a Camada 1 (partículas, áudio, tremor e destruição) continua integralmente funcional caso o framebuffer principal divirja do fluxo vanilla.

## Correções de realismo da explosão (Claude M17a, 2026-11-27)

> **Para o agente que continuar este trabalho (Antigravity):** esta seção registra tudo o que foi alterado nesta rodada. O objetivo foi **só corrigir bugs**. Nenhuma constante, fórmula de `core/` ou parâmetro de configuração foi ajustado, e a paridade golden com o Rust (`GoldenTest` + `golden.json`) continua passando. O mod original em Rust (`~/horizon-mods-dev/tnt-tooling/realistic_tnt/src/lib.rs`, `destruction.rs`) foi usado como referência de comportamento.

### Como as correções foram encontradas
1. Cinco auditorias em paralelo, uma por subsistema: detonação/rendimento, passadas de destruição, onda de choque/entidades/pavio, chunks diferidos/tsunami e sincronia do cliente. Cada uma comparou o port Java com o Rust.
2. Cada achado passou por um verificador adversarial, que releu o código, desmontou o bytecode do Minecraft 26.3 quando foi preciso e tentou refutá-lo.
3. Só entraram os achados confirmados como **bug real e dentro do escopo**. Os rejeitados estão listados mais abaixo, para não serem "corrigidos" por engano.

### Correções aplicadas

| # | Problema no jogo | Causa | Correção | Arquivos |
|---|---|---|---|---|
| 1 | TNT valorada (ex.: `tnt_x1000`) **queimada por fogo** explodia como **1 TNT**. | `FireBlock.checkBurnOut` troca o bloco por fogo/ar **antes** de chamar `TntBlock.prime`, então o `TntBlockMixin` não via mais o `ValuedTntBlock` e não anexava o `WORTH`. No Rust, `on_caught_fire` acende com o valor cheio. | Novo `FireBlockMixin` (`@WrapOperation` em `TntBlock.prime` dentro de `checkBurnOut`, com `@Local BlockState`) que guarda o estado queimado em `ValuedTntBlock.BURNT_STATE`. O `TntBlockMixin` usa esse estado quando o bloco já sumiu. | `mixin/FireBlockMixin.java` (novo), `mixin/TntBlockMixin.java`, `ValuedTntBlock.kt`, `realistic_tnt.mixins.json` |
| 2 | TNT acesa **por uma explosão** (valorada atingida por explosão pequena, ou TNT em cadeia) ganhava **pavio esticado de massa com contagem regressiva** (x1000 ≈ 20 s) em vez de explodir 0,5–1,5 s depois. | O hook `ENTITY_LOAD` (`FuseController.onEntityLoad`) segue **toda** `PrimedTnt` criada. No Rust, `tnt_primed` não dispara para TNT acesa por explosão. | `lightValuedBlock` no ramo de explosão pequena, `ValuedTntBlock.wasExploded` e `ServerExplosion.interactWithBlocks` (TNT vanilla em cadeia) agora rodam dentro de `FuseController.withFixedFuseSuppress`, que passou a aceitar chamadas aninhadas (restaura o valor anterior). Fogo, isqueiro, redstone, flecha e dispenser continuam esticando o pavio como antes. | `BlastEngine.kt`, `ValuedTntBlock.kt`, `FuseController.kt`, `mixin/ServerExplosionMixin.java` |
| 3 | Em explosões grandes de raio vanilla grande (ex.: `/tnt 1000`, raio 40, alcance vanilla 80), entidades entre 10 e 2×raio blocos levavam **dano vanilla no tick 0 e depois o dano da onda de choque**: dano em dobro, e a morte chegava antes da frente de choque. | `BlastEngine.allowDamage` só cancelava o dano vanilla de explosões `big` até **10 blocos** fixos, um valor que só vale para o raio de 1 TNT. | O `ServerExplosionMixin` publica o alcance real (`2 × radius`) em `BlastEngine.vanillaReach` durante `hurtEntities`. O cancelamento usa `max(10, alcance + 1)`. Fora de `hurtEntities` o comportamento antigo é mantido. | `BlastEngine.kt`, `mixin/ServerExplosionMixin.java` |
| 4 | Com `DEFERRED_CHUNKS=false`, um chunk descarregado quando o anel passou ficava **pulado para sempre** naquela passada, mesmo depois de recarregar. Isso deixava um "dente" reto de 16 blocos na cratera, borda, chamuscado, lift ou fogo. | O controle de "chunk perdido" (`markChunkMissed`/`isChunkMissed`) era sempre aplicado, mas só o motor diferido (desligado nesse caso) consertava depois. | Esse controle agora só vale quando existe registro diferido (`deferredChunks && deferredUid > 0`), com os helpers `defers`, `noteMissed` e `skipsMissed`. Sem diferido, o anel volta a processar o chunk quando ele carrega, como no Rust. | `BlastDestruction.kt`, `core/BlastMath.kt` (`markChunkMissed` agora retorna `Boolean`) |
| 5 | A passada diferida **reaplicava borda/lift/cozimento** em colunas que a passada ao vivo já tinha feito. Resultado: borda com o dobro da altura, chão arrancado duas vezes e cascalho→tufo→blackstone, numa faixa do tamanho de um chunk onde estava a frente ao vivo quando o chunk descarregou, a explosão expirou (`lifeTicks`/`MAX_BLASTS`) ou o servidor reiniciou. | `carveChunk`/`scorchChunk`/`rimChunk`/`liftChunkDeferred`/`igniteChunk` sempre cobriam o chunk inteiro. `rimColumn` e `liftClearColumn` não são idempotentes. | O `DeferredBlastRecord` passou a persistir `live_done` (progresso ao vivo por passada) e `missed_chunks`/`missed_from` (raio que a passada tinha alcançado quando o chunk foi perdido pela primeira vez). As passadas por chunk pulam `r <= doneBefore(chunk, passada)`. Depois de aplicada, a marca do chunk é limpa (`clearMissed`). Os campos novos são `optionalFieldOf`, então mundos salvos antes continuam carregando. | `DeferredBlastData.kt`, `DeferredBlastEngine.kt`, `BlastDestruction.kt` |
| 6 | Sair do mundo / `/stop` durante um tsunami **salvava a parede de água erguida** no mundo para sempre. | `TsunamiEngine.onServerStopping` só limpava a lista. O `UNLOAD` vem depois do save e já encontrava a lista vazia. | `onServerStopping(server)` drena todas as ondas de todos os níveis (sem alagamento) antes do save. | `TsunamiEngine.kt`, `RealisticTnt.kt` |
| 7 | Água do tsunami erguida num chunk que **descarregava no meio da onda** nunca era drenada (pilares/arcos de água parada). | `drainColumn` só alcança chunks carregados, mas a contabilidade da coluna era descartada mesmo assim. | Novo `TsunamiEngine.onChunkUnload` registrado em `ServerChunkEvents.CHUNK_UNLOAD`, que no Fabric dispara antes de `ChunkMap.save`. Ele drena direto no `LevelChunk` as colunas erguidas daquele chunk. | `TsunamiEngine.kt`, `RealisticTnt.kt` |
| 8 | Cargas próximas que **se fundem** numa explosão só (TNT espaçada, detonador, TNT valorada em cadeia) **não geravam tsunami**, ou mantinham a onda do primeiro contribuinte pequeno. | `trySpawnFromBlast` só era chamado ao criar a explosão. O ramo de fusão não avisava o tsunami. | `TsunamiEngine.onBlastMerged`: cria a onda se ainda não existir, ou reescala altura/velocidade/alcance/espessura/raio inicial pelo rendimento fundido, drena o que a onda menor já tinha erguido, reinicia o relógio e reenvia aos clientes. A onda guarda `sourceBlastId` e `blastSeed`, e o envio foi fatorado em `broadcast`. | `TsunamiEngine.kt`, `BlastEngine.kt` |
| 9 | Quem recebia **só o pacote de atualização** de uma explosão (estava fora do alcance do pacote inicial e entrou no alcance maior depois da fusão) via anel, tremor e sons **até 2 s atrasados** em relação à frente de choque do servidor. | `BlastSpawnPayload` não levava a idade da explosão, e o cliente começava em idade 0. | `BlastSpawnPayload.ageTicks` (VarInt) vai com `blast.ticks` nas atualizações. O cliente data o `bornNanos`/`ticks` para trás e desconta `lateTicks` do atraso dos sons e do abafamento. Explosões recebidas normalmente não mudam (idade 0). **Muda o formato do pacote: cliente e servidor precisam da mesma versão do mod.** | `ModNetworking.kt`, `BlastEffects.kt`, `client/ClientBlastManager.kt` |

### Achados analisados e rejeitados (não "corrigir")
Todos estes reproduzem exatamente o original em Rust ou são escolha de design:
- **Detritos na detonação de explosões `big`** nunca são lançados, porque a lista de blocos é limpa antes do laço. O Rust faz o mesmo (`lib.rs` ~835–912). Os detritos de explosões grandes saem pelo `ejecta` durante a escavação, e `DEBRIS_PERCENT` continua valendo lá.
- **A onda de choque empurra os blocos caindo lançados no mesmo tick.** O Rust também roda `shockwave()` depois de ejecta/carve/rim/slump/lift.
- **Faixa de amostragem de água do tsunami "invertida" para rendimentos enormes.** Não muda o comportamento (mesmos raios amostrados, `sectorWaterStartR` é um mínimo).
- **Explosão fundida mantém os sons do primeiro estouro.** É idêntico ao Rust (o som de cada explosão é enfileirado uma vez).
- **O anel do shader é centrado na origem desenhada (chão), não no centro.** É cópia fiel do shader Rust (`shader_pack_files.rs`).

### Ainda em aberto (baixa prioridade)
- Uma `PrimedTnt` carregada do disco depois de reiniciar o servidor passa de novo por `ENTITY_LOAD` e tem o pavio esticado reiniciado. Corrigir isso exige um attachment persistente ("já seguida"), por isso ficou de fora.
- As correções 1, 2, 5, 7 e 8 dependem do mundo real (fogo, chunks descarregando, reinício). Os testes unitários de `core/` não as cobrem. Elas precisam de um teste no jogo (ver abaixo).

### Verificação feita
- `gradlew build --offline` (JDK Temurin 25): **BUILD SUCCESSFUL**, **40/40 testes** passando, incluindo `GoldenTest`.
- Servidor dedicado de dev (`gradlew runServer`, mundo plano descartável `world_realism_test`, `REALISTIC_TNT_DEBUG=1`): subiu sem nenhum erro de Mixin. O `FireBlockMixin` aplica no bootstrap e os mixins novos de `ServerExplosion` aplicam na primeira explosão. Detonações pelo console: TNT vanilla + bloco adjacente (rendimento 2, `big`) e TNT vanilla sobre 8 `tnt_x10` (fundidas, rendimento 81). Pipeline completo de cratera, borda, fogo e onda de choque, com zumbis a 28–30 m mortos pela frente de choque, e parada limpa (`/stop` com o caminho novo de drenagem do tsunami). **Não testado em jogo:** fogo queimando TNT valorada, chunk descarregando no meio do tsunami/da cratera, reinício no meio de uma megaexplosão e cliente recebendo só o pacote de atualização.

### Observação (paridade com o Rust, não alterado)
- TNT **não fundida** (a mais de 2 blocos da carga) que fica dentro da cratera de uma explosão `big` é apagada pela escavação **sem detonar em cadeia**. O original em Rust faz o mesmo (a escavação não acende TNT). Mudar isso seria uma mudança de comportamento, não uma correção.

## Onda de choque sincronizada, tsunami real e nuvens (Claude M17b, 2026-11-27)

> **Atualização M18:** as nuvens volumétricas do céu (o deck Worley do Antigravity M14–M16 e as "cloud waves") **foram removidas a pedido do usuário**. O céu voltou a usar as nuvens vanilla. Tudo o que esta seção diz sobre o deck de nuvens é histórico. O cogumelo e a nuvem da explosão continuam.

> **Para o Antigravity:** nesta rodada o usuário pediu **melhorias**, não só correções. As reclamações foram três:
> 1. "a onda de choque visual tá chegando bem antes que a destruição real no mapa";
> 2. "o tsunami tá horroroso [...] primeiro vem o tsunami bonito, depois vem a água do mapa, e ela não inunda onde passa";
> 3. "as nuvens também precisam de muitas melhorias".
>
> Fora dessas três áreas o comportamento continua fiel (o `GoldenTest` continua passando). **O formato de rede mudou de novo:** há dois pacotes novos, `blast_sync` e `tsunami_sync`, então cliente e servidor precisam do mesmo jar.
>
> **Nomes:** os commits do Antigravity se chamam M14, M15 e M16 (nuvens Worley, detritos/poeira, cumulus e tsunami suave). As duas rodadas do Claude são **M17a** (correções) e **M17b** (esta seção). Este trabalho foi feito sobre `df5fb37` e depois **integrado em cima do M16 (`7927848`)**. Decisões da integração:
> - **Mantido do M16:** o deck de nuvens Worley/FBM inteiro e as "cloud waves" (clareira persistente que segue o vento e recondensa). A água da onda colocada como água caindo (`LEVEL 8`), que deixa a parede de blocos lisa; ao assentar, ela vira fonte (`settleColumn`/`settleAllNow`).
> - **Substituído:** o `physicalWaveH = waveH * 0.55` do M16. Com o shader ligado, a água real subia só 55% da onda desenhada, que é exatamente o defeito que o usuário odiou ("primeiro vem o tsunami bonito, depois a água do mapa"). Agora a água real **é** a onda.
> - **Substituído:** o `drainColumn` do M16 (poças rentes ao chão). O caminho de recuo/assentamento abaixo cobre bacias, terra baixa e escoamento com um lençol contínuo.
> - **Substituído:** o volume translúcido do tsunami (com os ajustes de largura e curl do M16), pela superfície opaca descrita abaixo.

### 1. Diagnóstico medido (antes de mexer)
Usei um servidor de dev com mundo plano descartável e `REALISTIC_TNT_DEBUG=1`. A instrumentação mede o custo de cada passada por tick (`perf blast=…` / `perf wave=…`) e faz um censo de alagamento por faixa de altura quando o tsunami termina e 10 s depois.

O cenário é um mar de 7 blocos de profundidade, com uma praia que sobe 1 bloco a cada 8 até +7, uma lagoa abaixo do nível do mar e `tnt_x1000` (rendimento 1001) detonada a 90 blocos da praia.

- **Onda de choque.** As passadas de destruição custavam **16 a 290 ms por tick** (o lift sozinho, nos ticks 7–9, ficava entre 160 e 235 ms). O servidor caía para uns 6 TPS no primeiro segundo. O anel do shader corria no relógio de parede do cliente (`System.nanoTime() - bornNanos`), e a destruição só avança um passo por tick completo. **O visual sempre chegava antes quando o servidor atrasava.** Os tetos de área por tick (`CARVE_PER_TICK`/`LIFT_PER_TICK`) só limitam a partir de cerca de 10k TNT. O anel também seguia até 16× o tamanho da explosão, enquanto a destruição para em cerca de 2,5×. Ele passava por terreno que nunca muda.
- **Tsunami.** A frente do shader também usava o relógio de parede, sem nenhuma correção vinda do servidor, e o tsunami custava **43–65 ms por tick**. O `drainBehind` apagava, no mesmo tick, toda a água atrás da crista. **Das 12.134 colunas de terra 2 ou mais blocos acima do mar que a onda alcançou, 0 ficaram molhadas.** Só alagava terra exatamente no nível do mar.

### 2. Sincronia servidor → cliente (novo)
| O quê | Onde |
|---|---|
| `SyncClock`: relógio do cliente escravo dos ticks do servidor. Pode adiantar no máximo 2,5 ticks entre relatórios, é monotônico e desconta pausas. `ShockSync.destructionFront` (frente segurada pela passada atrasada) e `ShockSync.visibleFront` (2 ticks de atraso para a entrega e o re-mesh dos chunks). | `core/SyncClock.kt` (novo, com testes em `SyncClockTest`) |
| `BlastSyncPayload` (a cada tick: id, ticks do servidor e a frente real de destruição, carve/lift/rim) e `TsunamiSyncPayload` (a cada tick: raio da crista que a água realmente alcançou, as 16 energias vivas por setor e `finished`). | `ModNetworking.kt`, `BlastEffects.sendSync`, `BlastEngine.onLevelTick`, `TsunamiEngine.sendSync` |
| O cliente usa esse relógio no anel, na bola de fogo, no cogumelo e no tremor de câmera, que agora chega quando o anel visível chega. Uma explosão sem sync por 3 s é removida (outra dimensão, fora do alcance ou expulsa pelo `MAX_BLASTS`). A frente reportada nunca anda para trás, porque uma fusão reabre passadas. | `client/ClientBlastManager.kt`, `core/ClientEffectMath.kt` (`ShownBlast.front`, `shakeStrength(…, front)`) |
| Shader: `Blast*Meta.w` passou de 1 para `1 + frente visível`. `tnt_shock`, o anel de condensação e a reação das nuvens usam `b.front`. O anel tem força total até o alcance de choque (3,75× o tamanho) e some até 6× (antes ia até 16×). | `shockwave.fsh` |

### 3. Tsunami: a água real **é** a onda
**Servidor (`TsunamiEngine.kt`, reescrito no meio):**
- **A crista só avança quando o anel foi escrito.** O orçamento é de `WAVE_WRITES_PER_TICK = 9000` blocos por tick. Se ele acaba, a crista **espera** e o tick seguinte continua o mesmo anel (`resumeIndex`/`holding`). O raio enviado ao cliente é exatamente esse.
- **Nada some atrás da crista.** Na rampa de trás, a coluna de terra mantém uma lâmina (metade da profundidade máxima, no mínimo 1 bloco). Quando a onda sai dela, vai para `receding`: segura a água por 2–8 s (`recedeHoldTicks`) e baixa 1 bloco a cada 6–30 ticks (`recedeIntervalTicks`), com o orçamento `RECEDE_WRITES_PER_TICK = 3000`. Colunas de mar voltam ao nível do mar em poucos ticks.
- **Onde a água fica** (`TsunamiMath.Settle`):
  - `BASIN`: terra abaixo do mar enche até o nível do mar e fica alagada.
  - `FLOODED`: terra até +2 acima do mar, com 2 ou mais blocos de água, fica com 1 camada de água parada.
  - `RUNOFF`: terreno mais alto vira água corrente que escorre morro abaixo e seca sozinha.
  - `DRY`: a onda mal molhou.

  A água da onda é colocada "silenciosa" (sem tick de fluido), então ao assentar recebe `scheduleTick` para voltar a ser água vanilla.
- **Velocidade** `waveSpeed = 9 + 2.4·∛Y` (12–30 b/s; antes era 12 + 3.2·∛Y, 14–42). As perdas em terra e em penhascos agora dependem da **distância** percorrida (`landDecayPerTick`, `barrierDecayPerTick`), não da quantidade de ticks.
- **Wobble da crista igual ao do shader** (`TsunamiMath.crestWobble`), com o mesmo perfil 0,32/0,68.
- **Bugs corrigidos:**
  - O buraco seco na praia lavada: `newBaseY` agora é o sólido real, e a terra enche a partir do chão.
  - A água em cima da copa das árvores: o terreno agora vem de `MOTION_BLOCKING_NO_LEAVES`, e capim e flores são substituídos (`floodable`).
  - Uma fusão agora devolve as energias semeadas (`seededEnergies`) em vez das já gastas.
- **Descarregar chunk, descarregar nível ou parar o servidor** leva cada coluna direto ao nível em que ela assentaria. A lagoa formada continua lagoa.

**Cliente/shader:**
- A parede foi **reescrita como superfície de água opaca** (height field sobre o mar, com marcha e bisseção e o mesmo perfil e wobble do servidor). Antes era um volume translúcido, que parecia uma "tigela de vidro" e deixava ver o lado de trás. A superfície tem:
  - normal real;
  - reflexo do céu por Fresnel e brilho do sol;
  - turquesa onde a crista é fina e está contra a luz;
  - espuma na crista, na face íngreme e um rendado atrás.
- O perfil é dilatado em cerca de 0,8 bloco e elevado 0,15, para envolver os degraus de blocos reais.
- O raio da crista vem do `tsunami_sync`, suavizado (cerca de 0,12 s) e **nunca à frente** do servidor. As energias são as vivas, então a parede morre onde a água real morreu. Depois de `finished`, some em 1,2 s.

### 4. Nuvens (por cima do deck Worley do M16)
| Mudança | Detalhe |
|---|---|
| Cloud waves no relógio do servidor | Enquanto a explosão vive, a "cloud wave" do M16 envelhece pelo relógio sincronizado da explosão (`ClientBlastManager.activeCloudWaves` reancora o `bornNanos`). O empurrão e a borda no deck andam junto com o anel de choque; depois seguem no relógio normal, sem salto. |
| Ordem de profundidade | `tnt_volumetric_clouds` ganhou uma janela `[tMin, tMax]`. O deck é cortado no cogumelo e na superfície do tsunami: deck distante → explosões → deck entre a onda e o cogumelo → tsunami → deck mais perto. |
| Cogumelo | Três amostras de luz em distâncias crescentes, fase Henyey-Greenstein dupla (borda prateada contra o sol), termo "powder", topo do cogumelo velho mais claro (condensado), cor do pôr do sol e perspectiva aérea. |
| Granulado | O jitter (IGN) muda a cada frame (`CloudDrift.w`, um vec4 novo no fim do UBO, que agora tem **43 vec4**: os 34 originais, mais as 8 cloud waves do M16, mais `CloudDrift`). Assim o banding vira grão fino em vez de padrão fixo. |
| Não portado | O ruído periódico do Claude (que tirava o "salto" do céu a cada 4096 blocos) e a reação de deck por explosão foram escritos para o deck antigo. O deck Worley do M16 substituiu os dois. O salto a cada 4096 blocos ainda pode existir no deck Worley (a câmera é embrulhada em 4096 em `ShockwaveRenderer.wrapCoord`). |

### 5. Verificação
- `gradlew build` sobre o M16 integrado: **51/51 testes** (os do M16, incluindo `GoldenTest`, mais `SyncClockTest` e os novos casos de `TsunamiMathTest`). O UBO foi conferido: **43 vec4** no bloco GLSL e 43 escritas no `ShockwaveRenderer`.
- O shader **compila** no cliente de dev: "Realistic TNT shockwave post-processing shader compiled successfully" no log, numa RTX 2060 SUPER com OpenGL 3.3.
- **Teste visual automático:** com o arquivo `run/realistic_tnt_autoshot` presente (ou `REALISTIC_TNT_AUTOSHOT=1`), o cliente salva screenshots `m17_blast*_t*.png` e `m17_wave*_t*.png` em horários fixos depois de cada explosão e de cada tsunami (`client/AutoShot.kt`). No uso normal fica desligado. Para rodar:
  1. `gradlew runServer` com o roteiro de console.
  2. `gradlew runClient --args="--quickPlayMultiplayer localhost:25599 --username M15Tester"`.
- **Censo do tsunami, antes e depois** (mesmo cenário):

  Censo medido no código **integrado sobre o M16**. Antes da integração os números eram praticamente os mesmos. Com a água "caindo" (`LEVEL 8`) do M16 também na terra, a faixa de 2–4 blocos caía para 639 colunas molhadas, porque essa água escorria quando um vizinho atualizava. Por isso, na terra a onda usa água-fonte.

  | Terra que a onda alcançou | Antes (motor antigo): molhada no fim | Agora: alcançada | Agora: alagada no fim |
  |---|---|---|---|
  | 0–1 bloco acima do mar | 51.145 / 74.035 (colunas no nível do mar) | 49.957 | 53.280 (lagoas/bacias + camada parada) |
  | 2–4 blocos acima do mar | **0** / 6.681 | 4.303 | 2.097 (1.853 blocos de água parada permanente) |
  | 5+ blocos acima do mar | **0** / 5.453 | 1.082 | 0 (escorre de volta, por desenho) |

  Custo do tsunami no servidor: antes **43–65 ms por tick** durante toda a onda. Agora, em 370 ticks de onda mais recuo: mediana de 5,6 ms, p95 de 40 ms e máximo de 75 ms.
- **Capturas do teste automático** (cliente de dev, 1000 TNT no mar, câmera na praia): `docs/m17/antes_tsunami_vidro.jpg` (antes: a "tigela de vidro"), `docs/m17/tsunami_parede.jpg` e `docs/m17/tsunami_chegando.jpg` (agora: parede opaca com espuma, chegando na praia), `docs/m17/tsunami_alagamento.jpg` (o alagamento que fica depois), `docs/m17/explosao_terra.jpg` (100 TNT em terra: anel, poeira e blocos lançados juntos).
- Revisão adversarial (3 revisores: sync, tsunami e shader). Achados corrigidos:
  - A borda de trás drenava a terra na hora, sem passar pelo ciclo de segurar e recuar.
  - O deck de nuvens sumia sem explosão ativa.
  - Explosão congelada no cliente ao trocar de dimensão.
  - Fusão reaproveitando a energia gasta da onda menor.
  - Deck próximo desenhado sobre o tsunami.
  - Anel recuando depois de uma fusão.
  - `getBlockState` podendo carregar chunk.
  - O descarregamento drenando abaixo do nível de alagamento.
  - O descarregamento de chunk varrendo tudo. Agora usa uma caixa de rejeição.

### 6. Limitações conhecidas / próximos passos
- Explosões nos slots 1 e 2 não entram no corte do deck de nuvens: só a maior, no slot 0, ordena corretamente contra o deck.
- O cogumelo ainda vive só `lifeSecs` (12·√(tamanho/4.8) s). Cogumelos reais duram minutos, e esticar isso exige mexer no ciclo de vida dos slots.
- A forma do cogumelo continua sendo a união de bolhas da M13. Ficaram como próximos passos: SDF com toro de verdade, rolagem poloidal e "saia" do caule.
- O custo das passadas de destruição (lift: até 235 ms por tick com 1000 TNT) não foi otimizado. A sincronia faz o visual esperar, mas o servidor continua lento nesses ticks. Um próximo passo seguro é um cache de `coverOf` por `BlockState`.
- Os logs de performance (`perf …`) e o censo do tsunami só rodam com `REALISTIC_TNT_DEBUG`.

## Explosões grandes lisas e sem nuvens volumétricas (Claude M18, 2026-11-27)

> **Para o Antigravity:** o usuário relatou que uma explosão de 100k "não consegue completar a animação, pula pro resultado do nada, some o cogumelo e a onda de choque" e pediu para otimizar. Também pediu para **tirar as nuvens volumétricas** do céu.

### Medição (servidor de dev, mundo plano, `tnt_x100000`)
| | Antes | Depois |
|---|---|---|
| Custo da explosão por tick | 70–370 ms, com picos de 809 ms e **3,4–5,1 s** num único tick | mediana **15,6 ms**, p95 35 ms, máximo 164 ms (um pico no arrancamento) |
| Ritmo do servidor | cerca de 1/4 do tempo real, "Can't keep up" | **20 ticks/s do começo ao fim** (400 ticks de explosão) |
| Cliente | cogumelo e onda sumiam e pulavam para o resultado | cogumelo e anel continuam até o fim (captura 40 s depois mostra o cogumelo subindo) |

Medição por passada antes da correção: escavação de 100–370 ms por tick, arrancamento ("lift") de 115–475 ms por tick, e a passada de fogo levou **3.428 ms** num tick.

### O que foi feito
| Problema | Correção | Arquivos |
|---|---|---|
| O cliente apagava a explosão depois de 3 s sem sync. Um tick travado de 3–5 s fazia o cogumelo e o anel sumirem (bug da M17b). | Uma explosão só é dada como perdida quando o servidor continua mandando sync de outras coisas e não dela (`lastAnySyncNanos`), ou depois de 60 s sem nada. Com o servidor travado, o cliente espera no relógio sincronizado. Vale também para o tsunami. | `client/ClientBlastManager.kt` |
| A passada de fogo usava `setBlockStandard`. A atualização de vizinho na borda da área carregada fazia o servidor **carregar ou gerar chunks de forma síncrona** dentro do tick (3,4 s). | `WorldOps.setBlockLoadSafe`: só notifica vizinhos quando os chunks vizinhos estão carregados. O `onPlace` continua rodando, então o fogo e a água ainda agendam seus ticks. Usado também no fogo, no deslizamento ("slump") e na enxurrada do tsunami. | `WorldOps.kt`, `BlastDestruction.kt`, `TsunamiEngine.kt` |
| Os tetos por tick (`CARVE_PER_TICK`/`LIFT_PER_TICK`) são de **área** e não de tempo. Com 100k cada tick custava centenas de ms. | **Orçamento de tempo adaptativo:** cada explosão grande tem um `workScale` (0,02–1) que multiplica os tetos. Ele cai na hora quando o tick estoura e sobe no máximo 25% por tick quando sobra tempo (`BLAST_TICK_BUDGET_MS = 25`, dividido entre as explosões ativas). A explosão vive além do `lifeTicks` até as passadas terminarem (no máximo 3 vidas). O anel sincronizado da M17b espera pela destruição real. | `BlastEngine.kt`, `core/BlastMath.kt` (`BlastState.workScale`/`passesDone`), `core/BlastConstants.kt` |
| A escavação ao vivo chamava `level.setBlock` em cada bloco (cerca de 160 mil por tick). | Colunas agrupadas por chunk, escrita direta na seção (como o `carveChunk` diferido já fazia), notificação ao cliente por bloco com `chunkSource.blockChanged`, e heightmap e luz recalculados uma vez por chunk (`refreshChunk`). | `BlastDestruction.kt` |
| `coverOf` montava strings a cada chamada e `blockName` fazia `toString()` a cada leitura (o lift lê 40 blocos por coluna). | Cache por nome (`coverOf`) e por `Block` (`blockName`), e um chunk por coluna no lift. O resultado é idêntico (`GoldenTest` continua passando). | `core/BlastMath.kt`, `WorldOps.kt`, `BlastDestruction.kt` |

**Efeito colateral:** numa explosão enorme, a cratera agora leva vários segundos para se completar (cerca de 10 s em 100k). Antes a explosão inteira parava o servidor. O anel visual acompanha a destruição real.

### Nuvens volumétricas removidas
- Saíram o deck Worley/FBM do céu, as "cloud waves", o `CloudRendererMixin` (as nuvens vanilla voltaram), os helpers de nuvem do `ClientEffectMath` e seus testes, e as chaves `VOLUMETRIC_CLOUDS`/`CLOUD_PUSH_MIN_YIELD`. Arquivos de configuração antigos com essas chaves são aceitos e ignorados.
- O UBO voltou a ter **35 vec4**. O `CloudParams` ficou reservado (zerado) e o `CloudDrift.w` continua levando o índice do frame para o jitter.
- Sem explosão nem tsunami ativos, o passe de pós-processamento **não roda** (antes rodava em todo frame por causa das nuvens).
- O cogumelo, o anel de condensação, a poeira e o vapor da explosão continuam.

### Verificação
- `gradlew build`: **49/49 testes**, incluindo `GoldenTest`. Os 2 testes removidos eram das nuvens.
- O shader compila no cliente de dev.
- Teste visual automático da explosão de 100k: cliente a 380 blocos, capturas até 40 s depois.

## Pendente (Fases 4 e 5)
- Benchmark sistemático de performance / perfis e suíte de testes de integração (`GameTest`).
- Capturas reais do jogo, divulgação completa de uso de IA e empacotamento para publicação.
