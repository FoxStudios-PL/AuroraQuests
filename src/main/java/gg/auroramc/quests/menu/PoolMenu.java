package gg.auroramc.quests.menu;

import gg.auroramc.aurora.api.AuroraAPI;
import gg.auroramc.aurora.api.config.premade.ItemConfig;
import gg.auroramc.aurora.api.menu.AuroraMenu;
import gg.auroramc.aurora.api.menu.ItemBuilder;
import gg.auroramc.aurora.api.message.Placeholder;
import gg.auroramc.quests.AuroraQuests;
import gg.auroramc.quests.api.data.QuestData;
import gg.auroramc.quests.api.event.objective.PlayerTakeItemEvent;
import gg.auroramc.quests.api.objective.ObjectiveType;
import gg.auroramc.quests.api.profile.Profile;
import gg.auroramc.quests.api.quest.Quest;
import gg.auroramc.quests.api.quest.QuestTracker;
import gg.auroramc.quests.api.questpool.QuestPool;
import gg.auroramc.quests.config.Config;
import gg.auroramc.quests.config.MessageConfig;
import gg.auroramc.quests.util.ChatUtil;
import gg.auroramc.quests.util.LoreLines;
import gg.auroramc.quests.util.RomanNumber;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

public class PoolMenu {
    private final Profile profile;
    private final QuestPool pool;
    private int page = 0;
    private boolean isCompletedQuests = false;
    private final Runnable backAction;

    public PoolMenu(Profile profile, QuestPool pool, @Nullable Runnable backAction) {
        this.profile = profile;
        this.pool = pool;
        this.backAction = backAction;
    }

    public PoolMenu(Profile profile, QuestPool pool) {
        this(profile, pool, null);
    }

    public void open() {
        createMenu().open();
    }

    private AuroraMenu createMenu() {
        var localization = AuroraQuests.getInstance().getLocalizationProvider();

        var config = pool.getPool().getDefinition();
        var mc = config.getMenu();
        var cmf = AuroraQuests.getInstance().getConfigManager().getCommonMenuConfig();
        var player = profile.getPlayer();


        var menu = new AuroraMenu(player, Placeholder.execute(mc.getTitle(), Placeholder.of("{name}", config.getName())), mc.getRows() * 9, false, localization, Placeholder.of("{name}", config.getName()));

        if (config.getMenu().getFiller().getEnabled()) {
            menu.addFiller(MenuItems.of(mc.getFiller().getItem()).localization(localization).toItemStack(player));
        } else {
            menu.addFiller(ItemBuilder.filler(Material.AIR));
        }

        // Custom items
        var totalCompletedPlaceholder = Placeholder.of("{total_completed}", AuroraAPI.formatNumber(pool.getCompletedQuestCount()));
        var levelPlaceholder = Placeholder.of("{level}", AuroraAPI.formatNumber(pool.getLevel()));
        var levelRawPlaceholder = Placeholder.of("{level_raw}", pool.getLevel());
        var levelRomanPlaceholder = Placeholder.of("{level_roman}", RomanNumber.toRoman(pool.getLevel()));

        var lbm = AuroraAPI.getLeaderboards();
        var boardName = "quests_" + pool.getId();

        var user = AuroraAPI.getUser(player.getUniqueId());
        List<Placeholder<?>> lbPlaceholders = new ArrayList<>();
        var lb = user.getLeaderboardEntries().get(boardName);

        if (lb != null && lb.getPosition() != 0) {
            lbPlaceholders.add(Placeholder.of("{lb_position}", AuroraAPI.formatNumber(lb.getPosition())));
            lbPlaceholders.add(Placeholder.of("{lb_position_percent}", AuroraAPI.formatNumber(
                    Math.min(((double) lb.getPosition() / Math.max(1, AuroraAPI.getLeaderboards().getBoardSize(boardName))) * 100, 100)
            )));
            lbPlaceholders.add(Placeholder.of("{lb_size}",
                    AuroraAPI.formatNumber(
                            Math.max(Math.max(lb.getPosition(), Bukkit.getOnlinePlayers().size()), AuroraAPI.getLeaderboards().getBoardSize(boardName)))));
        } else {
            lbPlaceholders.add(Placeholder.of("{lb_position}", lbm.getEmptyPlaceholder()));
            lbPlaceholders.add(Placeholder.of("{lb_position_percent}", lbm.getEmptyPlaceholder()));
            lbPlaceholders.add(Placeholder.of("{lb_size}",
                    AuroraAPI.formatNumber(Math.max(Bukkit.getOnlinePlayers().size(), AuroraAPI.getLeaderboards().getBoardSize(boardName)))));
        }

        for (var customItem : config.getMenu().getCustomItems().values()) {
            menu.addItem(MenuItems.of(customItem)
                    .localization(localization)
                    .placeholder(totalCompletedPlaceholder)
                    .placeholder(Placeholder.of("{name}", config.getName()))
                    .placeholder(levelPlaceholder)
                    .placeholder(levelRawPlaceholder)
                    .placeholder(levelRomanPlaceholder)
                    .placeholder(lbPlaceholders)
                    .build(player));
        }

        // Close and back buttons
        if (mc.getHasCloseButton()) {
            var closeConfig = cmf.getItems().get("close").merge(mc.getItems().get("close"));

            menu.addItem(MenuItems.close(closeConfig).localization(localization).build(player), (e) -> {
                player.closeInventory();
            });
        }

        if (mc.getHasBackButton()) {
            var backConfig = cmf.getItems().get("back").merge(mc.getItems().get("back"));

            menu.addItem(MenuItems.back(backConfig).localization(localization).build(player), (e) -> {
                if (backAction != null) {
                    backAction.run();
                } else {
                    new MainMenu(profile).open();
                }
            });
        }

        // Display quests
        var quests = getPage(page, mc.getDisplayArea().size());
        QuestData questData = AuroraAPI.getUser(player.getUniqueId()).getData(QuestData.class);
        Config.TrackingConfig trackingConfig = AuroraQuests.getInstance().getConfigManager().getConfig().getTracking();

        // Slots to fill: the paged display-area, then (timed-random pool with bonus-display-area)
        // the bonus quests in their own slots, the same on every page. An empty bonus slot is
        // left alone so the filler (or a custom item) shows there for a player without bonus.
        var slots = new ArrayList<Integer>(mc.getDisplayArea());
        var shownQuests = new ArrayList<Quest>(slots.size());
        for (int i = 0; i < slots.size(); i++) {
            shownQuests.add(i < quests.size() ? quests.get(i) : null);
        }
        if (usesBonusArea()) {
            var bonusQuests = getBonusQuests();
            var bonusSlots = mc.getBonusDisplayArea();
            for (int i = 0; i < bonusQuests.size(); i++) {
                slots.add(bonusSlots.get(i));
                shownQuests.add(bonusQuests.get(i));
            }
        }

        for (int i = 0; i < slots.size(); i++) {
            var slot = slots.get(i);
            var quest = shownQuests.get(i);
            if (quest == null) {
                menu.addItem(MenuItems.item(new ItemStack(Material.AIR)).slot(slot).build(player));
                continue;
            }

            var extraLore = new ArrayList<String>();

            if (quest.isCompleted()) {
                if (quest.getDefinition().getCompletedLore() != null) {
                    extraLore.addAll(quest.getDefinition().getCompletedLore());
                }
            } else if (!quest.isUnlocked()) {
                if (quest.getDefinition().getLockedLore() != null) {
                    extraLore.addAll(quest.getDefinition().getLockedLore());
                }
            } else {
                if (quest.getDefinition().getUncompletedLore() != null) {
                    extraLore.addAll(quest.getDefinition().getUncompletedLore());
                }
            }
            boolean isTracked = questData.isTracking(pool.getId(), quest.getId());

            if (isTracked) {
                if (trackingConfig.getTrackedLore() != null) {
                    extraLore.addAll(trackingConfig.getTrackedLore());
                }
            } else if (quest.isUnlocked() && !quest.isCompleted()) {
                // Counterpart of tracked-lore: shown on an active quest the player is not tracking.
                if (trackingConfig.getUntrackedLore() != null) {
                    extraLore.addAll(trackingConfig.getUntrackedLore());
                }
            }
            var qPlaceholders = quest.getPlaceholders();
            var menuItem = iconOf(quest);

            // Multi-line tokens ({tasks}) come back joined with \n and are split into
            // real lore lines here; LoreLines also drops lines that rendered empty when
            // menus.drop-empty-lore-lines asks for it.
            boolean dropEmpty = Boolean.TRUE.equals(
                    AuroraQuests.getInstance().getConfigManager().getConfig().getMenus().getDropEmptyLoreLines());

            var builder = MenuItems.of(menuItem).slot(slot)
                    .setName(Placeholder.execute(menuItem.getName(), Placeholder.of("{name}", quest.getDefinition().getName())))
                    .setLore(menuItem.getLore().stream()
                            .flatMap(l -> LoreLines.expand(l, Placeholder.execute(l, qPlaceholders), dropEmpty).stream())
                            .toList())
                    .localization(localization)
                    .placeholder(qPlaceholders)
                    .extraLore(extraLore.stream()
                            .flatMap(l -> LoreLines.expand(l, Placeholder.execute(l, qPlaceholders), dropEmpty).stream())
                            .toList());

            if (quest.isUnlocked() && !quest.isCompleted()) {
                menu.addItem(builder.build(player), (e) -> {
                    boolean hasTakeItem = quest.getDefinition().getTasks().values().stream()
                            .anyMatch(t -> t.getTask().equals(ObjectiveType.TAKE_ITEM));
                    if (hasTakeItem) {
                        Bukkit.getPluginManager().callEvent(new PlayerTakeItemEvent(player, quest));
                    }
                    toggleTracking(player, quest, questData);
                    createMenu().open(player);
                });
            } else {
                menu.addItem(builder.build(player));
            }
        }

        // Pagination
        if (getQuests().size() > mc.getDisplayArea().size()) {
            var pageCount = getTotalPageCount(mc.getDisplayArea().size());
            List<Placeholder<?>> placeholders = List.of(Placeholder.of("{current}", page + 1), Placeholder.of("{max}", pageCount + 1));

            menu.addItem(MenuItems.of(cmf.getItems().get("previous-page").merge(mc.getItems().get("previous-page")))
                    .localization(localization)
                    .placeholder(placeholders).build(player), (e) -> {
                if (page > 0) {
                    page--;
                    createMenu().open();
                }
            });

            menu.addItem(MenuItems.of(cmf.getItems().get("current-page").merge(mc.getItems().get("current-page")))
                    .localization(localization)
                    .placeholder(placeholders).build(player));

            menu.addItem(MenuItems.of(cmf.getItems().get("next-page").merge(mc.getItems().get("next-page")))
                    .localization(localization)
                    .placeholder(placeholders).build(player), (e) -> {
                if (page < pageCount) {
                    page++;
                    createMenu().open();
                }
            });
        }

        // Switch between completed/locked quests
        if (pool.isGlobal()) {
            if (isCompletedQuests) {
                var item = MenuItems.of(cmf.getItems().get("switch-to-active").merge(mc.getItems().get("switch-to-active")))
                        .localization(localization)
                        .placeholder(Placeholder.of("{name}", config.getName())).build(player);

                menu.addItem(item, (e) -> {
                    isCompletedQuests = false;
                    page = 0;
                    createMenu().open();
                });
            } else {
                var item = MenuItems.of(cmf.getItems().get("switch-to-completed").merge(mc.getItems().get("switch-to-completed")))
                        .localization(localization)
                        .placeholder(Placeholder.of("{name}", config.getName()))
                        .placeholder(totalCompletedPlaceholder)
                        .build(player);

                menu.addItem(item, (e) -> {
                    isCompletedQuests = true;
                    page = 0;
                    createMenu().open();
                });
            }

        }

        // Leveling button
        if (pool.hasLeveling()) {
            var item = MenuItems.of(cmf.getItems().get("switch-to-levels").merge(mc.getItems().get("switch-to-levels")))
                    .localization(localization)
                    .placeholder(Placeholder.of("{name}", config.getName()))
                    .placeholder(totalCompletedPlaceholder)
                    .placeholder(levelPlaceholder)
                    .placeholder(levelRawPlaceholder)
                    .placeholder(levelRomanPlaceholder)
                    .placeholder(lbPlaceholders)
                    .build(player);

            menu.addItem(item, (e) -> {
                if (backAction != null) {
                    new LevelMenu(profile, pool, () -> new PoolMenu(profile, pool, backAction).open()).open();
                } else {
                    new LevelMenu(profile, pool, null).open();
                }
            });
        }


        return menu;
    }

    /**
     * Icon to display for a quest: the {@code completed-item} / {@code in-progress-item}
     * override when the quest defines one for its current status, the base {@code menu-item}
     * otherwise. A locked quest always keeps the base icon.
     * <p>
     * Both pool kinds render their quests through this method, so global and timed-random
     * pools behave identically.
     */
    private static ItemConfig iconOf(Quest quest) {
        var definition = quest.getDefinition();

        if (quest.isCompleted()) {
            if (definition.getCompletedMenuItem() != null) return definition.getCompletedMenuItem();
        } else if (quest.isUnlocked()) {
            if (definition.getInProgressMenuItem() != null) return definition.getInProgressMenuItem();
        } else if (definition.getLockedMenuItem() != null) {
            return definition.getLockedMenuItem();
        }

        return definition.getMenuItem();
    }

    private void toggleTracking(Player player, Quest quest, QuestData questData) {
        MessageConfig msgConfig = AuroraQuests.getInstance().getConfigManager().getMessageConfig(player);
        int max = AuroraQuests.getInstance().getConfigManager().getConfig().getTracking().getMaxTrackedQuests();
        var result = QuestTracker.toggle(profile, pool, quest, questData, max);

        switch (result) {
            case UNTRACKED -> ChatUtil.sendMessage(player, msgConfig.getQuestUntracked(),
                    Placeholder.of("{quest}", quest.getDefinition().getName()));
            case QUEUE_FULL -> ChatUtil.sendMessage(player, msgConfig.getQuestTrackQueueFull(),
                    Placeholder.of("{quest}", quest.getDefinition().getName()),
                    Placeholder.of("{max}", String.valueOf(max)));
            default -> ChatUtil.sendMessage(player, msgConfig.getQuestTracked(),
                    Placeholder.of("{quest}", quest.getDefinition().getName()));
        }

        if (AuroraQuests.getInstance().getScoreboardManager() != null) {
            AuroraQuests.getInstance().getScoreboardManager().refresh(player);
        }
    }

    private Collection<Quest> getQuests() {
        var gc = AuroraQuests.getInstance().getConfigManager().getConfig();
        Collection<Quest> quests;
        if (pool.isGlobal()) {
            if (isCompletedQuests) {
                quests = pool.getQuests().stream()
                        .filter(Quest::isCompleted)
                        .sorted(Comparator.comparing(Quest::getId)).toList();
            } else {
                quests = pool.getQuests().stream()
                        .filter(q -> !q.isCompleted())
                        .filter(q -> q.isUnlocked() || q.getDefinition().getRequirements().isAlwaysShowInMenu())
                        .sorted(Comparator.comparing(Quest::getId)).toList();
            }
        } else {
            // Bonus quests shown in bonus-display-area are left out of the paged list; any that
            // do not fit there (more bonus quests than bonus slots) stay in the list.
            var apart = usesBonusArea() ? getBonusQuests() : List.<Quest>of();
            quests = pool.getActiveQuests().stream()
                    .filter(q -> !apart.contains(q))
                    .sorted(Comparator.comparing(a -> gc.getSortOderMap().get(a.getDefinition().getDifficulty()))).toList();
        }
        return quests;
    }

    /** Timed-random pool whose menu has a bonus-display-area: bonus quests get their own slots. */
    private boolean usesBonusArea() {
        if (pool.isGlobal()) return false;
        var bonusSlots = pool.getDefinition().getMenu().getBonusDisplayArea();
        return bonusSlots != null && !bonusSlots.isEmpty();
    }

    /**
     * Bonus quests of the current roll shown in bonus-display-area, in roll order, at most one
     * per bonus slot (only meaningful when {@link #usesBonusArea()}).
     */
    private List<Quest> getBonusQuests() {
        var bonusSlots = pool.getDefinition().getMenu().getBonusDisplayArea();
        return pool.getActiveQuests().stream().filter(pool::isBonusQuest).limit(bonusSlots.size()).toList();
    }

    private List<Quest> getPage(int page, int pageSize) {
        Collection<Quest> quests = getQuests();
        return quests.stream().skip((long) page * pageSize).limit(pageSize).toList();
    }

    private int getTotalPageCount(int pageSize) {
        var quests = getQuests();
        return (int) Math.ceil((double) quests.size() / pageSize) - 1;
    }
}
