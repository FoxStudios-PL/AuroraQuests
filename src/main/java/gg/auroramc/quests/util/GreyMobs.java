package gg.auroramc.quests.util;

import gg.auroramc.aurora.api.item.TypeId;
import gg.auroramc.levels.api.AuroraLevelsProvider;
import gg.auroramc.quests.AuroraQuests;
import gg.auroramc.quests.config.Config;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.regex.Pattern;

/**
 * "Grey" mobs, as in most MMOs: a mob too weak for the player stops counting for tasks
 * that use {@code filters.not-grey}. Mobs at the player's level or above always count.
 * The mob level is read from its id ({@code _NivN} by default), the player level from AuroraLevels.
 */
public final class GreyMobs {
    private static String cachedRegex;
    private static Pattern cachedPattern;

    private GreyMobs() {
    }

    private static Config.GreyMobsConfig config() {
        var c = AuroraQuests.getInstance().getConfigManager().getConfig().getGreyMobs();
        return c != null ? c : new Config.GreyMobsConfig();
    }

    /** Adventure level of the player, or -1 when AuroraLevels is not available. */
    public static int playerLevel(Player player) {
        if (player == null) return -1;
        if (!Bukkit.getPluginManager().isPluginEnabled("AuroraLevels")) return -1;
        return (int) AuroraLevelsProvider.getLeveler().getUserData(player).getLevel();
    }

    /** Lowest mob level that still counts for this player (1 when unknown). */
    public static int minLevel(Player player) {
        int level = playerLevel(player);
        if (level < 0) return 1;
        var c = config();
        int every = Math.max(1, c.getEvery());
        int gap = c.getBaseGap() + Math.max(0, (level - c.getStartLevel()) / every);
        return Math.max(1, level - gap);
    }

    /** Level written in the mob id, or -1 when the id carries none. */
    public static int mobLevel(TypeId mob) {
        if (mob == null) return -1;
        var regex = config().getLevelPattern();
        if (regex == null || regex.isEmpty()) return -1;
        if (!regex.equals(cachedRegex)) {
            cachedPattern = Pattern.compile(regex, Pattern.CASE_INSENSITIVE);
            cachedRegex = regex;
        }
        var m = cachedPattern.matcher(mob.id());
        if (!m.find()) return -1;
        try {
            return Integer.parseInt(m.group(1));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** True when the mob is too weak to count for the player. A mob without level never is. */
    public static boolean isGrey(Player player, TypeId mob) {
        int mobLevel = mobLevel(mob);
        if (mobLevel < 0) return false;
        return mobLevel < minLevel(player);
    }

    /** GDD mob HP formula: 50 x (1 + N/30)^2 x (1 + 0.024 N) x (1 + 7 (N-1) / 119). */
    public static double mobHp(int level) {
        double n = Math.max(1, level);
        return 50 * Math.pow(1 + n / 30, 2) * (1 + 0.024 * n) * (1 + 7 * (n - 1) / 119);
    }
}
