package gg.auroramc.quests.effects;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StepEffectsTest {
    @Test
    void spreadDropsASpotEveryStepAlternatingSides() {
        // 10 blocks north to south, a spot every 2 blocks: 0, 2, 4, 6, 8, 10
        var spots = StepEffects.spread(List.of(new double[]{0, Double.NaN, 0}, new double[]{0, Double.NaN, 10}), 2, 0.5);
        assertEquals(6, spots.size());
        for (int i = 0; i < spots.size(); i++) {
            assertEquals(i * 2, spots.get(i)[2], 1e-9);
            assertEquals(i % 2 == 0 ? -0.5 : 0.5, spots.get(i)[0], 1e-9);
            assertTrue(Double.isNaN(spots.get(i)[1]));
        }
    }

    @Test
    void spreadCarriesTheRemainderAcrossCorners() {
        // 3 blocks east then 3 blocks south, step 2: spots at 0, 2, then 1 block into the second leg, 3
        var spots = StepEffects.spread(List.of(new double[]{0, 5, 0}, new double[]{3, 5, 0}, new double[]{3, 5, 3}), 2, 0);
        assertEquals(4, spots.size());
        assertEquals(1, spots.get(2)[2], 1e-9);
        assertEquals(3, spots.get(3)[2], 1e-9);
        assertEquals(5, spots.get(3)[1], 1e-9);
    }

    @Test
    void positionsAcceptTwoOrThreeNumbers() {
        assertEquals(3, StepEffects.parsePosition("-10401.5 8 -9708", "test").length);
        assertTrue(Double.isNaN(StepEffects.parsePosition("-10401.5 -9708", "test")[1]));
    }

    @Test
    void aLaFinReadsTitleAndTags() {
        var yaml = new org.bukkit.configuration.file.YamlConfiguration();
        yaml.set("a-la-fin.titre", "Fin");
        yaml.set("a-la-fin.marques-ajouter", List.of("q14_retour"));
        yaml.set("a-la-fin.marques-retirer", List.of("q14_combat"));
        var effects = StepEffects.parse(yaml, "test");
        assertEquals("Fin", effects.onEnd().title());
        assertEquals(List.of("q14_retour"), effects.onEnd().addTags());
        assertEquals(List.of("q14_combat"), effects.onEnd().removeTags());
        assertTrue(effects.onStart() == null && !effects.isEmpty() && !effects.hasLasting());
    }
}
