# Crossworlds

An Android-first, bring-your-own-files GameMaker runtime.

Crossworlds is an open-source Android project focused on making supported PC GameMaker games playable on Android devices using game files supplied by the user.

The goal is to provide a unified environment for importing games, managing individual game profiles, configuring touchscreen controls, and playing supported titles without requiring the original PC interface.

«Crossworlds does not distribute commercial games, game assets, music, or copyrighted game files. Users must supply their own legally obtained game files.»

Project Goals

Crossworlds is being developed around several core principles:

- Bring Your Own Files: Import and manage your own legally obtained game files.
- Android First: Design the experience around Android phones and tablets.
- Game Compatibility: Prioritize reliable GameMaker compatibility, beginning with Undertale PC.
- Custom Controls: Provide configurable touchscreen controls with support for external controllers.
- Individual Game Profiles: Keep controls, settings, and save management organized per game.
- Open Source: Keep development transparent and encourage community contributions.

Initial Development Target

Undertale PC

The first development milestone is compatibility with the PC version of Undertale.

The project intends to investigate and adapt the open-source Butterscotch GameMaker runtime, along with suitable Undertale-specific optimizations from Cinnamon.

Planned compatibility work includes:

- Automatic game version and bytecode detection.
- "data.win" identification and validation.
- Android-compatible game loading.
- Rendering and audio compatibility.
- Touchscreen and external controller input.
- Save management and persistence.

Compatibility with individual game versions will be documented as they are tested.

Planned Features

Game Library

- Import supported game files.
- Organize installed games.
- Individual game profiles.
- Game-specific settings.

Touch Controls

- Virtual D-pad and joystick.
- Configurable action buttons.
- Adjustable button size and opacity.
- Custom button positioning and rotation.
- Left-handed and right-handed layouts.
- Per-game control profiles.
- RGBA color customization.
- Import and export control configurations.

Interface Customization

- Light, dark, and system themes.
- Custom accent colors.
- Background and wallpaper customization.
- Grid and list library layouts.
- Adjustable artwork sizes.
- Customizable interface density.

In-Game Features

- Quick-access settings overlay.
- Real-world and playtime clocks.
- Local save management.
- Local achievements where supported.
- Runtime-supported gameplay options and debugging tools.

Features will be implemented progressively and documented according to their actual compatibility.

Development Roadmap

Stage| Focus
1| Butterscotch Android runtime audit
2| Cinnamon Undertale optimization audit
3| Android runtime integration
4| Undertale PC file loading
5| Rendering, audio, and input compatibility
6| Touch controls and customization
7| Save management and game profiles
8| Additional features and compatibility testing

Future RPG Maker and Unity support may be considered separately after the initial GameMaker runtime is established.

Runtime Foundations

Crossworlds builds upon open-source research and development, including:

- "Butterscotch" (https://github.com/ButterscotchRunner/Butterscotch)
- "Cinnamon" (https://github.com/Project-Sunshine-Native/cinnamon-runner)

These projects retain their respective authorship, copyright notices, and licensing requirements. Crossworlds will document incorporated components and modifications appropriately.

Legal Notice

Crossworlds is an independent open-source project.

It is not affiliated with, endorsed by, or sponsored by the creators or publishers of Undertale, Deltarune, GameMaker, or any other supported game.

All game names and trademarks belong to their respective owners.

Users are responsible for supplying game files they are legally entitled to use.

License

Crossworlds is intended to be distributed under the GNU Affero General Public License v3.0 (AGPL-3.0), subject to verification of all incorporated third-party code and applicable license obligations.

See "LICENSE" (LICENSE) for the full license text once added.

---

Crossworlds
Your games. Your worlds. Your way.
