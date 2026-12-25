# Translating

Languages: **English** (source) and **German**.

Translations are managed on **Hosted Weblate under the Libre plan**
(hosted.weblate.org). The app never contacts Weblate.

## Weblate component setup (one time, by a maintainer)

| Setting | Value |
|---|---|
| File format | Android String Resource |
| Monolingual base language file | `app/src/main/res/values/strings.xml` |
| File mask | `app/src/main/res/values-*/strings.xml` |
| Source language | English |
| License | GPL-3.0-only |
| Push | Pull requests to the main repository (no direct commits) |

Strings marked `translatable="false"` (e.g. `app_name`) are not offered to translators.
Comments above a string in `values/strings.xml` are shown to translators as context.

## Rules

- **Review gate.** Weblate changes arrive as pull requests and are reviewed like code.
  Warnings, and strings about seeds, keys and sending, need
  a second reviewer who speaks the language. A mistranslated warning is a security bug.
- **German uses informal "du"** everywhere, never "Sie".
- **Use the glossary.** [docs/glossary.md](glossary.md) sets the form of address and the
  key terms for each language. Link it from the Weblate project description, and mirror
  its terms into Weblate's glossary so translators see them inline. Change a term in
  `docs/glossary.md` first (by pull request), then update Weblate.
- **Placeholders** (`%1$s`, `%1$d`) must be kept. Weblate checks them, and Android lint
  fails the build on mismatches.
- **Completeness.** A locale ships only when every string is translated: lint's
  `MissingTranslation` check is an error, and the locale must be added to
  `androidResources.localeFilters` in `app/build.gradle.kts`.
- **Testing.** Debug builds include the `en-XA` pseudo-locale (accented, about 30%
  longer text) for finding truncation and hardcoded strings.

## Choosing the language on a device

Android 13+: Settings → Apps → Moneroid → Language (the list comes from the generated
`localeConfig`). Android 10–12: Settings › Interface › Language in the app.
