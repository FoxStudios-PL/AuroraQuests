package gg.auroramc.quests.util;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BonusQuestsTest {
    private record Q(String id, List<String> tags) {
        static Q of(String id, String... tags) {
            return new Q(id, List.of(tags));
        }
    }

    private static final Function<Q, Collection<String>> TAGS = Q::tags;

    private static Map<String, Object> entry(Object permission, Object difficulty, Object amount) {
        var m = new LinkedHashMap<String, Object>();
        if (permission != null) m.put("permission", permission);
        if (difficulty != null) m.put("difficulty", difficulty);
        if (amount != null) m.put("amount", amount);
        return m;
    }

    @Test
    void parseKeepsValidEntriesAndDefaultsAmountToOne() {
        var errors = new ArrayList<String>();
        var rules = BonusQuests.parse(List.of(
                entry("aurora.quests.daily.bonus.1", "normale", 1),
                entry(" aurora.quests.daily.bonus.2 ", " difficile ", null),
                entry("x", "normale", "2")), errors::add);

        assertEquals(List.of(
                new BonusQuests.Rule("aurora.quests.daily.bonus.1", "normale", 1),
                new BonusQuests.Rule("aurora.quests.daily.bonus.2", "difficile", 1),
                new BonusQuests.Rule("x", "normale", 2)), rules);
        assertTrue(errors.isEmpty());
    }

    @Test
    void parseDropsAndReportsInvalidEntries() {
        var errors = new ArrayList<String>();
        var rules = BonusQuests.parse(List.of(
                entry(null, "normale", 1),
                entry("p", null, 1),
                entry("p", "normale", 0),
                entry("p", "normale", "beaucoup"),
                entry("p", "normale", 1.5)), errors::add);

        assertTrue(rules.isEmpty());
        assertEquals(5, errors.size());
    }

    @Test
    void parseOfNothingIsEmpty() {
        assertTrue(BonusQuests.parse(null, null).isEmpty());
        assertTrue(BonusQuests.parse(List.of(), null).isEmpty());
    }

    @Test
    void quotasOnlyCountHeldPermissionsAndStack() {
        var rules = List.of(
                new BonusQuests.Rule("bonus.1", "normale", 1),
                new BonusQuests.Rule("bonus.2", "normale", 1),
                new BonusQuests.Rule("bonus.3", "difficile", 2));

        assertTrue(BonusQuests.quotasFor(rules, p -> false).isEmpty());
        assertEquals(Map.of("normale", 1), BonusQuests.quotasFor(rules, "bonus.1"::equals));
        assertEquals(Map.of("normale", 2, "difficile", 2), BonusQuests.quotasFor(rules, p -> true));
        assertTrue(BonusQuests.quotasFor(List.of(), p -> true).isEmpty());
    }

    @Test
    void bonusNeverRepeatsABaseQuest() {
        var a = Q.of("a"); var b = Q.of("b"); var c = Q.of("c");
        var pickable = new HashMap<String, List<Q>>();
        pickable.put("normale", List.of(a, b, c));

        var base = QuestRollSelector.select(pickable, Map.of("normale", 1), false, TAGS, null);
        var basePicked = base.values().stream().flatMap(List::stream).toList();
        var bonus = QuestRollSelector.selectBonus(pickable, Map.of("normale", 2), basePicked, false, TAGS, null);

        Set<Q> all = new HashSet<>(basePicked);
        bonus.get("normale").forEach(q -> assertTrue(all.add(q), "doublon " + q));
        assertEquals(3, all.size());
    }

    @Test
    void bonusAvoidsTagsOfTheBaseRoll() {
        var mine = Q.of("mine", "minage"); var mine2 = Q.of("mine2", "minage"); var fish = Q.of("fish", "peche");
        var pickable = new HashMap<String, List<Q>>();
        pickable.put("facile", List.of(mine));
        pickable.put("normale", List.of(mine2, fish));

        var base = QuestRollSelector.select(pickable, Map.of("facile", 1), true, TAGS, null);
        var basePicked = base.values().stream().flatMap(List::stream).toList();
        var bonus = QuestRollSelector.selectBonus(pickable, Map.of("normale", 1), basePicked, true, TAGS, null);

        assertEquals(List.of(fish), bonus.get("normale"));
    }

    @Test
    void bonusFallsBackWhenOnlyConflictingQuestsAreLeft() {
        var mine = Q.of("mine", "minage"); var mine2 = Q.of("mine2", "minage");
        var pickable = new HashMap<String, List<Q>>();
        pickable.put("normale", List.of(mine, mine2));

        var base = QuestRollSelector.select(pickable, Map.of("normale", 1), true, TAGS, null);
        var basePicked = base.values().stream().flatMap(List::stream).toList();
        var fallbacks = new ArrayList<Integer>();
        var bonus = QuestRollSelector.selectBonus(pickable, Map.of("normale", 1), basePicked, true, TAGS,
                (d, n) -> fallbacks.add(n));

        assertEquals(1, bonus.get("normale").size());
        assertFalse(basePicked.contains(bonus.get("normale").get(0)));
        assertEquals(List.of(1), fallbacks);
    }

    @Test
    void bonusIsShortWhenThePoolIsExhausted() {
        var a = Q.of("a");
        var pickable = new HashMap<String, List<Q>>();
        pickable.put("normale", List.of(a));

        var bonus = QuestRollSelector.selectBonus(pickable, Map.of("normale", 1), List.of(a), false, TAGS, null);
        assertTrue(bonus.get("normale").isEmpty());
    }

    @Test
    void noBonusQuotaMeansNoBonusAndNoChangeToTheBaseRoll() {
        var a = Q.of("a"); var b = Q.of("b");
        var pickable = new HashMap<String, List<Q>>();
        pickable.put("normale", List.of(a, b));

        var before = QuestRollSelector.select(pickable, Map.of("normale", 1), true, TAGS, null);
        assertTrue(QuestRollSelector.selectBonus(pickable, Map.of(), List.of(a), true, TAGS, null).isEmpty());
        assertEquals(before, QuestRollSelector.select(pickable, Map.of("normale", 1), true, TAGS, null));
    }
}
