# Frame Editor roadmaps and version reports

General usage and API documentation: [docs](../docs/). Published releases: [GitHub Releases](https://github.com/frame-dev/Frame-Editor/releases). The root [Changelog](../CHANGELOG.md) remains the canonical release change history and is packaged with the editor.

| Version | Status | Roadmap |
| --- | --- | --- |
| 1.0.3 | Published, Build 25 | [Roadmap](ROADMAP-1.0.3.md) |
| 1.0.4 | Published, Build 27 | [Roadmap](ROADMAP-1.0.4.md) |
| 1.0.5 | Published, Build 31 | [Roadmap](ROADMAP-1.0.5.md) |
| 1.0.6 | Published, Build 53 | [Quality and performance](ROADMAP-1.0.6.md) |
| 1.0.7 | In development, 18/45 items | [Extensions and API](ROADMAP-1.0.7.md) |
| 1.0.8 | Planned | [Themes and design](ROADMAP-1.0.8.md) |
| 1.0.9 | Planned | [Java and project workflow](ROADMAP-1.0.9.md) |

Development branches: `roadmap/1.0.6`, `roadmap/1.0.7`, `roadmap/1.0.8`, `roadmap/1.0.9`. Implementation stays on the respective version branch until release acceptance and validation are complete. Main mirrors verified roadmap progress and planning documents without containing unreleased implementation. Use each version branch for current implementation-specific evidence (including links to future documentation): [1.0.7](https://github.com/frame-dev/Frame-Editor/tree/roadmap/1.0.7), [1.0.8](https://github.com/frame-dev/Frame-Editor/tree/roadmap/1.0.8), [1.0.9](https://github.com/frame-dev/Frame-Editor/tree/roadmap/1.0.9).

## Development and acceptance workflow

This applies to all future Frame Editor roadmaps. Work through numbered items in order, verify each change with focused local/native tests or the changed-area smoke workflow, record results, and synchronize the local checkout and version branch. Do not dispatch the complete GitHub matrix after each item. After the entire roadmap implementation and focused checks are finished, present an isolated local acceptance preview with a representative example workspace and the latest compatible official extensions. Only after explicit preview acceptance, dispatch the complete GitHub validation-only matrix for Windows, macOS and Linux on the accepted commit. Resolve any failures before release. Publishing a release or merging into main requires separate explicit release approval; never weaken the complete release gate.

## Version-specific evidence

- [1.0.5 performance report](PERFORMANCE-1.0.5.md)
- [1.0.5 extension compatibility](EXTENSION-COMPATIBILITY-1.0.5.md)
- [Build 31 validation baseline](VALIDATION-BASELINE-1.0.5.md) and [per-class CSV](validation-baseline-build31.csv)
- [1.0.6 coverage inventory](VALIDATION-COVERAGE-1.0.6.md)
