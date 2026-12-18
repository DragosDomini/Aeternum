# Crossworlds

An Android gaming platform for games you bring yourself.

Crossworlds is an open-source project aiming to make games originally developed for PC and other platforms playable on Android devices.

The idea is simple: bring your own game files, import them into Crossworlds, and play through a unified interface with configurable controls, game profiles, and other platform features.

Crossworlds is being developed with support for multiple game engines in mind. Rather than focusing on a single game or engine, the goal is to build a platform that can grow as new runtimes and compatibility layers are added.

Development

Development is starting with GameMaker, using the PC version of Undertale as the first compatibility target.

The initial work involves adapting the Butterscotch runtime for Android and investigating suitable Undertale-specific improvements from Cinnamon.

The first milestone is getting the game loading and running reliably. Additional features will follow once the underlying runtime is working properly.

Planned Engine Support

Crossworlds is intended to support multiple engines over time.

Engine| Status
GameMaker| Initial development
Undertale PC| First compatibility target
Deltarune PC| Planned
Other GameMaker titles| Planned
RPG Maker| Future development
Unity| Future development
Other engines| Under consideration

These are development goals, not a list of currently supported games. Compatibility will depend on the runtime, game version, and Android device.

Planned Features

Game Library

- Import your own game files.
- Organize games in a central library.
- Individual game profiles and settings.
- Custom game names and icons.
- Game-specific configurations.

Touch Controls

- Virtual D-pad and joystick.
- Configurable action buttons.
- Adjustable size, opacity, and position.
- Button rotation and visibility options.
- Left-handed and right-handed layouts.
- Individual control profiles for each game.
- Custom RGBA colors.
- Import and export control configurations.
- External controller support.

Interface

- Light, dark, and system themes.
- Custom accent colors.
- Background and wallpaper customization.
- Grid and list library layouts.
- Adjustable artwork sizes.
- Customizable interface density.
- Reorderable sections.

In-Game Tools

- Quick-access settings menu.
- Device clock.
- Session and total playtime tracking.
- Local save management.
- Local achievements where supported.
- Additional runtime-supported gameplay and debugging options.

Multi-Engine Support

- Shared interface and settings.
- Reusable touchscreen controls.
- Separate engine integrations.
- Engine-specific compatibility handling.
- Per-game settings and profiles.
- Expandable runtime architecture.

Development Roadmap

1. Audit the Butterscotch Android runtime.
2. Investigate Cinnamon's Undertale-specific optimizations.
3. Establish the Android runtime integration.
4. Get Undertale PC loading and running.
5. Work on rendering, audio, and input compatibility.
6. Implement the shared touchscreen control system.
7. Add save management and game profiles.
8. Expand GameMaker compatibility.
9. Investigate Deltarune support.
10. Begin research into RPG Maker.
11. Begin research into Unity.
12. Consider additional engines.

The roadmap may change as development progresses. Features will only be marked complete once they have been implemented and tested.

Runtime Projects

Crossworlds is currently investigating the following projects as development foundations:

- "Butterscotch" (https://github.com/ButterscotchRunner/Butterscotch) — Open-source GameMaker runtime.
- "Cinnamon" (https://github.com/Project-Sunshine-Native/cinnamon-runner) — A related runtime being investigated for Undertale-specific improvements.

Both projects retain their original authorship and licensing. Any incorporated code, modifications, and third-party components will be documented in accordance with their respective licenses.

Disclaimer

Crossworlds is an independent, community-developed software project. It is not affiliated with, endorsed by, sponsored by, or officially connected to any game developer, publisher, engine developer, or trademark owner.

Names such as Undertale, Deltarune, GameMaker, RPG Maker, and Unity are referenced solely to identify games, engines, or compatibility targets. All trademarks, copyrights, and other intellectual property remain the property of their respective owners.

Crossworlds does not provide, host, distribute, or include commercial game files, copyrighted game assets, music, or proprietary game data. Users must provide their own legally obtained files.

Users are responsible for ensuring that their use of imported game files and Crossworlds complies with applicable laws, licenses, and terms of service. The project does not grant permission to bypass licensing restrictions, distribute unauthorized copies, or infringe third-party rights.

Compatibility is not guaranteed. Some games, versions, features, or devices may not work correctly. Development builds may contain bugs, instability, or risk of data loss. Keep backups of important game saves.

Crossworlds is provided on an open-source, as-is basis, without warranties or guarantees of any kind, to the extent permitted by applicable law.

License

Crossworlds is intended to use the GNU Affero General Public License v3.0 (AGPL-3.0).

Third-party components may have their own licensing terms. Their original notices and applicable license requirements must be respected.

See "LICENSE" (LICENSE) for the applicable license text.

---

Crossworlds
Your games. Your worlds. Your way.
