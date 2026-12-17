package gg.auroramc.quests.scoreboard;

import gg.auroramc.quests.AuroraQuests;
import gg.auroramc.quests.api.profile.Profile;
import gg.auroramc.quests.api.quest.Quest;
import gg.auroramc.quests.config.Config;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Scoreboard;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Shows a configurable sidebar to players who are tracking a quest.
 * <p>
 * Performance: only players with an active sidebar own a (per-player, Folia-safe)
 * refresh task; players without a tracked quest cost nothing. Each tick re-reads
 * the current step, so progress and external placeholders stay live, and track /
 * untrack toggles trigger an immediate refresh.
 * <p>
 * When BetterHud popup hiding is enabled (see {@link Config.ScoreboardConfig}), the
 * per-player task polls fast (every {@link #POPUP_POLL_INTERVAL} ticks) so the
 * sidebar disappears/returns almost instantly with the popup, while the (relatively
 * costly) content render is still throttled to {@code refresh-interval} ticks via a
 * per-player counter. With the feature off the task keeps the plain
 * {@code refresh-interval} cadence, so nothing changes for servers without BetterHud.
 */
public class QuestScoreboardManager {
    // Poll cadence (ticks) used only while popup suppression can apply, so hide/restore
    // tracks the popup with no perceptible lag. Content rendering stays throttled to
    // refresh-interval regardless (see renderCycles), keeping each poll cheap.
    private static final long POPUP_POLL_INTERVAL = 2L;
    // Poll cadence (ticks) used while scoreboard.hide-when conditions can apply, so the
    // sidebar comes back well under a second after a condition turns false.
    private static final long HIDE_WHEN_POLL_INTERVAL = 10L;
    // Debug trace of a reclaimed sidebar: at most one line per player per this many ms.
    private static final long RECLAIM_TRACE_COOLDOWN_MS = 30_000L;
    // Watchdog cadence (ticks): checks that every online player still owns a live
    // refresh task. Without one, hide-when is never evaluated and a sidebar shown by a
    // one-off refresh() (quest progress, track) stays on screen, e.g. in a dungeon.
    private static final long WATCHDOG_INTERVAL = 20L;

    private final AuroraQuests plugin;
    private final Map<UUID, QuestSidebar> sidebars = new ConcurrentHashMap<>();
    private final Map<UUID, ScheduledTask> tasks = new ConcurrentHashMap<>();
    // Per-player poll countdown until the next full content render (Folia: only ever
    // touched on the player's own region thread, so plain reads/writes are safe).
    private final Map<UUID, Integer> renderCountdown = new ConcurrentHashMap<>();
    // Last reclaim debug trace per player (epoch ms), for the 30 s cooldown.
    private final Map<UUID, Long> lastReclaimTrace = new ConcurrentHashMap<>();
    // Last hide-when state seen per player, for the debug trace of each change.
    private final Map<UUID, Boolean> lastHidden = new ConcurrentHashMap<>();
    // Global task that restarts a missing or dead per-player task (see WATCHDOG_INTERVAL).
    private volatile ScheduledTask watchdog;

    public QuestScoreboardManager(AuroraQuests plugin) {
        this.plugin = plugin;
    }

    private Config.ScoreboardConfig config() {
        var cfg = plugin.getConfigManager().getConfig();
        return cfg == null ? null : cfg.getScoreboard();
    }

    private boolean enabled() {
        var c = config();
        return c != null && Boolean.TRUE.equals(c.getEnabled());
    }

    public void onJoin(Player player) {
        if (!enabled()) return;
        startTask(player);
    }

    public void onQuit(Player player) {
        stopTask(player);
        renderCountdown.remove(player.getUniqueId());
        lastReclaimTrace.remove(player.getUniqueId());
        lastHidden.remove(player.getUniqueId());
        QuestSidebar sidebar = sidebars.remove(player.getUniqueId());
        if (sidebar != null) sidebar.destroy();
    }

    /** Immediate refresh after a track / untrack toggle (shows, updates or hides). */
    public void refresh(Player player) {
        if (player == null || !enabled()) return;
        if (isAlive(tasks.get(player.getUniqueId()))) {
            // Force a content render on this immediate tick so a newly tracked quest
            // shows at once instead of waiting for the next scheduled render.
            renderCountdown.put(player.getUniqueId(), 0);
            player.getScheduler().run(plugin, t -> tick(player), null);
        } else {
            startTask(player);
        }
    }

    public void reload() {
        stopWatchdog();
        for (Player player : Bukkit.getOnlinePlayers()) {
            stopTask(player);
            hide(player);
        }
        renderCountdown.clear();
        lastReclaimTrace.clear();
        lastHidden.clear();
        if (enabled()) {
            for (Player player : Bukkit.getOnlinePlayers()) {
                startTask(player);
            }
            startWatchdog();
        }
    }

    public void shutdown() {
        stopWatchdog();
        for (ScheduledTask task : tasks.values()) {
            task.cancel();
        }
        tasks.clear();
        renderCountdown.clear();
        for (QuestSidebar sidebar : sidebars.values()) {
            sidebar.destroy();
        }
        sidebars.clear();
    }

    private void startTask(Player player) {
        stopTask(player);
        var cfg = config();
        if (cfg == null) return;
        // Runs on the player's region thread (Folia-safe); first tick after 1 tick.
        ScheduledTask task = player.getScheduler().runAtFixedRate(plugin, t -> tick(player), null, 1L, pollInterval());
        if (task != null) {
            tasks.put(player.getUniqueId(), task);
        }
    }

    private void stopTask(Player player) {
        ScheduledTask task = tasks.remove(player.getUniqueId());
        if (task != null) task.cancel();
    }

    /** A repeating task is alive while it waits for its next run (IDLE) or runs. */
    private static boolean isAlive(ScheduledTask task) {
        if (task == null) return false;
        var state = task.getExecutionState();
        return state == ScheduledTask.ExecutionState.IDLE || state == ScheduledTask.ExecutionState.RUNNING;
    }

    private void startWatchdog() {
        stopWatchdog();
        watchdog = Bukkit.getGlobalRegionScheduler().runAtFixedRate(plugin, t -> checkTasks(),
                WATCHDOG_INTERVAL, WATCHDOG_INTERVAL);
    }

    private void stopWatchdog() {
        ScheduledTask task = watchdog;
        watchdog = null;
        if (task != null) task.cancel();
    }

    /**
     * Restarts the refresh task of every online player whose task is missing or dead
     * (never started because the load event came too early, cancelled, or retired with
     * the player's scheduler). Only players with a loaded quest profile are concerned:
     * the others get their task from {@link #onJoin(Player)}. A restart is always logged,
     * once per player every 30 s: it means the sidebar was left without supervision.
     */
    private void checkTasks() {
        if (!enabled()) return;
        for (Player player : Bukkit.getOnlinePlayers()) {
            UUID id = player.getUniqueId();
            if (isAlive(tasks.get(id))) continue;
            if (plugin.getProfileManager().getProfile(player) == null) continue;
            startTask(player);
            long now = System.currentTimeMillis();
            Long last = lastReclaimTrace.get(id);
            if (last == null || now - last >= RECLAIM_TRACE_COOLDOWN_MS) {
                lastReclaimTrace.put(id, now);
                AuroraQuests.logger().warning("Tableau de quête : tâche de " + player.getName()
                        + " absente ou arrêtée, relancée (hide-when n'était plus vérifié).");
            }
        }
    }

    /** Refresh interval in ticks, clamped to a sane minimum (default 20). */
    private int effectiveRefreshInterval() {
        var cfg = config();
        int interval = (cfg == null || cfg.getRefreshInterval() == null) ? 20 : cfg.getRefreshInterval();
        return Math.max(1, interval);
    }

    /**
     * How often (ticks) the per-player task fires. Fast while popup suppression can
     * apply (so hide/restore is near-instant), otherwise the plain refresh cadence so
     * servers without the feature keep exactly their previous behaviour and cost.
     */
    private long pollInterval() {
        long interval = effectiveRefreshInterval();
        if (popupSuppressionPossible()) interval = Math.min(POPUP_POLL_INTERVAL, interval);
        if (hideWhenPossible()) interval = Math.min(HIDE_WHEN_POLL_INTERVAL, interval);
        return interval;
    }

    /**
     * Whether scoreboard.hide-when can apply at all: at least one condition and
     * PlaceholderAPI installed and enabled. References no PlaceholderAPI class.
     */
    private boolean hideWhenPossible() {
        var cfg = plugin.getConfigManager().getConfig();
        if (cfg == null || cfg.getScoreboardHideWhen().isEmpty()) return false;
        return Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI");
    }

    /**
     * Whether a scoreboard.hide-when condition currently holds for the player. The
     * {@code isPluginEnabled("PlaceholderAPI")} gate runs before
     * {@link PlaceholderConditionHook} is referenced, so PlaceholderAPI types are never
     * linked when it is absent (conditions are then simply ignored).
     */
    private boolean isHiddenByCondition(Player player) {
        if (!hideWhenPossible()) return false;
        return PlaceholderConditionHook.anyMatches(player,
                plugin.getConfigManager().getConfig().getScoreboardHideWhen());
    }

    /** Number of poll cycles between full content renders (>= 1). */
    private int renderCycles() {
        return Math.max(1, (int) Math.ceil(effectiveRefreshInterval() / (double) pollInterval()));
    }

    private void tick(Player player) {
        UUID id = player.getUniqueId();
        if (!player.isOnline()) {
            stopTask(player);
            renderCountdown.remove(id);
            hide(player);
            return;
        }
        if (!enabled()) {
            hide(player);
            return;
        }

        // hide-when guard (e.g. %foxdungeons_in_dungeon% == true): while a condition holds,
        // nothing at all is sent on the SIDEBAR slot -- another plugin owns it. An existing
        // sidebar is only suspended (its objective unregistered from its own board); the
        // first tick where every condition is false resumes it, re-rendered at once.
        boolean hidden = isHiddenByCondition(player);
        traceHidden(player, hidden);
        if (hidden) {
            QuestSidebar sidebar = sidebars.get(id);
            if (sidebar != null) sidebar.suspend();
            return;
        }

        // Popup guard: while a watched BetterHud popup is active, drop the sidebar so
        // the popup (drawn underneath it) is visible. hide() restores the main
        // scoreboard; the first popup-free tick rebuilds the sidebar from scratch.
        if (isPopupSuppressing(player)) {
            hide(player);
            return;
        }

        Profile profile = plugin.getProfileManager().getProfile(player);
        if (profile == null) {
            hide(player);
            return;
        }

        Quest quest = resolveTracked(profile);
        if (quest == null) {
            hide(player);
            return;
        }

        QuestSidebar sidebar = sidebars.get(id);
        // Another plugin may have replaced the player's scoreboard (player.setScoreboard(...)):
        // our sidebar would then keep being filled on a board nobody sees. Checked on every
        // tick, before the render throttle, and only here: never while a hide-when condition
        // or a watched popup hides the sidebar (both returned above), so a dungeon sidebar
        // set on purpose stays on screen. A reclaimed board is re-rendered at once.
        boolean reclaimed = false;
        if (sidebar != null && !sidebar.isSuspended() && reclaimEnabled()) {
            Scoreboard replacedBy = sidebar.reclaim();
            if (replacedBy != null) {
                reclaimed = true;
                traceReclaim(player, replacedBy);
            }
        }

        // Throttle the (relatively costly) content render to refresh-interval. A missing
        // sidebar -- first show, or return from a popup -- always renders immediately, so
        // hiding/restoring stays instant while steady-state fast polling stays cheap.
        if (sidebar != null && !sidebar.isSuspended() && !reclaimed && !renderDue(id)) {
            return;
        }

        var cfg = config();
        var title = ScoreboardRenderer.renderTitle(player, cfg.getTitle());
        var lines = ScoreboardRenderer.renderLines(player, quest, cfg.getLines());

        if (sidebar == null) {
            sidebar = new QuestSidebar(player, title);
            sidebars.put(id, sidebar);
        } else if (sidebar.isSuspended()) {
            // Leaving a hide-when: the plugin that owned the slot (e.g. FoxDungeons) may have
            // set its own scoreboard, then the main one, meanwhile; take ours back.
            Scoreboard replacedBy = sidebar.resume(title, reclaimEnabled());
            if (replacedBy != null) traceReclaim(player, replacedBy);
        }
        sidebar.update(title, lines);
        renderCountdown.put(id, renderCycles());
    }

    /**
     * With {@code debug: true}, logs each change of the hide-when state of a player
     * (hidden / shown again), to check in the console when the sidebar is hidden.
     */
    private void traceHidden(Player player, boolean hidden) {
        Boolean previous = lastHidden.put(player.getUniqueId(), hidden);
        if (previous != null && previous == hidden) return;
        var cfg = plugin.getConfigManager().getConfig();
        if (cfg == null || !Boolean.TRUE.equals(cfg.getDebug())) return;
        if (previous == null && !hidden) return;
        AuroraQuests.logger().info("Tableau de quête " + (hidden ? "masqué" : "remis") + " pour "
                + player.getName() + " (hide-when)");
    }

    /** scoreboard.reclaim-when-replaced, read live so /quests reload applies it (default true). */
    private boolean reclaimEnabled() {
        var cfg = config();
        return cfg == null || !Boolean.FALSE.equals(cfg.getReclaimWhenReplaced());
    }

    /**
     * With {@code debug: true}, logs that the sidebar was taken back and from what, to find
     * the plugin that keeps replacing it. At most one line per player every 30 s.
     */
    private void traceReclaim(Player player, Scoreboard replacedBy) {
        var cfg = plugin.getConfigManager().getConfig();
        if (cfg == null || !Boolean.TRUE.equals(cfg.getDebug())) return;
        long now = System.currentTimeMillis();
        Long last = lastReclaimTrace.get(player.getUniqueId());
        if (last != null && now - last < RECLAIM_TRACE_COOLDOWN_MS) return;
        lastReclaimTrace.put(player.getUniqueId(), now);
        String by = replacedBy == Bukkit.getScoreboardManager().getMainScoreboard() ? "principal" : "autre tableau";
        AuroraQuests.logger().info("Tableau de quête repris pour " + player.getName() + " (remplacé par : " + by + ")");
    }

    /**
     * Decrements the player's render clock; returns {@code true} when a full render is
     * due (the caller then renders and resets the clock via {@link #renderCycles()}).
     */
    private boolean renderDue(UUID id) {
        int remaining = renderCountdown.getOrDefault(id, 0) - 1;
        if (remaining > 0) {
            renderCountdown.put(id, remaining);
            return false;
        }
        return true;
    }

    private Quest resolveTracked(Profile profile) {
        var data = profile.getData();
        if (data == null || !data.hasTrackedQuest()) return null;
        var pool = profile.getQuestPool(data.getTrackedPoolId());
        if (pool == null) return null;
        return pool.getQuest(data.getTrackedQuestId());
    }

    /**
     * Whether popup suppression can currently apply at all: the feature is on, at least
     * one group is watched, and BetterHud is installed and enabled. Used to decide the
     * poll cadence. Deliberately references no BetterHud class (only the Bukkit plugin
     * manager), so nothing links BetterHud types when it is absent.
     */
    private boolean popupSuppressionPossible() {
        var cfg = config();
        if (cfg == null || !Boolean.TRUE.equals(cfg.getHideDuringPopups())) return false;
        List<String> groups = cfg.getHideDuringPopupGroups();
        if (groups == null || groups.isEmpty()) return false;
        return Bukkit.getPluginManager().isPluginEnabled("BetterHud");
    }

    /**
     * Whether the sidebar should be hidden right now because a watched BetterHud popup
     * group is active for the player. The {@code isPluginEnabled("BetterHud")} gate is
     * evaluated <em>before</em> {@link BetterHudPopupHook} is referenced, so the bridge
     * class (and its {@code kr.toxicity.hud.*} imports) is never loaded when BetterHud
     * is absent -- no {@code NoClassDefFoundError} is possible.
     */
    private boolean isPopupSuppressing(Player player) {
        var cfg = config();
        if (cfg == null || !Boolean.TRUE.equals(cfg.getHideDuringPopups())) return false;
        List<String> groups = cfg.getHideDuringPopupGroups();
        if (groups == null || groups.isEmpty()) return false;
        if (!Bukkit.getPluginManager().isPluginEnabled("BetterHud")) return false;
        return BetterHudPopupHook.isSuppressing(player, groups);
    }

    private void hide(Player player) {
        QuestSidebar sidebar = sidebars.remove(player.getUniqueId());
        if (sidebar != null) sidebar.destroy();
    }
}
