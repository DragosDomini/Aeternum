# Aeternum

<p align="center">
  <strong>Advanced Exploration Through Evolving Realms, Networked Universal Multiverse.</strong>
</p>

Aeternum is a premium, open-source Android gaming platform built around a simple vision: high-performance game execution across evolving realms, keeping your library, saves, profiles, and custom controls organized in a cohesive console-grade interface.

The project features native GameMaker WAD execution via Butterscotch, optional Libretro runtime integration, and an Xbox × Steam Big Picture × PlayStation 5 next-generation interface design.

---

## The Vision

Different games. Different engines. Different ways to play.

Aeternum brings them together without requiring a separate interface for every game.

## Engine Support

| Engine / Target | Status |
|---|---|
| GameMaker (WAD 8–17) | Supported via Butterscotch |
| Undertale PC | Primary compatibility target |
| Deltarune PC | Supported (Chapters 1–5 folders) |
| Additional engines / Libretro | Optional backend support |

## Key Features

- **Aeternum Portal**: Xbox-inspired cinematic dashboard, Steam Big Picture library power, and PS5 atmospheric design with customizable visual layers and tactile controller navigation.
- **Save & Backup Manager**: Robust local save management and full ZIP backup/restore with safe filesystem protections (`SafeFileOps`).
- **Customization**: Appearance themes, custom artwork via SteamGridDB, game profiles, and configurable touchscreen controls.

## Storage Layout

Aeternum uses one authoritative directory tree under primary shared storage:

- `Main Storage/Aeternum/`
- `Main Storage/Aeternum/Games/`
- `Main Storage/Aeternum/Aeternum Backups/`
- `Main Storage/Aeternum/Aeternum Backups/Game Archives/`
- `Main Storage/Aeternum/Aeternum Backups/Backups/`

Legacy `Main Storage/Crossworlds/` folders are never silently moved, overwritten, or deleted.

## Disclaimer

Aeternum is an independent, community-developed software project. It is not affiliated with, endorsed by, sponsored by, or officially connected to any game developer, publisher, engine developer, or trademark owner.

Names such as Undertale, Deltarune, and GameMaker are used solely to identify games, engines, and compatibility targets. All trademarks and copyrights belong to their respective owners. Users must supply their own legally obtained game files.

## License

Aeternum is licensed under the GNU Affero General Public License v3.0 (AGPL-3.0). See `LICENSE`.

---

<p align="center">
  <strong>AETERNUM</strong><br>
  <em>Advanced Exploration Through Evolving Realms, Networked Universal Multiverse.</em>
</p>
