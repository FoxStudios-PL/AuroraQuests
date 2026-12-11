package gg.auroramc.quests.hooks.foxwaypoints;

import de.oliver.fancynpcs.api.FancyNpcsPlugin;
import de.oliver.fancynpcs.api.Npc;
import gg.auroramc.quests.api.objective.Objective;
import java.util.Locale;
import net.citizensnpcs.api.CitizensAPI;
import net.citizensnpcs.api.npc.NPC;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

/** Resolves a {@code waypoint:} section to a world position (coordinates or an NPC). */
final class WaypointLocator {
    private WaypointLocator() {
    }

    static Spot locate(Player player, ConfigurationSection waypoint, Objective objective) {
        String npc = waypoint.getString("npc");
        if (npc != null && !npc.isBlank()) {
            if (npc.equalsIgnoreCase("auto")) {
                npc = firstNpcType(objective);
                if (npc == null) {
                    return null;
                }
            }

            Location location = npcLocation(npc);
            return location != null && location.getWorld() != null
                ? new Spot(location.getWorld().getName(), location.getX(), location.getY(), location.getZ())
                : null;
        } else {
            return waypoint.contains("x") && waypoint.contains("z")
                ? new Spot(
                    waypoint.getString("world", player.getWorld().getName()),
                    waypoint.getDouble("x"),
                    waypoint.getDouble("y", player.getLocation().getY()),
                    waypoint.getDouble("z")
                )
                : null;
        }
    }

    private static String firstNpcType(Objective objective) {
        if (objective != null && objective.getDefinition().getArgs() != null) {
            for (String type : objective.getDefinition().getArgs().getStringList("types")) {
                String lower = type.toLowerCase(Locale.ROOT);
                if (lower.startsWith("citizens:") || lower.startsWith("fancynpcs:")) {
                    return type;
                }
            }

            return null;
        } else {
            return null;
        }
    }

    private static Location npcLocation(String typeId) {
        int colon = typeId.indexOf(':');
        if (colon < 0) {
            return null;
        } else {
            String namespace = typeId.substring(0, colon).toLowerCase(Locale.ROOT);
            String id = typeId.substring(colon + 1);

            try {
                if (namespace.equals("citizens") && Bukkit.getPluginManager().isPluginEnabled("Citizens")) {
                    return CitizensNpcs.location(Integer.parseInt(id));
                }

                if (namespace.equals("fancynpcs") && Bukkit.getPluginManager().isPluginEnabled("FancyNpcs")) {
                    return FancyNpcsNpcs.location(id);
                }
            } catch (NumberFormatException ignored) {
            }

            return null;
        }
    }

    private static final class CitizensNpcs {
        static Location location(int id) {
            NPC npc = CitizensAPI.getNPCRegistry().getById(id);
            if (npc == null) {
                return null;
            } else {
                return npc.isSpawned() && npc.getEntity() != null ? npc.getEntity().getLocation() : npc.getStoredLocation();
            }
        }
    }

    private static final class FancyNpcsNpcs {
        static Location location(String name) {
            Npc npc = FancyNpcsPlugin.get().getNpcManager().getNpc(name);
            return npc != null ? npc.getData().getLocation() : null;
        }
    }

    record Spot(String world, double x, double y, double z) {
    }
}
