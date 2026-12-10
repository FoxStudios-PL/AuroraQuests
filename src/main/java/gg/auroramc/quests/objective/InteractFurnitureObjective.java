package gg.auroramc.quests.objective;

import gg.auroramc.quests.api.event.objective.PlayerInteractFurnitureEvent;
import gg.auroramc.quests.api.objective.ObjectiveDefinition;
import gg.auroramc.quests.api.objective.StringTypedObjective;
import gg.auroramc.quests.api.profile.Profile;
import gg.auroramc.quests.api.quest.Quest;
import org.bukkit.event.EventPriority;

public class InteractFurnitureObjective extends StringTypedObjective {

    public InteractFurnitureObjective(Quest quest, ObjectiveDefinition definition, Profile.TaskDataWrapper data) {
        super(quest, definition, data);
    }

    @Override
    protected void activate() {
        onEvent(PlayerInteractFurnitureEvent.class, this::handle, EventPriority.MONITOR);
    }

    public void handle(PlayerInteractFurnitureEvent event) {
        // "type" = the furniture id, matched against the configured "types" list
        // (empty types = any furniture). The location is the furniture's, so
        // world/region filters apply to where the furniture stands.
        var location = event.getLocation() != null ? event.getLocation() : event.getPlayer().getLocation();
        progress(1, meta(location, event.getFurnitureId()));
    }
}
