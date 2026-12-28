package gg.auroramc.quests.api.questpool;

import gg.auroramc.quests.api.data.PoolRollData;

import java.util.function.Predicate;

/** When a roll counts as finished for {@code on-all-completed:}. */
final class AllCompletedRule {
    private AllCompletedRule() {
    }

    /** Every base quest is done; an empty roll is never done, and bonus quests are not required. */
    static boolean isDone(PoolRollData roll, Predicate<String> completed) {
        var base = roll.quests().stream().filter(id -> !roll.isBonus(id)).toList();
        return !base.isEmpty() && base.stream().allMatch(completed);
    }
}
