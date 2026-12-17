package gg.auroramc.quests.effects;

import gg.auroramc.aurora.api.message.Text;
import gg.auroramc.quests.AuroraQuests;
import gg.auroramc.quests.api.objective.Objective;
import gg.auroramc.quests.api.profile.Profile;
import gg.auroramc.quests.api.quest.Quest;
import gg.auroramc.quests.api.questpool.QuestPool;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Draws the {@code effets:} of the steps players are at, to each player alone, through the
 * server API: {@link Player#spawnParticle}, a {@link TextDisplay} hidden by default and shown
 * to its viewers only, {@link Player#showTitle} and {@link Player#playSound}. No command is run,
 * so nothing reaches the console or the operators' chat.
 * <p>
 * Nothing is stored: every cycle the wanted effects are read from the step each quest is at
 * (and, for {@code pour-toujours} holograms, from the steps already passed and the quests done).
 * A player whose profile is not loaded yet (shard switch: Aurora loads it at FoxNexus'
 * PlayerSyncReadyEvent) gets nothing until it is, then everything comes back by itself.
 * <p>
 * Folia: one global timer hands every online player to his own scheduler; particles and
 * titles go to the player there. A hologram is spawned, shown or hidden only from a thread
 * that owns its region, otherwise the attempt waits for the next cycle.
 */
public final class QuestEffectsManager implements Listener {
    /** One cycle every 10 ticks; an effect's periode is counted in cycles. */
    private static final int CYCLE_TICKS = 10;

    private final AuroraQuests plugin;
    private final Map<String, HologramState> holograms = new ConcurrentHashMap<>();
    /** Ground y of trace spots, filled when a thread owning the spot's region draws it. */
    private final Map<String, Double> groundCache = new ConcurrentHashMap<>();
    private volatile long cycle = 0;
    private ScheduledTask timer;

    public QuestEffectsManager(AuroraQuests plugin) {
        this.plugin = plugin;
    }

    public void start() {
        if (timer != null) return;
        timer = Bukkit.getGlobalRegionScheduler().runAtFixedRate(plugin, task -> {
            cycle++;
            for (Player player : Bukkit.getOnlinePlayers()) {
                player.getScheduler().run(plugin, t -> refresh(player), null);
            }
        }, 20L, CYCLE_TICKS);
    }

    /** /quests reload: the definitions are new objects, drop every hologram and cache. */
    public void reload() {
        groundCache.clear();
        for (var state : holograms.values()) state.discard(plugin);
        holograms.clear();
    }

    public void shutdown() {
        if (timer != null) timer.cancel();
        timer = null;
        for (var state : holograms.values()) {
            var entity = state.entity;
            if (entity != null) {
                try {
                    entity.remove();
                } catch (Throwable ignored) {
                    // not persistent: gone at the next restart anyway
                }
            }
        }
        holograms.clear();
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        var id = event.getPlayer().getUniqueId();
        for (var state : holograms.values()) state.viewers.remove(id);
    }

    // --- step start ----------------------------------------------------------------------

    /**
     * Called by {@link Quest} when the player reaches a new step in this session (previous task
     * completed, or quest started for the first time). Not called on login or on a shard switch,
     * so the title and the sound are never replayed.
     */
    public void onStepStarted(Player player, Objective objective) {
        if (player == null || objective == null) return;
        var effects = objective.getDefinition().getEffects();
        if (effects == null) return;
        var start = effects.onStart();
        playMoment(player, start);
        if (effects.hasLasting()) {
            player.getScheduler().run(plugin, t -> refresh(player), null);
        }
    }

    /**
     * Called by {@link Quest} when the player completes a task in this session, before its
     * on-complete commands: {@code a-la-fin} (title, sound, tags). Never replayed.
     */
    public void onStepCompleted(Player player, Objective objective) {
        if (player == null || objective == null) return;
        var effects = objective.getDefinition().getEffects();
        if (effects == null) return;
        playMoment(player, effects.onEnd());
    }

    /** Tags at once (later checks may need them), the rest after its delay. */
    private void playMoment(Player player, StepEffects.OnStart start) {
        if (start != null) {
            if (start.hasTags()) {
                QuestActions.onPlayer(player, () -> QuestActions.applyTags(player, start.addTags(), start.removeTags()));
            }
            Runnable show = () -> playStart(player, start);
            if (start.delayTicks() > 0) {
                player.getScheduler().runDelayed(plugin, t -> show.run(), null, start.delayTicks());
            } else {
                player.getScheduler().run(plugin, t -> show.run(), null);
            }
        }
    }

    private void playStart(Player player, StepEffects.OnStart start) {
        if (!player.isOnline()) return;
        if (start.title() != null || start.subtitle() != null) {
            player.showTitle(Title.title(
                    start.title() != null ? Text.component(player, start.title()) : Component.empty(),
                    start.subtitle() != null ? Text.component(player, start.subtitle()) : Component.empty(),
                    Title.Times.times(ticks(start.fadeIn()), ticks(start.stay()), ticks(start.fadeOut()))));
        }
        if (start.actionbar() != null) {
            player.sendActionBar(Text.component(player, start.actionbar()));
        }
        if (start.sound() != null && !start.sound().isBlank()) {
            // A String sound reaches resource-pack sounds (orylium_sounds:...) too.
            player.playSound(player.getLocation(), start.sound(), start.volume(), start.pitch());
        }
    }

    private static Duration ticks(int ticks) {
        return Duration.ofMillis(Math.max(0, ticks) * 50L);
    }

    // --- lasting effects -----------------------------------------------------------------

    private void refresh(Player player) {
        if (!player.isOnline()) return;
        var wanted = wantedEffects(player);
        var shownHolograms = new HashSet<String>();

        for (var effects : wanted) {
            for (var trace : effects.traces()) drawTrace(player, trace);
            for (var particles : effects.particles()) drawParticles(player, particles);
            for (var hologram : effects.holograms()) {
                var key = hologram.world() + "|" + hologram.id() + "|" + hologram.x() + "|" + hologram.y() + "|" + hologram.z();
                if (showHologram(player, key, hologram)) shownHolograms.add(key);
            }
        }

        // Hide what this player no longer has (step done, quest finished, too far).
        var id = player.getUniqueId();
        for (var entry : holograms.entrySet()) {
            var state = entry.getValue();
            if (!shownHolograms.contains(entry.getKey()) && state.viewers.contains(id)) {
                if (state.entity == null || !state.entity.isValid()) {
                    state.viewers.remove(id);
                } else if (Bukkit.isOwnedByCurrentRegion(state.entity)) {
                    player.hideEntity(plugin, state.entity);
                    state.viewers.remove(id);
                }
            }
            if (state.viewers.isEmpty() && state.entity != null) {
                state.discard(plugin);
            }
        }
    }

    /** The effects of every step the player is at, in all the quests that are running. */
    private List<StepEffects> wantedEffects(Player player) {
        Profile profile = plugin.getProfileManager().getProfile(player);
        if (profile == null) return List.of();
        var out = new ArrayList<StepEffects>();
        for (QuestPool pool : profile.getQuestPools()) {
            for (Quest quest : pool.getQuests()) {
                if (quest.isCompleted()) {
                    // pour-toujours holograms of every step stay once the quest is done
                    for (var objective : quest.getObjectives()) addForever(objective.getDefinition().getEffects(), out);
                    continue;
                }
                if (!quest.isStarted()) continue;
                collect(quest, out);
                collectForever(quest, out);
            }
        }
        return out;
    }

    static void collect(Quest quest, List<StepEffects> out) {
        var objectives = quest.getObjectives();
        if (objectives.isEmpty()) return;
        if (!quest.getDefinition().isLinearObjectives()) {
            for (var objective : objectives) {
                var effects = objective.getDefinition().getEffects();
                if (effects != null && effects.hasLasting() && !objective.isCompleted()) out.add(effects);
            }
            return;
        }
        int current = quest.getCurrentObjectiveIndex();
        for (int i = 0; i <= current && i < objectives.size(); i++) {
            var effects = objectives.get(i).getDefinition().getEffects();
            if (effects == null || !effects.hasLasting()) continue;
            if (i == current) {
                out.add(effects);
            } else if (effects.until() != null) {
                // jusqu-a: on until that later task is completed
                for (int j = i + 1; j < objectives.size(); j++) {
                    if (objectives.get(j).getId().equals(effects.until())) {
                        if (j >= current) out.add(effects);
                        break;
                    }
                }
            }
        }
    }

    /**
     * pour-toujours holograms of the steps the player has already passed in a running quest
     * (the current step's are already in {@link #collect}). A step is passed once completed;
     * in a linear quest, every step before the current one.
     */
    static void collectForever(Quest quest, List<StepEffects> out) {
        var objectives = quest.getObjectives();
        if (objectives.isEmpty()) return;
        if (!quest.getDefinition().isLinearObjectives()) {
            for (var objective : objectives) {
                if (objective.isCompleted()) addForever(objective.getDefinition().getEffects(), out);
            }
            return;
        }
        int current = quest.getCurrentObjectiveIndex();
        for (int i = 0; i < current && i < objectives.size(); i++) {
            addForever(objectives.get(i).getDefinition().getEffects(), out);
        }
    }

    private static void addForever(StepEffects effects, List<StepEffects> out) {
        if (effects == null) return;
        var forever = effects.foreverOnly();
        if (forever != null) out.add(forever);
    }

    private void drawTrace(Player player, StepEffects.Trace trace) {
        var look = trace.look();
        if (!due(look)) return;
        World world = player.getWorld();
        if (!world.getName().equals(trace.world())) return;
        var here = player.getLocation();
        double max = look.distance() * look.distance();
        for (var spot : trace.points()) {
            double dx = spot[0] - here.getX(), dz = spot[2] - here.getZ();
            if (dx * dx + dz * dz > max) continue;
            double y = spot[1];
            if (trace.ground()) {
                var ground = groundY(world, spot[0], spot[2], y);
                if (ground == null) continue;
                y = ground;
            } else if (Double.isNaN(y)) {
                continue;
            }
            spawn(player, look, spot[0], y + trace.lift(), spot[2]);
        }
    }

    /** Top of the highest solid block (leaves ignored), read once per spot then cached. */
    private Double groundY(World world, double x, double z, double hint) {
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
        var key = world.getName() + "|" + bx + "|" + bz;
        var cached = groundCache.get(key);
        if (cached != null) return cached;
        if (!world.isChunkLoaded(bx >> 4, bz >> 4) || !Bukkit.isOwnedByCurrentRegion(world, bx >> 4, bz >> 4)) {
            return null;
        }
        double y = world.getHighestBlockYAt(bx, bz, HeightMap.MOTION_BLOCKING_NO_LEAVES) + 1;
        groundCache.put(key, y);
        return y;
    }

    private void drawParticles(Player player, StepEffects.Particles particles) {
        var look = particles.look();
        if (!due(look)) return;
        if (!player.getWorld().getName().equals(particles.world())) return;
        var here = player.getLocation();
        double dx = particles.x() - here.getX(), dy = particles.y() - here.getY(), dz = particles.z() - here.getZ();
        if (dx * dx + dy * dy + dz * dz > look.distance() * look.distance()) return;
        spawn(player, look, particles.x(), particles.y(), particles.z());
    }

    private boolean due(StepEffects.Look look) {
        long every = Math.max(1, Math.round(look.periodTicks() / (double) CYCLE_TICKS));
        return cycle % every == 0;
    }

    private static void spawn(Player player, StepEffects.Look look, double x, double y, double z) {
        player.spawnParticle(look.particle(), x, y, z, look.count(), look.dx(), look.dy(), look.dz(), look.speed(), look.data());
    }

    /** @return true when the player should see it (kept in the viewers), false when out of range. */
    private boolean showHologram(Player player, String key, StepEffects.Hologram def) {
        if (!player.getWorld().getName().equals(def.world())) return false;
        var here = player.getLocation();
        double dx = def.x() - here.getX(), dy = def.y() - here.getY(), dz = def.z() - here.getZ();
        if (dx * dx + dy * dy + dz * dz > def.distance() * def.distance()) return false;

        var state = holograms.computeIfAbsent(key, k -> new HologramState());
        World world = player.getWorld();
        var location = new Location(world, def.x(), def.y(), def.z());
        if (!Bukkit.isOwnedByCurrentRegion(location)) return true; // next cycle, from the right thread

        if (state.entity == null || !state.entity.isValid()) {
            if (!world.isChunkLoaded(location.getBlockX() >> 4, location.getBlockZ() >> 4)) return true;
            state.viewers.clear();
            state.entity = world.spawn(location, TextDisplay.class, display -> setUp(display, def));
        }
        var id = player.getUniqueId();
        if (state.viewers.add(id)) {
            player.showEntity(plugin, state.entity);
        }
        return true;
    }

    private static void setUp(TextDisplay display, StepEffects.Hologram def) {
        display.setPersistent(false);
        display.setVisibleByDefault(false);
        var lines = new ArrayList<Component>();
        for (var line : def.lines()) lines.add(Text.component(line));
        display.text(Component.join(net.kyori.adventure.text.JoinConfiguration.newlines(), lines));
        display.setBillboard(def.billboard());
        display.setShadowed(def.shadow());
        display.setSeeThrough(def.seeThrough());
        display.setDefaultBackground(false);
        display.setBackgroundColor(def.background());
        display.setAlignment(TextDisplay.TextAlignment.CENTER);
        if (def.brightness() >= 0) display.setBrightness(new org.bukkit.entity.Display.Brightness(def.brightness(), def.brightness()));
        display.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(),
                new Vector3f(def.scale(), def.scale(), def.scale()), new AxisAngle4f()));
    }

    private static final class HologramState {
        final Set<UUID> viewers = ConcurrentHashMap.newKeySet();
        volatile TextDisplay entity;

        void discard(AuroraQuests plugin) {
            var e = entity;
            entity = null;
            viewers.clear();
            if (e == null) return;
            if (Bukkit.isOwnedByCurrentRegion(e)) {
                e.remove();
            } else {
                e.getScheduler().run(plugin, t -> e.remove(), null);
            }
        }
    }
}
