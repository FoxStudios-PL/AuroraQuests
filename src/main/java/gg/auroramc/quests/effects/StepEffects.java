package gg.auroramc.quests.effects;

import gg.auroramc.quests.AuroraQuests;
import org.bukkit.Color;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Registry;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Display;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The {@code effets:} block of a task: what the step shows to the player who is at it, and to
 * nobody else. Parsed once per {@code /quests reload}; drawn by {@link QuestEffectsManager}.
 *
 * <pre>
 * effets:
 *   jusqu-a: vaincre_louveteaux    # optional: stays on until this later task is done
 *   traces:      { id: { monde, points, pas, quinconce, sol, ...particle } }
 *   particules:  { id: { monde, position, ...particle } }
 *   hologrammes: { id: { monde, position, lignes, echelle, pour-toujours, ... } }
 *   au-debut:    { titre, sous-titre, actionbar, son, volume, pitch, delai,
 *                  marques-ajouter: [..], marques-retirer: [..] }
 *   a-la-fin:    { same keys as au-debut }   # once, when this task is completed
 * </pre>
 *
 * Nothing here is stored: everything is derived from the step the player is at, which
 * AuroraQuests already keeps (and shares between shards).
 */
public record StepEffects(
        String until,
        List<Trace> traces,
        List<Particles> particles,
        List<Hologram> holograms,
        OnStart onStart,
        OnStart onEnd
) {
    public static final StepEffects NONE = new StepEffects(null, List.of(), List.of(), List.of(), null, null);

    public StepEffects(String until, List<Trace> traces, List<Particles> particles, List<Hologram> holograms,
                       OnStart onStart) {
        this(until, traces, particles, holograms, onStart, null);
    }

    public boolean isEmpty() {
        return traces.isEmpty() && particles.isEmpty() && holograms.isEmpty() && onStart == null && onEnd == null;
    }

    /** True when something is drawn while the step lasts (not only once at its start). */
    public boolean hasLasting() {
        return !traces.isEmpty() || !particles.isEmpty() || !holograms.isEmpty();
    }

    // --- parts ---------------------------------------------------------------------------

    /** How one particle burst looks. */
    public record Look(Particle particle, Object data, int count, double dx, double dy, double dz, double speed,
                       int periodTicks, double distance) {
    }

    /** A path on the ground: one burst every {@code pas} blocks, alternately left and right. */
    public record Trace(String id, String world, List<double[]> points, boolean ground, double lift, Look look) {
    }

    /** A burst at one place. */
    public record Particles(String id, String world, double x, double y, double z, Look look) {
    }

    public record Hologram(String id, String world, double x, double y, double z, List<String> lines, float scale,
                           int brightness, boolean shadow, boolean seeThrough, Color background,
                           Display.Billboard billboard, double distance, boolean forever) {
    }

    /** The holograms marked {@code pour-toujours}: still shown after the step and the quest are done. */
    public StepEffects foreverOnly() {
        var kept = holograms.stream().filter(Hologram::forever).toList();
        if (kept.isEmpty()) return null;
        return new StepEffects(null, List.of(), List.of(), kept, null, null);
    }

    /** A one-shot moment ({@code au-debut} or {@code a-la-fin}): title, sound, player tags. */
    public record OnStart(String title, String subtitle, int fadeIn, int stay, int fadeOut, String actionbar,
                          String sound, float volume, float pitch, long delayTicks,
                          List<String> addTags, List<String> removeTags) {
        public OnStart(String title, String subtitle, int fadeIn, int stay, int fadeOut, String actionbar,
                       String sound, float volume, float pitch, long delayTicks) {
            this(title, subtitle, fadeIn, stay, fadeOut, actionbar, sound, volume, pitch, delayTicks, List.of(), List.of());
        }

        public boolean hasTags() {
            return !addTags.isEmpty() || !removeTags.isEmpty();
        }
    }

    // --- parsing -------------------------------------------------------------------------

    public static StepEffects parse(ConfigurationSection section, String where) {
        if (section == null) return NONE;

        var traces = new ArrayList<Trace>();
        var particles = new ArrayList<Particles>();
        var holograms = new ArrayList<Hologram>();

        var tracesSection = section.getConfigurationSection("traces");
        if (tracesSection != null) {
            for (var id : tracesSection.getKeys(false)) {
                var t = tracesSection.getConfigurationSection(id);
                if (t == null) continue;
                var trace = parseTrace(id, t, where + " effets.traces." + id);
                if (trace != null) traces.add(trace);
            }
        }

        var particlesSection = section.getConfigurationSection("particules");
        if (particlesSection != null) {
            for (var id : particlesSection.getKeys(false)) {
                var p = particlesSection.getConfigurationSection(id);
                if (p == null) continue;
                var w = where + " effets.particules." + id;
                var pos = parsePosition(p.getString("position"), w);
                var look = parseLook(p, w, 2, 0.25, 0.3, 0.25);
                var world = p.getString("monde");
                if (pos == null || look == null || world == null) {
                    if (world == null) AuroraQuests.logger().warning(w + ": 'monde' missing, skipped.");
                    continue;
                }
                particles.add(new Particles(id, world, pos[0], pos[1], pos[2], look));
            }
        }

        var hologramsSection = section.getConfigurationSection("hologrammes");
        if (hologramsSection != null) {
            for (var id : hologramsSection.getKeys(false)) {
                var h = hologramsSection.getConfigurationSection(id);
                if (h == null) continue;
                var w = where + " effets.hologrammes." + id;
                var pos = parsePosition(h.getString("position"), w);
                var world = h.getString("monde");
                var lines = h.getStringList("lignes");
                if (pos == null || world == null || lines.isEmpty()) {
                    AuroraQuests.logger().warning(w + ": needs 'monde', 'position' and 'lignes', skipped.");
                    continue;
                }
                Display.Billboard billboard;
                try {
                    billboard = Display.Billboard.valueOf(h.getString("billboard", "center").toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException e) {
                    billboard = Display.Billboard.CENTER;
                }
                holograms.add(new Hologram(id, world, pos[0], pos[1], pos[2], List.copyOf(lines),
                        (float) h.getDouble("echelle", 1.0),
                        Math.max(-1, Math.min(15, h.getInt("luminosite", 15))),
                        h.getBoolean("ombre", true),
                        h.getBoolean("voir-a-travers", false),
                        parseArgb(h.getString("fond", "transparent")),
                        billboard,
                        h.getDouble("distance", 48),
                        h.getBoolean("pour-toujours", false)));
            }
        }

        OnStart onStart = parseMoment(section.getConfigurationSection("au-debut"));
        OnStart onEnd = parseMoment(section.getConfigurationSection("a-la-fin"));

        return new StepEffects(section.getString("jusqu-a"), List.copyOf(traces), List.copyOf(particles),
                List.copyOf(holograms), onStart, onEnd);
    }

    private static OnStart parseMoment(ConfigurationSection start) {
        if (start == null) return null;
        return new OnStart(
                start.getString("titre"),
                start.getString("sous-titre"),
                start.getInt("fondu-entree", 8),
                start.getInt("duree", 50),
                start.getInt("fondu-sortie", 16),
                start.getString("actionbar"),
                start.getString("son"),
                (float) start.getDouble("volume", 1.0),
                (float) start.getDouble("pitch", 1.0),
                Math.max(0, start.getLong("delai", 0)),
                List.copyOf(start.getStringList("marques-ajouter")),
                List.copyOf(start.getStringList("marques-retirer")));
    }

    private static Trace parseTrace(String id, ConfigurationSection t, String where) {
        var world = t.getString("monde");
        if (world == null) {
            AuroraQuests.logger().warning(where + ": 'monde' missing, skipped.");
            return null;
        }
        var raw = new ArrayList<double[]>();
        for (var s : t.getStringList("points")) {
            var pos = parsePosition(s, where);
            if (pos != null) raw.add(pos);
        }
        if (raw.size() < 2) {
            AuroraQuests.logger().warning(where + ": at least 2 'points' needed, skipped.");
            return null;
        }
        var look = parseLook(t, where, 4, 0.3, 0.02, 0.3);
        if (look == null) return null;
        double step = Math.max(0.5, t.getDouble("pas", 2.0));
        double side = t.getDouble("quinconce", 0.45);
        var sol = t.getString("sol", "hauteur").toLowerCase(Locale.ROOT);
        return new Trace(id, world, spread(raw, step, side), !sol.equals("aucun") && !sol.equals("none"),
                t.getDouble("hauteur", 0.15), look);
    }

    /**
     * Walks the path and drops a spot every {@code step} blocks, shifted {@code side} blocks to
     * the left then to the right of the direction of walk, like footsteps. Points given as
     * "x z" get y = NaN (found on the ground when drawn).
     */
    static List<double[]> spread(List<double[]> path, double step, double side) {
        var out = new ArrayList<double[]>();
        double carried = 0;
        int n = 0;
        for (int i = 0; i + 1 < path.size(); i++) {
            var a = path.get(i);
            var b = path.get(i + 1);
            double dx = b[0] - a[0], dz = b[2] - a[2];
            double len = Math.sqrt(dx * dx + dz * dz);
            if (len < 1.0E-6) continue;
            double ux = dx / len, uz = dz / len;
            double d = carried;
            while (d <= len) {
                double f = d / len;
                double shift = (n % 2 == 0 ? side : -side);
                double y = Double.isNaN(a[1]) || Double.isNaN(b[1]) ? Double.NaN : a[1] + (b[1] - a[1]) * f;
                out.add(new double[]{a[0] + dx * f - uz * shift, y, a[2] + dz * f + ux * shift});
                n++;
                d += step;
            }
            carried = d - len;
        }
        return List.copyOf(out);
    }

    private static Look parseLook(ConfigurationSection s, String where, int count, double dx, double dy, double dz) {
        var name = s.getString("particule", "dust").toLowerCase(Locale.ROOT);
        var key = NamespacedKey.fromString(name.contains(":") ? name : "minecraft:" + name);
        Particle particle = key != null ? Registry.PARTICLE_TYPE.get(key) : null;
        if (particle == null) {
            AuroraQuests.logger().warning(where + ": unknown particle '" + name + "', skipped.");
            return null;
        }
        Object data = null;
        var type = particle.getDataType();
        if (type == Particle.DustOptions.class) {
            data = new Particle.DustOptions(parseRgb(s.getString("couleur", "#8C0505")), (float) s.getDouble("taille", 1.0));
        } else if (type == Color.class) {
            data = parseRgb(s.getString("couleur", "#FFFFFF"));
        } else if (type != Void.class) {
            AuroraQuests.logger().warning(where + ": particle '" + name + "' needs data this block cannot give, skipped.");
            return null;
        }
        var spread = s.getDoubleList("ecart");
        if (spread.size() == 3) {
            dx = spread.get(0);
            dy = spread.get(1);
            dz = spread.get(2);
        }
        return new Look(particle, data, Math.max(1, s.getInt("nombre", count)), dx, dy, dz, s.getDouble("vitesse", 0),
                Math.max(10, s.getInt("periode", 20)), Math.max(4, s.getDouble("distance", 48)));
    }

    /** "x y z" or "x z" (y found on the ground). */
    static double[] parsePosition(String raw, String where) {
        if (raw == null) return null;
        var parts = raw.trim().split("[\\s,;]+");
        try {
            if (parts.length == 3) {
                return new double[]{Double.parseDouble(parts[0]), Double.parseDouble(parts[1]), Double.parseDouble(parts[2])};
            }
            if (parts.length == 2) {
                return new double[]{Double.parseDouble(parts[0]), Double.NaN, Double.parseDouble(parts[1])};
            }
        } catch (NumberFormatException ignored) {
        }
        AuroraQuests.logger().warning(where + ": bad position '" + raw + "' (\"x y z\" or \"x z\"), skipped.");
        return null;
    }

    private static Color parseRgb(String raw) {
        try {
            var hex = raw.trim().replace("#", "");
            return Color.fromRGB(Integer.parseInt(hex.substring(hex.length() - 6), 16));
        } catch (RuntimeException e) {
            return Color.fromRGB(0x8C0505);
        }
    }

    private static Color parseArgb(String raw) {
        if (raw == null || raw.equalsIgnoreCase("transparent")) return Color.fromARGB(0, 0, 0, 0);
        try {
            var hex = raw.trim().replace("#", "");
            if (hex.length() == 6) return Color.fromARGB(0x40, Integer.parseInt(hex.substring(0, 2), 16),
                    Integer.parseInt(hex.substring(2, 4), 16), Integer.parseInt(hex.substring(4, 6), 16));
            return Color.fromARGB((int) Long.parseLong(hex, 16));
        } catch (RuntimeException e) {
            return Color.fromARGB(0, 0, 0, 0);
        }
    }
}
