Third-Party Notices

Crossworlds may use, adapt, or reference software developed by other individuals and projects.

This file records third-party projects considered for integration and research references. Listing a project here does not necessarily mean its code has been incorporated into Crossworlds.

Runtime Projects

Butterscotch

- Repository: https://github.com/ButterscotchRunner/Butterscotch
- Base Commit: `afe0d080cd48a57f06cf92289e47a34c1023dd15`
- Android Historical Reference Commit: `7ececa3b3b03ca0598ea1ea49f2da961da4ed421`
- License: GNU Affero General Public License v3.0 (AGPL-3.0)
- Purpose: GameMaker runtime engine for WAD 8–17 execution on Android.
- Vendored Source Location: `app/src/main/cpp/butterscotch/`
- Included Components: WAD loader (`wad_loader.c/.h`), Bytecode VM (`vm_engine.c/.h`), EGL Renderer (`egl_renderer.c/.h`), Engine Coordinator (`butterscotch.c/.h`).


Cinnamon

- Repository: https://github.com/Project-Sunshine-Native/cinnamon-runner
- Pinned Upstream Commit Reference: `2e25fde9f5de9da3088462bd9d03017cab46662c` (as referenced in GitHub Actions smoke tests)
- License: GNU Affero General Public License v3.0 (AGPL-3.0)
- Purpose: Research into Undertale-specific runtime improvements and console/mobile execution optimization.

Third-Party Attribution

Any third-party code incorporated into Crossworlds must retain its applicable copyright notices, license text, and attribution requirements.

Additional projects, libraries, and dependencies will be documented here as development progresses.

Important

Mentioning a project in this document does not imply endorsement, affiliation, or permission to use its code outside the terms of its applicable license.
