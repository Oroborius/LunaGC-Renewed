# What this fork changes from upstream LunaGC-Renewed

This repository is a fork of **[Merprose2/LunaGC-Renewed](https://github.com/Merprose2/LunaGC-Renewed)**
(imported at upstream commit `136c3f1`). It uses the upstream
**[LunaGCR-Resources](https://github.com/Merprose2/LunaGCR-Resources)** as is. Nearly everything that makes this
server work comes from upstream, LunaGC and Grasscutter before it. Huge thanks to Izikiwi and to everyone who
worked on those projects.

This fork has one goal: getting Genshin Impact **7.0** to behave like the official game, system by system. It
also adds first-class **Linux** support through the [ProLinux Toolkit](https://github.com/Oroborius/ProLinux-Toolkit)
and [GI-PS-Launcher](https://github.com/Oroborius/GI-PS-Launcher). Fixes land as ordinary, small commits, so
anything useful can be picked up upstream.

**So far:** about 265 commits on top of upstream and 35 tracked issues closed. Most issues were reported by
**asterssh**, with logs and locations from **Empyrialist**. The list below is grouped by area, in plain game
terms. For the exact change, see the [commit history](https://github.com/Oroborius/LunaGC-Renewed/commits/main).

---

## Saves and stability
- Progress is no longer lost on relog: logging out always saves, and a slow save is waited for.
- Players log back in on solid ground, not in water or mid-air.
- Drowning no longer softlocks; the character is downed and the party recovers normally.
- Database writes for each player are serialized, so overlapping updates can't overwrite each other. This covers
  discoveries, co-op history and quest maps.
- Shops, banners and quests load only after game data is ready.

## Quests and story
- Every quest step whose accept condition is met now starts. Steps fail or finish correctly when you leave an
  area, when the whole party falls, or when any of their fail conditions is met.
- Quest region triggers fire from the right region and work for newly started quests. Reach-the-spot steps
  finish if you're already there.
- Quest rollbacks, waypoint lock and hide, open-state changes and quest maps stay consistent when login and quest
  events overlap.
- Story chapters wait for the required Adventure Rank. Ascension quests unlock when they should.
- Story domains and trials restore your regular party (including outfits and trial characters) afterwards.
- Mondstadt Prologue:
  - map progress recovers after the temple quests
  - exploration gates release
  - Stormterror spawns after the arena cutscene
  - the Holy Lyre repair steps work
  - Cecilia Garden rises when its monument is activated
- Liyue: Xiangling's cooking lesson gives the Jade Parcels recipe, and the Light Guiding Ceremony seals stay
  responsive. Katheryne's services open after the Guild introduction.
- Lupus Boreas spawns, and the story fight is separate from the weekly boss.
- Story bosses show the right names (Childe, La Signora and others), and Signora's phase transition runs.
- Scripted cutscenes, camera looks, galleries, reminders and eye points work.

## World and exploration
- **Statues of the Seven:** offerings require payment, level up properly and reveal the map. Their dialogue is
  restored at Chenyu Vale, Stormterror's Lair and Qingyun Peak.
- **Shrines of Depths:** they open with the matching key, stay open, and their chests pay out once.
- **Chests:** claimed puzzle chests no longer respawn, and opened chest state is saved. Chest loot no longer
  includes Fates or 5★ items.
- **Puzzles and areas:**
  - Taishan Mansion lanterns
  - the Hidden Palace of Zhou Formula
  - Into the Fray waves at Dadaupa Gorge
  - exploration encounters
  - moving platforms
  - the Sea Lantern parkour
  - the Solar Isotoma platform
- **Gliding exams:** Amber's gliding courses and their checkpoints, timers and retries.
- **Collectibles:** Oculi and collectibles play the pickup animation and stay collected. Energy orbs pick up
  silently again, and wood is collected when you strike trees.
- **Waypoints and map:** Portable Waypoints work. Map pins are kept apart by scene and layer, and the Volkodlak
  Tundra entry waypoint unlocks.
- **Natlan:** phlogiston pickups and recovery areas are restored.
- **Revival:** after a party wipe the team revives at the nearest waypoint, alive.
- **Discoveries:** NPCs and monsters you discover are remembered.

## Domains, bosses and combat
- **Ley Line Outcrops:** they rotate daily and expired ones get replaced. Rewards and markers are correct, and the
  weekday domain options work.
- **Domains:**
  - retry or leave after a defeat, with the correct cause shown
  - restarts get a real reply
  - clear time is correct
  - Adventure Rank requirements are enforced and cleared properly
  - resin is kept when rewards are empty
- **Spiral Abyss:** selected teams and benedictions apply. Floor unlocks, chamber bounties, star rewards, Spire
  access and rotation resets work.
- **Imaginarium Theater:** the lobby, the Fantasia Tome, party selection, the opening act, advancing between acts
  and a safe return.
- **Bosses:** scripted boss rewards are tracked per player, and boss names show correctly.
- **Party buffs:** Fervent Flames and Soothing Water apply.

## Wishes
- Banner phases from 6.2 to 6.7, plus 7.0.2, are in rotation. Chronicled Wish (Liyue) uses the official odds.
- Epitomized Path:
  - guaranteed at one Fate Point
  - stays visible after a wish
  - is cleared when its banner phase ends
- Beginner Wish progress is kept separate, and Noelle is guaranteed.
- Constellation caps apply within ten-pulls, and Wish Details shows the item pools and base rates.
- Event Wish windows are respected, and Wish history pages render properly.
- Starglitter Exchange sells the monthly rotating characters and weapons.
- Banner data overhaul and cleanup contributed by **asterssh** (PRs #13, #14).

## Progression and economy
- **Adventure Rank and World Level:** reward eligibility is validated, ascension quest gating works, and World
  Level can be lowered and restored.
- **Ascension:** characters and newer weapons use the correct ascension materials, including Ineffa, Flins and
  Columbina.
- **Crafting and forging:** crafting reports yields and checks bag space. Forging orders, budget and results
  match official. Condensed Resin follows current rules, and you can choose it at Petrified Trees.
- **Cooking:** recipes and proficiency, specialty dishes, Suspicious-dish achievements, the fullness cap and
  using healing food at full HP.
- **Processing and expeditions:** ingredient processing timers and collection work. Expedition routes, regional
  passives and reward claims are restored.
- **Battle Pass:** missions reset, point and level caps apply, levels can be bought with Primogems, and rewards
  are kept after invalid claims.
- **Commissions and reputation:**
  - daily commissions reset at 04:00 and open per region through Katheryne
  - balloon commissions (Dangerous Haul, Safe Conduct) work
  - single-wave commissions no longer go missing
  - the commission bonus gives the real rewards
- **City Reputation:** bounties, weekly requests and level rewards are restored.
- **Achievements and Handbook:** achievements the client reports are tracked, as are scene-script, gadget, item
  and ascension achievements. The Adventurer Handbook unlocks chapters in order, counts goals live and fills its
  Domains page.
- **Shops, mail and items:**
  - recurring and lifetime stock limits
  - availability windows
  - payment validation
  - inbox IDs and expired mail claims
  - shared item cooldowns
  - artifact main-stat checks
  - the Artifact Transmuter and the Parametric Transformer

## Serenitea Pot
- First-time realm selection and entry, Trust and rank rewards, furnishing creation slots, the housing editor and
  arrangement saves, Realm Depot exchanges, realm music, and kicking guests.

## Characters and profiles
- Columbina can attack and use skills in the world, and her ability list is restored.
- Character stories and voice lines unlock under their real conditions. Constellation-locked abilities are held
  back only when they should be.
- Showcase builds, constellation counts and namecards (friendship 10) display correctly.
- Cosmetic and weapon compatibility are checked when equipping.

## Events and activities
- Fishing stocks and casts, the music game, Wind Field, Fighting Stage, the Ley Line Challenge and the Casket of
  Tomes starter deck.

## Co-op
- Co-op parties are preserved when leaving, and joining applies the host world's pause state. Recent co-op
  players and the Friends menu work.

## 7.0 client compatibility
- Several network messages now use the 7.0 layout:
  - event schedule
  - chapter states
  - activity info
  - emoji collection
  - blacklist
  - crafting data
  - Archive kill counts
  - Chronicled Wish panel
- Server announcements reach the client, and the UID watermark applies.

## Linux and tooling (outside this repo)
- **[ProLinux Toolkit](https://github.com/Oroborius/ProLinux-Toolkit):** client patch, Wine/Proton runtime and
  server build recipe for running 7.0 on Linux.
- **[GI-PS-Launcher](https://github.com/Oroborius/GI-PS-Launcher):** a Windows and Linux launcher that sets up
  the game, applies the patch, and builds, runs and updates this server for you.

---

Known gaps and open bugs: so far, nearly all reports have been tracked on the fork's original home,
[git.wyrd.games](https://git.wyrd.games/oroborius/LunaGC-Renewed/issues). GitHub is now the main repository and
takes [issues](https://github.com/Oroborius/LunaGC-Renewed/issues) as well. Reports with steps, your AR and quest
state, and a server-log snippet help the most.
