package gg.auroramc.quests.config.quest;

import lombok.Getter;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.List;

@Getter
public class TaskConfig {
    private String task;
    private String display;
    // Optional place of the step (where to go), shown on its own scoreboard line
    // through the {lieu} token and appended to menu lines via menus.task-lieu-format.
    private String lieu;
    private List<String> description = new ArrayList<>();
    private ConfigurationSection args;
    private FilterConfig filters;
    private List<String> onProgress = new ArrayList<>();
    private List<String> onComplete = new ArrayList<>();
    private ConfigurationSection rewards;
    // FoxWaypoints beacon of this step (hooks/foxwaypoints), null when absent.
    private ConfigurationSection waypoint;
    // skip-if-later-progress: true → completed silently on quest start when a later task
    // already has progress (task inserted at the head of a quest players are already in).
    private boolean skipIfLaterProgress = false;
    // effets: what this step shows to its player only (traces, particles, holograms, title and
    // sound when the step starts), drawn by effects/QuestEffectsManager. Null when absent.
    private ConfigurationSection effets;
}
