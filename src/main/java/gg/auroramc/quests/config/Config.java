package gg.auroramc.quests.config;

import gg.auroramc.aurora.api.config.AuroraConfig;
import gg.auroramc.aurora.api.config.decorators.IgnoreField;
import gg.auroramc.aurora.api.config.premade.ItemConfig;
import gg.auroramc.quests.AuroraQuests;
import lombok.Getter;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemFlag;

import java.io.File;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

@Getter
public class Config extends AuroraConfig {
    private Boolean debug = false;
    private Boolean purgeInvalidDataOnLogin = false;
    private String language = "en";
    private Boolean perPlayerLocale = false;
    private Map<String, String> difficulties;
    private Boolean preventCreativeMode = false;
    private LeaderboardConfig leaderboards;
    // Auto chat centering (<center> marker): half chat width in px the text is centered on.
    // 154 = vanilla default (320px wide chat); effective width can differ per server/pack.
    private Integer chatCenterPx = 154;
    // Pixel width assumed for characters missing from the vanilla font table.
    private Integer unknownCharWidth = 8;
    // Per-character (or per-<glyph:NAME> tag) pixel widths for resource-pack glyphs.
    private Map<String, Integer> glyphWidths = Map.of();
    private Map<String, DisplayComponent> displayComponents;
    private LevelUpSound levelUpSound;
    private LevelUpMessage levelUpMessage;
    private LevelUpSound questCompleteSound;
    private LevelUpMessage questCompleteMessage;
    private CommandAliasConfig commandAliases;
    private List<String> sortOrder;
    private UnlockTaskConfig unlockTask = new UnlockTaskConfig();
    private TrackingConfig tracking = new TrackingConfig();
    private FoxWaypointsConfig foxWaypoints = new FoxWaypointsConfig();
    private QuestBookConfig questBook = new QuestBookConfig();
    private ScoreboardConfig scoreboard = new ScoreboardConfig();
    private MenuConfig menus = new MenuConfig();
    private AdvancementGuiConfig advancementGui = new AdvancementGuiConfig();
    private ObjectivesConfig objectives = new ObjectivesConfig();
    private GreyMobsConfig greyMobs = new GreyMobsConfig();

    @IgnoreField
    private Map<String, Integer> sortOderMap;

    // scoreboard.hide-when, parsed by hand on load: a list of {placeholder, equals} maps.
    @IgnoreField
    private List<HideCondition> scoreboardHideWhen = List.of();

    @IgnoreField
    private File sourceFile;

    // Resolved once on load so menus don't re-validate flag names on every item.
    @IgnoreField
    private Set<ItemFlag> menuItemFlags = Set.of();

    @Override
    public void load() {
        super.load();
        Map<String, Integer> difficultyOrder = new HashMap<>();
        for (int i = 0; i < sortOrder.size(); i++) {
            difficultyOrder.put(sortOrder.get(i), i);
        }
        sortOderMap = difficultyOrder;
        menuItemFlags = resolveMenuItemFlags();
        scoreboardHideWhen = resolveHideWhen();
    }

    /**
     * One {@code scoreboard.hide-when} entry: the quest sidebar is hidden while
     * {@code placeholder} (resolved through PlaceholderAPI) equals {@code equalsValue}.
     */
    public record HideCondition(String placeholder, String equalsValue) {
    }

    private List<HideCondition> resolveHideWhen() {
        if (sourceFile == null || !sourceFile.exists()) return List.of();
        List<HideCondition> conditions = new ArrayList<>();
        var raw = YamlConfiguration.loadConfiguration(sourceFile).getMapList("scoreboard.hide-when");
        for (Map<?, ?> entry : raw) {
            Object placeholder = entry.get("placeholder");
            Object expected = entry.get("equals");
            if (placeholder == null || String.valueOf(placeholder).isBlank() || expected == null) {
                AuroraQuests.logger().warning("Invalid scoreboard.hide-when entry " + entry
                        + " (expected: placeholder + equals) - ignored");
                continue;
            }
            conditions.add(new HideCondition(String.valueOf(placeholder), String.valueOf(expected).trim()));
        }
        return List.copyOf(conditions);
    }

    private Set<ItemFlag> resolveMenuItemFlags() {
        if (menus == null || !Boolean.TRUE.equals(menus.getHideVanillaTooltips())) {
            return Set.of();
        }

        var names = menus.getHiddenTooltipFlags();
        if (names == null || names.isEmpty()) {
            return Set.of();
        }

        var flags = EnumSet.noneOf(ItemFlag.class);
        for (var name : names) {
            if (name == null || name.isBlank()) continue;
            try {
                flags.add(ItemFlag.valueOf(name.trim().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                AuroraQuests.logger().warning("Unknown item flag in menus.hidden-tooltip-flags: " + name + " (ignored)");
            }
        }

        return Set.copyOf(flags);
    }

    public Config(AuroraQuests plugin) {
        super(getFile(plugin));
        this.sourceFile = getFile(plugin);
    }

    @Getter
    public static final class LeaderboardConfig {
        private Integer cacheSize = 10;
        private Integer minCompleted = 3;
        private Boolean includeGlobal = false;
    }

    @Getter
    public static final class DisplayComponent {
        private String title;
        private String line;
    }

    @Getter
    public static final class UnlockTaskConfig {
        private Boolean enabled = false;
        private Integer interval = 5;
    }

    @Getter
    public static final class QuestBookConfig {
        // Whether the whole quest book module is active. Enabling it requires a
        // restart; once enabled it can be tuned/disabled live with /quests reload.
        private Boolean enabled = false;
        // Inventory slot the book is locked to (0-8 hotbar, 9-35 main inventory).
        private Integer slot = 17;
        // Commands run on click. Supports Aurora action prefixes
        // ([player], [console], [open-gui], ...), {player} and PlaceholderAPI.
        private List<String> clickCommands = List.of("[player] quests");
        private QuestBookStateConfig initialState = new QuestBookStateConfig();
        private QuestBookStateConfig newQuestState = new QuestBookStateConfig();
    }

    @Getter
    public static final class QuestBookStateConfig {
        private ItemConfig item;
        private QuestBookSound sound = new QuestBookSound();
    }

    @Getter
    public static final class QuestBookSound {
        private String sound = "";
        private Float volume = 1.0f;
        private Float pitch = 1.0f;
    }

    @Getter
    public static final class LevelUpMessage {
        private Boolean enabled;
        private List<String> message;
    }

    @Getter
    public static final class LevelUpSound {
        private Boolean enabled;
        private String sound;
        private Float volume;
        private Float pitch;
    }

    @Getter
    public static final class CommandAliasConfig {
        private List<String> quests = List.of("quests");
    }

    @Getter
    public static final class TrackingConfig {
        private List<String> onTrack = List.of();
        private List<String> onUntrack = List.of();
        private List<String> trackedLore = List.of();
        private List<String> untrackedLore = List.of();
        // When true, unlocking a quest (by command or by its start-requirements) adds it to
        // the tracking queue if the queue is not full. Start-requirements unlocks only count
        // in global pools, and only on the quest's first unlock.
        private boolean autoTrackOnUnlock = false;
        // Maximum number of quests a player can track at once (tracking queue).
        // Only the first is shown (placeholders/scoreboard); when it is completed, the
        // next tracked quest takes its place. Use 0 or less for unlimited.
        private int maxTrackedQuests = 5;
    }

    @Getter
    public static final class ScoreboardConfig {
        // Shown only while a player is tracking a quest. Requires a restart to turn on;
        // once on it can be tuned/disabled live with /quests reload.
        private Boolean enabled = false;
        // How often (in ticks) the sidebar refreshes (progress + external placeholders).
        private Integer refreshInterval = 20;
        private String title = "";
        private List<String> lines = List.of();
        // While a watched BetterHud popup is active for the player, hide the sidebar so
        // the popup (drawn under it) becomes visible, then restore it when the popup ends.
        // Requires BetterHud; silently ignored (sidebar behaves as before) if it is absent.
        private Boolean hideDuringPopups = true;
        // BetterHud popup groups (the popup file's `group:` value) that hide the sidebar
        // while active. Empty disables the feature even when hide-during-popups is true.
        private List<String> hideDuringPopupGroups = List.of("challenge");
        // Put the quest sidebar back when another plugin replaced the player's scoreboard
        // (player.setScoreboard(...)). Checked on every refresh tick, never while a hide-when
        // condition holds nor while a watched popup hides the sidebar. False = 2.2.2 behaviour.
        private Boolean reclaimWhenReplaced = true;
    }

    @Getter
    public static final class FoxWaypointsConfig {
        // Beacon on the current task of the quest at the head of the tracking queue.
        private Boolean enabled = true;
        // FoxWaypoints category used when neither the task nor the quest sets one.
        private String defaultCategory = "quest";
        // Let FoxWaypoints draw its own sidebar as well (AuroraQuests already has one).
        private Boolean sidebar = false;
        // FoxWaypoints sound/particles/title when a beacon is reached.
        private Boolean arrivalEffects = false;
        // Ticks between two checks of the tracked quest and its current task.
        private Integer updateInterval = 10;
    }

    @Getter
    public static final class GreyMobsConfig {
        // A mob is "grey" (too weak to count for tasks using filters.not-grey) when its
        // level is below playerLevel - gap, gap = base-gap + max(0, (level - start-level) / every).
        private Integer baseGap = 5;
        private Integer startLevel = 30;
        private Integer every = 10;
        // Regex whose group 1 is the mob level, read from the mob id (MythicMobs internal name).
        private String levelPattern = "_Niv(\\d+)$";
    }

    @Getter
    public static final class ObjectivesConfig {
        private ReachFoxskillsWeaponLevelConfig reachFoxskillsWeaponLevel = new ReachFoxskillsWeaponLevelConfig();
    }

    @Getter
    public static final class ReachFoxskillsWeaponLevelConfig {
        // Read the player's class weapons once when a REACH_FOXSKILLS_WEAPON_LEVEL step
        // becomes active (and again on login), so a weapon already at the target level
        // completes it without waiting for its next level-up.
        private Boolean checkOnStart = true;
    }

    @Getter
    public static final class AdvancementGuiConfig {
        // Whether quests are mirrored into the vanilla advancement screen (L key).
        // Can be toggled live with /quests reload.
        private Boolean enabled = false;
        // What /quests does while the module is active:
        //   menu    -> keeps opening the classic chest menu (default)
        //   message -> sends the advancement-gui-hint message instead
        private String commandBehavior = "menu";
        // Remove the vanilla tabs (Minecraft, Nether, End, ...) from the screen so only
        // quest tabs remain. Best effort: the screen is resynced whenever the vanilla
        // system re-sends something.
        private Boolean hideVanillaTabs = false;
        // How often (ticks) queued quest updates are flushed to clients. All changes of
        // a window collapse into at most one packet per player.
        private Integer flushIntervalTicks = 10;
        // Default number of steps of the native "x/y" counter on quest tooltips.
        // Clamped to the quest's total objective amount; 1 disables the fraction.
        private Integer progressSteps = 10;
        // Show the vanilla toast (top-right popup) when a quest is completed.
        private Boolean completionToast = true;
        // Pre-select the first quest tab once per session, so the progress screen opens
        // directly on the quests when the player presses L. The screen itself cannot be
        // opened by the server (no such packet exists in the protocol); afterwards the
        // player's own tab navigation is respected.
        private Boolean selectQuestTab = true;
        // Background used by tabs that don't declare one.
        private String defaultBackground = "minecraft:gui/advancements/backgrounds/stone";
        // Declared tabs (categories). Pools without a mapping get an auto tab.
        private Map<String, TabConfig> tabs = Map.of();
    }

    @Getter
    public static final class TabConfig {
        private String name;
        private String description;
        private ItemConfig icon;
        private String background;
        // Tabs are ordered by index (then by id) in the advancement screen.
        private Integer index = 0;
    }

    @Getter
    public static final class MenuConfig {
        // Strip the tooltip sections Minecraft appends on its own (attack damage,
        // attack speed, potion effects, enchantments, ...) from every item shown in
        // the quest menus, so only the configured name/lore is left.
        private Boolean hideVanillaTooltips = true;
        // Which vanilla tooltip sections are hidden. Any org.bukkit.inventory.ItemFlag
        // name; unknown names are logged and skipped.
        private List<String> hiddenTooltipFlags = List.of(
                "HIDE_ATTRIBUTES",
                "HIDE_ADDITIONAL_TOOLTIP",
                "HIDE_ENCHANTS",
                "HIDE_STORED_ENCHANTS",
                "HIDE_UNBREAKABLE",
                "HIDE_DESTROYS",
                "HIDE_PLACED_ON",
                "HIDE_DYE",
                "HIDE_ARMOR_TRIM"
        );
        // How the {tasks} token renders the objective list (all | window | current).
        // Overridable per quest with an "objective-list" section in the quest file.
        private ObjectiveListConfig objectiveList = new ObjectiveListConfig();
        // Appended to a step's display in menus and the advancement screen when the
        // step has a lieu: key ({lieu} = that place). Empty string = place not shown there.
        // The quest scoreboard never uses it: it shows the place on its own {lieu} line.
        private String taskLieuFormat = " &7· {lieu}";
        // Drop a lore/description line that had content in the template but rendered
        // empty once tokens were replaced (e.g. " &8• &f{current_task}" on a completed
        // quest leaving a lone bullet). Deliberate blank/separator lines are untouched.
        private Boolean dropEmptyLoreLines = false;
    }

    /**
     * {@code objective-list} settings for the {@code {tasks}} token. Every field is
     * nullable on purpose: a per-quest override only carries the keys it writes, the
     * rest falls back to the global section, then to the built-in defaults (see
     * {@code ObjectiveListRenderer.resolve}).
     */
    @Getter
    public static final class ObjectiveListConfig {
        // all -> current behaviour (every step) | window -> steps around the current
        // one, rest folded | current -> the current step alone.
        private String mode;
        // Completed steps kept visible above the current one (window mode).
        private Integer before;
        // Upcoming steps kept visible below the current one (window mode).
        private Integer after;
        // Template of one objective line; {task} is the step's rendered display.
        private String lineFormat;
        // Summary lines; {count} is the number of folded steps. An explicit empty
        // string suppresses the summary line entirely.
        private String collapsedBefore;
        private String collapsedAfter;
    }

    public static File getFile(AuroraQuests plugin) {
        return new File(plugin.getDataFolder(), "config.yml");
    }

    public static void saveDefault(AuroraQuests plugin) {
        if (!getFile(plugin).exists()) {
            plugin.saveResource("config.yml", false);
        }
    }

    @Override
    protected List<Consumer<YamlConfiguration>> getMigrationSteps() {
        return List.of(
                (yaml) -> {
                    yaml.set("purge-invalid-data-on-login", false);
                    yaml.setComments("purge-invalid-data-on-login", List.of("Only enable this if you are heavily modifying your quest pools/quests data in production (WHICH YOU SHOULDN'T)"));

                    yaml.set("unlock-task.enabled", false);
                    yaml.set("unlock-task.interval", 5);
                    yaml.setComments("unlock-task", List.of("Timer to try to unlock global quests and quest pools if for some reason the event driven method doesn't work"));
                    yaml.setComments("unlock-task.interval", List.of("Interval in seconds"));

                    for (var key : List.of("weeks", "days", "hours", "minutes", "seconds")) {
                        yaml.set("timer-format.short-format.plural." + key, "{value}" + key.charAt(0));
                        yaml.set("timer-format.short-format.singular." + key, "{value}" + key.charAt(0));
                        yaml.set("timer-format.long-format.plural." + key, "{value} " + key);
                        yaml.set("timer-format.long-format.singular." + key, "{value} " + key.substring(0, key.length() - 1));
                    }

                    yaml.set("config-version", 1);
                },
                (yaml) -> {
                    yaml.set("level-up-sound.sound", "entity.player.levelup");
                    yaml.set("quest-complete-sound.sound", "entity.player.levelup");

                    yaml.set("config-version", 2);
                },
                (yaml) -> {
                    yaml.set("timer-format", null);
                    yaml.set("config-version", 3);
                },
                (yaml) -> {
                    yaml.set("per-player-locale", false);
                    yaml.set("config-version", 4);
                },
                (yaml) -> {
                    yaml.set("tracking.on-track", List.of());
                    yaml.set("tracking.on-untrack", List.of());
                    yaml.set("tracking.tracked-lore", List.of("&e&l► TRACKED"));
                    yaml.setComments("tracking", List.of(
                            "Global tracking configuration",
                            "on-track: commands to execute when a player tracks a quest (supports {player}, {quest}, {quest_id}, {pool_id} placeholders)",
                            "on-untrack: commands to execute when a player untracks a quest",
                            "tracked-lore: extra lore lines appended to the quest menu item when it is being tracked"
                    ));
                    yaml.set("quest-book.enabled", false);
                    yaml.setComments("quest-book", List.of(
                            "Places a clickable \"quest book\" item in a fixed inventory slot of every",
                            "player. Clicking it runs the configured command(s) (e.g. opens the quest menu).",
                            "The item is protected: it cannot be dropped, moved or lost on death.",
                            "NOTE: enabling this requires a restart. Once enabled you can tune it",
                            "      (or temporarily disable it) live with /quests reload."));
                    yaml.set("quest-book.slot", 17);
                    yaml.setComments("quest-book.slot", List.of("0-8 = hotbar, 9-35 = main inventory"));
                    yaml.set("quest-book.click-commands", List.of("[player] quests"));
                    yaml.setComments("quest-book.click-commands", List.of(
                            "Command(s) run when the player clicks the book.",
                            "Supports Aurora action prefixes ([player], [console], [open-gui], ...),",
                            "{player} and PlaceholderAPI."));

                    yaml.set("quest-book.initial-state.item.material", "WRITTEN_BOOK");
                    yaml.set("quest-book.initial-state.item.custom-model-data", 0);
                    yaml.set("quest-book.initial-state.item.name", "&6&lQuest Book");
                    yaml.set("quest-book.initial-state.item.lore", List.of("", "&7Click to open your quests", ""));
                    yaml.set("quest-book.initial-state.sound.sound", "item.book.page_turn");
                    yaml.set("quest-book.initial-state.sound.volume", 1.0);
                    yaml.set("quest-book.initial-state.sound.pitch", 1.0);

                    yaml.set("quest-book.new-quest-state.item.material", "WRITTEN_BOOK");
                    yaml.set("quest-book.new-quest-state.item.custom-model-data", 1);
                    yaml.set("quest-book.new-quest-state.item.name", "&a&lQuest Book &e⭐");
                    yaml.set("quest-book.new-quest-state.item.lore", List.of("", "&aA new quest is available!", "&7Click to open your quests", ""));
                    yaml.set("quest-book.new-quest-state.sound.sound", "item.book.page_turn");
                    yaml.set("quest-book.new-quest-state.sound.volume", 1.0);
                    yaml.set("quest-book.new-quest-state.sound.pitch", 1.2);

                    yaml.set("config-version", 5);
                },
                (yaml) -> {
                    yaml.set("scoreboard.enabled", false);
                    yaml.setComments("scoreboard", List.of(
                            "Quest sidebar shown ONLY while a player is tracking a quest (/quests track).",
                            "Supports legacy (&), MiniMessage (<#hex>, <yellow>) and PlaceholderAPI.",
                            "Max 15 lines (Minecraft limit). Available tokens:",
                            "  {chapter} {quest_name} {step} {step_total} {display}",
                            "  {reward}      -> a line with it repeats once per reward of the current step",
                            "                   (dropped entirely when the step has no reward)",
                            "  {reward_header} -> a line with it is shown (token removed) only if the current step",
                            "                   has at least one reward; use it on the \"Rewards:\" title line",
                            "  {description} -> a line with it repeats once per description line of the current step",
                            "NOTE: enabling requires a restart; afterwards /quests reload applies changes live."));
                    yaml.set("scoreboard.refresh-interval", 20);
                    yaml.setComments("scoreboard.refresh-interval", List.of("In ticks (20 = 1s)"));
                    yaml.set("scoreboard.title", "&6&lQUEST");
                    yaml.set("scoreboard.lines", List.of(
                            "",
                            "<#F7B700>{chapter} &7(&f{step}&7/&f{step_total}&7)",
                            "<#dedede>{quest_name}",
                            "",
                            " &8• &fObjective: <yellow>{display}",
                            " &8• &fRewards:{reward_header}",
                            "    &7- &f{reward}",
                            "",
                            "<#F7B700>Description",
                            "{description}",
                            ""
                    ));
                    yaml.set("config-version", 6);
                },
                (yaml) -> {
                    yaml.set("tracking.auto-track-on-unlock", false);
                    yaml.setComments("tracking.auto-track-on-unlock", List.of(
                            "When true: unlocking a quest via /quests unlock auto-tracks it (so the",
                            "scoreboard appears) ONLY if the player has no other quest in progress."));
                    yaml.set("config-version", 7);
                },
                (yaml) -> {
                    yaml.set("tracking.max-tracked-quests", 5);
                    yaml.setComments("tracking.max-tracked-quests", List.of(
                            "Maximum number of quests a player can track at once (tracking queue).",
                            "Only the first tracked quest is shown (placeholders/scoreboard); when it is",
                            "completed, the next tracked quest takes its place. Use 0 or less for unlimited."));
                    yaml.set("config-version", 8);
                },
                (yaml) -> {
                    yaml.set("tracking.untracked-lore", List.of());
                    yaml.setComments("tracking.untracked-lore", List.of(
                            "Extra lore lines appended to an active quest's menu item when it is NOT being tracked",
                            "(counterpart of tracked-lore). Only shown on unlocked, non-completed, untracked quests."));
                    yaml.set("config-version", 9);
                },
                (yaml) -> {
                    yaml.set("chat-center-px", 154);
                    yaml.setComments("chat-center-px", List.of(
                            "Auto chat centering: prefix a chat line with <center> to center it at render time,",
                            "after placeholders are resolved (so variable-width values stay centered). Works in",
                            "quest-complete-message, level-up-message, display-components titles/lines and",
                            "messages_xx.yml entries. The marker is removed from the rendered text.",
                            "Half chat width in pixels the text is centered on. 154 = vanilla default (320px chat).",
                            "Tune it if your effective chat width differs (client chat settings / resource pack)."));
                    yaml.set("unknown-char-width", 8);
                    yaml.setComments("unknown-char-width", List.of(
                            "Pixel width assumed for characters outside Minecraft's default font table",
                            "(resource-pack glyphs, CJK, ...). Accented Latin letters are measured from",
                            "their base letter automatically."));
                    if (!yaml.isConfigurationSection("glyph-widths")) {
                        yaml.createSection("glyph-widths");
                    }
                    yaml.setComments("glyph-widths", List.of(
                            "Optional pixel widths for custom glyphs, e.g.:",
                            "glyph-widths:",
                            "  'ꕾ': 14   # raw resource-pack glyph character",
                            "  lys: 12   # width applied to <glyph:lys> tags",
                            "Single-character keys override any character; longer keys match <glyph:NAME> tags."));
                    yaml.set("config-version", 10);
                },
                (yaml) -> {
                    yaml.set("scoreboard.hide-during-popups", true);
                    yaml.setComments("scoreboard.hide-during-popups", List.of(
                            "Hide the quest sidebar while a watched BetterHud popup is showing, then",
                            "restore it automatically when the popup ends. Fixes the popup being drawn",
                            "underneath the sidebar (z-order). Requires BetterHud: if it is not installed",
                            "the sidebar behaves exactly as before. Set to false to keep the old behaviour."));
                    yaml.set("scoreboard.hide-during-popup-groups", List.of("challenge"));
                    yaml.setComments("scoreboard.hide-during-popup-groups", List.of(
                            "BetterHud popup groups (the popup file's `group:` value) that hide the",
                            "sidebar while active. Add more group names to watch additional popups;",
                            "leave empty to disable hiding even when hide-during-popups is true."));
                    yaml.set("config-version", 11);
                },
                (yaml) -> {
                    yaml.set("menus.hide-vanilla-tooltips", true);
                    yaml.setComments("menus", List.of(
                            "Shared appearance options for every quest menu."));
                    yaml.setComments("menus.hide-vanilla-tooltips", List.of(
                            "Hide the tooltip sections Minecraft appends on its own to menu items",
                            "(\"6 Attack Damage\", \"1.6 Attack Speed\", potion effects, enchantments, ...)",
                            "so only the name and lore you configured are shown. Set to false to keep",
                            "the vanilla description. Items keep their glint: only the text is hidden."));
                    yaml.set("menus.hidden-tooltip-flags", List.of(
                            "HIDE_ATTRIBUTES",
                            "HIDE_ADDITIONAL_TOOLTIP",
                            "HIDE_ENCHANTS",
                            "HIDE_STORED_ENCHANTS",
                            "HIDE_UNBREAKABLE",
                            "HIDE_DESTROYS",
                            "HIDE_PLACED_ON",
                            "HIDE_DYE",
                            "HIDE_ARMOR_TRIM"
                    ));
                    yaml.setComments("menus.hidden-tooltip-flags", List.of(
                            "Which sections are hidden when hide-vanilla-tooltips is on. Remove an",
                            "entry to let that section show again (e.g. drop HIDE_ENCHANTS to keep",
                            "enchantment lines). Any Bukkit ItemFlag name is accepted."));
                    yaml.set("config-version", 12);
                },
                (yaml) -> {
                    yaml.set("advancement-gui.enabled", false);
                    yaml.setComments("advancement-gui", List.of(
                            "===========================================================================",
                            "Advancement GUI",
                            "---------------------------------------------------------------------------",
                            "Mirrors quests into the VANILLA advancement screen (L key): every quest",
                            "joins a configurable tab (category), can be connected to other quests with",
                            "\"advancement.parent\" (trees) and shows live progress in its tooltip.",
                            "Per-player: rolled daily/weekly quests only show the player's own roll.",
                            "Everything below can be changed live with /quests reload.",
                            "==========================================================================="));
                    yaml.set("advancement-gui.command-behavior", "menu");
                    yaml.setComments("advancement-gui.command-behavior", List.of(
                            "What /quests does while the module is active:",
                            "  menu    -> keeps opening the classic chest menu",
                            "  message -> sends the advancement-gui-hint message (\"press L\") instead"));
                    yaml.set("advancement-gui.hide-vanilla-tabs", false);
                    yaml.setComments("advancement-gui.hide-vanilla-tabs", List.of(
                            "Remove the vanilla tabs (Minecraft, Nether, ...) from the screen so only",
                            "quest tabs remain. Best effort: the screen is resynced whenever the",
                            "vanilla system re-sends something."));
                    yaml.set("advancement-gui.flush-interval-ticks", 10);
                    yaml.setComments("advancement-gui.flush-interval-ticks", List.of(
                            "How often (ticks) queued quest updates are flushed to clients. All the",
                            "changes of a window collapse into at most one packet per player."));
                    yaml.set("advancement-gui.progress-steps", 10);
                    yaml.setComments("advancement-gui.progress-steps", List.of(
                            "Default number of steps of the native \"x/y\" counter shown on quest",
                            "tooltips. Clamped to the quest's total objective amount; 1 disables it.",
                            "Can be overridden per quest with advancement.progress-steps."));
                    yaml.set("advancement-gui.completion-toast", true);
                    yaml.setComments("advancement-gui.completion-toast", List.of(
                            "Show the vanilla toast (top-right popup) when a quest is completed."));
                    yaml.set("advancement-gui.select-quest-tab", true);
                    yaml.setComments("advancement-gui.select-quest-tab", List.of(
                            "Pre-select the first quest tab once per session, so the progress screen",
                            "opens directly on the quests when the player presses L. (The screen itself",
                            "cannot be opened by the server: no such packet exists in the protocol.)",
                            "The player's own tab navigation is respected afterwards."));
                    yaml.set("advancement-gui.default-background", "minecraft:gui/advancements/backgrounds/stone");
                    yaml.setComments("advancement-gui.default-background", List.of(
                            "Background texture for tabs that don't declare one. Any texture id works,",
                            "e.g. minecraft:block/deepslate_bricks or minecraft:gui/advancements/backgrounds/end."));
                    if (!yaml.isConfigurationSection("advancement-gui.tabs")) {
                        yaml.createSection("advancement-gui.tabs");
                    }
                    yaml.setComments("advancement-gui.tabs", List.of(
                            "Declared tabs (categories). Assign a quest to one with \"advancement.tab\".",
                            "Pools without any mapping automatically get their own tab. Example:",
                            "tabs:",
                            "  exploration:",
                            "    name: \"&aExploration\"",
                            "    description: \"&7Roam the world\"",
                            "    icon: { material: compass }",
                            "    background: \"minecraft:gui/advancements/backgrounds/adventure\"",
                            "    index: 1"));
                    yaml.set("config-version", 13);
                },
                (yaml) -> {
                    yaml.set("menus.objective-list.mode", "all");
                    yaml.setComments("menus.objective-list", List.of(
                            "How the {tasks} token renders a quest's objective list (menu lore and",
                            "advancement descriptions). {tasks} produces one line per visible step;",
                            "with mode \"window\" only the steps around the current one are shown and",
                            "the rest folds into one summary line per side, so long quests stop",
                            "overflowing the tooltip. Overridable per quest with an \"objective-list\"",
                            "section at the root of the quest file (absent keys fall back to these)."));
                    yaml.setComments("menus.objective-list.mode", List.of(
                            "all     -> current behaviour, every step on its own line",
                            "window  -> the steps around the current one, the rest folded",
                            "current -> the current step alone"));
                    yaml.set("menus.objective-list.before", 1);
                    yaml.setComments("menus.objective-list.before", List.of(
                            "Completed steps kept visible above the current one (window mode)."));
                    yaml.set("menus.objective-list.after", 2);
                    yaml.setComments("menus.objective-list.after", List.of(
                            "Upcoming steps kept visible below the current one (window mode).",
                            "Ignored for non-linear quests: their non-completed steps always show."));
                    yaml.set("menus.objective-list.line-format", "{task}");
                    yaml.setComments("menus.objective-list.line-format", List.of(
                            "Template of one objective line; {task} is the step's display, already",
                            "struck through / replaced by locked-objective-lore depending on state.",
                            "e.g. \" &8• &f{task}\" to add a bullet."));
                    yaml.set("menus.objective-list.collapsed-before", " &8• &7… {count} steps completed");
                    yaml.set("menus.objective-list.collapsed-after", " &8• &7… {count} steps to come");
                    yaml.setComments("menus.objective-list.collapsed-before", List.of(
                            "Summary lines; {count} is the number of folded steps. An empty string",
                            "suppresses the summary line. Steps only fold when it saves >= 2 lines."));
                    yaml.set("menus.drop-empty-lore-lines", false);
                    yaml.setComments("menus.drop-empty-lore-lines", List.of(
                            "Drop a lore/description line that had content in the template but rendered",
                            "empty once tokens were replaced and colour codes stripped (e.g.",
                            "\" &8• &f{current_task}\" on a completed quest leaving a lone bullet).",
                            "Deliberately blank lines and code-only separators are never touched."));
                    yaml.set("config-version", 14);
                },
                (yaml) -> {
                    // Comment only: the version 7 text described a behaviour the code never had.
                    yaml.setComments("tracking.auto-track-on-unlock", List.of(
                            "When true: unlocking a quest (by command or by its start-requirements) adds it",
                            "to the tracking queue if the queue is not full. Start-requirements unlocks only",
                            "count in global pools and on the quest's first unlock, so a quest the player",
                            "untracked is never tracked again on the next login."));
                    yaml.set("config-version", 15);
                },
                (yaml) -> {
                    yaml.set("objectives.reach-foxskills-weapon-level.check-on-start", true);
                    yaml.setComments("objectives", List.of("Settings of specific objective (task) types."));
                    yaml.setComments("objectives.reach-foxskills-weapon-level.check-on-start", List.of(
                            "When true: when a REACH_FOXSKILLS_WEAPON_LEVEL step becomes active (quest start,",
                            "previous linear step completed, /quests unlock or complete) and on login, the",
                            "player's class weapons (hands + inventory) are read once. The highest level found",
                            "becomes the progress, and completes the step if it already reaches the amount.",
                            "When false: the step only progresses on the next weapon level-up."));
                    yaml.set("config-version", 16);
                },
                (yaml) -> {
                    if (!yaml.contains("scoreboard.hide-when")) {
                        yaml.set("scoreboard.hide-when", List.of(
                                Map.of("placeholder", "%foxdungeons_in_dungeon%", "equals", "true")));
                    }
                    yaml.setComments("scoreboard.hide-when", List.of(
                            "Hide the quest sidebar while one of these conditions is true, then show it",
                            "again automatically. Requires PlaceholderAPI (ignored otherwise).",
                            "placeholder is resolved for the player and compared to equals (trimmed,",
                            "case-insensitive). While hidden, nothing is sent on the sidebar slot, so",
                            "another plugin's sidebar (e.g. the FoxDungeons dungeon sidebar) stays visible."));
                    yaml.set("config-version", 17);
                },
                (yaml) -> {
                    if (!yaml.contains("scoreboard.reclaim-when-replaced")) {
                        yaml.set("scoreboard.reclaim-when-replaced", true);
                    }
                    yaml.setComments("scoreboard.reclaim-when-replaced", List.of(
                            "Remet le tableau de quête si un autre plugin l'a remplacé sur le joueur.",
                            "Vérifié à chaque tick. Jamais pendant hide-when ni pendant un popup surveillé."));
                    yaml.set("config-version", 18);
                },
                (yaml) -> {
                    if (!yaml.contains("menus.task-lieu-format")) {
                        yaml.set("menus.task-lieu-format", " &7· {lieu}");
                    }
                    yaml.setComments("menus.task-lieu-format", List.of(
                            "Added after a step's display in menus and the advancement screen when the",
                            "step has a lieu: key. {lieu} = the place. Empty string = place not shown there.",
                            "The quest scoreboard ignores it: put {lieu} on its own scoreboard line instead",
                            "(that line is dropped while the current step has no lieu)."));
                    yaml.set("config-version", 19);
                }
        );
    }
}
