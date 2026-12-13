package gg.auroramc.quests.api.objective.filter;

import gg.auroramc.aurora.api.item.TypeId;
import gg.auroramc.quests.api.objective.ObjectiveMeta;
import gg.auroramc.quests.util.GreyMobs;

/** filters.not-grey: only mobs that are not too weak for the player count. */
public class NotGreyFilter implements ObjectiveFilter {
    @Override
    public boolean filter(ObjectiveMeta meta) {
        var mob = meta.getVariable("mob", TypeId.class).or(() -> meta.getVariable("type", TypeId.class));
        return mob.isEmpty() || !GreyMobs.isGrey(meta.getPlayer(), mob.get());
    }
}
