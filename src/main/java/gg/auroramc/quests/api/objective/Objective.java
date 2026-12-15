package gg.auroramc.quests.api.objective;

import gg.auroramc.aurora.api.AuroraAPI;
import gg.auroramc.aurora.api.item.TypeId;
import gg.auroramc.aurora.api.message.Placeholder;
import gg.auroramc.quests.AuroraQuests;
import gg.auroramc.quests.api.event.BukkitEventBus;
import gg.auroramc.quests.api.event.EventBus;
import gg.auroramc.quests.api.event.EventType;
import gg.auroramc.quests.api.profile.Profile;
import gg.auroramc.quests.api.quest.Quest;
import gg.auroramc.quests.api.objective.filter.ObjectiveFilter;
import gg.auroramc.quests.hooks.HookManager;
import gg.auroramc.quests.hooks.worldguard.WorldGuardHook;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import lombok.AccessLevel;
import lombok.Getter;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.PlayerEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

@Getter
public abstract class Objective extends EventBus {
    protected final ObjectiveDefinition definition;
    protected final Quest quest;
    protected double target;
    protected final Profile.TaskDataWrapper data;
    protected boolean started = false;

    @Getter(AccessLevel.NONE)
    protected List<BukkitEventBus.Subscription> subscriptions;
    @Getter(AccessLevel.NONE)
    protected List<ScheduledTask> tasks;

    protected List<ObjectiveFilter> filters;

    /**
     * Set when this objective only serves as an item-recovery trigger: matching actions
     * are reported here instead of being recorded as progress.
     */
    @Getter(AccessLevel.NONE)
    private Consumer<ObjectiveMeta> triggerListener;

    public Objective(Quest quest, ObjectiveDefinition definition, Profile.TaskDataWrapper data) {
        this.quest = quest;
        this.definition = definition;
        this.data = data;
        this.target = resolveTarget(definition, data);
        this.filters = getFilters();
        if (this.filters == null) {
            this.filters = new ArrayList<>();
        }
    }

    /**
     * {@code amount}, or with {@code amount-mob-hp: N} (and no fixed amount) N times the GDD HP of
     * a mob of the player's adventure level, so a damage task stays worth N mobs at every level.
     */
    private static double resolveTarget(ObjectiveDefinition definition, Profile.TaskDataWrapper data) {
        var player = data.profile().getPlayer();
        int level = player != null ? gg.auroramc.quests.util.GreyMobs.playerLevel(player) : -1;
        return resolveTarget(definition, level);
    }

    private static double resolveTarget(ObjectiveDefinition definition, int level) {
        var args = definition.getArgs();
        if (args == null) return 1;
        if (scalesWithLevel(definition)) {
            return Math.round(args.getDouble("amount-mob-hp", 0) * gg.auroramc.quests.util.GreyMobs.mobHp(Math.max(1, level)));
        }
        return args.getDouble("amount", 1);
    }

    private static boolean scalesWithLevel(ObjectiveDefinition definition) {
        var args = definition.getArgs();
        return args != null && args.getDouble("amount-mob-hp", 0) > 0 && !args.contains("amount");
    }

    /** amount-mob-hp: the target follows the player's adventure level when they level up during the task. */
    private void followLevelUps() {
        onEvent(gg.auroramc.levels.api.event.PlayerLevelUpEvent.class, e -> {
            if (e.getPlayer() != data.profile().getPlayer() || isCompleted()) return;
            double newTarget = resolveTarget(definition, (int) e.getLevel());
            if (newTarget == target) return;
            target = newTarget;
            this.publish(EventType.TASK_PROGRESS, this);
        }, EventPriority.MONITOR);
    }

    protected <E extends Event> void onEvent(Class<E> event, Consumer<E> handler, EventPriority priority, boolean ignoreCancelled, boolean handleSubclass) {
        if (subscriptions == null) {
            subscriptions = new ArrayList<>();
        }
        subscriptions.add(AuroraQuests.getInstance().getBukkitEventBus().subscribe(event, (e) -> {
            if (e instanceof PlayerEvent playerEvent) {
                if (playerEvent.getPlayer() == data.profile().getPlayer()) {
                    handler.accept(e);
                }
            } else {
                handler.accept(e);
            }
        }, priority, ignoreCancelled, handleSubclass));
    }

    protected <E extends Event> void onEvent(Class<E> event, Consumer<E> handler, EventPriority priority) {
        this.onEvent(event, handler, priority, true, false);
    }

    protected <E extends Event> void onEvent(Class<E> event, Consumer<E> handler, EventPriority priority, boolean ignoreCancelled) {
        this.onEvent(event, handler, priority, ignoreCancelled, false);
    }

    protected void syncInterval(Runnable runnable, int delay, int interval, boolean global) {
        if (tasks == null) {
            tasks = new ArrayList<>();
        }

        ScheduledTask task;

        if (global) {
            task = Bukkit.getGlobalRegionScheduler().runAtFixedRate(AuroraQuests.getInstance(), (t) -> {
                runnable.run();
            }, delay, interval);
        } else {
            task = data.profile().getPlayer().getScheduler().runAtFixedRate(AuroraQuests.getInstance(), (t) -> {
                runnable.run();
            }, null, delay, interval);
        }

        tasks.add(task);
    }

    /**
     * Runs {@code runnable} once, {@code delay} ticks from now, on the player's own thread
     * (entity scheduler). Cancelled with the objective's other tasks on {@link #dispose()}.
     */
    protected void syncDelayed(Runnable runnable, long delay) {
        var task = data.profile().getPlayer().getScheduler().runDelayed(AuroraQuests.getInstance(), (t) -> {
            runnable.run();
        }, null, delay);
        // null when the player entity is already retired (left the server): nothing to run.
        if (task == null) {
            AuroraQuests.logger().debug("Could not schedule a task for objective " + getId() + " of quest "
                    + quest.getId() + ": player entity retired");
            return;
        }

        if (tasks == null) {
            tasks = new ArrayList<>();
        }
        tasks.add(task);
    }

    protected void asyncInterval(Runnable runnable, int delay, int interval) {
        if (tasks == null) {
            tasks = new ArrayList<>();
        }
        var task = Bukkit.getAsyncScheduler().runAtFixedRate(AuroraQuests.getInstance(), (t) -> {
            runnable.run();
        }, delay * 50L, interval * 50L, TimeUnit.MILLISECONDS);

        tasks.add(task);
    }

    protected boolean passesFilters(ObjectiveMeta meta) {
        if (!meta.getPlayer().hasPermission("aurora.quests.use")) return false;

        if (HookManager.isEnabled(WorldGuardHook.class)) {
            if (HookManager.getHook(WorldGuardHook.class).isBlocked(meta.getPlayer(), meta.getLocation())) return false;
        }

        for (var filter : definition.getFilters()) {
            if (!filter.filter(meta)) return false;
        }

        for (var filter : filters) {
            if (!filter.filter(meta)) return false;
        }

        return true;
    }

    public String getId() {
        return definition.getId();
    }

    /**
     * Turns this objective into a trigger: it keeps listening to the same events through
     * the same filters, but never stores progress nor completes; every matching action
     * is handed to {@code listener} instead.
     */
    public void asTrigger(Consumer<ObjectiveMeta> listener) {
        this.triggerListener = listener;
    }

    protected boolean isTrigger() {
        return triggerListener != null;
    }

    public void progress(double progress, ObjectiveMeta meta) {
        if (triggerListener != null) {
            if (passesFilters(meta)) triggerListener.accept(meta);
            return;
        }
        if (isCompleted()) return;

        if (passesFilters(meta)) {
            progress = applyMultipliers(progress, meta);
            data.progress(progress);
            this.publish(EventType.TASK_PROGRESS, this);
            if (isCompleted()) {
                this.publish(EventType.TASK_COMPLETED, this);
                dispose();
            }
        }
    }

    public void start() {
        if (this.started) return;
        if (isCompleted()) return;
        this.activate();
        // reset-on-death: true -> the task's progress starts over when the player dies.
        if (definition.getArgs() != null && definition.getArgs().getBoolean("reset-on-death", false)) {
            onEvent(org.bukkit.event.entity.PlayerDeathEvent.class, e -> {
                if (e.getEntity() == data.profile().getPlayer() && !isCompleted()) resetProgress();
            }, EventPriority.MONITOR);
        }
        if (scalesWithLevel(definition) && org.bukkit.Bukkit.getPluginManager().isPluginEnabled("AuroraLevels")) {
            followLevelUps();
        }
        started = true;
        AuroraQuests.logger().debug("Started objective " + quest.getId() + "/" + getId() + " (" + getType() + ") for "
                + data.profile().getPlayer().getName() + ", progress " + data.getProgress() + "/" + target);
    }

    protected abstract void activate();

    public List<ObjectiveFilter> getFilters() {
        return new ArrayList<>();
    }

    public double applyMultipliers(double progress, ObjectiveMeta meta) {
        return progress;
    }

    public void dispose() {
        if (subscriptions != null) {
            for (var subscription : subscriptions) {
                subscription.unsubscribe();
            }
            subscriptions = null;
        }

        if (tasks != null) {
            for (var task : tasks) {
                task.cancel();
            }
            tasks = null;
        }
        started = false;
    }

    public void destroy() {
        super.dispose();
        dispose();
    }

    public double getProgress() {
        return data.isCompleted(target) ? target : data.getProgress();
    }

    public boolean isCompleted() {
        if (triggerListener != null) return false;
        return data.isCompleted(target);
    }

    public String getType() {
        return definition.getTask();
    }

    public void complete(boolean silent) {
        if (triggerListener != null) return;
        data.setProgress(target);
        dispose();
        if (!silent) this.publish(EventType.TASK_COMPLETED, this);
    }

    public void setProgress(double progress) {
        if (triggerListener != null) return;
        data.setProgress(Math.min(progress, target));
        this.publish(EventType.TASK_PROGRESS, this);
        if (isCompleted()) {
            dispose();
            this.publish(EventType.TASK_COMPLETED, this);
        }
    }

    public void resetProgress() {
        if (triggerListener != null) return;
        data.resetProgress();
        this.publish(EventType.TASK_PROGRESS, this);
    }

    public String display() {
        var gc = AuroraQuests.getInstance().getConfigManager().getCommonMenuConfig().getTaskStatuses();
        var count = isCompleted() ? target : Math.min(data.getProgress(), target);

        String status;
        if (isCompleted()) {
            status = gc.getCompleted();
        } else if (isLocked()) {
            status = gc.getLocked();
        } else {
            status = gc.getNotCompleted();
        }

        String text = definition.getDisplay();
        String lieu = definition.getLieu();
        if (text != null && lieu != null && !lieu.isBlank()) {
            String format = AuroraQuests.getInstance().getConfigManager().getConfig().getMenus().getTaskLieuFormat();
            if (format != null && !format.isEmpty()) {
                text = text + format.replace("{lieu}", lieu.trim());
            }
        }
        return Placeholder.execute(text,
                Placeholder.of("{status}", status),
                Placeholder.of("{current}", AuroraAPI.formatNumber(count)),
                Placeholder.of("{required}", AuroraAPI.formatNumber(target)),
                // Lowest mob level that counts for this player (filters.not-grey), e.g. "niveau {min_mob_level} ou plus".
                Placeholder.of("{min_mob_level}", gg.auroramc.quests.util.GreyMobs.minLevel(data.profile().getPlayer()))
        );
    }

    /**
     * A task is "locked" when it belongs to a linear quest (PR #1's
     * linear-objectives) and its step has not been reached yet (neither active
     * nor completed). Always false for regular (parallel) quests.
     */
    public boolean isLocked() {
        return !started && !isCompleted() && quest.getDefinition().isLinearObjectives();
    }

    protected ObjectiveMeta meta() {
        return new ObjectiveMeta(data.profile().getPlayer(), data.profile().getPlayer().getLocation());
    }

    protected ObjectiveMeta meta(Location location) {
        return new ObjectiveMeta(data.profile().getPlayer(), location);
    }

}
