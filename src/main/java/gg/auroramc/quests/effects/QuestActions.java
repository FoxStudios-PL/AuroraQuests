package gg.auroramc.quests.effects;

import gg.auroramc.aurora.api.AuroraAPI;
import gg.auroramc.aurora.api.command.CommandDispatcher;
import gg.auroramc.aurora.api.item.TypeId;
import gg.auroramc.aurora.api.message.Text;
import gg.auroramc.quests.AuroraQuests;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Registry;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;

/**
 * Command-line actions that replace vanilla console commands (title, tag, clear, playsound,
 * particle) in on-complete, on-progress, rewards and {@code /aquest action}. They go through the
 * server API to the player alone: nothing is echoed to the operators' chat or the console.
 *
 * <pre>
 * [titre] Titre | Sous-titre | 8 50 16        (sous-titre and times optional)
 * [marque] ajouter q14_combat q14_x            ([marque] retirer ...)
 * [retirer-objets] mythicmobs:q14_clochette 1  (nexo:id, cmd:880222 ; no amount = all)
 * [son] orylium_sounds:collect 1 1.2           (resource-pack sounds too)
 * [particule] cloud 25 0.6 0.4 0.6 0.05        (at the player, seen by him alone)
 * [particule] dust 30 0.4 0.4 0.4 0 couleur=#FF77AA taille=1.2 devant=2
 * </pre>
 */
public final class QuestActions {
    private QuestActions() {
    }

    public static void register() {
        reg(List.of("titre", "title"), QuestActions::title);
        reg(List.of("marque", "tag"), QuestActions::tag);
        reg(List.of("retirer-objets", "clear"), QuestActions::takeItems);
        reg(List.of("son"), QuestActions::sound);
        reg(List.of("particule"), QuestActions::particle);
    }

    private static void reg(List<String> names, BiConsumer<Player, String> handler) {
        for (var name : names) {
            CommandDispatcher.registerActionHandler(name, (player, content) -> onPlayer(player, () -> {
                try {
                    handler.accept(player, content == null ? "" : content.trim());
                } catch (Exception e) {
                    AuroraQuests.logger().warning("[" + name + "] " + content + ": " + e.getMessage());
                }
            }));
        }
    }

    /** Runs at once when this thread owns the player (Folia), otherwise on his scheduler. */
    static void onPlayer(Player player, Runnable task) {
        if (player == null || !player.isOnline()) return;
        if (Bukkit.isOwnedByCurrentRegion(player)) {
            task.run();
        } else {
            player.getScheduler().run(AuroraQuests.getInstance(), t -> task.run(), null);
        }
    }

    // --- [titre] -------------------------------------------------------------------------

    static void title(Player player, String content) {
        var parts = content.split("\\|", -1);
        var main = parts[0].trim();
        var sub = parts.length > 1 ? parts[1].trim() : "";
        int[] times = {8, 50, 16};
        if (parts.length > 2) {
            var t = parts[2].trim().split("\\s+");
            for (int i = 0; i < 3 && i < t.length; i++) times[i] = Integer.parseInt(t[i]);
        }
        player.showTitle(Title.title(
                main.isEmpty() ? Component.empty() : Text.component(player, main),
                sub.isEmpty() ? Component.empty() : Text.component(player, sub),
                Title.Times.times(ticks(times[0]), ticks(times[1]), ticks(times[2]))));
    }

    private static Duration ticks(int t) {
        return Duration.ofMillis(Math.max(0, t) * 50L);
    }

    // --- [marque] ------------------------------------------------------------------------

    static void tag(Player player, String content) {
        var words = content.split("\\s+");
        if (words.length < 2) throw new IllegalArgumentException("ajouter|retirer <marque...>");
        boolean add = switch (words[0].toLowerCase(Locale.ROOT)) {
            case "ajouter", "add" -> true;
            case "retirer", "remove" -> false;
            default -> throw new IllegalArgumentException("ajouter|retirer, pas " + words[0]);
        };
        for (int i = 1; i < words.length; i++) {
            if (add) player.addScoreboardTag(words[i]);
            else player.removeScoreboardTag(words[i]);
        }
    }

    /** Same as [marque], for the effets blocks. */
    static void applyTags(Player player, List<String> add, List<String> remove) {
        for (var tag : remove) player.removeScoreboardTag(tag);
        for (var tag : add) player.addScoreboardTag(tag);
    }

    // --- [retirer-objets] ----------------------------------------------------------------

    /**
     * Removes up to {@code amount} matching items (all of them without an amount), like
     * {@code clear}: fewer than asked is not an error. Several items may follow each other:
     * {@code mythicmobs:a 2 nexo:b cmd:880222 4}.
     */
    static void takeItems(Player player, String content) {
        var words = content.split("\\s+");
        for (int i = 0; i < words.length; i++) {
            var id = words[i];
            if (id.isEmpty()) continue;
            int amount = Integer.MAX_VALUE;
            if (i + 1 < words.length && words[i + 1].matches("\\d+")) {
                amount = Integer.parseInt(words[++i]);
            }
            remove(player, id, amount);
        }
    }

    private static void remove(Player player, String id, int amount) {
        var matcher = matcher(id);
        var contents = player.getInventory().getContents();
        int left = amount;
        for (int slot = 0; slot < contents.length && left > 0; slot++) {
            var item = contents[slot];
            if (item == null || item.isEmpty() || !matcher.test(item)) continue;
            int take = Math.min(left, item.getAmount());
            item.setAmount(item.getAmount() - take);
            player.getInventory().setItem(slot, item.getAmount() <= 0 ? null : item);
            left -= take;
        }
    }

    private static java.util.function.Predicate<ItemStack> matcher(String id) {
        if (id.toLowerCase(Locale.ROOT).startsWith("cmd:")) {
            float wanted = Float.parseFloat(id.substring(4));
            return item -> {
                var meta = item.getItemMeta();
                if (meta == null) return false;
                if (meta.hasCustomModelDataComponent()) {
                    var floats = meta.getCustomModelDataComponent().getFloats();
                    if (floats.contains(wanted)) return true;
                }
                return meta.hasCustomModelData() && meta.getCustomModelData() == (int) wanted;
            };
        }
        var type = TypeId.fromString(id);
        return item -> type.equals(AuroraAPI.getItemManager().resolveId(item));
    }

    // --- [son] ---------------------------------------------------------------------------

    static void sound(Player player, String content) {
        var w = content.split("\\s+");
        float volume = w.length > 1 ? Float.parseFloat(w[1]) : 1f;
        float pitch = w.length > 2 ? Float.parseFloat(w[2]) : 1f;
        // A String sound reaches resource-pack sounds (orylium_sounds:...) too.
        player.playSound(player.getLocation(), w[0], volume, pitch);
    }

    // --- [particule] ---------------------------------------------------------------------

    /**
     * {@code [particule] <type> [nombre dx dy dz vitesse] [couleur=#RRGGBB] [taille=1] [objet=bone]
     * [devant=2] [hauteur=1]}: seen by the player alone. Without devant, at the player (hauteur
     * above his feet, 1 by default); with devant, that many blocks in front of his eyes.
     */
    static void particle(Player player, String content) {
        var numbers = new ArrayList<String>();
        var options = new java.util.HashMap<String, String>();
        var words = content.split("\\s+");
        for (int i = 1; i < words.length; i++) {
            int eq = words[i].indexOf('=');
            if (eq > 0) options.put(words[i].substring(0, eq).toLowerCase(Locale.ROOT), words[i].substring(eq + 1));
            else numbers.add(words[i]);
        }
        var key = NamespacedKey.fromString(words[0].toLowerCase(Locale.ROOT));
        Particle particle = key == null ? null : Registry.PARTICLE_TYPE.get(key);
        if (particle == null) throw new IllegalArgumentException("particule inconnue : " + words[0]);
        int count = numbers.size() > 0 ? Integer.parseInt(numbers.get(0)) : 10;
        double dx = numbers.size() > 1 ? Double.parseDouble(numbers.get(1)) : 0.3;
        double dy = numbers.size() > 2 ? Double.parseDouble(numbers.get(2)) : 0.3;
        double dz = numbers.size() > 3 ? Double.parseDouble(numbers.get(3)) : 0.3;
        double speed = numbers.size() > 4 ? Double.parseDouble(numbers.get(4)) : 0;

        org.bukkit.Location at;
        if (options.containsKey("devant")) {
            var eyes = player.getEyeLocation();
            at = eyes.add(eyes.getDirection().multiply(Double.parseDouble(options.get("devant"))));
        } else {
            at = player.getLocation().add(0, Double.parseDouble(options.getOrDefault("hauteur", "1")), 0);
        }
        player.spawnParticle(particle, at, count, dx, dy, dz, speed, data(particle, options));
    }

    private static Object data(Particle particle, java.util.Map<String, String> options) {
        var type = particle.getDataType();
        if (type == Void.class) return null;
        if (type == Particle.DustOptions.class) {
            var hex = options.getOrDefault("couleur", "#FFFFFF").replace("#", "");
            var color = org.bukkit.Color.fromRGB(Integer.parseInt(hex, 16));
            return new Particle.DustOptions(color, Float.parseFloat(options.getOrDefault("taille", "1")));
        }
        if (type == ItemStack.class) {
            var material = org.bukkit.Material.matchMaterial(options.getOrDefault("objet", "stone"));
            return new ItemStack(material == null ? org.bukkit.Material.STONE : material);
        }
        if (type == org.bukkit.block.data.BlockData.class) {
            var material = org.bukkit.Material.matchMaterial(options.getOrDefault("objet", "stone"));
            return (material == null ? org.bukkit.Material.STONE : material).createBlockData();
        }
        throw new IllegalArgumentException("données de particule non prises en charge : " + particle.getKey());
    }
}
