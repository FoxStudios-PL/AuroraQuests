package gg.auroramc.quests.hooks.mythicmobs;

import io.lumine.mythic.api.drops.IDrop;
import io.lumine.mythic.api.drops.IItemDrop;
import io.lumine.mythic.api.mobs.MythicMob;
import io.lumine.mythic.bukkit.BukkitAdapter;
import io.lumine.mythic.core.drops.Drop;
import io.lumine.mythic.core.drops.DropMetadataImpl;
import io.lumine.mythic.core.drops.LootBag;
import io.lumine.mythic.core.drops.droppables.CustomDrop;
import io.lumine.mythic.core.mobs.ActiveMob;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Items a player gets from a MythicMobs loot bag when the mob uses DropMethod FANCY.
 * Mirrors the checks of MythicMobs' fancy drop path: PerPlayerDrops + RequiredDamagePercent
 * (no item for a player below the threshold). Read by reflection where the compile API is older
 * than the server (DropMethod and DamageRecord arrived after Mythic-Dist 5.6.1).
 */
final class FancyLoot {
    private FancyLoot() {
    }

    static boolean isFancy(MythicMob type) {
        if (type == null) return false;
        Object method = call(type, "getDropMethod");
        return method != null && "FANCY".equals(method.toString());
    }

    static List<ItemStack> itemsFor(ActiveMob mob, Player player, LootBag bag) {
        var items = new ArrayList<ItemStack>();
        if (bag == null || !enoughDamage(mob, player)) return items;

        var metadata = new DropMetadataImpl(mob, BukkitAdapter.adapt(player));
        for (Drop drop : bag.getDrops()) {
            IDrop inner = drop;
            if (drop instanceof CustomDrop custom) {
                if (custom.getDrop().isEmpty()) continue;
                inner = custom.getDrop().get();
            }
            if (!(inner instanceof IItemDrop itemDrop)) continue;
            try {
                var abstractStack = itemDrop.getDrop(metadata, drop.getAmount());
                if (abstractStack == null) continue;
                ItemStack stack = BukkitAdapter.adapt(abstractStack);
                if (stack == null || stack.getType().isAir() || stack.getAmount() <= 0) continue;
                items.add(stack);
            } catch (RuntimeException ignored) {
                // A drop that cannot be built for this player is not counted.
            }
        }
        return items;
    }

    /** RequiredDamagePercent of a PerPlayerDrops mob: under it, MythicMobs gives the player no item. */
    private static boolean enoughDamage(ActiveMob mob, Player player) {
        var type = mob.getType();
        if (!Boolean.TRUE.equals(call(type, "isDropsPerPlayer"))) return true;
        Object min = call(type, "getDropsPerPlayerRequiredDamagePercent");
        if (!(min instanceof Number minPercent) || minPercent.doubleValue() <= 0) return true;
        Object record = call(mob, "getDamageRecord");
        if (record == null) return false;
        try {
            Method m = findMethod(record.getClass(), "getDamageDonePercent", 1);
            if (m == null) return true;
            Object done = m.invoke(record, BukkitAdapter.adapt(player));
            return !(done instanceof Number d) || d.doubleValue() >= minPercent.doubleValue();
        } catch (ReflectiveOperationException | RuntimeException e) {
            return true;
        }
    }

    private static Object call(Object target, String name) {
        if (target == null) return null;
        try {
            Method m = findMethod(target.getClass(), name, 0);
            return m == null ? null : m.invoke(target);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    private static Method findMethod(Class<?> type, String name, int params) {
        for (Method m : type.getMethods()) {
            if (m.getName().equals(name) && m.getParameterCount() == params) return m;
        }
        return null;
    }
}
