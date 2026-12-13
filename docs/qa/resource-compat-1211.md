# Resource compatibility on Fabric 1.21.1

The pre-fix JAR at 4a4de88 had a static detonator item model. It contained the
32 × 256 animated GPS strips without animation metadata and ten unused item
definitions under the newer items directory. Minecraft 1.21.1 loads item
models from models/item and reads animation timing from adjacent PNG metadata.

The port now selects the idle sprite, no signal, nearby and sixteen directional
sprites with ordered model overrides. The property is clamped to [0, 1], so the
client divides the state by 18 and thresholds lie midway between adjacent
states. The independent hazard LED composite from newer versions is not part
of this conversion.

The axe mineable tag for charred wood was absent. The tag now appends both
blocks without replacing vanilla entries. The thirteen crafting recipes had
no recipe-book unlocks. Each now has a 1.21.1 inventory advancement that
rewards the corresponding recipe on obtaining one of its ingredients. Ingredient
counts and outputs remain unchanged. The tactical notebook key and category
use the existing English and Brazilian Portuguese translation keys.

Run PortResourceTest on the processed resource classpath. Check the remapped
JAR for 24 detonator animation metadata files, 13 recipe advancements, one
detonator base model, and no assets/realistic_tnt/items JSON. Check the
server log for failed recipe, tag or advancement parsing.

Pending live checks include the GPS sprite while rotating through all sixteen
sectors, changing dimension, and clearing links. Verify recipe discovery in
a fresh survival world with limited crafting, axe speed on both charred wood
blocks, notebook key labels in both locales and a resource reload.
