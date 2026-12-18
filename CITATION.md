# Citation

If you use **Fresnel**, please cite the archived software release and the repository.

## Research Resource Identifier

SciCrunch-approved resource citation: **Fresnel, RRID:SCR_029477** ([resource resolver](https://scicrunch.org/resolver/SCR_029477)). Include the RRID alongside the DOI of the exact software release used. The RRID identifies the resource across versions and does not imply scientific validation.

## Preferred citation

Carsten Hammer. **Fresnel**. Version 0.1.10-SNAPSHOT. 2026. Software. GitHub repository: https://github.com/carstenartur/Fresnel

When a Zenodo DOI is minted for a release, prefer the Zenodo citation shown on the release page and keep the GitHub repository URL as the code source.

## BibTeX template

```bibtex
@software{hammer_fresnel_2026,
  author       = {Hammer, Carsten},
  orcid        = {https://orcid.org/0009-0005-1047-6381},
  title        = {Fresnel},
  version      = {0.1.10-SNAPSHOT},
  publisher    = {GitHub and Zenodo},
  url          = {https://github.com/carstenartur/Fresnel},
  license      = {MIT}
}
```

## Author identifier

Carsten Hammer's ORCID iD is [https://orcid.org/0009-0005-1047-6381](https://orcid.org/0009-0005-1047-6381).

## What to cite

- Cite the Zenodo DOI for stable archival reference once available.
- Cite the GitHub repository when referring to the active development version.
- Cite specific commits or release tags when reproducibility depends on the exact implementation state.

## Archived releases and related work

Use the [project DOI](https://doi.org/10.5281/zenodo.20838658) for all versions. For reproducibility cite the release used, for example [Fresnel 0.1.9](https://doi.org/10.5281/zenodo.25124152).

The current source uses the stable [Regelsuche 0.5.5](https://doi.org/10.5281/zenodo.25141550) optimization SDK from Maven Central for six-exposure planning and reconstruction. New reconstruction evidence records the version loaded at runtime.

Fresnel 0.1.9 used [Regelsuche](https://doi.org/10.5281/zenodo.20951899) via the [SDK 0.5.5-preview.2 archive](https://github.com/carstenartur/Regelsuche/tree/f43e25ddb7141f2b0fd257b02e343622c894ad0c/maven). Cite this pinned preview for that experiment.

## Release verification

Ordinary `mvn verify` runs the citation checks with the backend tests. For a focused check, run `mvn -f .github/citation/pom.xml test` from the repository root; the standalone release verifier compiles the same test source. These offline checks verify the current SDK version and release citation while preserving historical references. When changing a dependency or citation, verify its version on Zenodo, then update the Maven test, both citation files, README and .zenodo.json together. Keep historical references tied to their original versions. After publication check the new version DOI before adding it to the archive list.
