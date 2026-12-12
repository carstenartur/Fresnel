# Maven releases

Fresh releases use Maven Release Plugin 3.3.1. The repository publishes the
application to GitHub Releases and GHCR. The `Release` orchestrator explicitly
dispatches and waits for `Release Packages` after publication. There is no Maven
repository deployment target, so `release:perform` explicitly runs `verify`.

## Start a release

1. Merge the changes to release through the normal PR checks. Confirm that the
   current `main` build is green.
2. The parent and all reactor POMs must have the same `X.Y.Z-SNAPSHOT` version.
   `CITATION.cff` and `CITATION.md` describe that snapshot, and
   `.mvn/release-version.properties` contains `next.release.version=X.Y.Z`.
3. Run **Release** (`deploy-release.yml`) manually on `main`. The release version
   is derived from the POM. Choose the next snapshot explicitly or use the
   patch/minor/major increment. The default increments the patch version.
4. Follow **Release**, its **Publish Release** run and the linked **Release
   Packages** run to completion. The orchestrator succeeds only after the package
   attachment job succeeds. The
   `release` environment applies to release preparation, publication and package
   attachment.
5. Open a normal PR from the prepared `release/prepare-next-X.Y.Z-SNAPSHOT`
   branch, wait for the required checks and merge it. Opening the PR as the
   maintainer runs the normal `pull_request` workflows; an Actions token-created
   PR would not start those workflows automatically. Use a merge commit to retain
   the ancestry of the Maven release tag.

The **dry_run** input runs real `release:prepare` and `release:perform` operations
in the runner's local clone. It validates the tag and both version transitions,
but publishes no remote refs, release assets or container images.

## What Maven owns

The orchestrator makes a citation-only preparation commit, then invokes:

```bash
mvn -B -ntp org.apache.maven.plugins:maven-release-plugin:3.3.1:prepare \
  -DreleaseVersion="$RELEASE_VERSION" \
  -DdevelopmentVersion="$NEXT_SNAPSHOT" \
  -Dtag="$RELEASE_VERSION" \
  -Dresume=false -DpushChanges=false \
  -Darguments="-Dfresnel.e2e.skip=false"
```

The plugin executes `clean verify`, commits all reactor release versions,
creates the annotated version tag, and commits the next snapshot versions. A
separate metadata commit synchronizes the next snapshot's citations and the
project's release-version file. Maven's own `release.properties` descriptor and
backup POMs remain untracked and ignored.

The validator checks the complete commit sequence and reactor versions. It
rejects source changes, modified dependency or build configuration, mismatched
citations, wrong tags and a tracked Maven descriptor. After rechecking the
original `main` commit, the orchestrator atomically pushes the Maven tag and two
isolated release branches. It never writes directly to `main`.

The publisher runs at the Maven release commit. It verifies the originating
preparation run and restores that run's original `release.properties` artifact,
including the plugin's `scm.tag`. It then invokes:

```bash
mvn -B -ntp org.apache.maven.plugins:maven-release-plugin:3.3.1:perform \
  -DconnectionUrl="scm:git:https://github.com/${GITHUB_REPOSITORY}.git" \
  -Dgoals=verify \
  -DreleaseProfiles=frontend,release-package \
  -Darguments="-Dfresnel.e2e.skip=false"
```

`release:perform` reads the tag from the restored descriptor; `-Dtag` is a
`prepare` parameter and does not select a tag for `perform`. This builds the
checked-out tag under `target/checkout`, including the frontend,
Java tests, coverage gate and browser tests. The publisher verifies that the
checkout SHA equals the workflow SHA, takes the JAR and Docker context from that
checkout, and generates artifact/container attestations. It promotes the
attested container digest to `latest` and publishes the GitHub release. The
orchestrator then verifies the completed publisher's repository, workflow and
commit, the published release and its annotated tag. It explicitly dispatches
`release-package.yml` on that tag and waits for successful attachment of the
native packages. The deterministic request `release-<version>-<publisher-run-id>`
reuses an existing matching run. A failed or ambiguous matching run stops for
inspection instead of creating another upload.

Package completion also runs if the publisher failed after publishing the
release, for example during housekeeping. That publisher failure remains visible
in the orchestrator's result. A draft, absent release, unfinished or cancelled
publisher, or mismatched tag/commit prevents package dispatch. Dry runs and
cancelled orchestrators do not dispatch packages. The separate **Complete
verified release packages** job has only repository read and Actions dispatch
permissions; package attachment retains its existing protected environment.

The former `Complete Release` hook has been removed. On 0.1.9 GitHub created no
`workflow_run` completion run despite the active workflow and matching static
name. Explicit dispatch gives the orchestrator one observable package completion
path and avoids duplicate ownership if implicit event delivery resumes.

## Interrupted releases

Do not delete or move an existing release tag to retry. Preserve the candidate
branch, next-development branch, numeric draft release ID and workflow logs.
If preparation fails before the atomic push, no remote release refs have been
created. Fix the cause through a normal PR and start a fresh run from current
`main`.

After the atomic push, inspect **Publish Release** before retrying. Its tag,
candidate, next-development branch and original-main checks must still match.
If no draft or published release was created, the publication job can be rerun
at the preserved candidate. If a draft already exists, inspect its exact ID,
assets and attestations and finish only the missing publication steps; do not
start another fresh release with the same version.

An independently dispatched or rerun **Publish Release** workflow does not start
the fresh-release orchestrator. After verifying its published release, use the
existing **Release Packages** manual workflow on that exact release tag, with
`release_tag` equal to the tag and a request ID recorded in the recovery report.
Inspect and reuse an existing package run before dispatching another. For an
orchestrated release whose package job failed, inspect the reported package run.
After fixing its cause, rerun or approve that same package run so its identity
and original source are preserved. Then rerun only the orchestrator's failed
**Complete verified release packages** job. It reuses the successful package run
without another dispatch. A package failure leaves **Prepare Maven release**
successful, so **Re-run failed jobs** does not prepare the release again. If the
publisher itself failed, inspect that separate failure first. Do not rerun fresh
Maven preparation for an already published version.

The incident-specific recovery procedure in `release-recovery.md` remains
restricted to the preserved historical 0.1.8 candidate and draft. A new Maven
release does not reuse that draft, tag or incident recovery mode.
The historical `Publish Release` resume job already dispatches and verifies its
packages explicitly through `release-publication-state.py packages`, including
when it is run independently. Its incident-specific checks and deterministic
recovery request remain unchanged.
