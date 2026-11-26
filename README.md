# Realistic TNT — Java Edition (Fabric 26.3)

Port em andamento do [stealer0002/horizon-realistic-tnt](https://github.com/stealer0002/horizon-realistic-tnt) para **Minecraft 26.3 (Fabric + Kotlin)**.

## Escopo atual ("o grosso" — mecânica de servidor)
- 7 blocos de TNT valorada (`tnt_x2` a `tnt_x1000000`), receitas, loot tables e aba criativa.
- Detonador remoto (`realistic_tnt:detonator`) com vínculo em `minecraft:custom_data` (até 64 TNTs, fusível fixo de 100 ticks).
- Comando `/tnt <n>` (op nível 2, `1..200000`, alcance de 128 blocos).
- Escalonamento ilimitado por raiz cúbica, fusão de massas de TNT (`MAX_FOLD`) e fusão de explosões próximas (`MERGE_TICKS`).
- Escavação progressiva de cratera em anéis, borda (`rim`), deslizamento de paredes (`slump`), cozimento térmico (`Heat`/`scorch`), fogo (`ignite`), detritos voadores (`FallingBlockEntity` com teto `MAX_FALLING`), impactos secundários e onda de choque (dano e empurrão).
- Fusíveis estendidos com contagem regressiva na actionbar e retenção de chunks via tickets.
- Configuração em `config/realistic_tnt.conf`.

## Pendente para a próxima etapa (efeitos e cliente)
- Partículas (`burst`, `plume`, `dust_ring`, `smoke_trails`, `crumbs`, `puffs`).
- Sons atrasados pela velocidade da onda de choque, zumbido e abafamento (`muffle`).
- Tremor de câmera e pacote servidor→cliente para efeitos em LAN/servidor dedicado.
- Passe de pós-processamento / shader nativo (spike da Fase 1 / Camada 2).
- Divulgação completa de uso de IA e capturas reais do jogo antes de publicação.
