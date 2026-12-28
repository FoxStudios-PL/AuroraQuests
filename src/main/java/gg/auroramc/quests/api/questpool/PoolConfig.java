package gg.auroramc.quests.api.questpool;

import gg.auroramc.aurora.api.config.AuroraConfig;
import gg.auroramc.aurora.api.config.decorators.IgnoreField;
import gg.auroramc.aurora.api.config.premade.ConcreteMatcherConfig;
import gg.auroramc.aurora.api.config.premade.IntervalMatcherConfig;
import gg.auroramc.aurora.api.config.premade.ItemConfig;
import gg.auroramc.quests.config.MainMenuConfig;
import gg.auroramc.quests.config.advancement.PoolAdvancementConfig;
import gg.auroramc.quests.config.quest.QuestConfig;
import gg.auroramc.quests.config.quest.StartRequirementConfig;
import lombok.Getter;
import lombok.Setter;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Getter
public class PoolConfig extends AuroraConfig {
    private String type;
    private String name;
    private Map<String, Integer> difficulties;
    private String resetFrequency;
    private Boolean rerollOnCompletion = false;
    /**
     * When true, two quests sharing at least one tag can never come out of the same roll.
     * Defaults to false in code as well as in the shipped config, so a pool whose config was
     * written before this key existed keeps rolling exactly as it did.
     */
    private Boolean avoidDuplicateTags = false;
    /**
     * What a player gets for finishing every quest of the current roll, once per reset period.
     * Null when the key is absent: nothing happens.
     */
    private AllCompleted onAllCompleted;
    private PoolMenuItem menuItem;
    private PoolMenu menu;
    private Leveling leveling;
    private StartRequirementConfig unlockRequirements;
    private PoolAdvancementConfig advancement;

    /**
     * Raw {@code bonus-quests:} entries (list of {permission, difficulty, amount} maps), read by
     * hand on load because the config mapper does not handle lists of sections. Empty when the
     * key is absent, so a pool written before this key existed rolls exactly as before.
     * Turned into rules by {@link gg.auroramc.quests.parser.PoolParser}.
     */
    @IgnoreField
    private List<Map<?, ?>> bonusQuestsRaw = List.of();

    @IgnoreField
    private File sourceFile;

    @Setter
    @IgnoreField
    private Map<String, QuestConfig> quests = new HashMap<>();

    @Setter
    @IgnoreField
    private String id;

    @Getter
    public static class AllCompleted {
        /** Same syntax as on-track / on-complete commands. */
        private List<String> commands = List.of();
        /** Chat lines sent to the player; empty for none. */
        private List<String> message = List.of();
    }

    @Getter
    public static class PoolMenuItem {
        private Boolean showInMainMenu;
        private Integer page;
        private ItemConfig item;
        private List<String> lockedLore;
    }

    @Getter
    public static class PoolMenu {
        private String title;
        private Integer rows = 6;
        private Map<String, ItemConfig> items;
        private Map<String, ItemConfig> customItems;
        private MainMenuConfig.FillerConfig filler;
        private List<Integer> displayArea;
        /**
         * Slots of the bonus quests ({@code bonus-quests:}), outside of the paged display-area.
         * Empty or absent: bonus quests are simply listed with the others in display-area.
         */
        private List<Integer> bonusDisplayArea;
        private Boolean hasBackButton = true;
        private Boolean hasCloseButton = true;
    }

    @Getter
    public static class Leveling {
        private Boolean enabled = false;
        private LevelingMenu menu;
        private List<Integer> requirements;
        private Map<String, IntervalMatcherConfig> levelMatchers;
        private Map<String, ConcreteMatcherConfig> customLevels;
    }

    @Getter
    public static class LevelingMenu {
        private String title;
        private Integer rows = 6;
        private Map<String, ItemConfig> items;
        private Map<String, ItemConfig> customItems;
        private MainMenuConfig.FillerConfig filler;
        private List<Integer> displayArea;
        private Boolean hasBackButton = true;
        private Boolean hasCloseButton = true;
        private Boolean allowItemAmounts = false;
    }

    public PoolConfig(File file) {
        super(file);
        this.sourceFile = file;
    }

    @Override
    public void load() {
        super.load();
        if (sourceFile != null && sourceFile.exists()) {
            bonusQuestsRaw = List.copyOf(YamlConfiguration.loadConfiguration(sourceFile).getMapList("bonus-quests"));
        } else {
            bonusQuestsRaw = List.of();
        }
    }
}
