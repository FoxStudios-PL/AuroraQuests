package gg.auroramc.quests.objective;

import gg.auroramc.quests.api.objective.ObjectiveDefinition;
import gg.auroramc.quests.api.objective.StringTypedObjective;
import gg.auroramc.quests.api.profile.Profile;
import gg.auroramc.quests.api.quest.Quest;
import org.bukkit.World;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.PlayerChangedWorldEvent;

import java.util.List;

public class EnterWorldObjective extends StringTypedObjective {
    private final List<String> types;

    public EnterWorldObjective(Quest quest, ObjectiveDefinition definition, Profile.TaskDataWrapper data) {
        super(quest, definition, data);
        this.types = definition.getArgs() != null ? definition.getArgs().getStringList("types") : List.of();
    }

    @Override
    protected void activate() {
        onEvent(PlayerChangedWorldEvent.class, this::handle, EventPriority.MONITOR);

        // A player sent to another server (FoxNexus transfer, e.g. /guilde tp to the guild
        // islands server) joins straight into the target world: no PlayerChangedWorldEvent is
        // ever fired there. activate() also runs when the step becomes active and when the
        // active steps are restarted after the profile loads on join, so read the world the
        // player is standing in once. One tick later, on the player's own thread: the quest has
        // recorded this step as active by then, and activate() can run off the main thread.
        syncDelayed(this::checkCurrentWorld, 1);
    }

    public void handle(PlayerChangedWorldEvent event) {
        enter(event.getPlayer().getWorld());
    }

    private void checkCurrentWorld() {
        // dispose() (step done, quest reset, logout, reload) already cancelled this task;
        // same guard as progress() against a double completion.
        if (!started || isCompleted()) return;
        var player = data.profile().getPlayer();
        if (player == null || !player.isOnline()) return;
        enter(player.getWorld());
    }

    private void enter(World world) {
        progress(1, meta(typeOf(world.getName())));
    }

    /**
     * The configured type matching this world name, case ignored: Paper 26 stores worlds under
     * lower-case folders, and the same world can be named Realms_normal on one server and
     * realms_normal on another.
     */
    private String typeOf(String worldName) {
        for (var type : types) {
            if (type.equalsIgnoreCase(worldName)) return type;
        }
        return worldName;
    }
}
