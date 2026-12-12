package org.fresnel.backend.build;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class SupplyChainConfigurationTest {

    private static final Pattern USES_PATTERN =
            Pattern.compile("^\\s*(?:-\\s*)?uses:\\s*([^\\s#]+)");
    private static final Pattern ACTION_SHA_PATTERN =
            Pattern.compile("^[^@\\s]+@[0-9a-f]{40}$");
    private static final Pattern DOCKER_ACTION_DIGEST_PATTERN =
            Pattern.compile("^docker://[^@\\s]+@sha256:[0-9a-f]{64}$");
    private static final Pattern FROM_PATTERN =
            Pattern.compile("^\\s*FROM\\s+([^\\s]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern IMAGE_DIGEST_PATTERN =
            Pattern.compile("^[^@\\s]+@sha256:[0-9a-f]{64}$");

    private static final Path ROOT = findRepositoryRoot();
    private static final Path WORKFLOWS = ROOT.resolve(".github/workflows");

    @Test
    void releaseMetadataCommitsContainEveryReactorModule() throws IOException, InterruptedException {
        Process process = new ProcessBuilder(
                "python3", ".github/scripts/test-release-metadata-commits.py")
                .directory(ROOT.toFile())
                .redirectErrorStream(true)
                .start();
        String output = new String(process.getInputStream().readAllBytes(), UTF_8);
        assertThat(process.waitFor())
                .as("Maven release history, reactor metadata and tag guards: %s", output)
                .isZero();
    }

    @Test
    void releasePackagesCompleteOnlyForTheVerifiedPublishedTag() throws IOException, InterruptedException {
        Process process = new ProcessBuilder(
                "python3", ".github/scripts/test-complete-release-packages.py")
                .directory(ROOT.toFile())
                .redirectErrorStream(true)
                .start();
        String output = new String(process.getInputStream().readAllBytes(), UTF_8);
        assertThat(process.waitFor())
                .as("Published-release package completion and retry states: %s", output)
                .isZero();
    }

    @Test
    void immutableSupplyChainAndReleaseInvariantsArePartOfMavenVerify() throws IOException {
        List<String> errors = new ArrayList<>();

        checkWorkflowActions(errors);
        checkDockerfileBases(errors);
        checkReleaseInvariants(errors);

        assertThat(errors)
                .as("Supply-chain configuration must be reproducible with 'mvn verify'")
                .isEmpty();
    }

    private static Path findRepositoryRoot() {
        Path current = Path.of("").toAbsolutePath().normalize();
        while (current != null) {
            if (Files.isRegularFile(current.resolve("pom.xml"))
                    && Files.isDirectory(current.resolve(".github/workflows"))
                    && Files.isRegularFile(current.resolve("Dockerfile"))) {
                return current;
            }
            current = current.getParent();
        }
        throw new IllegalStateException("Could not locate the Fresnel repository root");
    }

    private static void checkWorkflowActions(List<String> errors) throws IOException {
        List<Path> workflowPaths;
        try (Stream<Path> paths = Files.list(WORKFLOWS)) {
            workflowPaths = paths
                    .filter(path -> {
                        String name = path.getFileName().toString();
                        return name.endsWith(".yml") || name.endsWith(".yaml");
                    })
                    .sorted()
                    .toList();
        }

        if (workflowPaths.isEmpty()) {
            errors.add("No GitHub Actions workflows found");
            return;
        }

        for (Path workflow : workflowPaths) {
            List<String> lines = Files.readAllLines(workflow, UTF_8);
            for (int index = 0; index < lines.size(); index++) {
                Matcher matcher = USES_PATTERN.matcher(lines.get(index));
                if (!matcher.find()) {
                    continue;
                }

                String reference = stripQuotes(matcher.group(1));
                if (reference.startsWith("./")) {
                    continue;
                }
                if (reference.startsWith("docker://")) {
                    if (!DOCKER_ACTION_DIGEST_PATTERN.matcher(reference).matches()) {
                        errors.add(location(workflow, index + 1)
                                + ": Docker action is not pinned by sha256 digest: "
                                + reference);
                    }
                    continue;
                }
                if (!ACTION_SHA_PATTERN.matcher(reference).matches()) {
                    errors.add(location(workflow, index + 1)
                            + ": action is not pinned to a full commit SHA: "
                            + reference);
                }
            }
        }
    }

    private static void checkDockerfileBases(List<String> errors) throws IOException {
        Path dockerfile = ROOT.resolve("Dockerfile");
        if (!Files.isRegularFile(dockerfile)) {
            errors.add("Dockerfile is missing");
            return;
        }

        List<String> lines = Files.readAllLines(dockerfile, UTF_8);
        for (int index = 0; index < lines.size(); index++) {
            Matcher matcher = FROM_PATTERN.matcher(lines.get(index));
            if (!matcher.find()) {
                continue;
            }
            String image = matcher.group(1);
            if (!image.equalsIgnoreCase("scratch")
                    && !IMAGE_DIGEST_PATTERN.matcher(image).matches()) {
                errors.add("Dockerfile:" + (index + 1)
                        + ": base image is not pinned by sha256 digest: "
                        + image);
            }
        }
    }

    private static void checkReleaseInvariants(List<String> errors) throws IOException {
        Path orchestrator = WORKFLOWS.resolve("deploy-release.yml");
        String orchestratorContent = requireTokens(orchestrator, orderedMap(
                "group: fresnel-release-orchestration", "serialized release preparation",
                "refs/heads/main", "main-only manual dispatch",
                "next_development_version:", "optional exact next development version input",
                "type: string", "exact next development version input type",
                "next_version_increment:", "typed fallback release advancement input",
                "type: choice", "non-free-form fallback release choice",
                "RELEASE=\"${CURRENT%-SNAPSHOT}\"", "repository-derived release version",
                "test-release-version-plan.py", "release planner regression tests",
                "release-version-plan.py", "strict release version planner",
                "NEXT_DEVELOPMENT_VERSION_INPUT: ${{ inputs.next_development_version }}",
                        "exact next version input handoff",
                "--next-development-version \"$NEXT_DEVELOPMENT_VERSION_INPUT\"",
                        "validated exact next development version",
                "publish-release.yml", "separate immutable-candidate publication",
                ".mvn/release-version.properties", "project configuration separate from Maven's descriptor",
                "maven-release-state.py candidate", "candidate history and complete reactor validation",
                "maven-release-state.py development", "next-development history validation",
                "complete-release-packages.py", "explicit verified package completion after publication",
                "-DpushChanges=false", "local Maven preparation before publication",
                "-DlocalCheckout=true", "dry-run verification from the local Maven tag",
                "-Dfresnel.e2e.skip=false", "browser tests in the release build",
                "actions/upload-artifact@", "original Maven prepare descriptor preservation",
                "path: release.properties", "Maven-generated descriptor artifact",
                "git push --atomic origin", "atomic isolated branches and Maven tag publication",
                "gh run watch", "publication result propagation",
                "release/candidate-", "isolated candidate branch"), errors);
        requireMavenReleaseGoal(orchestrator, orchestratorContent, "prepare", errors);
        requireMavenReleaseGoal(orchestrator, orchestratorContent, "perform", errors);
        rejectHumanReleaseVersionInput(orchestrator, orchestratorContent, errors);
        rejectTestSkips(orchestrator, orchestratorContent, errors);
        rejectDirectMainWrites(orchestrator, orchestratorContent, errors);

        Path publisher = WORKFLOWS.resolve("publish-release.yml");
        String publisherContent = requireTokens(publisher, orderedMap(
                "environment: release", "protected publication approval",
                "group: fresnel-release-publication", "serialized publication",
                "ref: ${{ github.sha }}", "exact candidate checkout",
                "EXPECTED_MAIN_SHA", "stale-main protection",
                "attest-build-provenance", "artifact provenance",
                "provenance: mode=max", "container provenance",
                "sbom: true", "container SBOM",
                "maven-release-state.py candidate", "candidate history and complete reactor validation",
                "maven-release-state.py development", "next-development history validation",
                "actions/download-artifact@", "original Maven prepare descriptor restoration",
                "run-id: ${{ steps.provenance.outputs.preparation_run_id }}", "descriptor tied to the preparation run",
                "scm.tag=$RELEASE_VERSION", "descriptor tag binding",
                "completedPhase=end-release", "completed Maven preparation",
                "scm.url=scm\\:git\\:https\\://github.com/${GITHUB_REPOSITORY}.git", "canonical descriptor SCM URL",
                "-Dfresnel.e2e.skip=false", "browser tests in the release build",
                "test \"$(git -C target/checkout rev-parse HEAD)\" = \"$GITHUB_SHA\"", "perform checkout bound to the workflow commit",
                "context: target/checkout", "container built from the performed Maven tag",
                "--verify-tag", "GitHub release reuses the Maven tag"), errors);
        requireMavenReleaseGoal(publisher, publisherContent, "perform", errors);
        rejectTestSkips(publisher, publisherContent, errors);
        rejectDirectMainWrites(publisher, publisherContent, errors);

        Path packager = WORKFLOWS.resolve("release-package.yml");
        String packagerContent = requireTokens(packager, orderedMap(
                "Test and build jar + ZIP/tar.gz", "tested release package production",
                "publish-packages", "single package publication job",
                "environment: release", "protected package attachment approval",
                "refs/tags/${TAG}", "immutable-tag package execution",
                "Attach files to GitHub Release", "explicit release attachment step"), errors);
        rejectTestSkips(packager, packagerContent, errors);
    }

    private static String requireTokens(
            Path workflow, Map<String, String> required, List<String> errors) throws IOException {
        if (!Files.isRegularFile(workflow)) {
            errors.add("Required workflow is missing: " + ROOT.relativize(workflow));
            return null;
        }

        String content = Files.readString(workflow, UTF_8);
        required.forEach((token, purpose) -> {
            if (!content.contains(token)) {
                errors.add(workflow.getFileName() + " is missing '" + token
                        + "' required for " + purpose);
            }
        });
        return content;
    }

    private static void rejectHumanReleaseVersionInput(
            Path workflow, String content, List<String> errors) {
        if (content == null) {
            return;
        }
        Map<String, String> forbidden = orderedMap(
                "\n      release_version:\n", "human-entered release version",
                "${{ inputs.release_version }}", "release version read from public dispatch input");
        forbidden.forEach((token, purpose) -> {
            if (content.contains(token)) {
                errors.add(workflow.getFileName() + " still contains " + purpose
                        + ": '" + token + "'");
            }
        });
    }

    private static void rejectTestSkips(
            Path workflow, String content, List<String> errors) {
        if (content == null) {
            return;
        }
        if (content.contains("skip_tests")) {
            errors.add(workflow.getFileName()
                    + " contains 'skip_tests': production releases must never offer a test-skip path");
        }
        if (content.contains("-DskipTests") || content.contains("-Dmaven.test.skip")) {
            errors.add(workflow.getFileName()
                    + " contains a Maven test-skip argument: the release build must execute tests");
        }
    }

    private static void requireMavenReleaseGoal(
            Path workflow, String content, String goal, List<String> errors) {
        Pattern invocation = Pattern.compile(
                "\\bmvn\\s+[^\\r\\n]*org\\.apache\\.maven\\.plugins:maven-release-plugin:"
                        + "[0-9]+\\.[0-9]+\\.[0-9]+:" + goal + "\\b");
        if (content != null && !invocation.matcher(content).find()) {
            errors.add(workflow.getFileName()
                    + " must invoke the pinned Maven Release Plugin " + goal + " goal");
        }
    }

    private static void rejectDirectMainWrites(
            Path workflow, String content, List<String> errors) {
        if (content == null) {
            return;
        }
        String commands = content.replaceAll("\\\\\\r?\\n\\s*", " ");
        Pattern pushMain = Pattern.compile(
                "(?m)^\\s*(?:run:\\s*)?git\\s+push\\b[^\\r\\n]*(?:\\s|:)[\"']?"
                        + "(?:refs/heads/)?main[\"']?(?=\\s|$)");
        if (content.contains("/git/refs/heads/main") || pushMain.matcher(commands).find()) {
            errors.add(workflow.getFileName()
                    + " writes directly to main; next-development changes require the ordinary PR checks");
        }
    }

    private static Map<String, String> orderedMap(String... entries) {
        if (entries.length % 2 != 0) {
            throw new IllegalArgumentException("Token/purpose entries must be paired");
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (int index = 0; index < entries.length; index += 2) {
            result.put(entries[index], entries[index + 1]);
        }
        return result;
    }

    private static String stripQuotes(String value) {
        if (value.length() >= 2) {
            char first = value.charAt(0);
            char last = value.charAt(value.length() - 1);
            if ((first == '\'' && last == '\'') || (first == '"' && last == '"')) {
                return value.substring(1, value.length() - 1);
            }
        }
        return value;
    }

    private static String location(Path file, int line) {
        return ROOT.relativize(file) + ":" + line;
    }
}

