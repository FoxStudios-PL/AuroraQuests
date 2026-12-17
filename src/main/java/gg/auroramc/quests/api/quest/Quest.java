package gg.auroramc.quests.api.quest;

import gg.auroramc.aurora.api.AuroraAPI;
import gg.auroramc.aurora.api.command.CommandDispatcher;
import gg.auroramc.aurora.api.message.Placeholder;
import gg.auroramc.aurora.api.reward.RewardExecutor;
import gg.auroramc.quests.AuroraQuests;
import gg.auroramc.quests.api.data.QuestData;
import gg.auroramc.quests.api.event.EventBus;
import gg.auroramc.quests.api.event.EventType;
import gg.auroramc.quests.api.event.QuestCompletedEvent;
import gg.auroramc.quests.api.factory.ObjectiveFactory;
import gg.auroramc.quests.api.profile.Profile;
import gg.auroramc.quests.api.questpool.QuestPool;
import gg.auroramc.quests.api.objective.Objective;
import gg.auroramc.quests.config.Config;
import gg.auroramc.quests.util.RewardUtil;
import gg.auroramc.quests.util.SoundUtil;
import lombok.Getter;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

@Getter
public class Quest extends EventBus {
    private final QuestDefinition definition;
    private final Profile.QuestDataWrapper data;
    private final List<Objective> objectives;
    private final QuestPool pool;
    private final List<ItemRecovery> itemRecoveries;
    private boolean started = false;

    public Quest(QuestPool pool, QuestDefinition definition, Profile.QuestDataWrapper data) {
        this.pool = pool;
        this.data = data;
        this.definition = definition;
        this.objectives = definition.getTasks().values().stream()
                .map(d -> ObjectiveFactory.createObjective(this, d))
                .filter(Objects::nonNull)
                .toList();
        this.itemRecoveries = definition.getItemRecoveries().stream()
                .map(d -> new ItemRecovery(this, d))
                .toList();

        for (var obj : objectives) {
            obj.subscribe(EventType.TASK_PROGRESS, objective -> {
                this.publish(EventType.TASK_PROGRESS, objective);
                notifyAdvancementGui();
                if (!objective.getDefinition().getOnProgress().isEmpty()) {
                    List<Placeholder<?>> pl = List.of(
                            Placeholder.of("{player}", data.profile().getPlayer().getName()),
                            Placeholder.of("{progress_raw}", objective.getProgress()),
                            Placeholder.of("{progress}", AuroraAPI.formatNumber(objective.getProgress())),
                            Placeholder.of("{target_raw}", objective.getTarget()),
                            Placeholder.of("{target}", AuroraAPI.formatNumber(objective.getTarget())),
                            Placeholder.of("{percent}", AuroraAPI.formatNumber(objective.getProgress() / objective.getTarget() * 100))
                    );
                    for (var command : objective.getDefinition().getOnProgress()) {
                        CommandDispatcher.dispatch(data.profile().getPlayer(), command, pl);
                    }
                }
                refreshScoreboard();
            });

            obj.subscribe(EventType.TASK_COMPLETED, objective -> {
                this.publish(EventType.TASK_COMPLETED, objective);
                notifyAdvancementGui();

                // effets: a-la-fin (title, sound, tags) before the on-complete commands
                var effectsManager = AuroraQuests.getInstance().getQuestEffectsManager();
                if (effectsManager != null) effectsManager.onStepCompleted(data.profile().getPlayer(), objective);

                if (!objective.getDefinition().getOnComplete().isEmpty()) {
                    var pl = Placeholder.of("{player}", data.profile().getPlayer().getName());
                    for (var command : objective.getDefinition().getOnComplete()) {
                        CommandDispatcher.dispatch(data.profile().getPlayer(), command, pl);
                    }
                }

                grantTaskRewards(objective);
                notifyItemRecoveries(objective);

                if (definition.isLinearObjectives()) {
                    startNextObjective();
                    announceCurrentStep();
                }

                refreshScoreboard();

                var completed = true;

                for (var obj2 : objectives) {
                    completed = completed && obj2.isCompleted();
                }

                if (completed) this.handleCompletion(objective);
            });
        }
    }

    private void handleCompletion(@Nullable Objective trigger) {
        data.complete();

        // Must stay before QuestCompletedEvent: its listener starts the quests this completion
        // unlocks, and auto-track-on-unlock can only make one of them the head (and run its
        // on-track commands) once this quest has left the tracking queue.
        autoUntrackOnComplete();

        Bukkit.getPluginManager().callEvent(new QuestCompletedEvent(data.profile().getPlayer(), pool, this));

        reward();
        dispose();

        this.publish(EventType.QUEST_COMPLETED, trigger);
    }

    /** Opens the windows starting at this task and stops listening for those it closes. */
    private void notifyItemRecoveries(Objective objective) {
        for (var recovery : itemRecoveries) {
            var recoveryDefinition = recovery.getDefinition();
            if (objective.getId().equals(recoveryDefinition.getAfter())) recovery.onWindowOpened();
            if (objective.getId().equals(recoveryDefinition.getUntil())) recovery.dispose();
        }
    }

    private void grantTaskRewards(Objective objective) {
        var rewards = objective.getDefinition().getRewards();
        if (rewards == null || rewards.isEmpty()) return;
        RewardExecutor.execute(rewards.values().stream().toList(), data.profile().getPlayer(), 1, getPlaceholders());
    }

    public boolean isUnlocked() {
        return started || !definition.getRequirements().hasRequirements() || data.isUnlocked();
    }

    public boolean canStart() {
        return definition.getRequirements().canStart(data);
    }

    public boolean start() {
        return start(false);
    }

    public boolean start(boolean force) {
        if (started) return false;

        if (!force && !definition.getRequirements().canStart(data)) {
            // Start requirements gate the FIRST start only. A global-pool quest that already
            // started once carries the persisted unlock flag (see below) and shows as unlocked
            // and in progress (isUnlocked()); it must be restarted on every login like any other,
            // even if a requirement no longer holds right now (quest force-started by
            // /quests unlock without meeting them, permission given back late or revoked).
            // Refusing here left the quest displayed in progress with none of its objectives
            // listening: no event, no login check, no error.
            if (!(pool.isGlobal() && data.isUnlocked() && !isCompleted())) {
                AuroraQuests.logger().debug("Quest " + pool.getId() + "/" + getId() + " not started for "
                        + data.profile().getPlayer().getName() + ": start requirements not met");
                return false;
            }
            AuroraQuests.logger().warning("Quest " + pool.getId() + "/" + getId() + " of " + data.profile().getPlayer().getName()
                    + " is unlocked and in progress but its start requirements are not met right now"
                    + " (permissions / required quests): restarting it anyway so its steps keep progressing.");
        }

        // Before the objectives: on the action completing the 'after' task, the recovery
        // is notified first and still sees its window closed.
        for (var recovery : itemRecoveries) {
            recovery.start();
        }

        skipPassedObjectives();

        // First real start of a global quest (not the restart of every login): its first step's
        // au-debut effects are played, like any later step's.
        boolean firstStart = pool.isGlobal() && !data.isUnlocked() && !isCompleted();

        if (definition.isLinearObjectives()) {
            startNextObjective();
            if (firstStart) announceCurrentStep();
        } else {
            for (var obj : objectives) {
                obj.start();
            }
        }

        if (pool.isGlobal()) {
            data.unlock();
        }

        started = true;

        // A skipped head task can leave nothing to do (every later task already done but the
        // quest never closed): finish it rather than leave it "in progress" with no listener.
        if (!isCompleted() && !objectives.isEmpty() && objectives.stream().allMatch(Objective::isCompleted)) {
            handleCompletion(null);
        }

        return true;
    }

    public void unlock() {
        data.unlock();
    }

    public String getId() {
        return definition.getId();
    }

    public void reset() {
        // A reset wipes the quest, so it must leave the tracking queue too — otherwise the
        // scoreboard sidebar and the tracked_* placeholders keep showing it, even once it is
        // locked again. Runs before the wipe so on-untrack commands see the pre-reset state.
        QuestTracker.untrack(data.profile(), pool, this, data.profile().getData());
        boolean wasStarted = started;
        for (var obj : objectives) {
            obj.dispose();
            obj.resetProgress();
        }
        for (var recovery : itemRecoveries) {
            recovery.dispose();
        }
        data.reset();
        started = false;
        // Re-activate only if the quest can legitimately start again. For a
        // manual-unlock quest whose unlock flag was just cleared by data.reset(),
        // canStart() is false, so it stays locked and leaves the menu instead of
        // being force-unlocked. Regular quests (no unmet requirements) restart.
        if (wasStarted) start(false);
    }

    public boolean isCompleted() {
        return data.isCompleted();
    }

    public void complete() {
        for (var obj : objectives) {
            obj.complete(true);
        }
        handleCompletion(null);
    }

    public void dispose() {
        for (var obj : objectives) {
            obj.dispose();
        }
        for (var recovery : itemRecoveries) {
            recovery.dispose();
        }

        started = false;
    }

    public void destroy() {
        super.dispose();

        for (var obj : objectives) {
            obj.destroy();
        }
        for (var recovery : itemRecoveries) {
            recovery.destroy();
        }

        started = false;
    }

    public List<Placeholder<?>> getPlaceholders() {
        var gc = AuroraQuests.getInstance().getConfigManager().getConfig();
        List<Placeholder<?>> placeholders = new ArrayList<>(11 + objectives.size() + definition.getRewards().size());

        placeholders.add(Placeholder.of("{name}", definition.getName()));
        placeholders.add(Placeholder.of("{difficulty}", gc.getDifficulties().get(definition.getDifficulty())));
        placeholders.add(Placeholder.of("{difficulty_id}", definition.getDifficulty()));
        placeholders.add(Placeholder.of("{quest_id}", definition.getId()));
        placeholders.add(Placeholder.of("{quest}", definition.getName()));
        placeholders.add(Placeholder.of("{pool_id}", pool.getId()));
        placeholders.add(Placeholder.of("{pool}", pool.getName()));
        placeholders.add(Placeholder.of("{player}", data.profile().getPlayer().getName()));
        placeholders.add(Placeholder.of("{pool_level}", pool.getLevel()));
        // The single step the player is on (first non-completed task), so long quests can
        // show one line instead of listing every {task_<id>}. Empty once completed.
        placeholders.add(Placeholder.of("{current_task}", currentTaskDisplay()));
        // Names of the not-yet-completed prerequisite quests (start-requirements.quests),
        // so locked-lore can say who blocks without hardcoding names. Empty when none.
        placeholders.add(Placeholder.of("{unlock_requirement}", unlockRequirementDisplay()));

        var commonMenu = AuroraQuests.getInstance().getConfigManager().getCommonMenuConfig();
        var taskStatuses = commonMenu != null ? commonMenu.getTaskStatuses() : null;
        boolean strikeCompleted = taskStatuses != null && taskStatuses.isCompletedStrikethrough();

        var taskLines = new ArrayList<String>(objectives.size());
        for (int i = 0; i < objectives.size(); i++) {
            var line = taskLine(i, strikeCompleted);
            taskLines.add(line);
            placeholders.add(Placeholder.of("{task_" + objectives.get(i).getId() + "}", line));
        }

        // Multi-line token: the objective list, optionally windowed around the current
        // step (menus.objective-list / per-quest objective-list). Lines are joined with
        // \n; the render sites (PoolMenu, AdvancementGuiManager) split them back.
        placeholders.add(Placeholder.of("{tasks}", objectiveListDisplay(taskLines)));

        for (var reward : definition.getRewards().entrySet()) {
            placeholders.add(Placeholder.of("{reward_" + reward.getKey() + "}", reward.getValue().getDisplay(data.profile().getPlayer(), placeholders)));
        }

        return placeholders;
    }

    /**
     * Wraps a rendered task line so it renders struck-through in the quest menu.
     * <p>
     * Uses MiniMessage {@code <st>…</st>} (whose strikethrough is inherited by MiniMessage
     * colour tags) AND re-injects the legacy {@code &m} code after every legacy colour / hex /
     * reset code, because a legacy colour code resets formatting under vanilla rules and would
     * otherwise cancel the strikethrough. This keeps whole lines struck across the mixed
     * legacy + MiniMessage colours the configs allow.
     */
    private static String strikeThrough(String line) {
        if (line == null || line.isEmpty()) return line;
        StringBuilder sb = new StringBuilder(line.length() + 16).append("&m");
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if ((c == '&' || c == '§') && i + 1 < line.length()) {
                char n = line.charAt(i + 1);
                // legacy hex: &#RRGGBB
                if (n == '#' && i + 7 < line.length() && isHex(line, i + 2, 6)) {
                    sb.append(line, i, i + 8).append("&m");
                    i += 7;
                    continue;
                }
                // legacy colour (0-9, a-f) or reset (r) — both clear the strikethrough,
                // so re-apply it. Format codes (k,l,m,n,o) do not clear it and are left alone.
                if (isColourOrReset(n)) {
                    sb.append(c).append(n).append("&m");
                    i++;
                    continue;
                }
            }
            sb.append(c);
        }
        return "<st>" + sb + "</st>";
    }

    private static boolean isColourOrReset(char c) {
        char l = Character.toLowerCase(c);
        return (l >= '0' && l <= '9') || (l >= 'a' && l <= 'f') || l == 'r';
    }

    private static boolean isHex(String s, int start, int len) {
        for (int i = start; i < start + len; i++) {
            char c = Character.toLowerCase(s.charAt(i));
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) return false;
        }
        return true;
    }

    /**
     * Silently completes the tasks flagged {@code skip-if-later-progress} that the player has
     * already gone past: a later task is completed or has progress. Lets a task be inserted at
     * the head of a quest players are already in (a level gate, for instance) without sending
     * them back to it, and without running its on-complete commands or rewards.
     */
    private void skipPassedObjectives() {
        for (int i = 0; i < objectives.size(); i++) {
            var objective = objectives.get(i);
            if (!objective.getDefinition().isSkipIfLaterProgress() || objective.isCompleted()) continue;
            for (int j = i + 1; j < objectives.size(); j++) {
                var later = objectives.get(j);
                if (later.isCompleted() || later.getProgress() > 0) {
                    objective.complete(true);
                    AuroraQuests.logger().debug("Skipped task " + pool.getId() + "/" + getId() + "/" + objective.getId()
                            + " for " + data.profile().getPlayer().getName() + ": a later task already has progress");
                    break;
                }
            }
        }
    }

    private void startNextObjective() {
        for (Objective obj : objectives) {
            if (!obj.isCompleted()) {
                obj.start();
                return;
            }
        }
    }

    /**
     * Rendered display of one objective, as shown in lore lines: the locked-objective
     * lore when the step is not reached yet (linear quests), the struck-through display
     * when completed (if menu_common's task-statuses asks for it), the live display
     * otherwise.
     */
    private String taskLine(int index, boolean strikeCompleted) {
        var objective = objectives.get(index);
        if (isObjectiveLocked(index) && definition.getLockedObjectiveLore() != null) {
            return definition.getLockedObjectiveLore();
        }
        var line = objective.display();
        if (strikeCompleted && objective.isCompleted()) {
            line = strikeThrough(line);
        }
        return line;
    }

    /**
     * Value of the {@code {tasks}} token: the objective list rendered according to the
     * effective {@code objective-list} settings, lines joined with {@code \n}. Empty for
     * a locked quest (a player who hasn't unlocked a quest has no business reading its
     * script — consistent with locked-lore replacing the whole description).
     */
    private String objectiveListDisplay(List<String> taskLines) {
        if (!isCompleted() && !isUnlocked()) return "";

        var menus = AuroraQuests.getInstance().getConfigManager().getConfig().getMenus();
        var settings = gg.auroramc.quests.util.ObjectiveListRenderer.resolve(
                menus != null ? menus.getObjectiveList() : null, definition.getObjectiveList());

        var completed = new ArrayList<Boolean>(objectives.size());
        for (var objective : objectives) {
            completed.add(objective.isCompleted());
        }

        var lines = gg.auroramc.quests.util.ObjectiveListRenderer.render(
                taskLines, completed, getCurrentObjectiveIndex(),
                definition.isLinearObjectives(), isCompleted(), settings);
        return String.join("\n", lines);
    }

    /** Display line of the first non-completed objective; empty when all are done. */
    private String currentTaskDisplay() {
        for (Objective obj : objectives) {
            if (!obj.isCompleted()) {
                return obj.display();
            }
        }
        return "";
    }

    /**
     * Names of the prerequisite quests ({@code start-requirements.quests}) the player has
     * not completed yet, comma-separated. Falls back to the raw id when a reference
     * cannot be resolved; empty when the quest has no quest prerequisites left.
     */
    private String unlockRequirementDisplay() {
        var required = definition.getRequirements().getQuests();
        if (required == null || required.isEmpty()) return "";

        var profile = data.profile();
        var questData = profile.getData();
        List<String> missing = new ArrayList<>(required.size());

        for (var entry : required) {
            var typeId = gg.auroramc.aurora.api.item.TypeId.fromString(entry);
            // Same convention as QuestRequirement: no namespace means "this pool".
            var poolId = typeId.namespace().equals("minecraft") ? pool.getId() : typeId.namespace();
            if (questData.hasCompletedQuest(poolId, typeId.id())) continue;

            var requiredPool = profile.getQuestPool(poolId);
            var requiredQuest = requiredPool != null ? requiredPool.getQuest(typeId.id()) : null;
            missing.add(requiredQuest != null && requiredQuest.getDefinition().getName() != null
                    ? requiredQuest.getDefinition().getName()
                    : typeId.id());
        }

        return String.join(", ", missing);
    }

    /**
     * O(1) dirty-mark for the advancement GUI (batched, flushed asynchronously). No-op
     * when the module is disabled or this quest isn't mirrored into the screen.
     */
    private void notifyAdvancementGui() {
        var manager = AuroraQuests.getInstance().getAdvancementGuiManager();
        if (manager != null) {
            manager.markProgressDirty(data.profile().getPlayer(), pool.getId(), definition.getId());
        }
    }

    /** Refreshes the scoreboard immediately when this quest is the player's tracked quest. */
    private void refreshScoreboard() {
        try {
            var scoreboardManager = AuroraQuests.getInstance().getScoreboardManager();
            if (scoreboardManager == null) return;
            Player player = data.profile().getPlayer();
            if (player == null) return;
            QuestData questData = AuroraAPI.getUser(player.getUniqueId()).getData(QuestData.class);
            if (questData.hasTrackedQuest()
                    && pool.getId().equals(questData.getTrackedPoolId())
                    && definition.getId().equals(questData.getTrackedQuestId())) {
                scoreboardManager.refresh(player);
            }
        } catch (Exception e) {
            AuroraQuests.logger().warning("[AQ] scoreboard refresh failed: " + e);
        }
    }

    private void autoUntrackOnComplete() {
        Player player = data.profile().getPlayer();
        QuestData questData = AuroraAPI.getUser(player.getUniqueId()).getData(QuestData.class);

        // Removing the completed quest from the queue lets the next tracked quest take its place as head.
        if (!QuestTracker.untrack(data.profile(), pool, this, questData)) return;

        var scoreboardManager = AuroraQuests.getInstance().getScoreboardManager();
        if (scoreboardManager != null) {
            scoreboardManager.refresh(player);
        }
    }

    public void executeTrackCommands() {
        Player player = data.profile().getPlayer();
        List<Placeholder<?>> placeholders = getPlaceholders();
        Config config = AuroraQuests.getInstance().getConfigManager().getConfig();
        List<String> questCommands = definition.getOnTrack();

        if (questCommands != null && !questCommands.isEmpty()) {
            for (String command : questCommands) {
                CommandDispatcher.dispatch(player, command, placeholders);
            }
        }
        List<String> globalCommands = config.getTracking().getOnTrack();

        if (!globalCommands.isEmpty()) {
            for (String command : globalCommands) {
                CommandDispatcher.dispatch(player, command, placeholders);
            }
        }
    }

    public void executeUntrackCommands() {
        Player player = data.profile().getPlayer();
        List<Placeholder<?>> placeholders = getPlaceholders();
        Config config = AuroraQuests.getInstance().getConfigManager().getConfig();
        List<String> questCommands = definition.getOnUntrack();

        if (questCommands != null && !questCommands.isEmpty()) {
            for (String command : questCommands) {
                CommandDispatcher.dispatch(player, command, placeholders);
            }
        }
        List<String> globalCommands = config.getTracking().getOnUntrack();

        if (!globalCommands.isEmpty()) {
            for (var command : globalCommands) {
                CommandDispatcher.dispatch(player, command, placeholders);
            }
        }
    }

    /** effets: au-debut of the step the player has just reached (titles, sound, lasting effects at once). */
    private void announceCurrentStep() {
        if (isCompleted() || objectives.isEmpty()) return;
        var current = objectives.get(getCurrentObjectiveIndex());
        if (current.isCompleted()) return;
        var manager = AuroraQuests.getInstance().getQuestEffectsManager();
        if (manager != null) manager.onStepStarted(data.profile().getPlayer(), current);
    }

    public int getCurrentObjectiveIndex() {
        for (int i = 0; i < objectives.size(); i++) {
            if (!objectives.get(i).isCompleted()) {
                return i;
            }
        }
        return objectives.size() - 1;
    }

    public boolean isObjectiveLocked(int index) {
        if (!definition.isLinearObjectives()) {
          return false;
        }
        for (int i = 0; i < index; i++) {
            if (!objectives.get(i).isCompleted()) {
                return true;
            }
        }
        return false;
    }

    private void reward() {
        var gConfig = AuroraQuests.getInstance().getConfigManager().getConfig();

        List<Placeholder<?>> placeholders = getPlaceholders();
        var player = data.profile().getPlayer();
        var rewards = definition.getRewards();

        //check if this quest has its own complete message
        if (definition.getQuestCompleteMessage() != null) {
            //separate check - we do NOT want to show the global quest complete message if the quest overrides the enable state
            if (definition.getQuestCompleteMessage().getEnabled()) {
                var lines = definition.getQuestCompleteMessage().getMessage();
                var text = RewardUtil.fillRewardMessage(player, gConfig.getDisplayComponents().get("rewards"), lines, placeholders, rewards.values());
                var delay = definition.getQuestCompleteMessage().getDelay();
                if (delay > 0) {
                    player.getScheduler().runDelayed(AuroraQuests.getInstance(), (task) -> player.sendMessage(text), null, delay);
                } else {
                    player.sendMessage(text);
                }
            }
        } else if (gConfig.getQuestCompleteMessage().getEnabled()) {
            var lines = gConfig.getQuestCompleteMessage().getMessage();
            var text = RewardUtil.fillRewardMessage(player, gConfig.getDisplayComponents().get("rewards"), lines, placeholders, rewards.values());
            player.sendMessage(text);
        }

        //same check, now for the quest complete sound
        if (definition.getQuestCompleteSound() != null) {
            //separate check - we do NOT want to play the global quest complete sound if the quest overrides the enable state
            if (definition.getQuestCompleteSound().getEnabled()) {
                var sound = definition.getQuestCompleteSound();
                var delay = definition.getQuestCompleteSound().getDelay();
                if (delay > 0) {
                    player.getScheduler().runDelayed(AuroraQuests.getInstance(), (task) ->
                            SoundUtil.playSound(player, sound.getSound(), sound.getVolume(), sound.getPitch()), null, delay);
                } else {
                    SoundUtil.playSound(player, sound.getSound(), sound.getVolume(), sound.getPitch());
                }
            }
        } else if (gConfig.getQuestCompleteSound().getEnabled()) {
            var sound = gConfig.getQuestCompleteSound();
            SoundUtil.playSound(player, sound.getSound(), sound.getVolume(), sound.getPitch());
        }

        RewardExecutor.execute(rewards.values().stream().toList(), player, 1, placeholders);
    }
}
