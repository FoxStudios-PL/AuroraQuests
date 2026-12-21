package gg.auroramc.quests.hooks.mythicmobs;

import gg.auroramc.aurora.api.AuroraAPI;
import gg.auroramc.aurora.api.item.TypeId;
import gg.auroramc.quests.api.event.objective.PlayerDealDamageEvent;
import gg.auroramc.quests.api.event.objective.PlayerKillMobEvent;
import gg.auroramc.quests.api.event.objective.PlayerLootEvent;
import io.lumine.mythic.bukkit.events.MythicDamageEvent;
import io.lumine.mythic.bukkit.events.MythicMechanicLoadEvent;
import io.lumine.mythic.bukkit.events.MythicMobDeathEvent;
import io.lumine.mythic.bukkit.events.MythicMobLootDropEvent;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class MythicMobListener implements Listener {
    // Mob UUID -> time of the last hit dealt by a player-cast skill, to tell spell kills apart.
    private static final long SKILL_KILL_WINDOW_MS = 1500;
    private final Map<UUID, Long> lastSkillHit = new ConcurrentHashMap<>();

    @EventHandler(ignoreCancelled = true, priority = EventPriority.MONITOR)
    public void onMythicMobDeath(MythicMobDeathEvent e) {
        var hitAt = lastSkillHit.remove(e.getEntity().getUniqueId());
        if (!(e.getKiller() instanceof Player player)) return;

        var mobName = e.getMob().getType().getInternalName();
        var drops = e.getDrops();
        var typeId = new TypeId("mythicmobs", mobName);
        boolean bySkill = hitAt != null && System.currentTimeMillis() - hitAt <= SKILL_KILL_WINDOW_MS;

        double level = e.getMob().getLevel() > 1 ? e.getMob().getLevel() : -1;
        Bukkit.getPluginManager().callEvent(new PlayerKillMobEvent(player, typeId, 1, level, bySkill));

        // FANCY drops are counted from MythicMobLootDropEvent (see onMythicLootDrop), never from this list.
        if (FancyLoot.isFancy(e.getMob().getType())) return;

        for (var drop : drops) {
            var dropId = AuroraAPI.getItemManager().resolveId(drop);
            Bukkit.getPluginManager().callEvent(new PlayerLootEvent(player, dropId, drop.getAmount(), PlayerLootEvent.Source.ENTITY, typeId));
        }
    }

    // DropMethod FANCY (and PerPlayerDrops) spawns every item one by one, per player, outside of the
    // death event drop list: MythicMobDeathEvent.getDrops() stays empty and ENTITY_LOOT never moved.
    // The loot bag of each player is read here instead (one event per damager with PerPlayerDrops).
    @EventHandler(priority = EventPriority.MONITOR)
    public void onMythicLootDrop(MythicMobLootDropEvent e) {
        if (!(e.getKiller() instanceof Player player)) return;
        var mob = e.getMob();
        if (mob == null || !FancyLoot.isFancy(mob.getType())) return;
        var typeId = new TypeId("mythicmobs", mob.getType().getInternalName());
        for (var stack : FancyLoot.itemsFor(mob, player, e.getDrops())) {
            var dropId = AuroraAPI.getItemManager().resolveId(stack);
            Bukkit.getPluginManager().callEvent(new PlayerLootEvent(player, dropId, stack.getAmount(), PlayerLootEvent.Source.ENTITY, typeId));
        }
    }

    // Registers the questkill{type=<mob>;amount=<n>} mechanic, used by harvest-node style
    // mobs (removed/respawned by skills, never killed) to credit KILL_MOB progress.
    @EventHandler
    public void onMechanicLoad(MythicMechanicLoadEvent e) {
        if (e.getMechanicName().equalsIgnoreCase("questkill")) {
            e.register(new QuestKillMechanic(e.getConfig()));
        }
    }

    // Bridges player-cast MythicMobs skill damage into DEAL_DAMAGE objectives (count-skill-damage).
    @EventHandler(ignoreCancelled = true, priority = EventPriority.MONITOR)
    public void onMythicDamage(MythicDamageEvent e) {
        var casterEntity = e.getCaster().getEntity().getBukkitEntity();
        if (!(casterEntity instanceof Player player)) return;
        if (e.getTarget() == null) return;
        var target = e.getTarget().getBukkitEntity();
        if (target == null) return;

        lastSkillHit.put(target.getUniqueId(), System.currentTimeMillis());
        if (lastSkillHit.size() > 4096) {
            long cutoff = System.currentTimeMillis() - SKILL_KILL_WINDOW_MS;
            lastSkillHit.values().removeIf(t -> t < cutoff);
        }
        Bukkit.getPluginManager().callEvent(new PlayerDealDamageEvent(player, target, e.getDamage()));
    }
}
