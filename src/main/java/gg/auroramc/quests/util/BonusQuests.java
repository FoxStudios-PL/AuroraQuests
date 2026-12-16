package gg.auroramc.quests.util;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Bonus quests of a timed-random pool: extra quests a player gets on top of the pool's
 * {@code difficulties:} quotas when he holds a permission ({@code bonus-quests:} in the pool
 * config).
 *
 * <p>Kept free of any Bukkit type on purpose: the permission check is passed in as a
 * predicate, so the whole resolution can be exercised without a server.
 */
public final class BonusQuests {
    private BonusQuests() {
    }

    /**
     * One {@code bonus-quests:} entry.
     *
     * @param permission permission that grants the bonus
     * @param difficulty difficulty id the bonus quests are drawn from
     * @param amount     how many quests of that difficulty the permission adds (&gt; 0)
     */
    public record Rule(String permission, String difficulty, int amount) {
    }

    /**
     * Turns the raw {@code bonus-quests:} entries (YAML maps with {@code permission},
     * {@code difficulty} and {@code amount}) into rules, dropping (and reporting) the unusable
     * ones: missing permission or difficulty, or an amount that is not a whole number of at
     * least 1. A missing amount means 1.
     *
     * @param raw     the raw entries, may be {@code null}
     * @param onError receives one human-readable line per dropped entry; may be {@code null}
     * @return an immutable list, empty when nothing is configured
     */
    public static List<Rule> parse(List<? extends Map<?, ?>> raw, Consumer<String> onError) {
        if (raw == null || raw.isEmpty()) return List.of();

        var rules = new ArrayList<Rule>(raw.size());
        int index = 0;
        for (var entry : raw) {
            index++;
            if (entry == null) continue;
            var permission = text(entry.get("permission"));
            var difficulty = text(entry.get("difficulty"));
            var rawAmount = entry.get("amount");
            Integer amount = rawAmount == null ? Integer.valueOf(1) : wholeNumber(rawAmount);

            if (permission.isEmpty() || difficulty.isEmpty() || amount == null || amount < 1) {
                if (onError != null) {
                    onError.accept("bonus-quests entry #" + index + " ignored: it needs a permission, a difficulty"
                            + " and an amount of at least 1 (got " + entry + ")");
                }
                continue;
            }
            rules.add(new Rule(permission, difficulty, amount));
        }
        return List.copyOf(rules);
    }

    private static String text(Object o) {
        return o == null ? "" : String.valueOf(o).trim();
    }

    private static Integer wholeNumber(Object o) {
        if (o instanceof Integer i) return i;
        if (o instanceof Number n) {
            double d = n.doubleValue();
            return d == Math.rint(d) && Math.abs(d) < Integer.MAX_VALUE ? (int) d : null;
        }
        try {
            return Integer.parseInt(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * Bonus quotas of one player: every rule whose permission he holds adds its amount to its
     * difficulty. Rules stack (two permissions held = both bonuses).
     *
     * @param rules         the pool's rules
     * @param hasPermission permission check of the player
     * @return difficulty -&gt; number of bonus quests, empty when the player holds none of them
     */
    public static Map<String, Integer> quotasFor(List<Rule> rules, Predicate<String> hasPermission) {
        if (rules == null || rules.isEmpty()) return Map.of();

        var quotas = new LinkedHashMap<String, Integer>();
        for (var rule : rules) {
            if (hasPermission.test(rule.permission())) {
                quotas.merge(rule.difficulty(), rule.amount(), Integer::sum);
            }
        }
        return quotas;
    }
}
