package gg.auroramc.quests.api.questpool;

import gg.auroramc.quests.api.data.PoolRollData;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AllCompletedRuleTest {
    private static final PoolRollData ROLL = new PoolRollData(1L, List.of("a", "b", "c", "bonus"), List.of("bonus"));

    @Test
    void needsEveryBaseQuest() {
        assertFalse(AllCompletedRule.isDone(ROLL, Set.of("a", "b", "bonus")::contains));
        assertTrue(AllCompletedRule.isDone(ROLL, Set.of("a", "b", "c", "bonus")::contains));
    }

    @Test
    void bonusQuestIsNotRequired() {
        assertTrue(AllCompletedRule.isDone(ROLL, Set.of("a", "b", "c")::contains));
    }

    @Test
    void emptyRollIsNeverDone() {
        assertFalse(AllCompletedRule.isDone(new PoolRollData(1L, List.of()), id -> true));
    }
}
