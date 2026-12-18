# Crossworlds

<p align="center">
  <strong>One platform. Many worlds. Your games.</strong>
</p>Crossworlds is an open-source Android gaming platform built around a simple idea: games shouldn't be confined to the devices they were originally made for.

The project aims to bring games from different platforms and engines into one place on Android. Import your own game files, configure how you play, and keep your games, controls, and settings organized through a shared interface.

We're starting with GameMaker, but Crossworlds is intended to grow well beyond a single engine.

---

## The Vision

Different games. Different engines. Different ways to play.

Crossworlds aims to bring them together without requiring a separate application and interface for every game.

The long-term goal is a flexible Android platform with dedicated runtimes for different engines, shared controls, game-specific profiles, and a library that keeps everything in one place.

## Where Development Begins

Our first target is Undertale for PC.

We're investigating the Butterscotch GameMaker runtime as the foundation for Android support, alongside suitable Undertale-specific optimizations from Cinnamon.

The immediate priority is getting the game to load and run reliably. Once that foundation is established, development can move toward controls, saves, customization, and broader compatibility.

## Engine Support

| Engine / Target | Status |
|---|---|
| GameMaker | Initial development |
| Undertale PC | First compatibility target |
| Deltarune PC | Planned |
| Other GameMaker games | Planned |
| RPG Maker | Future development |
| Unity | Future development |
| Additional engines | Under consideration |

These are development targets, not claims of existing compatibility.

## What We're Building Toward

A Library for Your Games

- Import and organize your own game files.
- Keep individual game profiles and settings.
- Customize game names and icons.
- Manage configurations from one central library.

## Controls That Feel Right

- Virtual D-pad and joystick.
- Fully configurable action buttons.
- Adjustable size, opacity, position, and rotation.
- Left-handed and right-handed layouts.
- Per-game control profiles.
- Custom RGBA colors.
- Import and export control configurations.
- External controller support.

## Make It Your Own

- Light, dark, and system themes.
- Custom accent colors.
- Backgrounds and wallpapers.
- Grid and list library layouts.
- Adjustable artwork sizes.
- Interface density and section customization.

## Tools While You Play

- Quick-access in-game settings.
- Real-world clock.
- Session and total playtime tracking.
- Local save management.
- Local achievements where supported.
- Runtime-supported gameplay and debugging options.

## Built to Expand

- Shared interface and settings across engines.
- Reusable touchscreen controls.
- Dedicated engine integrations.
- Engine-specific compatibility handling.
- Individual game configurations.
- An architecture that can accommodate additional runtimes.

## Development Roadmap

Phase 1 — Runtime Foundation

- [ ] Audit the Butterscotch Android runtime.
- [ ] Investigate Cinnamon's Undertale-specific optimizations.
- [ ] Establish the Android runtime integration.
- [ ] Implement game file detection and validation.

Phase 2 — First Game Compatibility

- [ ] Load Undertale PC game files.
- [ ] Establish reliable game execution.
- [ ] Test rendering and graphics.
- [ ] Test audio playback.
- [ ] Implement keyboard and controller input.
- [ ] Test compatibility across supported game versions.

Phase 3 — Crossworlds Platform

- [ ] Build the game library.
- [ ] Implement individual game profiles.
- [ ] Develop customizable touchscreen controls.
- [ ] Add external controller support.
- [ ] Implement local save management.
- [ ] Add interface customization.
- [ ] Develop the in-game settings menu.

Phase 4 — Expand GameMaker Support

- [ ] Improve general GameMaker compatibility.
- [ ] Investigate Deltarune PC compatibility.
- [ ] Test additional GameMaker games.
- [ ] Document supported versions and known issues.

Phase 5 — Additional Engines

- [ ] Research RPG Maker runtime integration.
- [ ] Develop RPG Maker support.
- [ ] Research Unity runtime integration.
- [ ] Develop Unity support.
- [ ] Investigate additional engine integrations.

Phase 6 — Long-Term Improvements

- [ ] Local achievements where supported.
- [ ] Playtime tracking and statistics.
- [ ] Additional control customization.
- [ ] Performance and memory optimizations.
- [ ] Expand device compatibility.
- [ ] Community testing and documentation.

Roadmap note: Checking a task means the work has been completed and tested, not simply started. Milestones and priorities may change as development progresses.

## Runtime Foundations

These are the initial projects being investigated:

- "Butterscotch" (https://github.com/ButterscotchRunner/Butterscotch) — An open-source GameMaker runtime.
- "Cinnamon" (https://github.com/Project-Sunshine-Native/cinnamon-runner) — A related runtime being investigated for Undertale-specific improvements.

Their original authorship, copyright notices, and licensing requirements will be respected. Incorporated components and modifications will be documented accordingly.

## Disclaimer

Crossworlds is an independent, community-developed software project. It is not affiliated with, endorsed by, sponsored by, or officially connected to any game developer, publisher, engine developer, or trademark owner.

Names such as Undertale, Deltarune, GameMaker, RPG Maker, and Unity are used solely to identify games, engines, and compatibility targets. All trademarks, copyrights, and other intellectual property belong to their respective owners.

Crossworlds does not provide, host, distribute, or include commercial game files, copyrighted game assets, music, or proprietary game data. Users must supply their own legally obtained files.

Users are responsible for ensuring that their use of imported game files and Crossworlds complies with applicable laws, licenses, and terms of service. Crossworlds does not grant permission to bypass licensing restrictions, distribute unauthorized copies, or infringe third-party rights.

Compatibility is not guaranteed. Certain games, versions, features, or devices may not work correctly. Development builds may contain bugs, instability, or risk of data loss. Keep backups of important saves.

Crossworlds is provided on an as-is basis, without warranties or guarantees of any kind, to the extent permitted by applicable law.

## License

Crossworlds is intended to use the GNU Affero General Public License v3.0 (AGPL-3.0).

Third-party components may have separate licensing terms. Their original notices and applicable license requirements must be respected.

See "LICENSE" (LICENSE) for the applicable license text.

---

<p align="center">
  <strong>CROSSWORLDS</strong><br>
  <em>Your games. Your worlds. Your way.</em>
</p>
