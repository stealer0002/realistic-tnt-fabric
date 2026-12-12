# Another player could take the drone

1. On the [dedicated server](drones.md), use two non-operators. A places and pilots the drone. B tries to link and sneak-pick it up. Damage A while B watches.
2. A exits and lets the drone land. B repeats pickup. Check both inventories and the entity.
3. Have A recover it, place again, then grant B operator status and retry with B. Repeat after a restart.

**Pass** One pilot controls movement. A remains vulnerable. No occupied drone can be taken. A parked drone goes only to its placer or an operator, exactly once. Previously B received the item even without operator status. Legacy drones without owner data require an operator.
