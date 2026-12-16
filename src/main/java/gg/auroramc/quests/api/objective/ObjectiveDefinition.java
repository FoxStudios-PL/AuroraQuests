package gg.auroramc.quests.api.objective;

import gg.auroramc.aurora.api.reward.Reward;
import gg.auroramc.quests.api.objective.filter.ObjectiveFilter;
import lombok.Builder;
import lombok.Getter;
import org.bukkit.configuration.ConfigurationSection;

import java.util.LinkedHashMap;
import java.util.List;

@Getter
@Builder
public class ObjectiveDefinition {
    private final String id;
    private final String task;
    private final String display;
    private final String lieu;
    private final List<String> description;
    private final ConfigurationSection args;
    private final List<ObjectiveFilter> filters;
    private final List<String> onProgress;
    private final List<String> onComplete;
    private final LinkedHashMap<String, Reward> rewards;
    private final ConfigurationSection waypoint;
    private final boolean skipIfLaterProgress;
    // effets: of this step, never null (StepEffects.NONE when the task has none).
    private final gg.auroramc.quests.effects.StepEffects effects;
}
