package gg.auroramc.quests.api.questpool;

import gg.auroramc.aurora.api.AuroraAPI;
import gg.auroramc.aurora.api.command.CommandDispatcher;
import gg.auroramc.aurora.api.message.Placeholder;
import gg.auroramc.aurora.api.reward.RewardExecutor;
import gg.auroramc.quests.AuroraQuests;
import gg.auroramc.quests.api.data.QuestData;
import gg.auroramc.quests.api.event.EventType;
import gg.auroramc.quests.api.event.QuestPoolLevelUpEvent;
import gg.auroramc.quests.api.profile.Profile;
import gg.auroramc.quests.api.quest.Quest;
import gg.auroramc.quests.api.quest.QuestTracker;
import gg.auroramc.quests.util.BonusQuests;
import gg.auroramc.quests.util.ChatUtil;
import gg.auroramc.quests.util.QuestRollSelector;
import gg.auroramc.quests.util.RewardUtil;
import gg.auroramc.quests.util.RomanNumber;
import gg.auroramc.quests.util.SoundUtil;
import lombok.Getter;
import org.bukkit.Bukkit;

import java.time.Duration;
import java.util.*;

@Getter
public class QuestPool {
    private final Pool pool;
    private final Profile profile;
    private final Map<String, Quest> quests = new LinkedHashMap<>();

    public QuestPool(Profile profile, Pool pool) {
        this.profile = profile;
        this.pool = pool;

        for (var questDef : pool.getDefinition().getQuests().values()) {
            var quest = new Quest(this, questDef, profile.toQuestDataWrapper(getId(), questDef.getId()));
            quests.put(questDef.getId(), quest);

            quest.subscribe(EventType.QUEST_COMPLETED, (t) -> {
                var currentLevel = getLevel();

                profile.getData().incrementCompletedCount(getId());
                if (!isGlobal() || AuroraQuests.getInstance().getConfigManager().getConfig().getLeaderboards().getIncludeGlobal()) {
                    AuroraAPI.getLeaderboards().updateUser(profile.getUser(), "quests_" + getId());
                }

                var newLevel = getLevel();
                if (hasLeveling() && newLevel > currentLevel) {
                    reward(newLevel);
                    Bukkit.getPluginManager().callEvent(new QuestPoolLevelUpEvent(profile.getPlayer(), this));
                }

                rewardAllCompleted();

                if (isTimedRandom() && getNotCompletedQuests().isEmpty() && pool.getDefinition().getRerollOnCompletion())
                    reRollQuests(true);
            });
        }
    }

    public void dispose() {
        for (var quest : quests.values()) {
            quest.dispose();
        }
    }

    public void destroy() {
        for (var quest : quests.values()) {
            quest.destroy();
        }
    }

    public String getId() {
        return pool.getId();
    }

    public String getName() {
        return pool.getDefinition().getName();
    }

    public PoolDefinition getDefinition() {
        return pool.getDefinition();
    }

    public List<Quest> getActiveQuests() {
        if (isTimedRandom()) {
            // No roll data yet (pool never rolled for this player, e.g. still locked): no active quests.
            var rollData = profile.getData().getPoolRollData(getId());
            if (rollData == null) return List.of();
            return rollData.quests()
                    .stream().map(quests::get).filter(Objects::nonNull)
                    .toList();
        }
        return quests.values().stream().filter(Quest::isUnlocked).toList();
    }

    public boolean isRolledQuest(Quest quest) {
        var rollData = profile.getData().getPoolRollData(getId());
        return rollData != null && rollData.quests().contains(quest.getId());
    }

    /**
     * Whether this rolled quest was granted by {@code bonus-quests:} (permission) in the current
     * roll. Always false for a global pool and for rolls saved before bonus quests existed.
     */
    public boolean isBonusQuest(Quest quest) {
        var rollData = profile.getData().getPoolRollData(getId());
        return rollData != null && rollData.isBonus(quest.getId());
    }

    public List<Quest> getNotCompletedQuests() {
        if (!isTimedRandom()) {
            return quests.values().stream().filter(q -> !q.isCompleted()).toList();
        }
        return getActiveQuests().stream().filter(q -> !q.isCompleted()).toList();
    }

    public Quest getQuest(String id) {
        return quests.get(id);
    }

    public Collection<Quest> getQuests() {
        return quests.values();
    }

    public void resetAllQuestProgress() {
        // Drop every tracked quest of this pool in one pass (one head untrack + one promotion),
        // exactly like a reroll. Leaving it to the per-quest untrack in Quest.reset() would churn
        // on-track/on-untrack commands as queued quests of this pool get promoted and reset in turn.
        clearTrackingIfNeeded(profile.getData());
        for (var quest : quests.values()) {
            quest.reset();
            if (isGlobal()) {
                quest.start(false);
            } else if (isRolledQuest(quest)) {
                quest.start(false);
            }
        }
    }

    public boolean hasLeveling() {
        return pool.getDefinition().getLeveling().getEnabled();
    }

    public boolean isUnlocked() {
        return pool.getDefinition().getRequirement().canStart(profile, getId())
                || profile.getData().isPoolUnlocked(getId());
    }

    public boolean unlock(boolean force) {
        if (isUnlocked()) return false;

        if (!force && !pool.getDefinition().getRequirement().canStart(profile, getId())) {
            return false;
        }

        profile.getData().unlockPool(getId());

        var msg = AuroraQuests.getInstance().getConfigManager().getMessageConfig(profile.getPlayer()).getPoolUnlocked();
        ChatUtil.sendMessage(profile.getPlayer(), msg, Placeholder.of("{pool}", pool.getDefinition().getName()));

        return true;
    }

    public void startQuests() {
        if (!isUnlocked()) return;

        if (isTimedRandom()) {
            for (var quest : getActiveQuests()) {
                quest.start();
            }
            return;
        }

        List<Quest> newlyUnlocked = new ArrayList<>(0);
        for (var quest : quests.values()) {
            // Read before start(): in a global pool start() persists the unlock flag, so this is
            // false only on the quest's very first unlock, never on the re-start every login and
            // reload performs (the player may have untracked the quest since). A quest without
            // start-requirements is never locked, so it never counts as newly unlocked here.
            boolean wasUnlocked = quest.isUnlocked();
            if (quest.start(false) && !wasUnlocked) {
                newlyUnlocked.add(quest);
            }
        }
        autoTrackUnlocked(newlyUnlocked);
    }

    /**
     * Enqueues quests this global pool just unlocked through their start-requirements, like
     * /quests unlock does when tracking.auto-track-on-unlock is on. Rolled (timed-random) quests
     * never get here: they are replaced every period and must not fill the tracking queue.
     */
    private void autoTrackUnlocked(List<Quest> unlocked) {
        if (unlocked.isEmpty()) return;

        var tracking = AuroraQuests.getInstance().getConfigManager().getConfig().getTracking();
        if (!tracking.isAutoTrackOnUnlock()) return;

        var data = profile.getData();
        boolean enqueued = false;
        for (var quest : unlocked) {
            // Refused (no-op) once max-tracked-quests is reached: the quest stays unlocked, untracked.
            enqueued |= QuestTracker.enqueueFromUnlock(profile, this, quest, data, tracking.getMaxTrackedQuests());
        }

        var scoreboardManager = AuroraQuests.getInstance().getScoreboardManager();
        if (enqueued && scoreboardManager != null) {
            scoreboardManager.refresh(profile.getPlayer());
        }
    }

    public int getLevel() {
        if (pool.getDefinition().getLeveling().getEnabled()) {
            var completed = profile.getData().getCompletedCount(getId());
            var requirements = pool.getDefinition().getLeveling().getRequirements();

            for (int i = requirements.size() - 1; i >= 0; i--) {
                if (completed >= requirements.get(i)) {
                    return i + 1;
                }
            }

            return 0;
        }
        return 0;
    }

    public List<Placeholder<?>> getLevelPlaceholders(int level) {
        var prevLevel = Math.max(0, level - 1);

        return List.of(
                Placeholder.of("{player}", profile.getPlayer().getName()),
                Placeholder.of("{level_raw}", level),
                Placeholder.of("{level}", AuroraAPI.formatNumber(level)),
                Placeholder.of("{level_roman}", RomanNumber.toRoman(level)),
                Placeholder.of("{prev_level_raw}", prevLevel),
                Placeholder.of("{prev_level}", AuroraAPI.formatNumber(prevLevel)),
                Placeholder.of("{prev_level_roman}", RomanNumber.toRoman(prevLevel)),
                Placeholder.of("{pool}", pool.getDefinition().getName()),
                Placeholder.of("{pool_id}", getId())
        );
    }

    public long getCompletedQuestCount() {
        return profile.getData().getCompletedCount(getId());
    }

    public boolean isGlobal() {
        return !isTimedRandom();
    }

    public boolean isTimedRandom() {
        return pool.getDefinition().getType() == PoolType.TIMED_RANDOM;
    }

    public void reRollQuests(boolean sendNotification) {
        if (isGlobal()) return;
        if (!isUnlocked()) return;
        var definition = pool.getDefinition();
        var difficulties = definition.getDifficulties();
        // Bonus quests (bonus-quests:, granted by permission): read once, at roll time. A player
        // who gets or loses the permission during the period sees the change at the next roll.
        var player = profile.getPlayer();
        var bonusQuotas = BonusQuests.quotasFor(definition.getBonusQuests(), player::hasPermission);

        var questsToSelectFrom = quests.values().stream()
                .filter(q -> (difficulties.containsKey(q.getDefinition().getDifficulty()) || bonusQuotas.containsKey(q.getDefinition().getDifficulty()))
                        && (q.canStart() || q.getDefinition().getRequirements().isAlwaysShowInMenu()))
                .toList();

        AuroraQuests.logger().debug("Picking quests from pool " + definition.getId() + " for player " + profile.getPlayer().getName() + " with " + questsToSelectFrom.size() + " quests");

        var pickableQuests = new HashMap<String, List<Quest>>();

        for (var quest : questsToSelectFrom) {
            if (quest.getDefinition().getDifficulty() == null) continue;
            pickableQuests.computeIfAbsent(quest.getDefinition().getDifficulty(), k -> new ArrayList<>()).add(quest);
        }

        for (var difficulty : pickableQuests.keySet()) {
            var quests = pickableQuests.get(difficulty);
            Collections.shuffle(quests);
        }

        // difficulty -> quest
        var pickedQuests = QuestRollSelector.select(pickableQuests, difficulties, definition.isAvoidDuplicateTags(),
                quest -> quest.getDefinition().getTags(),
                (difficulty, count) -> AuroraQuests.logger().debug("Pool " + definition.getId()
                        + " could not fill difficulty " + difficulty + " without reusing a tag for player "
                        + profile.getPlayer().getName() + ": " + count
                        + " quest(s) picked despite sharing a tag. The pool is too small or its tags too broad."));

        // Bonus draw, after the base one so the base roll stays exactly what it was without bonus:
        // never a quest already picked, and the tags of the base roll count as used.
        var basePicked = pickedQuests.values().stream().flatMap(List::stream).toList();
        var bonusPicked = QuestRollSelector.selectBonus(pickableQuests, bonusQuotas, basePicked, definition.isAvoidDuplicateTags(),
                quest -> quest.getDefinition().getTags(),
                (difficulty, count) -> AuroraQuests.logger().debug("Pool " + definition.getId()
                        + " could not fill bonus difficulty " + difficulty + " without reusing a tag for player "
                        + profile.getPlayer().getName() + ": " + count + " bonus quest(s) picked despite sharing a tag."));

        var data = profile.getData();
        var bonusIds = bonusPicked.values().stream().flatMap(List::stream).map(Quest::getId).toList();
        var questIds = new ArrayList<String>(basePicked.size() + bonusIds.size());
        basePicked.forEach(q -> questIds.add(q.getId()));
        questIds.addAll(bonusIds);

        int bonusWanted = bonusQuotas.values().stream().mapToInt(Integer::intValue).sum();
        if (bonusIds.size() < bonusWanted) {
            AuroraQuests.logger().warning("Pool " + definition.getId() + ": only " + bonusIds.size() + " of " + bonusWanted
                    + " bonus quest(s) could be rolled for " + profile.getPlayer().getName()
                    + " (" + bonusQuotas + "): not enough quests of that difficulty left after the base roll.");
        }

        if (data.getPoolRollData(getId()) != null) {
            clearTrackingIfNeeded(data);
            for (var quest : getActiveQuests()) {
                quest.dispose();
            }
        }

        data.setRolledQuests(getId(), List.copyOf(questIds), bonusIds);

        for (var quest : getActiveQuests()) {
            quest.start();
        }

        AuroraQuests.logger().debug("Rolled quests for player " + profile.getPlayer().getName() + " in pool " + definition.getId() + ": " + String.join(", ", questIds)
                + (bonusIds.isEmpty() ? "" : " (bonus: " + String.join(", ", bonusIds) + ")"));

        Bukkit.getPluginManager().callEvent(new gg.auroramc.quests.api.event.QuestPoolReRolledEvent(profile.getPlayer(), this));

        if (sendNotification) {
            var msg = AuroraQuests.getInstance().getConfigManager().getMessageConfig(profile.getPlayer()).getReRolledTarget();
            var placeholder = Placeholder.of("{pool}", definition.getName());
            msg = Placeholder.execute(msg, placeholder);
            ChatUtil.sendMessage(profile.getPlayer(), AuroraQuests.getInstance().getLocalizationProvider().fillVariables(profile.getPlayer(), msg, placeholder));
        }
    }

    public boolean rollIfNecessary(boolean sendNotification) {
        AuroraQuests.logger().debug("Checking if player " + profile.getPlayer().getName() + " needs to reroll quests for pool " + pool.getDefinition().getId());
        if (!isTimedRandom()) return false;
        if (!pool.getQuestRoller().isValid()) return false;
        if (!isUnlocked()) return false;
        AuroraQuests.logger().debug("Pool is timed random and quest roller is valid");

        try {
            var data = profile.getData();

            var rollData = data.getPoolRollData(getId());
            boolean hasInvalidQuests = rollData != null && rollData.quests().stream().anyMatch(q -> !pool.getDefinition().getQuests().containsKey(q));


            if (rollData == null || pool.getQuestRoller().shouldReroll(rollData.timestamp()) || hasInvalidQuests) {
                reRollQuests(sendNotification);
                return true;
            }
        } catch (Exception e) {
            AuroraQuests.logger().severe("Failed to reroll quests for player " + profile.getPlayer().getName() + " in pool " + pool.getDefinition().getId() + ": " + e.getMessage());
        }

        return false;
    }

    /**
     * Pays {@code on-all-completed:} when every base quest of the roll is done, at most once per
     * reset period: a mid-period reroll or an admin reset does not pay it twice. Bonus quests
     * (granted by permission) are not required, so having one more quest never delays the reward.
     */
    private void rewardAllCompleted() {
        var reward = pool.getDefinition().getOnAllCompleted();
        if (reward == null || !isTimedRandom()) return;

        var data = profile.getData();
        var roll = data.getPoolRollData(getId());
        if (roll == null || !AllCompletedRule.isDone(roll, id -> data.hasCompletedQuest(getId(), id))) return;

        var roller = pool.getQuestRoller();
        if (roller == null || !roller.isValid()) return;
        var last = data.getAllCompletedAt(getId());
        if (last != null && !roller.shouldReroll(last)) return;

        // A quest finished in the instant between the reset and the new roll belongs to the
        // period that just ended: stamp it there, so it does not use up the new period's reward.
        // Stored before the commands: a crash in between must never pay twice.
        data.setAllCompletedAt(getId(), roller.shouldReroll(roll.timestamp()) ? roll.timestamp() : System.currentTimeMillis());

        var player = profile.getPlayer();
        List<Placeholder<?>> placeholders = List.of(
                Placeholder.of("{player}", player.getName()),
                Placeholder.of("{pool}", pool.getDefinition().getName()),
                Placeholder.of("{pool_id}", getId())
        );
        if (reward.getMessage() != null) {
            for (var line : reward.getMessage()) {
                ChatUtil.sendMessage(player, line, placeholders.toArray(new Placeholder<?>[0]));
            }
        }
        if (reward.getCommands() != null) {
            for (var command : reward.getCommands()) {
                CommandDispatcher.dispatch(player, command, placeholders);
            }
        }
    }

    public Duration getDurationUntilNextRoll() {
        return pool.getDurationUntilNextRoll();
    }

    private void reward(int level) {
        var mc = AuroraQuests.getInstance().getConfigManager().getConfig();
        var rewards = pool.getMatcherManager().getBestMatcher(level).computeRewards(level);

        List<Placeholder<?>> placeholders = getLevelPlaceholders(level);
        var player = profile.getPlayer();

        if (mc.getLevelUpMessage().getEnabled()) {
            var lines = mc.getLevelUpMessage().getMessage();
            var text = RewardUtil.fillRewardMessage(player, mc.getDisplayComponents().get("rewards"), lines, placeholders, rewards);
            player.sendMessage(text);
        }

        if (mc.getLevelUpSound().getEnabled()) {
            var sound = mc.getLevelUpSound();
            SoundUtil.playSound(player, sound.getSound(), sound.getVolume(), sound.getPitch());
        }

        RewardExecutor.execute(rewards, player, level, placeholders);
    }

    private void clearTrackingIfNeeded(QuestData questData) {
        if (!questData.hasTrackedQuest()) {
          return;
        }
        var head = questData.getHeadTrackedQuest();
        boolean headInThisPool = head != null && getId().equals(head.poolId());

        if (headInThisPool) {
            Quest trackedQuest = quests.get(head.questId());
            if (trackedQuest != null) {
                trackedQuest.executeUntrackCommands();
            }
        }

        // Drop every queued quest belonging to this pool (its quests just got rerolled/reset).
        questData.removeTrackedQuestsByPool(getId());

        if (headInThisPool) {
            QuestTracker.runHeadTrackCommands(profile, questData);
        }
    }

}
