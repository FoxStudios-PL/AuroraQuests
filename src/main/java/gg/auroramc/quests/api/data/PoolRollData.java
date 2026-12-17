package gg.auroramc.quests.api.data;

import java.util.List;

/**
 * One roll of a timed-random pool for one player.
 *
 * @param timestamp   when the roll happened
 * @param quests      every rolled quest, base roll first then bonus quests
 * @param bonusQuests the part of {@code quests} granted by {@code bonus-quests:} (permission);
 *                    empty for a player without bonus and for any roll saved before bonus
 *                    quests existed
 */
public record PoolRollData(Long timestamp, List<String> quests, List<String> bonusQuests) {
    public PoolRollData {
        bonusQuests = bonusQuests == null ? List.of() : bonusQuests;
    }

    public PoolRollData(Long timestamp, List<String> quests) {
        this(timestamp, quests, List.of());
    }

    public boolean isBonus(String questId) {
        return bonusQuests.contains(questId);
    }
}
