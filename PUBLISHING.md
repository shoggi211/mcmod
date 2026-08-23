# Publishing Mercatus to Modrinth & CurseForge

Researched August 2026. The standard pipeline in 2026 is:
**tag a release on GitHub → Actions builds the jar → [`mc-publish`](https://github.com/Kir-Antipov/mc-publish) uploads it to both platforms at once.**
Manual web upload also works; both routes are documented below.

---

## 0. What you need before anything else

| Asset | Status | Notes |
|---|---|---|
| License | ✅ MIT (declared in `neoforge.mods.toml`) | Both platforms require one |
| Metadata | ✅ `neoforge.mods.toml`, server-side deps declared | Loaders/versions auto-detected by tooling |
| Icon | ⬜ optional but recommended | PNG, **400×400** (Modrinth) / square (CF) |
| Description page | ⬜ write once | Markdown works on both; reuse README content |
| Screenshots | ⬜ recommended later | In-game market UI sells the mod |

## 1. One-time platform setup

### Modrinth (publishes instantly, no approval queue)

1. Sign in at <https://modrinth.com> → **Dashboard → Create Project**.
2. Choose **Mod**, slug suggestion: `mercatus`.
3. Categories: `economy` + `adventure`; environments: **server required,
   client unsupported/optional** (our mod is fully server-side logical code;
   players never install it).
4. Paste the description body (see §4), add icon if available.
5. Go to **Settings → API tokens** (at <https://modrinth.com/settings/pats>) →
   *Create PAT*, scope **"Create versions"** only. Copy it — you will never see
   it again. This becomes the GitHub secret `MODRINTH_TOKEN`.
6. Note your **project ID** (Settings → General, the short code like
   `AABBCCDD`) — needed by the workflow.

### CurseForge (new projects/files pass a moderation queue)

1. Sign in at <https://www.curseforge.com> → <https://console.curseforge.com>
   → **Create Project** (choose Minecraft → Mods, category *Adventure and RPG*
   or *Economy*-adjacent).
2. Fill name/description/license; submit. First uploaded file goes through
   human review before it appears publicly (usually fast for simple jars).
3. Generate an **API token**: Console → your avatar → *API Tokens*. This
   becomes the GitHub secret `CURSEFORGE_TOKEN`.
4. Note the numeric **project ID** shown on your project page (`…/mods/mercatus`
   → ID in the About panel) — needed by the workflow.

### GitHub wiring (one time)

```bash
gh secret set MODRINTH_TOKEN      # paste Modrinth PAT
gh secret set CURSEFORGE_TOKEN    # paste CurseForge API token
```

(Or via repo → Settings → Secrets and variables → Actions.)

Then edit `.github/workflows/release.yml` and fill in:

```yaml
modrinth-id:   <your project id>   # e.g. AABBCCDD
curseforge-id: <numeric project id>
```

## 2. Releasing (automated route)

The repo ships `.github/workflows/release.yml`. To cut a release:

```bash
# 1. Bump the version
#    gradle.properties -> mod_version=0.2.0

# 2. Commit, tag with the exact published version string
git commit -am "Release 0.2.0"
git tag 0.2.0+1.21.11
git push && git push origin 0.2.0+1.21.11
```

The workflow builds with JDK 21 and publishes to Modrinth, CurseForge, and
GitHub Releases. Loader (`neoforge`), Java (21), game version (from
`neoforge.mods.toml`), and environment are resolved automatically; we pin
them explicitly in the workflow anyway so nothing depends on inference.

## 3. Manual route (no CI)

- Build locally: `gradlew build` → `build/libs/mercatus-<version>.jar`
  (upload only the main jar — never `-sources`/`-dev` jars).
- Modrinth: Dashboard → project → **Versions → New version**; fill game
  version `1.21.11`, loader `NeoForge`, environment, attach jar, paste
  changelog.
- CurseForge: project page → **Files → Upload file**: display name
  `<version>`, game version 1.21.11, loader NeoForge, release type
  (release/beta/alpha), attach jar, changelog.

## 4. Description page skeleton (paste into both platforms)

Use README.md content: what the mod does (deterministic server economy),
feature list per phase, command table, config table, the ECONOMY_MODEL
summary, and a "server-side only — players don't install anything" callout.
Keep an eye on tone: state plainly that the mod contains no AI/randomness in
economic decisions.

## 5. Versioning conventions used here

- Jar/version string: `<mod_version>+<minecraft_version>` (e.g. `0.2.0+1.21.11`)
  — set automatically in `build.gradle`.
- Git tags mirror that string exactly; `version-type: release/beta/alpha` is
  parsed from presence of pre-release markers.
- MC-version bumps get their own tag even if `mod_version` didn't change.

## 6. Legal/practical notes from research

- **CurseForge review**: first file of every new project is moderated; expect
  a short delay before it is publicly visible.
- **Modrinth instant publish**, has stricter automated metadata validation
  (SPDX license id, semver-ish version, no duplicate filenames).
- **No exclusivity**: publishing to both simultaneously is allowed and normal
  (unlike old CF-exclusive partnerships).
- **Server-side distribution**: mark client support honestly — players joining
  a vanilla-client server must not be required to download anything. Our
  dependency blocks already declare `side="SERVER"`.
- Keep `issueTrackerURL` in `neoforge.mods.toml` pointed at the GitHub issues
  page once public.
