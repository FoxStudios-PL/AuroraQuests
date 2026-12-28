# AuroraQuests  New Features

## Advancement GUI: quests in the vanilla progress screen

An optional module that mirrors quests into the **vanilla advancement screen** (the one
players open with the **L** key), instead of — or alongside — the classic chest menu:

- **Categories**: every quest belongs to a *tab* of the progress screen. Tabs are
  declared once in `config.yml` (`advancement-gui.tabs`) and each quest picks one with
  a single key (`advancement.tab`). Pools without any mapping automatically get their
  own tab (pool name + pool menu icon), so the module works with **zero extra config**.
- **Trees**: `advancement.parent: <questId>` (or `<poolId>/<questId>`) connects a quest
  to another one with the native line, exactly like vanilla progress trees. Quests
  without a parent are independent entries attached to the tab root. Layout is
  automatic (tidy tree, stable positions); `advancement.position: {x, y}` overrides it.
- **Live progress**: tooltips show the same task/reward lines as the chest menu with
  live counters, plus the native `x/y` fraction (`progress-steps`). Completing a quest
  pops the vanilla toast and turns the frame gold; `frame: challenge` gives the purple
  challenge styling.
- **Three states, three texts, three icons**: the tooltip text follows the quest state —
  `locked-lore` (locked), `uncompleted-lore` (in progress) and `completed-lore`
  (completed), each **replacing** the description when set (empty = fall back to
  `advancement.description`, then to the generated task/reward lines). The icon follows
  `locked-item` / `in-progress-item` / `completed-item` (fallback `menu-item`). Two
  placeholders help long quests: `{current_task}` renders only the step the player is on,
  and `{unlock_requirement}` renders the names of the not-yet-completed prerequisite
  quests from `start-requirements.quests`.
- **Per player**: everything is sent through per-player packets — timed-random pools
  (dailies/weeklies) only show the player's **own roll**, and reroll at midnight without
  a reconnect. Locked quests show a locked description (or are invisible with
  `advancement.hidden: true` until they can be started).
- **`hide-vanilla-tabs`**: optionally strips the vanilla tabs so the screen only
  contains quest categories.

```yaml
# config.yml
advancement-gui:
  enabled: true
  command-behavior: menu     # or "message": /quests sends the "press L" hint
  progress-steps: 10
  tabs:
    exploration:
      name: "&aExploration"
      icon: { material: compass }
      background: "minecraft:gui/advancements/backgrounds/adventure"

# in a quest file
advancement:
  tab: exploration
  parent: first_steps
  frame: goal
```

**Performance.** Built for large servers (250+ online): all structure (trees, layout,
requirement objects, description templates) is computed once per `/quests reload` and
shared by every player; progress updates only mark the quest dirty (O(1)) and a single
async flusher batches everything into at most **one small packet per player per
`flush-interval-ticks`** (a pure progress update is a few dozen bytes). Idle players
cost nothing — there is no polling task per player. Packet assembly runs on the
player's region thread, so the module is Folia-safe, and the whole feature is compiled
directly against the Mojang-mapped server (no reflection in hot paths).

**Notes.** The progress screen is 100% client-side and **no clientbound packet exists
to open it** (verified against the full 26.2 packet set — this also rules out
PacketEvents or any other packet library), so `/quests` cannot open it: it keeps
opening the chest menu (default) or sends a configurable "press L" hint. To compensate,
`select-quest-tab` (default on) pre-selects the first quest tab once per session, so
the screen **opens directly on the quests** when the player presses L; their own tab
navigation is respected afterwards. The client always draws a line from a quest to its
parent (the tab root at minimum), and one root exists per tab. Enabling, disabling and
every option reload live with `/quests reload`.

## Quest Placeholders

> **PlaceholderAPI prefix.** AuroraQuests exposes its placeholders through Aurora's
> shared PlaceholderAPI expansion, whose identifier is **`aurora`**. Every placeholder
> below is therefore prefixed with **`aurora_quests_`** (for example
> `%aurora_quests_tracked_name%`) — *not* `%quests_...%`. PlaceholderAPI must be installed.

### Tracked quest

These reflect the quest the player is currently tracking (`/quests track`).

> **Tracking queue:** a player can track several quests at once. They form an ordered
> queue and **only the first one is "visible"** — the `tracked_*` placeholders (and the
> scoreboard, when available) always reflect the **head** of the queue. When the head
> quest is completed it is removed and the next tracked quest takes its place
> automatically. The maximum queue size is set by `tracking.max-tracked-quests` in
> `config.yml` (default `5`, use `0` or less for unlimited).
>
> With `tracking.auto-track-on-unlock: true`, a quest is added to the queue when it
> unlocks, whether by `/quests unlock` or by its `start-requirements` (e.g. the next
> quest of a chain once the previous one is completed). Requirements-based unlocks only
> count in `global` pools and on the quest's first unlock: a quest the player untracked
> is not tracked again on the next login. A full queue leaves the quest untracked.

| Placeholder | Description |
|---|---|
| `%aurora_quests_tracked_name%` | Name of the currently tracked quest |
| `%aurora_quests_tracked_chapter_name%` | `chapter` of the tracked quest (see Quest scoreboard) |
| `%aurora_quests_tracked_quest_id%` | ID of the tracked quest |
| `%aurora_quests_tracked_pool_id%` | Pool ID of the tracked quest |
| `%aurora_quests_tracked_objective_current%` | Current objective number (1-based) |
| `%aurora_quests_tracked_objective_total%` | Total number of objectives in the quest |
| `%aurora_quests_tracked_objective_<number>%` | Display line for objective N (e.g. `%aurora_quests_tracked_objective_1%`)  shows locked lore if the objective is locked |
| `%aurora_quests_tracked_current_amount%` | Current progress of the active objective (formatted) |
| `%aurora_quests_tracked_required_amount%` | Required amount to complete the active objective (formatted) |
| `%aurora_quests_tracked_current_amount_raw%` | Current progress as raw integer |
| `%aurora_quests_tracked_required_amount_raw%` | Required amount as raw integer |

All tracked placeholders return an empty string when no quest is being tracked.

### Is the player at a given step?

| Placeholder | Returns |
|---|---|
| `%aurora_quests_is_at_<pool>_<quest>_<objective>%` | `true` if the player's current step in that quest is exactly `<objective>` (quest started and not completed), otherwise `false` |

- The `<pool>` is the quest pool folder name, `<quest>` the quest file path under `quests/` without `.yml`, and `<objective>` the task key.
- Ids may contain underscores (e.g. `tutoriel_edynn`); they are resolved against the real ids.
- An explicit colon form is also accepted: `%aurora_quests_is_at:<pool>:<quest>:<objective>%`.
- Most meaningful for `linear-objectives` quests, where there is a single current step.

---

## Quest scoreboard

An optional sidebar shown **only while a player is tracking a quest** (`/quests track`). Configured entirely in `config.yml` under `scoreboard:` and rendered with legacy (`&`), MiniMessage (`<#hex>`, `<yellow>`) and PlaceholderAPI support. Max 15 lines (Minecraft limit).

### New quest fields

```yaml
name: "&6Tutoriel d'Edynn"
chapter: "&eChapitre 1"          # optional; exposed as {chapter} and %aurora_quests_tracked_chapter_name%
linear-objectives: true
tasks:
  choisir_classe:
    display: "{status} &fChoose your class"
    description:                  # optional; detailed lines for the current step on the scoreboard
      - "&7Go to Hortense at spawn."
      - "&7Pick the class that suits you."
```

### `config.yml`

```yaml
scoreboard:
  enabled: false                 # turning on requires a restart; then /quests reload tunes it live
  refresh-interval: 20           # ticks (20 = 1s)
  title: "&6&lQUEST"
  lines:
    - ""
    - "<#F7B700>{chapter} &7(&f{step}&7/&f{step_total}&7)"
    - "<#dedede>{quest_name}"
    - ""
    - " &8• &fObjective: <yellow>{display}"
    - " &8• &fRewards:{reward_header}"  # hidden when the current step has no reward
    - "    &7- &f{reward}"        # this line repeats once per reward of the current step
    - ""
    - "<#F7B700>Description"
    - "{description}"             # this line repeats once per description line of the current step
    - ""
```

### Tokens

| Token | Value |
|---|---|
| `{chapter}` | the quest's `chapter` |
| `{quest_name}` | the quest's `name` |
| `{step}` / `{step_total}` | current step number / total steps |
| `{display}` | current step's `display`, without the `{status}` icon and `{current}`/`{required}` counters |
| `{reward}` | repeats the line once per reward of the current step (its `display`); the line is dropped when the step has no reward |
| `{reward_header}` | replaced by nothing; the line is shown only when the current step has at least one reward (use it on the rewards title line) |
| `{description}` | repeats the line once per `description` line of the current step |
| `{lieu}` | current step's `lieu` (2.2.6); the line is dropped when the step has no `lieu` |

Performance: only players with a tracked quest own a (per-player, Folia-safe) refresh task; everyone else costs nothing.

### Hiding the sidebar on a condition: `hide-when`

```yaml
scoreboard:
  # Hide the quest sidebar while one of these conditions is true, then show it
  # again automatically. Requires PlaceholderAPI (ignored otherwise).
  hide-when:
    - placeholder: "%foxdungeons_in_dungeon%"
      equals: "true"
```

Each entry's `placeholder` is resolved for the player through PlaceholderAPI on every poll (every 10 ticks while conditions exist) and compared to `equals` (trimmed, case-insensitive); one matching entry is enough. While hidden, AuroraQuests sends **nothing** on the sidebar slot: its objective is only removed from its own scoreboard, so another plugin's sidebar (the FoxDungeons dungeon sidebar, sent as packets) stays visible. When every condition is false again, the quest sidebar is shown at the next poll. No dependency on FoxDungeons: everything goes through PlaceholderAPI.

### The step's place on its own line: `lieu` (2.2.6)

A task can name where to go in a separate `lieu:` key, so the action line stays short and the sidebar stays narrow:

```yaml
tasks:
  miner_filons:
    task: BLOCK_LOOT
    display: "{status} &fRécolte 8 Cristaux d'Edynn &7[{current}/{required}]"
    lieu: "Galeries"
```

```yaml
scoreboard:
  lines:
    - '  &8• &fᴇᴛᴀᴘᴇ : <aqua>{display}'
    - '  &8• &fʟɪᴇᴜ : <aqua>{lieu}'
```

The `{lieu}` line is dropped while the current step has no `lieu` (a blank line that would then double the one above is dropped too, as for rewards). In menus (`{tasks}`, current-task placeholders) and the advancement screen the place is appended to the step's display with `menus.task-lieu-format` (default `" &7· {lieu}"`, empty string = not shown), so those keep showing it as before. Steps without `lieu` are unchanged everywhere.

### Taking the sidebar back: `reclaim-when-replaced` (2.2.3)

```yaml
scoreboard:
  # Remet le tableau de quête si un autre plugin l'a remplacé sur le joueur.
  # Vérifié à chaque tick. Jamais pendant hide-when ni pendant un popup surveillé.
  reclaim-when-replaced: true
```

The quest sidebar lives on its own per-player scoreboard. Any plugin calling `player.setScoreboard(...)` (its own board, or the server's main one) used to make it vanish for good: the sidebar kept being filled on a board nobody saw until the player relogged or retracked the quest. Now, on every refresh tick of a player tracking a quest, if the player is no longer on the quest board it is put back and re-rendered at once (so within `refresh-interval`, one second by default). The same check runs when a `hide-when` condition turns false again: a dungeon plugin that set its own board, then the main one on exit, no longer leaves the player without the quest sidebar.

No reclaim ever happens while a `hide-when` condition holds or while a watched BetterHud popup hides the sidebar (the other plugin's board stays on screen), nor for a player tracking nothing. `false` keeps the 2.2.2 behaviour; `/quests reload` applies a change. With `debug: true`, each reclaim logs `Tableau de quête repris pour <joueur> (remplacé par : principal | autre tableau)`, at most once per player every 30 s, to find the plugin replacing the board. Two plugins both forcing their board on every tick would fight; the log names the case.

---

## FoxWaypoints beacons: `waypoint:` (recovered in 2.2.6)

With FoxWaypoints 2 installed, the quest at the head of the tracking queue gets a FoxWaypoints beacon (beam + marker) on the `waypoint:` of its current task; a quest-wide `waypoint:` sets defaults (`enabled`, `category`) and a fallback position. A task `waypoint:` takes `world`/`x`/`y`/`z`, or `npc: citizens:<id>` / `npc: fancynpcs:<name>` / `npc: auto` (first NPC of `args.types`), plus `category` and `complete-on-arrival`. Target id: `auroraquests:<pool>:<quest>`. Settings in `config.yml` > `fox-waypoints` (`enabled`, `default-category`, `sidebar`, `arrival-effects`, `update-interval`); examples in `quest_pools/global/quests/example.yml`.

This code ran on Orylium-DEV in the 2.2.4-26.2 jar (built 2026-11-07) but was never pushed; it was recovered from that jar on 2026-12-11 so rebuilds keep it.

---

## Extended `/quests complete`

```
/quests complete <player> <pool_id> <quest_id> [objective_id] [silent]
```

| Usage | Effect |
|---|---|
| `/quests complete <player> <pool> <quest>` | Completes the entire quest |
| `/quests complete <player> <pool> <quest> all` | Completes the entire quest |
| `/quests complete <player> <pool> <quest> all true` | Completes the entire quest silently |
| `/quests complete <player> <pool> <quest> <objective>` | Completes only the specified objective |
| `/quests complete <player> <pool> <quest> <objective> true` | Completes the specified objective silently |

Backwards compatible  passing `true`/`false` as the 4th argument still works as the old silent flag.

## `/quests progress`: add progress from the console

```
/quests progress <player> <pool_id> <quest_id> <objective_id> <amount> [silent]
```

Adds `amount` to one objective, as if the player had done its action `amount` times: the
progress is capped at the objective's target, and reaching it runs exactly what a real action
would (on-complete commands, rewards, next step of a linear quest). Unlike `complete`, the
objective must be **active**: a quest still locked by its start requirements or a later step of
a linear quest is refused with `objective-not-active`, the same way the player's action would
not count there. Filters (`types`, `kind`…) are not checked: the caller decides what counts.

Any plugin able to run a console command can feed a quest this way, without a hook. Permission
`aurora.quests.admin.progress`.

---

## Auto chat centering: the `<center>` marker

Chat lines used to be "centered" with hardcoded leading spaces, which breaks as soon as a
line contains a variable-width placeholder (`{quest}`, `{reward}`, `{level}`, …). Prefix a
line with **`<center>`** instead: it is centered **at render time, after placeholders are
resolved**, and the marker is removed from the output.

```yaml
quest-complete-message:
  message:
    - ' '
    - '<center>&#FFAA00&lQUÊTE TERMINÉE'
    - '<center>&fVous avez terminé'
    - '<center>&#55FFFF&l{quest}'
    - component:rewards
    - ' '

display-components:
  rewards:
    title: ' '
    line: '<center>{reward}'
```

Supported everywhere the plugin sends chat: `quest-complete-message` (global and per-quest
override), `level-up-message`, `display-components.*.title`/`.line`, and every
`messages_xx.yml` entry. Non-chat renders are untouched: menu lore drops the marker
without padding, and title/actionbar/scoreboard keep their own systems. Lines without the
marker are never modified (you can mix centered and left-aligned lines in one block).

### `config.yml` options

```yaml
# Half chat width in pixels the text is centered on.
# 154 = vanilla default (320px wide chat).
chat-center-px: 154
# Width used for characters missing from the vanilla font table (glyphs, CJK, ...)
unknown-char-width: 8
# Optional per-glyph widths (resource pack glyphs)
glyph-widths:
  'ꕾ': 14      # raw glyph character
  lys: 12      # width applied to <glyph:lys> tags
```

`chat-center-px` **must** be tuned per server: the effective chat width depends on the
client chat settings / GUI scale / resource pack (e.g. ~107 instead of 154 on some setups).

### How the width is measured

Standard Bukkit "center message" algorithm: formatting codes take 0px — legacy (`&x`,
`&#RRGGBB`, `§x§F§F…`) and MiniMessage tags (`<gold>`, `<#FFAA00>`, `<b>`, …) are skipped —
while the **bold state** (`&l` / `<b>`, +1px per character; legacy colors reset it,
MiniMessage colors don't) is tracked. Characters use the vanilla font advance (most letters
6px, space 4px); accented Latin letters (`é`, `È`, `ç`, …) are measured from their base
letter automatically. The padding is emitted as spaces (4px granularity, so ±2px).

Characters outside the table (resource-pack glyphs like `ꕾ`, CJK, …) use `glyph-widths`
when configured, otherwise `unknown-char-width`. A `glyph-widths` key longer than one
character gives a width to the matching `<glyph:NAME>` tag (Nexo/Oraxen substitute those
client-side, so the plugin can't measure them; unconfigured tags count 0px).

Edge cases: a line wider than the whole chat (`>= 2 × chat-center-px`) is left unpadded so
it doesn't wrap even further; blank/unmarked lines are untouched; ACF-forwarded command
errors (`invalid-syntax`, `player-not-found`, …) can't be centered — the marker is simply
stripped there.

---

## Per-status quest icons: `in-progress-item` / `completed-item` / `locked-item`

Upstream, a quest has a single `menu-item` and only its **lore** can vary with the quest
status (`locked-lore`, `uncompleted-lore`, `completed-lore`). Three optional sections,
written next to those, let the **icon itself** change too — so a player can tell at a
glance which quests are locked, started and done. They apply to the chest menu **and**
to the advancement screen (Mode Progrès).

```yaml
menu-item:
  material: oak_log
  custom-model-data: 0        # default icon (used when no override matches)
  name: "&6{name}"
  lore:
    - "&7Coupe du bois"

in-progress-item:             # unlocked, not completed yet
  material: PAPER
  custom-model-data: 880063

completed-item:               # completed
  material: PAPER
  custom-model-data: 880064

locked-item:                  # locked (requirements not met / manual unlock pending)
  material: PAPER
  custom-model-data: 880062
```

### Which icon is used

| Quest status | Icon |
|---|---|
| Locked (not unlocked yet, incl. `always-show-in-menu`) | `locked-item` if defined, otherwise `menu-item` |
| Unlocked, not completed | `in-progress-item` if defined, otherwise `menu-item` |
| Completed | `completed-item` if defined, otherwise `menu-item` |

### Merge rules

An override is merged **over** `menu-item`, exactly like the pool menu's `items:` overrides
of `menu_common.yml`: a key you write wins, a key you leave out is inherited. So the
example above swaps the material and the custom model data and keeps the quest's `name`,
`lore`, `flags`, `hide-tooltip`, … Any `ItemConfig` key is accepted, not only
`material` / `custom-model-data` (`item-model`, `texture`, `skull`, `enchantments`, …).

Two consequences worth knowing:

- Because keys are inherited, a `menu-item` that sets `item-model` keeps it in the
  override unless the override sets its own — and Minecraft's `item_model` component wins
  over `custom-model-data`. Set `item-model` in the override too when the base item uses
  one.
- `locked-lore` / `uncompleted-lore` / `completed-lore` still apply on top, whichever icon
  is used. The two features are independent.

### Notes

- **Strictly backwards compatible**: a quest that defines neither key renders exactly as
  before — the code path is identical, `menu-item` is used for every status.
- Both keys are optional and independent; a quest can define only one of them.
- The icon is resolved in the shared quest-item builder of the pool menu, so `global`
  pools and `timed-random` pools (daily / weekly) behave identically.
- `/quests reload` applies changes live.

---

## Reward scales: amounts indexed on the player's level

A fixed daily-quest reward that feels great at level 10 is worthless at level 110. A
**reward scale** maps a value read on the player — an AuroraLevels level, or any numeric
placeholder — to a reward amount, through tiers declared **once** in `config.yml`:

```yaml
# config.yml
reward-scales:
  aventure-facile:
    source: aurora-level        # or "placeholder" + placeholder: "%jobs_level_mineur%"
    mode: step                  # step (flat tiers, default) | linear (interpolated)
    tiers:
      - { up-to: 25,  value: 40 }
      - { up-to: 50,  value: 125 }
      - { up-to: 75,  value: 300 }
      - { up-to: 100, value: 550 }
      - { value: 850 }          # last tier, no bound: the cap

# in a quest — any numeric reward (money, levels_xp, stats, ...):
rewards:
  xp:
    type: levels_xp
    scale: aventure-facile
    display: "&#c2c2c2{value} XP"

# ... or a command reward ({value} is filled BEFORE the dispatcher):
  rubies:
    type: command
    scale: aventure-facile
    command: "[console] lvl addxp {value} %player_name% true"
    display: "&#c2c2c2{value} XP"
```

Rules and guarantees:

- **Resolved at pay time, not at roll time**: level up mid-day and the completion pays
  the new tier. The menu lore and the advancement-screen reward lines resolve through
  the **same** code path, per player — what you see is what you get, and two players in
  different tiers see different numbers on the same quest. A level-up also refreshes the
  advancement screen live.
- The first tier whose `up-to` is `>=` the source wins (`up-to` inclusive); the last
  tier has no `up-to` and is the cap; a source `<= 0` lands in the first tier.
  `mode: linear` interpolates between tier bounds (first/last tier behave like `step`).
- Tokens in `display`/`command`: `{value}` (clean raw — `1700`, command-safe),
  `{value_raw}` (alias), `{value_int}`, `{value_formatted}` (pretty, displays only),
  `{scale_source}` (the value read), `{scale_tier}` (1-based, debugging).
- **Fail loud, never pay zero**: an unknown `scale:` refuses the whole quest at load
  time with an error naming the file and the reward key; invalid tables (empty tiers,
  non-increasing `up-to`, missing `value`, ...) are rejected at startup with explicit
  errors. `scale` + `amount` together → `scale` wins with a startup warning.
- An unreadable source (AuroraLevels absent, placeholder not numeric) uses `fallback`
  if declared, else the first tier — with **one** warning per table per load.
- Tables reload live with `/quests reload`. The `scale` key is fully optional: configs
  without it behave exactly as before (no config migration).
- Threading: the source is read where the reward already executes (the player's
  scheduling context, Folia-safe). AuroraLevels levels live in memory; a third-party
  placeholder that queries a database would block that player's thread — keep
  placeholder sources in-memory.

## Windowed objective list: the `{tasks}` token

A long quest used to need one `{task_<id>}` lore line per step, so a 15-step quest
tooltip listed 15 lines — most of them identical "upcoming step" fillers. The `{tasks}`
token renders the whole objective list in one line of template, and the
`menus.objective-list` settings decide how much of it shows:

```yaml
# config.yml
menus:
  objective-list:
    mode: window          # all (default) | window | current
    before: 1             # completed steps kept above the current one
    after: 2              # upcoming steps kept below
    line-format: " &8• &f{task}"
    collapsed-before: " &8• &7… {count} steps completed"
    collapsed-after: " &8• &7… {count} steps to come"

# in a quest lore / advancement description
lore:
  - "&7Objectives:"
  - "{tasks}"
```

With `mode: window`, a 15-step quest on step 6 renders 6 lines (fold above, previous
step, current step, two upcoming, fold below) — and the tooltip stops growing with the
step count. Rules:

- Steps only fold when it saves **at least 2 lines**; a 3-step quest renders exactly
  like `mode: all`, whatever the current step.
- `{count}` in the summary lines is the number of folded steps; an **empty string**
  template suppresses the summary line.
- Completed quest → a single `collapsed-before` line with the total (except `mode: all`).
- Locked quest → `{tasks}` renders nothing (consistent with `locked-lore` replacing the
  description) and its line leaves no hole.
- Non-linear quests (`linear-objectives: false`): every playable step stays visible,
  only completed steps fold (honouring `before`); `after` is ignored.
- Per-quest override: the same `objective-list:` block at the root of a quest file;
  absent keys fall back to the global section.
- `{task_<id>}` keeps working exactly as before, and both tokens can share a template.
  The default `mode: all` + `line-format: "{task}"` render byte-identical to previous
  builds (the generated advancement description now uses `{tasks}` internally).

Also new, independent: `menus.drop-empty-lore-lines` (default `false`) drops a lore or
description line that had content in the template but rendered empty once tokens were
replaced and colour codes stripped (e.g. `" &8• &f{current_task}"` on a completed quest
leaving a lone bullet). Deliberately blank lines and code-only separators are never
touched.

## Hidden vanilla tooltips in the quest menus

Minecraft appends its own description to an item tooltip: `6 Attack Damage`, `1.6 Attack
Speed`, potion effects, enchantment lines, armor trims… On a quest menu that text is pure
noise — the item is a button, not gear — and it pushes the configured lore around.

Every item shown by the main menu, a pool menu and a level menu is now built with those
vanilla sections hidden, so only the `name` and `lore` you wrote are displayed. The item's
enchantment **glint is kept** — only the text is hidden.

### `config.yml`

```yaml
menus:
  # Set to false to get the vanilla description back
  hide-vanilla-tooltips: true
  hidden-tooltip-flags:
    - HIDE_ATTRIBUTES
    - HIDE_ADDITIONAL_TOOLTIP
    - HIDE_ENCHANTS
    - HIDE_STORED_ENCHANTS
    - HIDE_UNBREAKABLE
    - HIDE_DESTROYS
    - HIDE_PLACED_ON
    - HIDE_DYE
    - HIDE_ARMOR_TRIM
```

`hidden-tooltip-flags` accepts any [`ItemFlag`](https://jd.papermc.io/paper/1.21/org/bukkit/inventory/ItemFlag.html)
name; remove an entry to let that section show again (drop `HIDE_ENCHANTS` to keep
enchantment lines, for instance). Unknown names are logged once on load and skipped.

Notes:

- Flags are added on top of the ones an item defines through its own `flags:` option, so
  existing per-item configuration keeps working.
- The setting applies to the quest menus only. The quest book item (`quest-book` section)
  is a real inventory item and is left untouched.
- `/quests reload` applies the change live.

---

## Item turn-in: `DELIVER_ITEM` + `/quests deliver` + `has_items` placeholder

A quest step where the player must **bring back items** and an NPC / script decides when
to collect them. Unlike `TAKE_ITEM` (menu-click triggered, id-matched, takes partial
amounts), `DELIVER_ITEM` is triggered **only by a command** (typically from the console),
matches items on **material + name + lore + custom model data**, and is strictly
**all-or-nothing**: either the player holds the whole required amount and it is removed
from their inventory in one go (completing the objective), or **nothing happens at all**
(no items taken, no progress, no message to the player).

### Task definition

```yaml
tasks:
  livrer_cristaux:
    task: DELIVER_ITEM
    display: "{status} &fRapporte {required} Cristaux d'Edynn &b{current}&f/&b{required}"
    args:
      amount: 5                        # required amount
      item:
        material: PAPER                # vanilla material or custom item id ("nexo:cristal_edynn")
        name: "&bCristal d'Edynn"      # display name (legacy & codes and MiniMessage supported)
        lore:                          # exact lore, line by line, in order
          - "&7Un cristal rare."
          - "&7Objet de quête."
        custom-model-data: 1234
```

- **Every `item` criterion is optional** — only the configured ones are checked (but at
  least one is required, otherwise the task logs a warning and never matches).
- `material`: a vanilla id (`PAPER`, `minecraft:paper`) checks the Bukkit material; a
  namespaced id from another plugin (`nexo:...`, `oraxen:...`, …) is resolved through
  Aurora's item manager like `TAKE_ITEM` does.
- `name` / `lore`: compared **exactly, colors included**, after normalizing both sides to
  the same format — so `&b...`, hex and MiniMessage all work. Lore must have the same
  lines in the same order.
- The shared `filters` block (worlds, regions, …) applies at delivery time.

### The command

```
/quests deliver <player> <pool_id> <quest_id> [objective_id|all] [silent]
```

| Usage | Effect |
|---|---|
| `/quests deliver Steve tutoriel recolte` | Tries every `DELIVER_ITEM` task of the quest, each all-or-nothing |
| `/quests deliver Steve tutoriel recolte livrer_cristaux` | Tries only that task |
| `/quests deliver Steve tutoriel recolte all true` | Silent: no feedback to the sender |

- Permission `aurora.quests.admin.deliver` (default: op — the console always has it).
- Only works while the quest is **active** (started, not completed); with
  `linear-objectives`, a `DELIVER_ITEM` step responds only once it is the current step.
- Feedback goes to the **sender only** (delivered / player doesn't have the items / no
  active DELIVER_ITEM objective). The player sees nothing on failure — and on success only
  the usual task-completion side effects (`on-complete`, rewards, next step…).
- Typical NPC / script wiring: `quests deliver %player_name% tutoriel recolte all true`.
- Folia-safe: the inventory check/removal runs on the player's region thread.

### The placeholder

| Placeholder | Returns |
|---|---|
| `%aurora_quests_has_items_<pool>_<quest>%` | `true` if the quest is active and the player's inventory satisfies **all** its not-yet-completed `DELIVER_ITEM` tasks (completed ones count as satisfied), otherwise `false` |
| `%aurora_quests_has_items:<pool>:<quest>[:<objective>]%` | Explicit colon form; the optional third part targets a single task |

- `false` for every other case: unknown pool/quest, quest locked or completed, quest
  without `DELIVER_ITEM` tasks, missing items.
- Ids may contain underscores (resolved against the real ids, like `is_at`).
- Use it in DeluxeMenus/NPC conditions to only show a "turn in" button when it would
  succeed, then run the `deliver` command from it.

---

## Recoverable quest items: `item-recovery`

A quest that hands out an item to bring back later (a `DELIVER_ITEM` step) can get stuck
for good when the player loses that item: the step that gave it is already completed and
never runs again. An `item-recovery` entry gives the item back when the player **repeats
the action that originally granted it**, as long as they still need it and no longer have
it.

```yaml
# at the root of a quest file, one entry per item
item-recovery:
  gland:
    after: couper_bois        # window opens once this task is completed...
    until: rendre_gland       # ...and closes once this one is (excluded)
    item:                     # same syntax AND same matcher as DELIVER_ITEM's args.item
      material: "PAPER"
      custom-model-data: 880125
    trigger:                  # same keys as a task of that type
      task: BLOCK_BREAK
      types:
        - "minecraft:oak_log"
        - "minecraft:spruce_log"
      filters:
        worlds:
          type: whitelist
          value: ["world_iris_ressource_overworld"]
    chance: 1.0               # per action, default 1.0
    cooldown-seconds: 5       # per player and entry, default 5
    on-recover:               # same prefixes and placeholders as on-complete
      - "[console] nexo give gland_dore 1 %player_name%"
```

On every action matching `trigger` (same events, same `types`/`mode`, same `filters` —
worlds, regions, biomes, y-levels, hand, requirements — and same WorldGuard / permission
checks as a task of that type), `on-recover` runs once when **all** of these hold:

1. the quest is unlocked and not completed for the player;
2. the `after` task is completed (no `after` = from the quest's unlock);
3. the `until` task is not completed (no `until` = until the quest is completed);
4. the player holds **no** item matching `item` (main inventory, hotbar, armor and
   offhand — the exact slots and comparator `/quests deliver` uses, so a recovered item is
   always accepted at the turn-in; the ender chest does not count);
5. the `chance` roll succeeds;
6. the player's `cooldown-seconds` for that entry has elapsed. The cooldown also starts
   when the `after` task completes, so the action that completes it never gives a second
   item on top of the one its own `on-complete` hands out.

Only task completion is looked at, so the window works the same with or without
`linear-objectives` (with the config above it covers every step from the one after
`couper_bois` up to `rendre_gland` included). The original action is never cancelled or
modified, and it does not count as progress for any task. Commands run on the player's
region thread (Folia), like `on-complete`. Placeholders: `{player}`, `{quest_id}`,
`{pool_id}`, `{recovery_id}`, plus PlaceholderAPI.

**Validation.** An entry whose `after`/`until` is not a task of the quest, whose
`trigger.task` is not a known task type, whose `item` has no valid criterion or whose
`on-recover` is empty is reported in the console and ignored; the quest itself still
loads. Entries reload with `/quests reload`.

**Cost.** The trigger only listens while its window can still open: never for completed
quests, and it stops as soon as the `until` task is completed. The inventory is only
scanned once every other condition already passed.

---

## New objective types

Three plugin-integration objectives. Each is only active when the matching plugin is
installed; the objective otherwise loads normally and simply never progresses.

### `PLACE_FURNITURE`  Nexo furniture

Progresses when the player places a **Nexo furniture**. Unlike `BLOCK_PLACE`, it does not
require a backing block, so it also counts display-entity furniture that has no barrier
hitbox. The `type` matched against `types` is the Nexo furniture id.

```yaml
place_furniture:
  task: PLACE_FURNITURE
  args:
    amount: 3
    types: [ "chair", "table" ]   # optional  omit / leave empty for any furniture
    # mode: whitelist              # or blacklist
    # multipliers: { chair: 2.0 }  # optional per-type multiplier
```

> **Plugin:** Nexo. The existing `BLOCK_PLACE` support for furniture (when it has a block)
> is unchanged, so old configs keep working.

### `INTERACT_FURNITURE`  Nexo furniture

Progresses when the player **right-clicks a Nexo furniture**. The `type` matched against
`types` is the Nexo furniture id, so every copy of that furniture counts, wherever it was
placed: no coordinates needed. One click counts once (off-hand duplicates are ignored, and a
click cancelled by a protection plugin does not count). World and region filters use the
furniture's position.

```yaml
fouiller_os:
  task: INTERACT_FURNITURE
  args:
    amount: 1
    types: [ "skeletons_bones", "skeletons_rib_cage" ]   # optional  omit / leave empty for any furniture
    # mode: whitelist              # or blacklist
    # unique: true                 # each furniture counts once (see below)
```

`unique: true` makes each placed furniture count **once per player** for that step: clicking the
same bush six times gives 1/6, not 6/6. The furniture is recognised by its position (world and
block), kept in the player's quest data (`counted` section) and cleared when the step or quest is
reset or the quest is completed. A click that would not count (wrong furniture, filtered world, step
already done) does not use the furniture up.

Clicking a furniture that already counted shows the `furniture-already-counted` message of the
messages file (red by default, at most once every 2 seconds per player and step). It is shared by
every step that uses `unique`; leave it empty (`""`) to show nothing.

> **Plugin:** Nexo.

### `CREATE_REALM`  LuxRealms

Progresses when the player **creates a realm**. Simple counting objective (no `types`).

```yaml
create_realm:
  task: CREATE_REALM
  args:
    amount: 1
```

> **Plugin:** LuxRealms (listens to `RealmCreationEvent`).

### `OPEN_MENU`  DeluxeMenus

Progresses when the player **opens a DeluxeMenus menu**. The `type` matched against `types`
is the menu id.

```yaml
open_menu:
  task: OPEN_MENU
  args:
    amount: 1
    types: [ "shop_main" ]        # optional  omit / leave empty for any menu
    # mode: whitelist             # or blacklist
```

> **Plugin:** DeluxeMenus. DeluxeMenus exposes no "menu opened" event, so opens are detected
> through Bukkit's `InventoryOpenEvent` and the DeluxeMenus `MenuHolder`.

`PLACE_FURNITURE`, `INTERACT_FURNITURE` and `OPEN_MENU` are typed objectives, so they support `types`, `mode`
(`whitelist`/`blacklist`) and `multipliers`. `CREATE_REALM` is a plain counting objective
(no `types`). All three also honour the shared `filters` block (worlds, etc.).

---

## MythicMobs `questkill` mechanic

Harvest-node style mobs (custom ores, crops — e.g. LittleRoomDev packs) are never actually
killed: every damage modifier is `0.0`, mining is simulated with skill variables, and on
success the mob is **removed** and later respawned. `MythicMobDeathEvent` never fires for
them, so `KILL_MOB` / `KILL_LEVELLED_MOB` objectives can't progress.

AuroraQuests registers a custom MythicMobs mechanic that credits the kill from the skill
itself, without the mob dying:

```
questkill{type=<internal_name>;amount=<n>} @trigger
```

| Option | Aliases | Default | Description |
|---|---|---|---|
| `type` | `t`, `mob`, `m` | the casting mob's own internal name | Mythic mob id credited to the player (`mythicmobs:<type>` in quest configs) |
| `amount` | `a` | `1` | Number of kills to credit |

It fires the exact same `PlayerKillMobEvent` as a real mythic mob death (including the mob
level for `KILL_LEVELLED_MOB`), so objective `types`, `filters` and `multipliers` behave
identically. If no player has a matching active objective the event is a silent no-op —
no commands, no console spam.

Typical usage, in the node's harvest-success metaskill (the one that gives the loot and
removes the node), with the player available as `@trigger` from `~onDamaged`:

```yaml
NODE_edynn_ore_harvest_success:
  Skills:
  # ... existing loot / effects ...
  - questkill @trigger        # credits mythicmobs:edynn_ore (caster's own type)
  # ... existing spawn of the "broken" node + remove ...
```

Because the type defaults to the casting mob, the same line can be copy-pasted into every
node's success skill (ores, crops, …) with no per-node configuration.

## FoxSkills `UNLOCK_FOXSKILLS_SKILL` task type

Progresses when a player unlocks a skill on a FoxSkills class weapon (FoxSkills ≥ 1.1.0,
which fires `PlayerWeaponSkillUnlockEvent`). Requires the FoxSkills plugin — the hook
registers itself automatically when FoxSkills is present.

```yaml
tasks:
  unlock_skill:
    task: UNLOCK_FOXSKILLS_SKILL
    display: "{status} &fDébloque une compétence d'arme &b{current}&f/&b{required}"
    args:
      amount: 1
```

Without `types`, **any** skill on **any** weapon counts. To target specific skills, use
`<weaponId>:<skillId>` entries (the ids from FoxSkills' `weapons` config section), with
the usual `mode: whitelist` (default) or `blacklist`:

```yaml
    args:
      amount: 1
      types:
        - "katana:dash"
```

Unlocks are only counted once per skill per weapon item: FoxSkills' unlock manager
guards against re-unlocking an already-unlocked skill, so the event never fires twice
for the same weapon + skill pair.

A skill can already be unlocked when the step opens (the player leveled the weapon and
unlocked the skill in `/skills` before reaching the quest): FoxSkills will never fire the
event for it again. So when the step becomes active (quest start, previous linear step
completed, `/quests unlock` or `/quests complete`) and again on login while it is active,
the player's class weapons (hands + inventory + armor + off hand) are read one tick later
on the player's own thread, exactly like `REACH_FOXSKILLS_WEAPON_LEVEL`, and once more two
seconds later (on a network, a sync plugin can restore the inventory a moment after the
join; the second read changes nothing when the first one already did the job). Every
skill already unlocked on them counts, through the same `types` filter, and completes the
step if it reaches `amount` (same on-complete commands and rewards as a live unlock).

- Only skills the player had to unlock count: skills with `unlocked-by-default: true` in
  FoxSkills' weapon config (basic attack, passive) are ignored, so a fresh weapon leaves
  the step at 0.
- No double count: a `<weaponId>:<skillId>` pair is credited once while the step is
  active, whether by the read or by the event, and the same skill on two copies of the
  weapon counts once. The read never adds to the progress, it only raises it to the number
  of skills currently unlocked, so a relog can't inflate it either.
- Unlock state is stored on the weapon item by FoxSkills: a weapon left in a chest isn't
  seen by the read (it still counts on its next live unlock). No config key, no repeating
  task. With `debug: true`, every read and unlock event is logged with the skills found.

## FoxSkills `REACH_FOXSKILLS_WEAPON_LEVEL` task type

Progresses when a FoxSkills class weapon levels up **through XP gain** (FoxSkills ≥ 1.2.0,
which fires `PlayerWeaponLevelUpEvent` from its XP path only). `amount` is the level to
reach; on every level-up the progress jumps to the weapon's new level and **never
decreases** — another weapon leveling below the best one, or a prestige reset, can't
lower it. Admin `/foxskills setlevel`/`addlevel` don't fire the event, so they neither
credit nor reset the quest (admin `addxp` counts: it goes through the XP path).

A weapon can already be past `amount` when the step opens (the player farmed before
reaching the quest). So when the step becomes active (quest start, previous linear step
completed, `/quests unlock` or `/quests complete`) and again on login while it is active,
the player's class weapons (hands + inventory) are read **once**, one tick later on the
player's own thread. The highest level found becomes the progress and completes the step
if it reaches `amount` (same on-complete commands and rewards as a level-up). No weapon:
the progress stays untouched. No repeating task is involved; levels set with the admin
commands above are picked up by this read. Disable it to keep the event-only behaviour:

```yaml
# config.yml
objectives:
  reach-foxskills-weapon-level:
    check-on-start: true
```

```yaml
tasks:
  weapon_level:
    task: REACH_FOXSKILLS_WEAPON_LEVEL
    display: "{status} &fMonte une arme de classe au niveau {required} &b{current}&f/&b{required}"
    args:
      amount: 10
```

Without `types`, any class weapon counts (the quest tracks the highest level reached
across all weapons). To restrict it to specific weapons, use their FoxSkills ids:

```yaml
    args:
      amount: 10
      types:
        - "katana"
```

## FoxPets `FEED_PET` and `HATCH_PET_EGG` task types

Require FoxPets ≥ 1.1.0, which fires `PetFeedEvent` and `PetHatchEvent`; the hook registers
itself when FoxPets is present (`Hooked into FoxPets for FEED_PET, HATCH_PET_EGG`).

`FEED_PET` progresses by 1 per meal FoxPets accepted and consumed. A refused meal (wrong ration,
rank S, full energy, another player's pet, a ration given to an egg that is already full) never
counts.

| Argument | Effect |
|---|---|
| `types` | pet ids (`cubee-yellow`); for a meal given to an egg, which has no pet yet, the egg type (`classic_egg`). Empty: any |
| `kind` | `RANK` (rank ration on a pet), `ENERGY` (energy food on a pet), `EGG` (ration on an egg); a list or one value. Empty: all |

```yaml
tasks:
  nourrir_familier:
    task: FEED_PET
    display: "{status} <white>Nourris ton familier <dark_gray>[<#FFF5A1>{current}<dark_gray>/<#FFF5A1>{required}<dark_gray>]"
    args:
      amount: 3
      kind: [RANK, ENERGY]
```

`HATCH_PET_EGG` progresses by 1 per hatch, as soon as the pet is given to the player. A hatch
blocked by the pet limit or failed (`egg.hatch-error`) never counts.

| Argument | Effect |
|---|---|
| `types` | egg types (`classic_egg`, `shiny_egg`). Empty: any |
| `shiny` | `true`: only a shiny pet counts, `false`: only a regular one. Absent: both |

## FoxArmors `APPLY_FOXARMORS_RUNE` and `USE_FOXARMORS_STONE` task types

Require FoxArmors ≥ 1.21.0, which fires `RuneApplyEvent` and `ItemUpgradeEvent`; the hook
registers itself when FoxArmors is present (`Hooked into FoxArmors for APPLY_FOXARMORS_RUNE,
USE_FOXARMORS_STONE`).

`APPLY_FOXARMORS_RUNE` progresses by 1 per rune actually consumed, from the inventory or the
upgrade menu. A refused rune, which the player keeps, never counts. `types` filters on the rune
id (`RuneEveil`, `RuneReversion`, `RunePreservation`); empty: any.

`USE_FOXARMORS_STONE` progresses on every paid upgrade attempt, whatever its result. An attempt
refused before payment (no stone, wrong stone, top level, not enough money) never counts.

| Argument | Effect |
|---|---|
| `types` | stone ids from `upgrade-items` (`PierrePuissance`). Empty: any |
| `outcome` | `SUCCESS`, `FAILURE`, `DESTROYED`; a list or one value. Empty: all |
| `count` | `attempts` (default): +1 per attempt; `stones`: + the stones the attempt took |

```yaml
tasks:
  pierre:
    task: USE_FOXARMORS_STONE
    display: "{status} <white>Utilise une Pierre de Puissance <dark_gray>[<#FFF5A1>{current}<dark_gray>/<#FFF5A1>{required}<dark_gray>]"
    args:
      amount: 1
      types: ["PierrePuissance"]
      count: attempts
```

## FoxRecycle `RECYCLE_ITEM` task type

Requires FoxRecycle with `FoxRecycleItemEvent` (October 2026 and later); the hook registers
itself only when FoxRecycle is present (`Hooked into FoxRecycle for RECYCLE_ITEM`). Without
FoxRecycle the type is simply not registered and AuroraQuests starts as usual; a quest or an
`item-recovery` that uses it is reported as using an unknown task type.

`RECYCLE_ITEM` progresses by 1 per item FoxRecycle actually destroyed. FoxRecycle fires one
event per item after the second confirmation click, so two items recycled in one
confirmation count twice. Cancelling, closing the menu, letting the confirmation expire or
a refused recycle (full inventory) never counts.

| Argument | Effect |
|---|---|
| `amount` | items to recycle (default 1) |
| `types` | category of the FoxRecycle rule: `ARMOR`, `JEWEL`, `OTHER`; a list or one value, any case. Empty: any |
| `mode` | `whitelist` (default) or `blacklist`, applied to `types` |
| `require-reward` | `true`: only a recycle that gave at least one reward counts (a stone, a rune...). Default `false` |

```yaml
tasks:
  recycler:
    task: RECYCLE_ITEM
    display: "{status} Recycle 2 pièces &#c2c2c2[&e{current}&#c2c2c2/&e{required}&#c2c2c2]"
    args:
      amount: 2
      types: ["ARMOR", "JEWEL"]
      require-reward: false
```

It also works as an `item-recovery` trigger, with the same arguments:

```yaml
item-recovery:
  bon_recyclage:
    after: parler_forgeron
    until: rendre_bon
    item: { material: "PAPER", custom-model-data: 880200 }
    trigger:
      task: RECYCLE_ITEM
      types: ["ARMOR"]
    on-recover:
      - "[console] nexo give bon_recyclage 1 %player_name%"
```

To make the first try of a tutorial step always give a stone, run FoxRecycle's guarantee
command when the step starts, e.g. in the `on-complete` of the previous task:
`[console] fr guarantee %player_name% 1`.

## One activity per roll: quest `tags` + `avoid-duplicate-tags`

A pool that rolls several difficulties picks each one independently, so an activity that
exists at several tiers — fishing 10, 30 and 120 — regularly comes out twice on the same
day. Both counters then advance together, which shortens the day and flattens its variety.

Tag the quests by activity, switch the option on in the pool, and two quests sharing a tag
can no longer be rolled together:

```yaml
# quest_pools/<pool>/config.yml
avoid-duplicate-tags: true

# quest_pools/<pool>/quests/daily_peche_30.yml
name: "Le fond du filet"
difficulty: "medium"
tags:
  - peche
```

Rules and guarantees:

- `tags` is an optional list, empty by default. A quest may carry **several** tags (a
  two-objective quest), and **all** of them block the other difficulties once it is picked.
- Tags are normalized at parse time: lowercased and trimmed, so `Peche`, `peche` and
  ` PECHE ` are the same tag. Nothing compares a raw tag anywhere else.
- A quest **without** tags never enters an exclusion: it stays pickable and blocks nobody.
- **The player always gets the promised number of quests.** If a difficulty cannot be
  filled without reusing a tag, the remaining slots are filled from the same candidates
  with the tags ignored, and a `debug` line names the pool, the difficulty and how many
  quests were picked despite a conflict — the sign that the pool is too small or its tags
  too broad. The fallback never picks the same quest twice; only a tag is duplicated.
- Difficulties are served **from the least supplied to the most supplied** (ties broken
  alphabetically on the difficulty id), not in `difficulties:` declaration order: the
  difficulty with the fewest candidates would otherwise be systematically starved by the
  exclusions the others posted. The order is stable and reproducible across restarts.
- Only candidates that pass the usual filter take part, so a quest that can't be started
  right now neither rolls nor blocks a tag.
- `global` pools don't roll and are untouched.
- **No config migration needed**: the key defaults to `false` in code as well as in the
  shipped config, so a pool config written before this key existed — an already-migrated
  server config included — keeps rolling exactly as it did. Both keys reload live with
  `/quests reload`; new tags apply to the next roll, no restart.

## Skip a head task already passed: `skip-if-later-progress` (2.2.7)

Lets a task be inserted at the head of a quest players are already in (for example a level gate
"Atteins le niveau d'aventure X") without sending them back to it.

```yaml
tasks:
  niveau:
    task: ...            # any objective type
    skip-if-later-progress: true
  parler_laura:
    ...
```

When the quest starts (first start, login, reload), every task flagged `skip-if-later-progress: true`
that is not completed yet is completed **silently** (no `on-complete` commands, no task rewards, no
announcement) if any later task of the quest is completed or has progress. Otherwise the player goes
through it normally. If the skip leaves nothing to do, the quest is completed.

Note: a player still on the first original task with no progress at all is treated like a new
player and goes through the flagged task.

## Daily combat tasks scaled to the player (2.3.0)

### `filters.not-grey`: only mobs of the player's level count

```yaml
tasks:
  chasse:
    task: KILL_MOB          # also ENTITY_LOOT and DEAL_DAMAGE
    display: "Tue {required} monstres de niveau {min_mob_level} ou plus"
    args:
      amount: 20
      types: [ ... ]
    filters:
      not-grey: true
```

A mob is "grey" (too weak, does not count) when its level is below `playerLevel - gap`,
`gap = base-gap + max(0, (playerLevel - start-level) / every)` (`config.yml` → `grey-mobs`,
defaults 5 / 30 / 10). Mobs at or above the player's level always count. The mob level is read
from its id with `grey-mobs.level-pattern` (default `_Niv(\d+)$`, MythicMobs internal name); a
mob without level always counts. Player level = AuroraLevels.

- `KILL_MOB` and `DEAL_DAMAGE` check the mob killed / hit. `ENTITY_LOOT` checks the mob that
  dropped the item (MythicMobs drops included), counted when it drops.
- Token `{min_mob_level}` in a task display: lowest level that counts for the viewing player.

### `amount-mob-hp`: target that grows with the level

`args.amount-mob-hp: 10` (without `amount`) sets the target to 10 × the GDD HP of a mob of the
player's adventure level (`50 × (1+N/30)² × (1+0.024N) × (1+7(N−1)/119)`), read when the quest
is loaded and recomputed on each AuroraLevels level-up while the task runs (progress kept). For `DEAL_DAMAGE`: "deal the damage of 10 mobs of your level".

### `args.reset-on-death: true`

Any task: its progress starts over when the player dies ("kill 20 without dying").

### `args.skill-only: true` (KILL_MOB)

Only MythicMobs kills whose killing blow is a player-cast MythicMobs skill (a spell) count:
the mob must have been hit by the player's skill within 1.5 s of its death.

## Step effects (`effets:`) and the JUMP objective (2.4.0)

A task can carry an `effets:` block: what the step shows **to the player who is at it, and to
nobody else**, drawn by the plugin through the server API. No command is run, so nothing is
echoed to the console or to the operators' chat ("Displaying particle..."), and other players
never see it.

```yaml
tasks:
  suivre_traces:
    task: RUN_COMMAND          # any objective
    effets:
      jusqu-a: vaincre_louveteaux   # optional: stays on until this later task is completed
      traces:                       # a path on the ground
        sang:
          monde: worlds_edynn
          points: ["-10401.5 -9708", "-10399 -9718", "-10406.5 -9776"]   # "x z" or "x y z"
          pas: 2                    # one spot every 2 blocks
          quinconce: 0.45           # spots shifted left then right, like footsteps
          sol: hauteur              # put on the highest solid block (leaves ignored), or: aucun
          hauteur: 0.15             # lift above the ground
          particule: dust
          couleur: "#8C0505"
          taille: 1.3
          nombre: 4
          ecart: [0.25, 0.02, 0.25]
          periode: 20               # ticks (counted in steps of 10)
          distance: 48              # only spots this close to the player are drawn
      particules:                   # a burst at one place
        gouttes:
          monde: worlds_edynn
          position: "-10404.5 8.9 -9778.5"
          particule: dust
          couleur: "#990000"
          taille: 0.8
          nombre: 3
          ecart: [0.25, 0.3, 0.25]
      hologrammes:                  # a text shown to this player only
        tobin:
          monde: worlds_edynn
          position: "-10404.5 10.4 -9778.5"
          lignes: ["&fᴘɴᴊ", "<#C98A4B>Tobin", "&8~ <#c2c2c2>Éclaireur blessé &8~"]
          echelle: 1.25
          luminosite: 15
          ombre: true
          fond: transparent         # or "#AARRGGBB"
          pour-toujours: false      # true: stays after the step and after the quest (2.5.2)
      au-debut:                     # once, when the player reaches the step
        titre: "<#FFD968><b>MÉDOR TE SUIT"
        sous-titre: "<#FFF5A1>Promène-le dans Lysval"
        fondu-entree: 8
        duree: 50
        fondu-sortie: 16
        actionbar: "<#FFF5A1>Nouvelle étape"
        son: "orylium_sounds:collect"
        volume: 1.0
        pitch: 1.2
        delai: 0
```

- **Who sees it.** Particles go through `Player#spawnParticle` (that player only). A hologram is
  a `TextDisplay` spawned hidden (`setVisibleByDefault(false)`, not persistent) and shown with
  `Player#showEntity` to each player at the step, then hidden when he leaves it.
- **When.** Lasting effects (traces, particles, holograms) run while the step is the current
  one, or until the task named by `jusqu-a` is completed. A hologram with `pour-toujours: true`
  appears when the player reaches its step and then stays for him for good: later steps, quest
  finished, reconnections and shard switches included (2.5.2). It is gone again only if the
  quest is reset. Used for the name plate (« ᴘɴᴊ » + name) of quest NPCs that stay once met. `au-debut` plays when the player
  reaches the step in his session (previous task completed, or first start of the quest), never
  again on a reconnect or a shard switch.
- **Cost.** One global timer every 10 ticks hands each online player to his own scheduler
  (Folia); only the quests in progress are read, only spots within `distance` are drawn, and
  the ground height of each trace spot is read once and cached.
- **Several shards.** Nothing is stored: everything is derived from the step the player is
  at, which Aurora already shares between shards. On arrival the effects come back as soon as
  the profile is loaded (FoxNexus `PlayerSyncReadyEvent` in network mode).

### JUMP

Counts the player's jumps while the task is active (`PlayerJumpEvent`). The count is quest
progress, so it follows the player to another shard, unlike the vanilla jump statistic.

```yaml
sauter_medor:
  task: JUMP
  display: "{status} Saute 20 fois avec &#FFF5A1Médor &#c2c2c2[{current}/{required}]"
  args:
    amount: 20
```

## No more vanilla console commands in quests (2.6.0)

Vanilla commands run by the console (`title`, `playsound`, `particle`, `tag`, `clear`) are echoed
to every operator (« [Server : …] ») and to the console. 2.6.0 gives each of them a native
replacement that goes through the server API, to the player alone.

### `effets: a-la-fin:` and tags in `au-debut` / `a-la-fin`

`a-la-fin` takes the keys of `au-debut` (titre, sous-titre, fondu-entree, duree, fondu-sortie,
actionbar, son, volume, pitch, delai) and plays once when the task is completed in the
player's session, before its `on-complete` commands. Both moments also take player tags,
applied at once (before anything that may test them), the delay applies to the rest only:

```yaml
vaincre_pouletto:
  effets:
    a-la-fin:
      titre: "&#FFD968&lMONTURE DÉBLOQUÉE"
      sous-titre: "&#FFF5A1Pouletto est à toi."
      son: orylium_sounds:collect
      marques-retirer: [q14_combat]
      marques-ajouter: [q14_retour]
```

Tags are vanilla scoreboard tags (MythicMobs `hastag` reads them); FoxNexus' `scoreboard-tags`
module carries them between shards.

### Action lines

Registered in AuroraLib's command dispatcher, so they work wherever AuroraQuests runs a command
line (`on-complete`, `on-progress`, `on-start`, command rewards):

| Line | Replaces |
|---|---|
| `[titre] Titre \| Sous-titre \| 8 50 16` (sub-title and times optional) | `title … times/subtitle/title` |
| `[marque] ajouter q14_combat` / `[marque] retirer q14_piste` (several allowed) | `tag … add/remove` |
| `[retirer-objets] mythicmobs:q14_clochette 1 nexo:cuir_tanne 2 cmd:880222 4` (no amount = all, fewer is fine) | `clear …` |
| `[son] orylium_sounds:collect 1 1.2` (resource-pack sounds too) | `execute at … run playsound` |
| `[particule] cloud 25 0.6 0.4 0.6 0.05` (count, spread x y z, speed; seen by the player alone) | `execute at … run particle` |
| `[particule] dust 30 0.4 0.4 0.4 0 couleur=#FF77AA taille=1.2 devant=2` (2.6.1 options, see below) | `execute … anchored eyes … ^ ^ ^2` |

AuroraLib's own `[actionbar]`, `[message]`, `[permission]` and `[take-items]` stay available.

`[particule]` options (2.6.1), all optional, in any order after the numbers:

| Option | Effect |
|---|---|
| `couleur=#RRGGBB` | colour of `dust` (white by default) |
| `taille=1.2` | size of `dust` |
| `objet=bone` | material of `item` and block particles (`block`, `falling_dust`…) |
| `devant=2` | that many blocks in front of the eyes, like `anchored eyes … ^ ^ ^2` |
| `hauteur=1` | height above the feet when `devant` is absent (1 by default) |

### `/quests action <player> <line>`

Runs one action line for a player from the console or another plugin (LuxDialogues,
MythicMobs `command{}`), e.g. `aquest action %player_name% [retirer-objets] mythicmobs:q14_clochette 1`.
A plugin command: nothing is echoed. Silent when the player is not on this shard. Permission
`aurora.quests.admin.action`.

In MythicMobs, prefer the native mechanics, which need no command at all: `sound{}` and
`particles{}` with an `audience`, `title{}`, `actionmessage{}`, `addtag` / `removetag`.

## Bonus quests by permission: `bonus-quests` + `bonus-display-area` (2.5.0)

A timed-random pool (e.g. `daily`) can give some players more quests than its `difficulties:`
quotas, by permission:

```yaml
# quest_pools/daily/config.yml
bonus-quests:
  - permission: aurora.quests.daily.bonus.1
    difficulty: normale   # difficulty the extra quest is drawn from
    amount: 1             # optional, default 1

menu:
  display-area: [ 10, 12, 14, 16 ]
  bonus-display-area: [ 22 ]   # optional: slots of the bonus quests
```

- Every entry whose permission the player holds adds `amount` quests of `difficulty`; entries stack.
- The bonus quests are drawn at the same roll as the others, **after** the base roll, which is
  left exactly as it was: never the same quest twice, and with `avoid-duplicate-tags: true` the
  tags of the base roll count as used (same fallback as the base roll if the pool is too small).
- The permission is read **at roll time**. A player who gets it during the period receives his
  bonus quest at the next roll; a player who loses it keeps the current one until the next roll.
- The roll stores the bonus part under `rolled.<pool>.bonus` in the player data. That key is only
  written when there is a bonus, and an absent key means "no bonus": existing data is untouched.
- Menu: with `bonus-display-area`, the bonus quests go to those slots (same on every page, outside
  pagination); a bonus slot with no quest is left untouched so the filler or a custom item shows.
  Without it, bonus quests are listed with the others in `display-area`.
- Without `bonus-quests` (or without the permission), nothing changes.

## `ENTER_WORLD` counts the world the player is already in (2.6.2)

`ENTER_WORLD` used to count only `PlayerChangedWorldEvent`. A player sent to another server
(FoxNexus transfer, e.g. `/guilde tp` from a channel to the guild server) joins straight into the
target world: no world change happens there, so the task never completed.

- When the task becomes active (quest started, previous task done, or profile loaded after a join
  or a transfer), the player's current world is checked once, one tick later. Being in one of the
  `types` worlds completes the task.
- `types` matches world names case-insensitively (`Realms_normal` also matches `realms_normal`).
- Nothing to change in the quest files.

## `ENTITY_LOOT` counts MythicMobs FANCY drops (2.6.3)

With `DropMethod: FANCY` (Orylium's mobs: `Lootsplosion`, `PerPlayerDrops`, `ClientSideDrops`),
MythicMobs spawns each item on its own, per player, outside of the death event drop list, and
`PreventOtherDrops` empties that list. `MythicMobDeathEvent.getDrops()` was therefore always
empty and an `ENTITY_LOOT` task never moved on these mobs.

- For a FANCY mob, the items are now read from `MythicMobLootDropEvent`: one loot bag per player
  with `PerPlayerDrops` (one per damager), one for the killer otherwise.
- Same rule as MythicMobs: a player under the mob's `RequiredDamagePercent` gets no item and no
  progress. Money, experience and command drops are not items and do not count.
- Counted when the items drop, like before (`filters.not-grey` still checks the mob).
- Mobs in `VANILLA` keep the old path (death event drop list), so nothing is counted twice.
- Nothing to change in the quest files.

## XP and level tasks only count the player's own gains (2.6.4)

`GAIN_AURORA_XP`, `GAIN_AURORA_LEVEL` and `KILL_LEVELLED_MOB` listen to events that are not Bukkit
`PlayerEvent`s, so `Objective.onEvent` does not filter them by player. Their handlers had no check
of their own: the gains of every player on the server moved the task of everyone who had it. The
daily "Montée en puissance" (150 adventure XP) could complete right after joining.

- The three handlers now ignore the gains of other players.
- Any new objective on an event that does not extend `PlayerEvent` must do this check itself.
- Nothing to change in the quest files. Progress already counted is not removed.

## Reward for finishing the whole roll: `on-all-completed` (2.7.0)

A timed-random pool can reward the player who finishes every quest of the current roll:

```yaml
# quest_pools/daily/config.yml
on-all-completed:
  message:
    - "&aToutes tes quêtes du jour sont finies !"
  commands:
    - "[console] realmsadmin flytime add {player} 15m"
```

- Paid once per reset period (`reset-frequency`), right after the last quest's own reward. A
  mid-period reroll or an admin reset does not pay it a second time.
- Quests from `bonus-quests` are not required: a player with a bonus quest is paid as soon as the
  base quests are done.
- Placeholders: `{player}`, `{pool}`, `{pool_id}`, plus PlaceholderAPI. Commands use the same syntax
  as `on-complete`.
- The payment date is stored in the player data under `all_completed.<pool>`, before the commands
  run. It follows the player between servers like the rest of the quest data.
- A player who had already finished everything when the key was added is paid from the next roll on.
- Global pools ignore the key. Without it, nothing changes.
