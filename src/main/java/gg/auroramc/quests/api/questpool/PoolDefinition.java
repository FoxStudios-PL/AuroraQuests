package gg.auroramc.quests.api.questpool;

import gg.auroramc.quests.api.quest.QuestDefinition;
import gg.auroramc.quests.api.quest.QuestRequirement;
import gg.auroramc.quests.config.advancement.PoolAdvancementConfig;
import gg.auroramc.quests.util.BonusQuests;
import lombok.Builder;
import lombok.Getter;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Getter
@Builder
public class PoolDefinition {
    private final String id;
    private final PoolType type;
    private final String name;
    private final Map<String, Integer> difficulties;
    private final String resetFrequency;
    private final Boolean rerollOnCompletion;
    /** @see PoolConfig#getAvoidDuplicateTags() */
    private final boolean avoidDuplicateTags;
    /** Bonus quests granted by permission on top of {@link #difficulties}; never null. */
    @Builder.Default
    private final List<BonusQuests.Rule> bonusQuests = List.of();
    /** {@code on-all-completed:} of the pool, {@code null} when absent. */
    private final PoolConfig.AllCompleted onAllCompleted;
    private final PoolConfig.PoolMenuItem menuItem;
    private final PoolConfig.PoolMenu menu;
    private final PoolConfig.Leveling leveling;
    private final QuestRequirement requirement;
    /** Raw {@code advancement:} section of the pool config, {@code null} when absent. */
    private final PoolAdvancementConfig advancement;

    private final LinkedHashMap<String, QuestDefinition> quests;

    public boolean isResetFrequencyValid() {
        return resetFrequency != null && resetFrequency.split("\\s").length == 6;
    }
}
