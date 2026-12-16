package gg.auroramc.quests.objective;

import com.destroystokyo.paper.event.player.PlayerJumpEvent;
import gg.auroramc.quests.api.objective.Objective;
import gg.auroramc.quests.api.objective.ObjectiveDefinition;
import gg.auroramc.quests.api.profile.Profile;
import gg.auroramc.quests.api.quest.Quest;
import org.bukkit.event.EventPriority;

/**
 * JUMP: counts the player's jumps while the task is active. The count lives in the quest data
 * like any progress, so it follows the player from shard to shard, unlike the vanilla jump
 * statistic (minecraft:custom/jump) which stays on the shard where it was made.
 * <pre>
 * task: JUMP
 * args:
 *   amount: 20
 * </pre>
 */
public class JumpObjective extends Objective {

    public JumpObjective(Quest quest, ObjectiveDefinition definition, Profile.TaskDataWrapper data) {
        super(quest, definition, data);
    }

    @Override
    protected void activate() {
        onEvent(PlayerJumpEvent.class, e -> progress(1, meta(e.getTo())), EventPriority.MONITOR);
    }
}
