package gg.auroramc.quests.api.event.objective;

import lombok.Getter;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;
import org.jetbrains.annotations.NotNull;

/**
 * Fired when a player right-clicks a custom furniture (currently Nexo). The id is the
 * furniture's item id, so every copy of that furniture counts, wherever it was placed.
 */
@Getter
public class PlayerInteractFurnitureEvent extends PlayerEvent {
    private static final HandlerList HANDLERS = new HandlerList();

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }

    @NotNull
    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    private final String furnitureId;
    private final Location location;

    public PlayerInteractFurnitureEvent(@NotNull Player who, String furnitureId, Location location) {
        super(who, !Bukkit.isPrimaryThread());
        this.furnitureId = furnitureId;
        this.location = location;
    }
}
