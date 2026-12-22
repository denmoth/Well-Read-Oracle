<p align="center"><img src="src/main/resources/well_read_oracle.png" alt="Well-Read Oracle logo" width="200"></p>
<h1 align="center">Well-Read Oracle</h1>

<div align="center">
    <a href="https://www.curseforge.com/minecraft/mc-mods/well-read-oracle"><img alt="curseforge" height="56" src="https://cdn.jsdelivr.net/npm/@intergrav/devins-badges@3/assets/cozy-minimal/available/curseforge_vector.svg"></a>
    <a href="https://github.com/denmoth/Well-Read-Oracle"><img alt="github" height="56" src="https://cdn.jsdelivr.net/npm/@intergrav/devins-badges@3/assets/cozy-minimal/available/github_vector.svg"></a>
    <a href="https://discord.gg/BCXqNfPnSh"><img alt="discord" height="56" src="https://cdn.jsdelivr.net/npm/@intergrav/devins-badges@3/assets/cozy-minimal/social/discord-plural_vector.svg"></a>
    <a href="https://ko-fi.com/denmoth"><img alt="ko-fi" height="56" src="https://cdn.jsdelivr.net/npm/@intergrav/devins-badges@3/assets/cozy-minimal/donate/kofi-singular_vector.svg"></a>
</div>

Addon for [Oracle Index](https://modrinth.com/mod/oracle-index). On its own Oracle Index knows the wikis that mods bring along, and most mods bring
none. With this addon it has read your whole pack.

Open the search of Oracle Index and ask the way you would ask a friend. It looks through Ponder scenes, items with
their recipes, books of mods (you don't need the books themselves) and pages about the mods from Modrinth and GitHub.

<img src="media/search.png" alt="The search is asked what to feed a dragon, and finds Tamed Dragons and Dragon Meal" width="420">

Ask in the language you play in. If you use another one, it is learned on the spot and remembered. That works less well
than the language of the game, but it does work. Here is the same question in Ukrainian, in an English game:

<img src="media/ukrainian.png" alt="The same question in Ukrainian also finds Tamed Dragons first" width="420">

Items get a page with everything they are made of and used for.

![The page of the Mechanical Mixer: a crafting grid, two more recipes and a list of uses](media/page.png)

The first time in a big pack takes about five minutes of reading in the background, at the cost of some FPS. After that
only new pages are read. The model takes about 130 MB of memory while you ask, and leaves after two minutes without
questions.

Your questions never leave your computer. To find pages about your mods, it sends hashes of the mod files to Modrinth,
the way launchers do it, and downloads wikis from GitHub. You can turn that off in the config, along with any kind of
page you don't want to see.

Translations are listed in [LANGUAGES.md](LANGUAGES.md).

## What you need

- Minecraft 1.21.1
- NeoForge 21.1+
- [Oracle Index](https://modrinth.com/mod/oracle-index) 1.4.1+

Only the client needs it. It does nothing on a server, but the server won't crash.

Get it from [CurseForge](https://www.curseforge.com/minecraft/mc-mods/well-read-oracle) or
[Releases](https://github.com/denmoth/Well-Read-Oracle/releases).

## Building

You need Java 21. Run `./gradlew build`, and the jar ends up in `build/libs`. The first build downloads the model, 135 MB.

## Something's wrong?

[Leave an issue](https://github.com/denmoth/Well-Read-Oracle/issues). If the game crashed, attach the crash report.

The search model is [multilingual-e5-small](https://huggingface.co/intfloat/multilingual-e5-small).

[MIT](LICENSE). Not affiliated with Rearth or the authors of the mods it reads.
