# Contributing

This is the **ProLinux fork** of LunaGC-Renewed - a self-hosted Genshin Impact 7.0.0 server. The goal is
behaviour that matches **official Genshin 7.0** as closely as possible.

## Reporting a bug
Open an issue with the **Bug report** template. The most useful reports include:
- clear steps to reproduce,
- your Adventure Rank / World Level and the quest/activity/domain involved,
- a snippet of the server log from around when it happened (scrub account tokens),
- the server/resources commit, and how you installed it.

## Requesting or implementing a feature
Use the **Missing or incorrect feature** template and link the official wiki or gameplay footage that shows
the intended behaviour.

## Pull requests
- Keep changes scoped and match official 7.0 behaviour.
- Build with `./gradlew jar` and confirm the server starts with no new errors.
- Describe what you changed, why, and how you tested it (the PR template covers this).

## Setup / build
This repo is the **server** only. To run it under Linux/Wine, use the
[ProLinux Toolkit](https://git.wyrd.games/oroborius/ProLinux-Toolkit) and
[GI-PS-Launcher](https://git.wyrd.games/oroborius/GI-PS-Launcher). Upstream is
[Merprose2/LunaGC-Renewed](https://github.com/Merprose2/LunaGC-Renewed).
