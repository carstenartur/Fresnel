# Release operation and recovery

Fresh releases follow the [Maven release procedure](maven-release.md). This
document records the publication checks and the incident-specific recovery of
the preserved 0.1.8 release. Preparation and publication are serialized and use
expected-SHA checks. GitHub Releases, Git tags, GHCR and development branches are
separate systems, so inspect any staged objects before retrying.

## One-time repository configuration

Create a GitHub Actions environment named **`release`** in repository settings
and configure it with:

- at least one required reviewer who is not the workflow initiator;
- prevention of self-review, where available;
- selected deployment refs containing only the branch pattern
  `release/candidate-*` and tag pattern `[0-9]*.[0-9]*.[0-9]*`;
  workflow input validation additionally enforces exact semantic versions;
- no long-lived publication credentials—the workflow uses the scoped
  `GITHUB_TOKEN` and short-lived OIDC identity.

The **Release** orchestrator may run only from `main`. Maven Release Plugin
creates the release POM commit and annotated tag after an optional citation
preparation commit. The orchestrator dispatches **Publish Release** at that
exact candidate. The publisher independently verifies the linear commit chain,
complete reactor POM versions, citations, `.mvn/release-version.properties` and
the unchanged starting `main` SHA. Maven's own root `release.properties` is an
untracked descriptor, preserved as an artifact of the preparation run.

After the release is published, **Release Packages** runs from the immutable
release tag. Its build and installer jobs remain read-only; a single
`publish-packages` job uses the same protected environment before ZIP, tar.gz,
MSI and Debian files can be attached or replaced.

Environment protection rules are repository settings and cannot be expressed in
workflow YAML. A live release is not approved for use until the required-reviewer
rule and both candidate-branch and release-tag restrictions are enabled.

Keep the ordinary `main` branch ruleset enabled with the required CI, Tests,
Coverage, E2E, Maven Site and packaging checks.

## Normal release

1. Merge the next-development version PR so all Maven modules and both citation
   files use an `X.Y.Z-SNAPSHOT` version and `.mvn/release-version.properties`
   names `X.Y.Z`.
2. From `main`, run the **Release** workflow with `dry_run: true` and the desired
   `next_development_version` (or fallback increment). The release version is
   derived from Maven and `.mvn/release-version.properties`.
   Review that rehearsal before starting the publishing run.
3. The orchestrator prepares citations and runs real `release:prepare` with
   tests and `pushChanges=false`. Maven creates the release POM commit, tag and
   next-snapshot POM commit. A separate commit synchronizes next-development
   citations and version configuration. After validating both histories, the
   live run atomically pushes the tag, `release/candidate-*` and
   `release/prepare-next-*` branches, then dispatches **Publish Release**.
4. Review the protected `release` environment deployment. Confirm the expected
   version, candidate branch and starting `main` SHA before approving it.
5. **Publish Release** checks out `github.sha`, restores the original Maven
   descriptor from the verified preparation run and executes `release:perform`.
   It checks the resulting `target/checkout` SHA, builds the JAR and
   multi-architecture image from that checkout, and publishes provenance
   attestations and an image SBOM.
6. After revalidating the release refs, it creates the draft, promotes the
   attested image digest to `latest`, publishes the GitHub Release, advances the
   maintenance branch and removes the candidate branch. Open and merge the
   already prepared next-SNAPSHOT branch through the ordinary PR checks. Use a
   merge commit to preserve Maven's release-tag ancestry.
7. **Release** explicitly verifies the published tag against the publication
   workflow commit, dispatches **Release Packages** at that tag and waits for its
   attachment job. After the
   read-only ZIP, tar.gz, MSI and Debian builds pass, review the protected
   `publish-packages` deployment so the verified files can be attached.

A dry run executes both Maven release goals and validates local commits and the
local annotated tag. It publishes no remote refs, release assets, attestations,
images or packages. The release workflows leave `main` to the ordinary PR path.

## Verify published provenance

The attested workflow SHA must equal the peeled release tag commit. In a
preserved-draft recovery, that original artifact commit must be an ancestor of
reviewed `main`, with only the five explicitly allowed recovery files changed
after it. The recovery control SHA is never the attested artifact SHA.

After downloading the release JAR:

```bash
gh attestation verify backend-X.Y.Z.jar --repo carstenartur/Fresnel
```

After authenticating to GHCR:

```bash
gh attestation verify \
  oci://ghcr.io/carstenartur/fresnel:X.Y.Z \
  --repo carstenartur/Fresnel
```

Also verify the published checksum before running the JAR:

```bash
sha256sum --check backend-X.Y.Z.jar.sha256
```

## Determine the publication state

Set the intended version once:

```bash
VERSION=X.Y.Z
REPO=carstenartur/Fresnel
```

Inspect each independent object:

```bash
git ls-remote --heads --tags "https://github.com/${REPO}.git" \
  "refs/heads/main" "refs/heads/release/candidate-${VERSION}-*" \
  "refs/tags/${VERSION}"

gh release view "$VERSION" --repo "$REPO" \
  --json isDraft,isPrerelease,publishedAt,targetCommitish,url 2>/dev/null || true

gh api "/users/carstenartur/packages/container/fresnel/versions" \
  --paginate --jq '.[] | {id, tags: .metadata.container.tags, updated_at}' || true
```

Compare the candidate, tag, release commit and current `main` before deleting or
promoting anything. Never force-update `main` or an existing release tag during
recovery.

## Recovery by failure point

### Preparation failed before the atomic push

Maven may have created local commits, a tag and `release.properties` in the
runner, but no remote release refs have been created. Fix the failing build or
configuration through the normal PR process and run again from green `main`.

### Release refs exist, but no draft or published release exists

Preserve the Maven tag, candidate branch, next-development branch and original
descriptor artifact. Inspect **Publish Release** and its attested image digest
before rerunning the publication job at the existing candidate. The tag,
candidate, development and original-main bindings must still pass. The original
prepare descriptor is required so `release:perform` checks out the same tag.

### A draft release exists

Record the exact numeric draft ID, candidate, assets and attestations. Preserve
the tag and finish only the missing publication effects after reviewing those
identities; do not start a fresh release for the same version. The numeric resume
procedure below is restricted to the preserved 0.1.8 incident. Other incidents
need their own reviewed recovery and recorded evidence.

### Historical 0.1.8 release commit is already on `main`

The version commit must not be reverted merely to rerun automation. For the
preserved 0.1.8 incident, use numeric resume below: it accepts a normal reviewed
merge that retains the exact original candidate, verifies original provenance,
promotes `latest` from the immutable digest and publishes the numeric draft ID.
Do not replace this with a promotion from a mutable version tag or a tag-based
draft lookup. For any other incident, stop and prepare a separately reviewed
recovery with its own recorded identities and cryptographic evidence.

### Release is published, but platform packages are missing

Do not recreate the release. For the preserved 0.1.8 incident, follow the numeric
resume procedure below; it resolves and reuses the matching package run at the
original tag. Inspect any completed unsuccessful run at its reported URL and
diagnose the failure before a separately authorized retry or admission through
the normal GitHub Actions path. The helper never retries or admits these runs.
The build and installer jobs are read-only and run from the existing release tag.
Approve the single protected `publish-packages` job only after all package
verification jobs have passed.

### Next-development PR is missing

For fresh Maven releases, inspect the existing `release/prepare-next-*` branch
and open the standard **Prepare for next development iteration** PR. Its
already verified commits contain Maven's next-snapshot POMs followed by the
matching citation and `.mvn/release-version.properties` update. Use the normal
required checks and a merge commit. This housekeeping step does not invalidate
an otherwise verified release.

Historical 0.1.8 recovery prepares that metadata from reviewed `main`. It reads
the version configuration at its historical path and moves it to
`.mvn/release-version.properties` in the next-development PR. The immutable
artifact and recovery ancestry checks still use the original exact allowlists;
the configuration rename cannot be inserted into the preserved artifact or its
reviewed recovery diff.

## Preserved Fresnel 0.1.8 numeric resume

This is an incident-bound recovery in the existing `workflow_dispatch` chain.
Fresh releases follow the [Maven release procedure](maven-release.md) and bring
next-development changes to `main` through a normal PR. Keep the existing Maven
verification, security, quality and coverage gates unchanged.

The original publisher created the annotated tag and uploaded both original
assets to a draft, then failed because `releases/tags/0.1.8` returned 404. The
release collection and numeric `releases/430398234` endpoint exposed the draft.
Fresh creation now resolves exactly one authenticated non-prerelease draft by
exact tag from the paginated release collection, never by newest release.

| Recorded identity | Exact value |
| --- | --- |
| Repository | `carstenartur/Fresnel` |
| Baseline main | `c3bca3ac5aa550e5af32cbc3c79aa54a567d1fab` |
| Original artifact candidate | `08c9a93a4a7bb3437377019711af1b1f9cc70773` |
| Original candidate branch | `release/candidate-0.1.8-41279140538-1` |
| Original annotated tag | `0.1.8` |
| Annotated tag object | `40f03ac0cc0b9cfe0bf6bd8cdbf9fe2daf9af94f` |
| Preserved numeric release ID | `430398234` |
| Original publication run | `41279261127`, attempt `1` |
| Original JAR asset ID | `697503326` |
| Original checksum asset ID | `697503328` |
| JAR SHA256 | `f9be8ad9c146f36c668f0cb229766512aa07b962d852178827196f99ffc8e2a7` |
| Versioned image digest | `sha256:f46673dddb83d0008d6f28c3aba899222016ba04bbede5b481def5005186e792` |

**Current configuration blocker (observed 2026-11-01):** the public environment
API returned `protection_rules: []`, `deployment_branch_policy: null`, and
`can_admins_bypass: true` for `release`. Required reviewers and selected deployment
refs are absent; this is known, not an unknown approval state. Numeric resume
fails closed before any control-ref creation, dispatch or publication write when
these documented protections are absent or unreadable. A dry run can report the
exact policy blocker while making zero remote writes. The helper neither changes
settings nor accepts approvals arrays or a successful old run as policy evidence.
An administrator must establish the documented reviewer/ref configuration through
the normal settings process before publishing can proceed. No alternative event,
identity, token, environment or browser login is part of recovery.

The policy check reads the actual environment and all deployment policies. It
requires a reviewer other than the workflow initiator, `prevent_self_review: true`,
selected deployment policies, and exactly the two branch/tag patterns listed
above. A team reviewer is accepted; GitHub enforces membership and self-review
protection. Other policy forms fail closed for manual inspection. Repository
settings and reviewer approval remain separate from artifact verification.

### Order and remaining manual entry point

1. Prepare one normal repair PR rooted in the exact preserved candidate. Its
   changes after that candidate are confined to `deploy-release.yml`,
   `publish-release.yml`, the publication-state helper and test, and this document.
   Satisfy the existing full Maven/security/coverage/quality gates and merge with
   a **merge commit**, preserving candidate ancestry. Squash/rebase recovery is
   rejected when it removes the original candidate from main history.
2. Inspect current `main`. Numeric resume verifies the original baseline parent,
   five-file metadata-only candidate (including the original release date),
   unchanged candidate branch, annotated tag object and peel, exact numeric
   release/run/repository/workflow binding, and recovery-only diff from candidate
   to reviewed main. Runtime, POM or other source drift after the candidate aborts.
3. From the GitHub Actions **Release** workflow, select current `main`, enter the
   following exact incident inputs, and first run with `dry_run: true`:

   ```text
   resume_release_id: 430398234
   resume_publication_run_id: 41279261127
   expected_candidate_sha: 08c9a93a4a7bb3437377019711af1b1f9cc70773
   next_development_version: 0.1.9-SNAPSHOT
   next_version_increment: patch
   dry_run: true
   ```

   The same canonical dispatch can be invoked with an authorized GitHub CLI:

   ```bash
   gh workflow run deploy-release.yml --repo carstenartur/Fresnel --ref main \
     -f resume_release_id=430398234 \
     -f resume_publication_run_id=41279261127 \
     -f expected_candidate_sha=08c9a93a4a7bb3437377019711af1b1f9cc70773 \
     -f next_development_version=0.1.9-SNAPSHOT \
     -f next_version_increment=patch -f dry_run=true
   ```

   Dispatch is the remaining manual entry point when the available connector
   cannot run `workflow_dispatch`. Do not create another trigger to get around it.
4. While the release is draft, its complete paginated asset collection must
   contain exactly the two preserved originals; additional draft files stop
   recovery without deletion. Published retries may retain later platform assets.
   The rehearsal downloads the two originals by numeric asset ID, hashes the
   actual bytes, checks the exact checksum contents and metadata digests,
   resolves the versioned image digest and cryptographically verifies **both**
   original attestations with `gh attestation verify`. Certificate policies pin
   repository, signer workflow, original candidate source and signer digests, and
   original candidate source ref. The verified SLSA receipt must identify the
   original publication run and subject hashes. The artifact candidate is always
   the recorded SHA, even though recovery executes different reviewed code.
5. Resolve the environment blocker and review the dry-run result. Run the same
   inputs with `dry_run: false` only when the normal protected path is ready. The
   orchestrator revalidates the complete state, creates a fresh
   `release/candidate-recovery-0.1.8-<run-id>-<attempt>` control branch **exactly at
   reviewed current main**, and dispatches the existing **Publish Release** there.
   This matches the existing candidate deployment pattern. Review its normal
   `release` environment deployment; no approval is inferred from creation of the
   control ref.
6. The resume publisher uses the existing publication concurrency domain and
   environment. Before writes it repeats all identity, downloaded-byte,
   cryptographic attestation, image and main/control-ref checks. It repeats the
   observation immediately before the first mutation and after image promotion.
   Each observation renews the current-main lease after downloads, attestation
   verification and environment reads, immediately before returning write evidence.
   Comparisons retain stable release/asset identity, content and publication state;
   download counters and incidental API timestamps do not cause false drift.
   The actual `latest` digest (or confirmed requested-manifest absence) is retained
   as destination evidence, so an old-digest change or missing-to-present change
   stops recovery before any write. Authorization, proxy, network and parse
   failures do not establish manifest absence.
   It promotes `latest` from `ghcr.io/carstenartur/fresnel@sha256:...`, publishes
   only numeric release `430398234`, and verifies the result. It performs no
   rebuild, re-attestation, tag creation, main update or preserved-ref deletion.
7. After core publication, resume explicitly dispatches and waits for the existing
   `release-package.yml` at unchanged tag `0.1.8`, with deterministic request ID
   `recovery-0.1.8-41279261127`. This explicit resume path is independent of the
   removed **Complete Release** event hook and still runs when the resume
   publisher is dispatched independently. Existing successful or
   running package requests are reused. Completed unsuccessful requests report
   their run URL, status and conclusion without retrying or admitting them.
   Diagnose them separately and obtain explicit authorization for any normal
   GitHub retry/admission; a subsequent numeric resume discovers and watches the
   same run after that external action. After watching a package run, the helper
   re-reads its completed-success metadata and paginates jobs for that current
   attempt. Exactly one `Attach verified platform packages` job must have
   completed successfully on that same run, attempt and original artifact head.
   It re-reads the run afterward to reject an attempt change. A validation-only
   success with missing or skipped attachment is insufficient. Ambiguous, failed,
   incomplete or differently bound attachment proof stops for inspection without
   automatic retry. Package attachment still uses its existing `release`
   environment job.
8. Housekeeping fast-forwards the maintenance branch to reviewed main only under
   the existing no-force ancestry rules. It prepares next-development metadata
   from reviewed main and opens the ordinary next-SNAPSHOT PR, retaining all
   recovery changes. A matching existing next-development branch/PR is validated
   and reused. No existing branch is overwritten; the original candidate stays.

A retry rechecks the complete evidence. If only `latest` promotion completed, it
publishes the preserved draft without rebuilding. If the exact numeric release
is already published with the correct digest, core publication is a no-op and
post-publication completion can continue. A published release with an unexpected
`latest` digest fails for inspection. Core success and package/housekeeping
failures are reported separately. If `main` moves or source changes beyond the
repair allowlist, stop and review the new state instead of weakening the lease.

The regression suites run from the existing canonical preflight. They qualify
only the release logic; local success does not qualify the full Maven gate,
Java/frontend/native matrix, live cryptographic verification, live policy or
protected approvals. The hosted required gates and release jobs remain necessary.

### Primary interfaces

The helper uses the documented
[GitHub CLI attestation verifier](https://cli.github.com/manual/gh_attestation_verify),
including `--source-digest`, `--signer-digest`, `--source-ref`, `--signer-workflow`,
`--cert-identity` and its `verificationResult.statement` JSON output. The policy
check uses [environment](https://docs.github.com/en/rest/deployments/environments)
and [deployment branch policy](https://docs.github.com/en/rest/deployments/branch-policies)
REST responses, rather than an invented approval receipt. Image resolution uses
[Buildx manifest JSON](https://docs.docker.com/reference/cli/docker/buildx/imagetools/inspect/).

## Incident record

For every partial release, record:

- orchestration and publication workflow URLs and initiating actor;
- expected starting `main` SHA and immutable candidate SHA;
- protected-environment reviewer and approval time for core and package writes;
- tag, draft/published release and GHCR image digests observed;
- attestations and checksums verified;
- cleanup or completion commands executed.

