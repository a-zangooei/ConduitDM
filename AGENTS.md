# Conduit DM Agent Instructions

## Mobile Design UX Skill (Mandatory for UX/UI Work)

This repository includes the unmodified, framework-agnostic **mobile-design** skill at:

- **Skill root:** `.agents/skills/mobile-design/`
- **Primary entry point:** `.agents/skills/mobile-design/SKILL.md`
- **Reference library:** `.agents/skills/mobile-design/references/`

### Required Workflow

Before analyzing, auditing, designing, refining, or implementing any UX/UI change in Conduit DM:

1. Read `.agents/skills/mobile-design/SKILL.md` in full.
2. Consult the relevant files in `.agents/skills/mobile-design/references/` for the task — do **not** rely only on `SKILL.md` (for example: `platform-android.md`, `accessibility-touch.md`, `states-edge-cases.md`, `ux-writing.md`, `navigation.md`, `craft-floor.md`, `critique.md`, `screen-patterns.md`, `forms.md`, `visual-system.md`, `typography-color.md`, `motion-haptics.md`, `adaptivity-localization.md`, `trust-ethics.md`).
3. Treat `.agents/skills/mobile-design/` as the single source of truth. Do **not** duplicate or edit the upstream skill documents.
4. Name and follow the matching mode before acting:
   - **Shape** — ambiguous brief or problem framing before UI work (`references/modes.md`)
   - **Design** — new screens, flows, components, or visual direction (`SKILL.md` operating loop + `references/craft-floor.md`)
   - **Critique** — UX/UI audits and reviews (`references/critique.md`)
   - **Refine** — polish, bolder, quieter, or distill passes (`references/modes.md`)
   - **Harden** — loading/empty/error/offline/permission states, edge cases, worst-case content (`references/states-edge-cases.md`)
   - **Adapt** — tablets, foldables, window sizes, orientation, input methods, localization/RTL (`references/adaptivity-localization.md`)

### Translation to Conduit DM's Android Stack

Because `mobile-design` is framework-agnostic, always translate its decisions into this repository's actual stack instead of prescribing foreign APIs or libraries:

- **UI:** Kotlin + Jetpack Compose + Material 3 (`MaterialTheme.colorScheme`, `Typography`, `Shapes` in `app/src/main/java/com/example/ui/theme/`)
- **Navigation:** Navigation Compose with back-stack/state handling (`ConduitRoutes.kt`, `MainActivity.kt`)
- **Platform:** Android (`minSdk = 26`, edge-to-edge with `WindowInsets`, TalkBack semantics, `48.dp` minimum touch targets, `sp` font scaling, adaptive `NavigationBar` / `NavigationRail` layouts)
- **Architecture:** MVVM with `ViewModel`, `StateFlow` / `collectAsStateWithLifecycle`, Room, WorkManager, `DownloadForegroundService`, TDLib, and `libbox` (`sing-box`)
- **Storage model:** Direct public flat root `Download/ConduitDM/` with hidden TDLib `filesDirectory` at `Download/ConduitDM/.tdlib/<account>/`, gated by All Files Access (API 30+) / verified legacy write (API 26–29)
- **Strings:** Verify user-facing copy against actual Compose screens and `app/src/main/res/values/strings.xml`

Do **not** skip this skill after setup; every future UX/UI task must read and apply it against the real implementation.
