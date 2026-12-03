# GitHub Setup Tool (`ghsetup`) — Design

Date: 2026-12-03
Status: Draft v3, awaiting approval

## Intent

One agent-driven tool that sets up GitHub "as it should be" for the user's three orgs
(`kaizen-inc` 53 repos, `autosar-factory` 21, `auto-trading-platform` 4 — all GitHub Free),
and serves two jobs:

1. **Create fast** — turn a local folder (empty or with files) into a GitHub repo that meets the
   standard on its first push.
2. **Keep in line** — detect where existing repos drift from the standard and fix it, or record a
   deliberate exception.

Two pieces, in two repos:

- **`ghsetup` app** (this folder, `D:\Git\kaizen-inc\ja`): a Kotlin CLI that ships its own `gh` and has
  the **kaizen-inc standard built in**. It runs on any machine with Java and git.
- **`github-setup` skill** (in `D:\Git\kaizen-inc\skills`, plugin `app-workflow`): tells the agent how to
  get and run the app, and how to talk the user through plans, exceptions and secrets.

The user never edits YAML. They tell the agent what they want; the app writes any file needed.

## Goals

- The standard lives in the app (`standard.yml` resource) and is versioned with it.
- A repo deviates only through `.github/ghsetup.yml` in that repo, written by the app
  (`ghsetup except`), never by hand.
- `plan` shows a per-repo, per-area diff; `apply` changes only what differs; `verify` confirms.
- Covers: org settings, teams & permissions, branches, repo settings, branch protection, labels,
  Actions settings, secrets & variables, Dependabot / security, Pages, project boards, standard files.
- Idempotent: a second `apply` with no change is a no-op.
- Works within GitHub Free limits and reports what can't be enforced.
- Portable: one archive for Windows x64, macOS x64/arm64, Linux x64; needs only Java 17+ and git.

## Non-goals

- Bundling Java or git (both assumed installed).
- CI or scheduled runs (CLI stays scriptable for later).
- Managing repo content beyond the standard files and `.github/ghsetup.yml`.
- Billing, SSO/SAML, enterprise settings, GitHub App installs, migrating/renaming repos.
- Changing the `app-ci` skill (it may later point its owner's checklist at `github-setup`; separate change).

## Anti-goals (failure even if it "works")

- **Deleting anything by default.** Extras are reported; removal only with `--prune` in that run.
- **Storing secret values** anywhere.
- **Pushing directly to the default branch of an existing repo.** Standard files and exception files
  arrive by PR. (A brand-new repo's first push is the exception: it *is* the initial content.)
- **Rewriting the user's local work**: `create` never renames their branches, never overwrites their files,
  and never commits uncommitted files without confirmation.
- Silently skipping things: every unsupported or failed item is listed.
- Locking admins out: admins can bypass branch protection unless the standard says otherwise.
- Using a system-installed `gh`.
- The user having to write YAML.

## Constraints

- **GitHub Free**: branch protection/rulesets don't work on private repos; org-level rulesets unavailable;
  **org-level secrets don't reach private repos**. Branch protection → `UNSUPPORTED (plan: free)` on private
  repos; secrets are set per repo.
- **Auth**: bundled gh shares the standard gh config dir, so an existing login (`IncKaizen`, scopes
  `admin:org repo workflow gist`) is reused; fresh machine → `ghsetup auth login`. Scope check up front;
  projects need `project`.
- **Build**: Windows, Java 21, Gradle 8.8 present; bytecode target 17.
- **Skills repo rules** (`docs/contributing.md`): skill folder self-contained; name = folder; description
  starts "Use when", ≤1024 chars; no agent-specific tool names; bundled scripts run through their
  interpreter (`node scripts/x.mjs`); no `../` paths; RED/GREEN test evidence in
  `docs/skill-tests/<skill>.md`; `node scripts/validate.mjs` and `npm test` pass. The validator's manifest
  rules are hardwired to plugin `app-workflow`.
- Skills repo currently has in-progress work on `feat/v0.3-app-ci` with uncommitted files; our work goes on a
  separate branch from `develop` in a separate worktree, PR into `develop`.
- **Rate limits**: 78 repos × ~15 areas ≈ 1–2k calls < 5k/hour; reads cached per run, quota printed.

## Approaches considered

| Decision | Options | Picked |
|---|---|---|
| Implementation | own CLI + config / Terraform / safe-settings app | own CLI (agent-driven, Free-plan tolerant) |
| Language & gh | Python + system gh / **Kotlin + bundled gh** | Kotlin + bundled gh (user) |
| Packaging | **JVM app + bundled gh** / jlink runtime / GraalVM or Kotlin Native | JVM app; Java assumed (user) |
| Where the standard lives | **built into the app** / in the skill folder / separate config repo | built in (user); per-repo exceptions in `.github/ghsetup.yml` |
| Who writes exception files | user by hand / **the app via `except`** | the app (user) |
| `create` starting point | empty remote repo / **local folder, pushed** | local folder (user) |

## Design

### The standard (`src/main/resources/standard.yml`)

```yaml
repo:            # baseline for every in-scope repo (repo-scope area keys)
  ...
profiles:        # optional named bundles a repo opts into via ghsetup.yml `profile:`
  app: { ... }
orgs:
  kaizen-inc:
    org: {...}  teams: [...]  org_variables: [...]  projects: [...]   # org-scope area keys
    repo_defaults: {...}      # repo-scope overrides for this org
    exclude: [repo, ...]
  autosar-factory: {...}
  auto-trading-platform: {...}
```

Merge order per repo: `repo` → `orgs.<org>.repo_defaults` → `profiles.<profile>` → repo's
`.github/ghsetup.yml` (minus its `profile` key). Maps merge deeply; lists replace unless `{merge: [...]}`
(append, replacing same-`name` items). An absent area key means "not managed".

Initial content (my call, refined by `import`):
- `repo`: `branches: [develop, stable]`, `settings.default_branch: develop`, plus whatever `import` shows
  most repos already share (merge methods, features, labels…).
- `profiles.app` (kaizen apps, matching the `app-ci` owner's checklist): `branches: [develop, testing, stable]`,
  `branch_protection.develop` requiring status check `verify`, `secrets: [PROMOTE_TOKEN]`.
- `org_secrets` is not used in the standard (doesn't reach private repos on Free) but stays supported.

`--standard <file>` replaces the built-in standard for a run (development and testing only).

### Per-repo exceptions (`.github/ghsetup.yml`)

- Optional; most repos don't have one. Keys: repo-scope area keys plus `profile`.
- Read from the default branch. If an open PR from `ghsetup/exceptions` exists, its version is used instead,
  and every change it affects is annotated `pending PR #n`, so recording an exception takes effect at once in
  plans rather than reporting the same drift until merge.
- Written only by `ghsetup except` (and by `create --profile`).

### Areas

| Key | Scope | Manages |
|---|---|---|
| `org` | org | profile basics, default member permission, repo creation rights; 2FA requirement report-only |
| `teams` | org | teams, parent, privacy, members & roles, team→repo permissions |
| `org_secrets`, `org_variables` | org | names (+visibility) / values |
| `projects` | org | Projects v2 by title, fields, repo links (needs `project` scope) |
| `branches` | repo | named branches exist (created from the default branch head) |
| `settings` | repo | visibility, features, merge methods, auto-delete, auto-merge, default branch, topics |
| `branch_protection` | repo | per-branch rules; public repos only on Free |
| `labels` | repo | name/colour/description, rename via `from` |
| `actions` | repo | enabled, allowed actions, workflow token permissions, fork PR approval |
| `secrets`, `variables` | repo | secret names (values from env at apply) / variable values |
| `security` | repo | vulnerability alerts, Dependabot security updates, secret scanning, push protection |
| `pages` | repo | enabled, build type, source, cname, HTTPS |
| `files` | repo | standard files from `templates/` (resources), by PR |

Apply order is fixed so dependencies hold: `branches` → `settings` (default branch) → `branch_protection` →
everything else. Area contract: `read`, pure `diff`, `apply`, `toConfig` (for import).

### Commands

- `auth login | status | refresh -s <scopes>` — bundled gh pass-through.
- `plan [--org O] [--repo R] [--area A] [--prune] [--rotate NAME] [--json]` — exit 1 on drift; writes
  `out/plan-<ts>.json` under the working directory.
- `apply [same] --yes` — refuses without `--yes`.
- `verify [filters]` — fresh re-read; exit 1 if anything still differs.
- `except <org>/<repo> key.path=value… [--remove key.path…] [--profile P]` — merges into the repo's
  `.github/ghsetup.yml` (values parsed as YAML scalars, keys validated), writes it via the shared PR writer,
  prints the PR URL.
- `create [dir] [--org kaizen-inc] [--name N] [--public] [--profile P] [--yes]` — local-folder flow below.
- `import <org> [--repo R]` — reads live state and writes `out/import/<org>/proposed-standard.yml` (shared
  values, ≥60% of repos) and `outliers.yml` (per-repo differences). Used by maintainers to refine the built-in
  standard, not by end users.

Exit codes: 0 ok / no drift, 1 drift or partial failure, 2 usage/config/needs-confirmation, 3 auth/scope.

### `create`: local folder → standard repo

Given `dir` (default: current directory), name default = folder name, org default `kaizen-inc`, private unless
`--public`.

1. Checks: org is in the standard; `origin` remote not set (else exit 2 "already connected to <url>; use plan/apply");
   repo name free on GitHub (else exit 2).
2. `git init -b develop` if not a git repo.
3. Write standard files from `templates/` that are **missing** locally (never overwrite); write
   `.github/ghsetup.yml` with `profile: P` if `--profile`.
4. If there are uncommitted changes (including the files just written): without `--yes`, print the list and
   exit 2 (`needs confirmation`); with `--yes`, commit them as `chore: initial commit` (no commits yet) or
   `chore: add standard repository files`.
5. `develop` points at `HEAD` (created if the current branch isn't `develop`; the user's branch is left as is).
6. Create the GitHub repo (bundled `gh repo create`), add `origin`, push `develop`, then the standard's other
   branches from the same commit.
7. `apply --repo` with the new repo (sets default branch, protection, labels, … ; standard files already match),
   then `verify`. Missing secrets are listed for the skill to collect.

### Distribution

- Gradle `application` plugin → `ghsetup-<ver>.tgz` (one universal archive) containing `bin/ghsetup[.bat]`,
  `lib/*.jar`, `gh/{windows-amd64,darwin-amd64,darwin-arm64,linux-amd64}/gh[.exe]` (0755), `gh/LICENSE`.
  Windows 10+ `tar` reads `.tgz`, so one format works everywhere.
- `fetchGh` Gradle task: pinned `ghVersion`, downloads from cli/cli releases, verifies against
  `gh_<ver>_checksums.txt`.
- Released as a GitHub Release of the app's repo with `ghsetup-<ver>.tgz` and `ghsetup-<ver>.tgz.sha256`.
- The app repo is **public** (it holds no secrets) so the skill downloads the release without credentials.

### Skill (`plugins/app-workflow/skills/github-setup/`)

- `SKILL.md` + `scripts/ghsetup.mjs`.
- `node scripts/ghsetup.mjs <args>`: ensures the pinned app version is installed under
  `~/.kaizen/ghsetup/<ver>/` (download release `.tgz`, check sha256, `tar -xzf`), checks `java -version` ≥ 17
  and `git --version`, then runs `bin/ghsetup[.bat] <args>` with inherited stdio and exit code.
  Env `GHSETUP_HOME` points it at a local build instead (development).
- Flows the skill teaches: auth check; new repo from a folder (show the files to be committed, ask, then
  `create --yes`); drift check & fix (plan → plain summary → approval → apply → verify); deliberate deviations
  (`except`); outliers on first org run (per outlier: fix or `except`); secrets (ask the user, pass only as env
  for one command, never echo); never `--prune` unless asked; >10 repos → list and ask; explain
  `UNSUPPORTED (plan: free)` in one line.
- Tested per the repo's RED/GREEN method; `validate.mjs` and `npm test` pass.

### Error handling

- Per-change isolation; failures listed with the API message.
- 403/404 from plan limits → `UNSUPPORTED`.
- Missing scope → stop before writes with the exact `ghsetup auth refresh -s …`.
- Missing Java/git → the skill's wrapper says what to install.

### Testing

- App: unit tests for merge (standard + profile + exceptions), every area's `diff`, `GhLocator`, `create`'s
  local steps (temp git repos, fake gh), `except` merge; packaging check of the archive; live smoke test on a
  throwaway public repo created from a temp folder.
- Skill: wrapper unit tests (`node --test`), RED/GREEN scenarios recorded, validator.

## Rollout

1. App core: bundled gh, standard loading, engine, read-only `plan`, `import`.
2. Import `kaizen-inc`; user reviews the proposed standard; it becomes `standard.yml`.
3. Areas' `apply`, `except`, `create`; smoke test on a sandbox repo.
4. Publish app repo + release; skill PR into `skills` `develop`.
5. First real run per org: plan, then walk outliers (fix or `except`).

## Calls made by Claude (please check)

- Skill goes into the existing **`app-workflow`** plugin (the validator only knows that plugin; a separate
  plugin needs validator changes).
- App GitHub repo: **public `kaizen-inc/ghsetup`** (folder stays `ja`), so release downloads need no token.
- App installs to `~/.kaizen/ghsetup/<ver>/`; the skill pins the app version.
- Built-in standard starts with `branches: [develop, stable]`, default branch `develop`, plus import results;
  an **`app` profile** adds `testing`, `verify` protection on `develop` and `PROMOTE_TOKEN`.
- `create` defaults: org `kaizen-inc`, name = folder name, private.
- Exceptions use PR branch `ghsetup/exceptions`; standard files use `ghsetup/standard-files`.
- Archived repos skipped; report-don't-delete; secrets from env at apply; runs as `IncKaizen`.

## Left to the builder

- Exact YAML key names (mirror GitHub API names).
- Plan output formatting.
- Which org settings are API-writable vs report-only.
