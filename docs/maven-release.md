# Maven releases

Fresh releases use Maven Release Plugin 3.3.1. The repository publishes the
application to GitHub Releases and GHCR, with native packages added by the
existing `Complete Release` and `Release Packages` workflows. There is no Maven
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
4. Follow **Publish Release** and **Complete Release** to completion. The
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
completion workflow builds and attaches the native packages from the same tag.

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

The incident-specific recovery procedure in `release-recovery.md` remains
restricted to the preserved historical 0.1.8 candidate and draft. A new Maven
release does not reuse that draft, tag or incident recovery mode.
