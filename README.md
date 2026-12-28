# Fresnel

[![CI](https://github.com/carstenartur/Fresnel/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/carstenartur/Fresnel/actions/workflows/ci.yml)
[![Tests](https://img.shields.io/endpoint?url=https://carstenartur.github.io/Fresnel/site/badges/tests.json)](https://carstenartur.github.io/Fresnel/site/tests/)
[![Coverage](https://img.shields.io/endpoint?url=https://carstenartur.github.io/Fresnel/site/badges/coverage.json)](https://carstenartur.github.io/Fresnel/site/coverage/)
[![CodeQL](https://github.com/carstenartur/Fresnel/actions/workflows/github-code-scanning/codeql/badge.svg?branch=main)](https://github.com/carstenartur/Fresnel/security/code-scanning)
[![E2E](https://github.com/carstenartur/Fresnel/actions/workflows/e2e.yml/badge.svg?branch=main)](https://github.com/carstenartur/Fresnel/actions/workflows/e2e.yml)
[![Maven Site](https://github.com/carstenartur/Fresnel/actions/workflows/site.yml/badge.svg?branch=main)](https://carstenartur.github.io/Fresnel/site/)
[![License](https://img.shields.io/github/license/carstenartur/Fresnel)](LICENSE)
[![SBOM](https://img.shields.io/badge/SBOM-CycloneDX-informational?logo=owasp)](https://github.com/carstenartur/Fresnel/dependency-graph/sbom)
[![Release](https://img.shields.io/github/v/release/carstenartur/Fresnel?sort=semver)](https://github.com/carstenartur/Fresnel/releases/latest)
[![Docker](https://img.shields.io/badge/Docker-ghcr.io%2Fcarstenartur%2Ffresnel-blue?logo=docker)](https://github.com/carstenartur/Fresnel/pkgs/container/fresnel)
[![DOI](https://zenodo.org/badge/DOI/10.5281/zenodo.20838658.svg)](https://doi.org/10.5281/zenodo.20838658)
[![RRID:SCR_029477](https://img.shields.io/badge/RRID-SCR_029477-blue)](https://scicrunch.org/resolver/SCR_029477)

Fresnel is an open platform for **computational diffractive optics and
reproducible optical measurement workflows**. It combines optical models,
deterministic renderers and measurement targets, validation, manufacturing
exports, reproducible `.fresnel` jobs and a React/Spring Boot application.

## Capabilities

- binary-amplitude and greyscale-phase Fresnel zone plates;
- RGB and multi-focus diffractive elements;
- hexagonal macro cells and printable window foils;
- Gerchberg–Saxton computer-generated holograms;
- orientation-specific variable-line printer calibration gratings;
- Background-Oriented Schlieren displacement maps from still pairs, image sequences and video
- display photometric stereo for measured normals, relative albedo and interactive relighting
- optical propagation and quality analysis;
- PNG, SVG, PDF, DXF, Gerber, STL and trusted-profile PCL production paths;
- versioned plugin schemas and deterministic `.fresnel` job execution;
- provider-neutral, exact-once camera-capture contracts with visible redacted
  connection status.

## Project structure

- **`optics-core/`** — pure Java optical models, renderers, validators and
  production exporters.
- **`measurement-core/`** — framework-free target, session, capture-plan and
  capture-provider contracts for measurement plugins.
- **`backend/`** — Spring Boot REST API, job execution, persistence, security,
  desktop integration and bundled SPA hosting.
- **`frontend/`** — React, TypeScript and Vite single-page application.
- **`docs/`** — plugin contracts, experiment procedures, QA assessments and
  deployment guidance.
- **`packaging/`** — release archives, native installers and verification tools.

## Installation

Fresnel supports four operating modes:

| Mode | Intended use | Java required |
|---|---|---:|
| Docker | controlled server/container deployment | no |
| Windows installer | local desktop use | no |
| Linux installer | local desktop use | no |
| executable JAR | development, CI or managed servers | JDK/JRE 25 |

The native installers and default JAR profile are **loopback-only**. Network
profiles fail closed unless explicit non-default credentials are supplied.

### Docker

The container activates the strict `container` profile. Both application
passwords are mandatory, must contain at least 12 characters, must differ and
may not use a published default. This README intentionally contains no example
password values: provide all secrets through the calling environment or an
external secret manager.

```bash
export FRESNEL_SECURITY_USER_USERNAME=alice
export FRESNEL_SECURITY_ADMIN_USERNAME=fresnel-admin
: "${FRESNEL_SECURITY_USER_PASSWORD:?set the application-user password}"
: "${FRESNEL_SECURITY_ADMIN_PASSWORD:?set the administrator password}"
export FRESNEL_SECURITY_USER_PASSWORD FRESNEL_SECURITY_ADMIN_PASSWORD

docker run --rm -p 127.0.0.1:8080:8080 \
  -e FRESNEL_SECURITY_USER_USERNAME \
  -e FRESNEL_SECURITY_USER_PASSWORD \
  -e FRESNEL_SECURITY_ADMIN_USERNAME \
  -e FRESNEL_SECURITY_ADMIN_PASSWORD \
  ghcr.io/carstenartur/fresnel:latest
```

For persistent H2 storage, compose `standalone` with the final strict
`container` profile:

```bash
docker run --rm -p 127.0.0.1:8080:8080 \
  -e SPRING_PROFILES_ACTIVE=standalone,container \
  -e FRESNEL_DATA_DIR=/data \
  -e FRESNEL_SECURITY_USER_USERNAME \
  -e FRESNEL_SECURITY_USER_PASSWORD \
  -e FRESNEL_SECURITY_ADMIN_USERNAME \
  -e FRESNEL_SECURITY_ADMIN_PASSWORD \
  -v fresnel-data:/data \
  ghcr.io/carstenartur/fresnel:latest
```

See [Secure deployment](docs/security/deployment.md) before binding Fresnel to a
LAN or public interface. **HTTP Basic must be protected by TLS off loopback.**

### Windows and Linux installers

Download the current `.msi`, `.deb` or portable archive from the
[Releases page](https://github.com/carstenartur/Fresnel/releases). Native
installers bundle Java 25, register `.fresnel` jobs and store user data outside
the installation directory.

Typical data locations:

| Platform | Data directory |
|---|---|
| Windows | `%APPDATA%\Fresnel\` |
| Linux | `$HOME/.local/share/Fresnel/` |
| macOS / plain JAR | configurable with `FRESNEL_DATA_DIR` |

The desktop profile binds to `127.0.0.1` and is intended for one local user.
Full platform instructions are in
[`packaging/README-install.md`](packaging/README-install.md).

### Executable JAR

```bash
# Local in-memory database; loopback only
java -jar backend-<version>.jar

# Local persistent H2 database; loopback only
java -Dspring.profiles.active=standalone -jar backend-<version>.jar
```

For PostgreSQL, set all database and application secrets before starting the
process. There are no production password fallbacks and no password values are
shown here:

```bash
export SPRING_PROFILES_ACTIVE=postgres
export DB_URL='jdbc:postgresql://db.example.internal:5432/fresnel'
export DB_USER='fresnel_app'
export FRESNEL_SECURITY_USER_USERNAME=alice
export FRESNEL_SECURITY_ADMIN_USERNAME=fresnel-admin
: "${DB_PASSWORD:?set the database password}"
: "${FRESNEL_SECURITY_USER_PASSWORD:?set the application-user password}"
: "${FRESNEL_SECURITY_ADMIN_PASSWORD:?set the administrator password}"
export DB_PASSWORD FRESNEL_SECURITY_USER_PASSWORD FRESNEL_SECURITY_ADMIN_PASSWORD
java -jar backend-<version>.jar
```

## Authentication and authorization

Fresnel uses stateless HTTP Basic authentication.

Public analytical endpoints include validation, bounded previews, deterministic
measurement-target manifests and design recommendations. Mutating operations,
production downloads, manufacturing exports and all render-job lifecycle
endpoints require authentication.

The loopback-only local profile seeds development accounts. Their credential
values are deliberately not repeated in this public README. Never expose the
local profile to a network; the `container` and `postgres` profiles require
explicit non-default credentials.

Saved designs and render jobs are owner-scoped. Render-job identifiers contain
192 bits of random entropy, but remain private identifiers rather than public
share links. Only the owner or an administrator may read status, progress events
or results. Unknown and unauthorized identifiers both return `404`.

## Local development

Requirements: JDK 25, Maven and Node.js 20.

```bash
# Backend, in-memory H2, loopback only
mvn -pl backend spring-boot:run
```

```bash
# Frontend development server
cd frontend
npm ci --legacy-peer-deps
npm run dev
```

Vite serves the UI at `http://localhost:5173` and proxies `/api` to the backend
at `http://localhost:8080`.

Build the complete application:

```bash
mvn -B verify
java -jar backend/target/backend-*.jar
```

Build a local container after supplying the required credentials through the
shell environment or a secret manager:

```bash
docker build -t fresnel:dev .
: "${FRESNEL_SECURITY_USER_PASSWORD:?set the application-user password}"
: "${FRESNEL_SECURITY_ADMIN_PASSWORD:?set the administrator password}"
export FRESNEL_SECURITY_USER_PASSWORD FRESNEL_SECURITY_ADMIN_PASSWORD
docker run --rm -p 127.0.0.1:8080:8080 \
  -e FRESNEL_SECURITY_USER_PASSWORD \
  -e FRESNEL_SECURITY_ADMIN_PASSWORD \
  fresnel:dev
```

## Tests and quality reports

```bash
mvn -B test
mvn -B verify
cd frontend && npm run build
cd frontend && npm run e2e
```

- [Published test summary](https://carstenartur.github.io/Fresnel/site/tests/)
- [Published coverage summary](https://carstenartur.github.io/Fresnel/site/coverage/)
- [Maven Site](https://carstenartur.github.io/Fresnel/site/)
- [Professional QA assessment](docs/qa/2026-07-24-professional-qa.md)

The Maven Site generation path runs as a read-only pull-request gate. Only the
validated artifact is published from `main`.

## Plugins

| Plugin | Kind | Description |
|---|---|---|
| [Zone Plate](docs/plugins/zone-plate.md) | Design | single binary or greyscale zone plate |
| [RGB Zone Plate](docs/plugins/rgb-zone-plate.md) | Design | multi-wavelength composite |
| [Multi-Focus](docs/plugins/multi-focus.md) | Design | multiple focal targets |
| [Hex Macro Cell](docs/plugins/hex-macro-cell.md) | Design | hexagonal sub-element array |
| [Window Foil](docs/plugins/window-foil.md) | Design | printable tiled sheet |
| [Hologram](docs/plugins/hologram.md) | Design | computer-generated hologram |
| [Variable Line Grating](docs/plugins/variable-line-grating.md) | Design | orientation-specific printer calibration |
| [Background-Oriented Schlieren](docs/plugins/background-oriented-schlieren.md) | Measurement | deterministic dot target, camera-motion registration and image-plane displacement with confidence |
| [Display Photometric Stereo](docs/plugins/display-photometric-stereo.md) | Measurement | screen illumination sequence, surface normals, relative albedo, relighting and relative relief |

Open **BOS target** or **Surface scanner** to work with uploaded images or a
paired Photographer camera. **Saved experiments** lets you reopen the source
captures and export a checksummed experiment bundle.

## Documentation

- [Documentation index](docs/index.md)
- [Measurement plugin architecture](docs/measurement-plugins.md)
- [Experiments handbook](docs/experiments/first-zone-plate.md)
- [Plugin schema architecture](docs/plugin-schemas.md)
- [Secure deployment](docs/security/deployment.md)
- [Installation guide](packaging/README-install.md)

## Releases

The release workflow uses the Maven Release Plugin to prepare the version tag
and next development snapshot, then build and test the Java and frontend
applications from that tag. It publishes checksummed assets and an attested
container image. Native Windows and Linux packages are generated on matching
runners. See the [Maven release procedure](docs/maven-release.md) for dispatch,
dry-run and next-development PR instructions.

Each release can include:

- executable Spring Boot JAR;
- Windows and Linux portable archives;
- Windows MSI and Debian package with bundled Java runtime;
- SHA-256 checksums;
- versioned multi-architecture container image.

## License

See [LICENSE](LICENSE).

## AI-use disclosure

The development history includes documented AI-assisted contributions from GitHub Copilot,
including [validation, calibration and scoring documentation (PR #69)](https://github.com/carstenartur/Fresnel/pull/69)
([merged source](https://github.com/carstenartur/Fresnel/commit/3a5489270833ef615c3b948335ce86e3807218bf)).
This record does not establish a contribution percentage, artifact-specific attribution
where it is undocumented, or AI-assisted mathematical derivation. Automated
verification is not independent human review.

## Archived releases and related work

Use the [project DOI](https://doi.org/10.5281/zenodo.20838658) for all versions. For reproducibility cite the release used, for example [Fresnel 0.1.9](https://doi.org/10.5281/zenodo.25124152).

The current source uses the stable [Regelsuche 0.5.5](https://doi.org/10.5281/zenodo.25141550) optimization SDK from Maven Central for six-exposure planning and reconstruction. See the [migration and compatibility evidence](docs/testing/regelsuche-0.5.5-migration.md).

Fresnel 0.1.9 used [Regelsuche](https://doi.org/10.5281/zenodo.20951899) via the [SDK 0.5.5-preview.2 archive](https://github.com/carstenartur/Regelsuche/tree/f43e25ddb7141f2b0fd257b02e343622c894ad0c/maven). Cite this pinned preview for that experiment.

SciCrunch-approved resource citation: **Fresnel, RRID:SCR_029477** ([resource resolver](https://scicrunch.org/resolver/SCR_029477)). Include the RRID alongside the DOI of the exact software release used. The RRID identifies the resource across versions and does not imply scientific validation.

See [citation guidance](CITATION.md) for the release checks.

### Adaptive follow-up exposures

After RobustLightBundle.plan, pass the six measured noise standard deviations
in linear intensity units keyed by light ID to AdaptiveExposure.next. Supply
the anticipated noise for a new light, a target root-sum variance in directional
coefficient units and a total budget from six to eight. Only CAPTURE requests
RobustLightBundle.png(geometry, nextId). Update the map and decide again.
The covariance estimate assumes independent noise and linear response with
ambient offset. Exclude clipped evidence. This opt-in API leaves the fixed scanner
unchanged and makes no claim about real object accuracy.

Open **Robust six-exposure method → Plan extra exposures from measured noise**
after generating the plan. Enter the measured noise levels, target and maximum
count. For CAPTURE, download the suggested light PNG, measure it and add its
noise estimate. The six-file reconstruction archive stays separate.

For the geometry in RobustPlanRouteTest, a target of 0.06 and equal noise
σ = 0.01 select inner-2 after six and stop at seven. With a target of zero,
outer-2 completes the set. An independent simulation used 20,000 draws of
linear Gaussian noise and an ambient intercept.

| Lights | Predicted root trace | Simulated directional RMSE |
| --- | ---: | ---: |
| 6 | 0.07279 | 0.07310 |
| 7 | 0.05811 | 0.05842 |
| 8 | 0.05415 | 0.05430 |

Reproduce with NumPy using the eight rows of the candidate matrix in ID order
(inner-1 through outer-4), each prefixed by 1. Subset the same noise draws
for each design. The metric is a coefficient error, not a physical height error.

```python
noise = np.random.default_rng(42).normal(0, .01, (20000, 8))
for ids in ([0,2,3,4,6,7], [0,1,2,3,4,6,7], list(range(8))):
    errors = noise[:, ids] @ np.linalg.pinv(matrix[ids]).T
    print(np.sqrt(np.mean(np.sum(errors[:, 1:] ** 2, axis=1))))
```
