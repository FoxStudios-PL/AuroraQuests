package gg.auroramc.quests.objective;

import gg.auroramc.aurora.api.message.Chat;
import gg.auroramc.quests.AuroraQuests;
import gg.auroramc.quests.api.event.objective.PlayerInteractFurnitureEvent;
import gg.auroramc.quests.api.objective.ObjectiveDefinition;
import gg.auroramc.quests.api.objective.StringTypedObjective;
import gg.auroramc.quests.api.profile.Profile;
import gg.auroramc.quests.api.quest.Quest;
import org.bukkit.event.EventPriority;

public class InteractFurnitureObjective extends StringTypedObjective {

    // "unique: true": each furniture (by its position) counts once per player for this task,
    // so clicking the same bush six times does not complete a "6 bushes" step.
    private final boolean unique;
    // Last time the "already counted" message was shown, so spam-clicking does not flood the chat.
    private long lastAlreadyCountedMessage = 0L;

    public InteractFurnitureObjective(Quest quest, ObjectiveDefinition definition, Profile.TaskDataWrapper data) {
        super(quest, definition, data);
        this.unique = definition.getArgs() != null && definition.getArgs().getBoolean("unique", false);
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
        var meta = meta(location, event.getFurnitureId());

        if (unique && !isTrigger() && event.getLocation() != null && data != null) {
            // Only remember furniture that would really count (filters passed, task still open),
            // otherwise a click on a wrong bush or after the step would "use up" that furniture.
            if (isCompleted() || !passesFilters(meta)) return;
            if (!data.markCounted(key(event))) {
                sendAlreadyCounted(event);
                return;
            }
        }

        progress(1, meta);
    }

    private void sendAlreadyCounted(PlayerInteractFurnitureEvent event) {
        var now = System.currentTimeMillis();
        if (now - lastAlreadyCountedMessage < 2000L) return;
        lastAlreadyCountedMessage = now;
        var player = event.getPlayer();
        var text = AuroraQuests.getInstance().getConfigManager().getMessageConfig(player).getFurnitureAlreadyCounted();
        if (text == null || text.isBlank()) return;
        Chat.sendMessage(player, text);
    }

    private static String key(PlayerInteractFurnitureEvent event) {
        var l = event.getLocation();
        return l.getWorld().getName() + ":" + l.getBlockX() + ":" + l.getBlockY() + ":" + l.getBlockZ();
    }
}
