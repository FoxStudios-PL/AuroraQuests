package gg.auroramc.quests.hooks.foxwaypoints;

import com.ignitedev.foxWaypoints.api.FoxWaypointsApi;
import com.ignitedev.foxWaypoints.api.TrackedTarget;
import com.ignitedev.foxWaypoints.api.event.WaypointArriveEvent;
import gg.auroramc.quests.AuroraQuests;
import gg.auroramc.quests.api.data.QuestData.TrackedQuest;
import gg.auroramc.quests.api.objective.Objective;
import gg.auroramc.quests.api.profile.Profile;
import gg.auroramc.quests.api.quest.Quest;
import gg.auroramc.quests.api.questpool.QuestPool;
import gg.auroramc.quests.config.Config;
import gg.auroramc.quests.hooks.Hook;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * FoxWaypoints 2 beacon for the quest at the head of the tracking queue: a beam and a
 * marker on the {@code waypoint:} of its current task (or the quest's own {@code waypoint:}
 * as a fallback). Target id {@code auroraquests:<pool>:<quest>}.
 * <p>
 * Recovered on 2026-12-11 from the AuroraQuests 2.2.4-26.2 jar running on Orylium-DEV
 * (built 2026-11-07 outside any pull request), so a rebuild of this repository keeps it.
 */
public class FoxWaypointsHook implements Hook, Listener {
    public static final String TARGET_PREFIX = "auroraquests:";
    private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();
    private final Map<UUID, Shown> shown = new ConcurrentHashMap<>();
    private AuroraQuests plugin;

    public void hook(AuroraQuests plugin) {
        this.plugin = plugin;
        long period = Math.max(1, this.config().getUpdateInterval());
        Bukkit.getGlobalRegionScheduler().runAtFixedRate(plugin, task -> {
            for (Player player : Bukkit.getOnlinePlayers()) {
                player.getScheduler().run(plugin, t -> this.refresh(player), null);
            }
        }, 20L, period);
        AuroraQuests.logger().info("Hooked into FoxWaypoints for quest tracking beacons.");
    }

    private Config.FoxWaypointsConfig config() {
        return this.plugin.getConfigManager().getConfig().getFoxWaypoints();
    }

    private void refresh(Player player) {
        if (player.isOnline()) {
            UUID id = player.getUniqueId();
            Shown current = this.shown.get(id);
            Shown wanted = this.config().getEnabled() ? this.resolve(player) : null;

            FoxWaypointsApi api;
            try {
                api = FoxWaypointsApi.get();
            } catch (IllegalStateException e) {
                this.shown.remove(id);
                return;
            }

            if (wanted == null) {
                if (current != null) {
                    api.untrack(player, current.target().id());
                    this.shown.remove(id);
                }
            } else {
                boolean stillTracked = api.getTracked(player, wanted.target().id()).isPresent();
                if (current != null && stillTracked && current.target().equals(wanted.target())) {
                    this.shown.put(id, wanted);
                } else {
                    if (current != null && !current.target().id().equals(wanted.target().id())) {
                        api.untrack(player, current.target().id());
                    }

                    api.track(player, wanted.target());
                    this.shown.put(id, wanted);
                }
            }
        }
    }

    private Shown resolve(Player player) {
        Profile profile = this.plugin.getProfileManager().getProfile(player);
        if (profile == null) {
            return null;
        } else {
            TrackedQuest head = profile.getData().getHeadTrackedQuest();
            if (head == null) {
                return null;
            } else {
                QuestPool pool = profile.getQuestPool(head.poolId());
                if (pool == null) {
                    return null;
                } else {
                    Quest quest = pool.getQuest(head.questId());
                    if (quest != null && !quest.isCompleted()) {
                        ConfigurationSection questWaypoint = quest.getDefinition().getWaypoint();
                        if (questWaypoint != null && !questWaypoint.getBoolean("enabled", true)) {
                            return null;
                        } else {
                            Objective objective = currentObjective(quest);
                            ConfigurationSection waypoint = objective != null ? objective.getDefinition().getWaypoint() : null;
                            WaypointLocator.Spot spot = waypoint != null
                                ? WaypointLocator.locate(player, waypoint, objective)
                                : null;
                            if (spot == null) {
                                objective = null;
                                waypoint = questWaypoint;
                                spot = questWaypoint != null ? WaypointLocator.locate(player, questWaypoint, null) : null;
                            }

                            if (spot == null) {
                                return null;
                            } else {
                                String category = firstNonBlank(
                                    waypoint.getString("category"),
                                    questWaypoint != null ? questWaypoint.getString("category") : null,
                                    this.config().getDefaultCategory()
                                );
                                TrackedTarget target = TrackedTarget.builder("auroraquests:" + head.poolId() + ":" + head.questId())
                                    .category(category.toLowerCase(Locale.ROOT))
                                    .location(spot.world(), spot.x(), spot.y(), spot.z())
                                    .title(toMiniMessage(quest.getDefinition().getName()))
                                    .task(objective != null ? toMiniMessage(objective.display()) : null)
                                    .removeOnArrival(false)
                                    .sidebar(this.config().getSidebar())
                                    .build();
                                return new Shown(
                                    target,
                                    head.poolId(),
                                    head.questId(),
                                    objective != null ? objective.getId() : null,
                                    objective != null && waypoint.getBoolean("complete-on-arrival", false)
                                );
                            }
                        }
                    } else {
                        return null;
                    }
                }
            }
        }
    }

    private static Objective currentObjective(Quest quest) {
        List<Objective> objectives = quest.getObjectives();
        if (objectives.isEmpty()) {
            return null;
        } else if (quest.getDefinition().isLinearObjectives()) {
            Objective objective = objectives.get(quest.getCurrentObjectiveIndex());
            return objective.isCompleted() ? null : objective;
        } else {
            Objective firstOpen = null;

            for (Objective objective : objectives) {
                if (!objective.isCompleted()) {
                    if (firstOpen == null) {
                        firstOpen = objective;
                    }

                    if (objective.getDefinition().getWaypoint() != null) {
                        return objective;
                    }
                }
            }

            return firstOpen;
        }
    }

    @EventHandler
    public void onArrive(WaypointArriveEvent event) {
        if (event.getTarget().id().startsWith("auroraquests:")) {
            event.setRemoveTarget(false);
            event.setPlayEffects(this.config().getArrivalEffects());
            Shown current = this.shown.get(event.getPlayer().getUniqueId());
            if (current != null && current.completeOnArrival() && current.taskId() != null) {
                if (current.target().id().equals(event.getTarget().id())) {
                    Profile profile = this.plugin.getProfileManager().getProfile(event.getPlayer());
                    if (profile != null) {
                        QuestPool pool = profile.getQuestPool(current.poolId());
                        Quest quest = pool != null ? pool.getQuest(current.questId()) : null;
                        if (quest != null) {
                            for (Objective objective : quest.getObjectives()) {
                                if (objective.getId().equals(current.taskId()) && !objective.isCompleted() && !objective.isLocked()) {
                                    objective.complete(false);
                                    return;
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        this.shown.remove(event.getPlayer().getUniqueId());
    }

    private static String toMiniMessage(String legacyOrMini) {
        if (legacyOrMini == null || legacyOrMini.isBlank()) {
            return null;
        } else {
            return legacyOrMini.indexOf('&') < 0 && legacyOrMini.indexOf('§') < 0
                ? legacyOrMini
                : MINI_MESSAGE.serialize(LEGACY.deserialize(legacyOrMini.replace('§', '&')));
        }
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }

        return "quest";
    }

    private record Shown(TrackedTarget target, String poolId, String questId, String taskId, boolean completeOnArrival) {
    }
}
