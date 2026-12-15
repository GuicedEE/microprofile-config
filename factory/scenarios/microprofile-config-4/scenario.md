# Scenario for GuicedEE/microprofile-config#4

- Issue: https://github.com/GuicedEE/microprofile-config/issues/4
- Author: Codex, scenario author
- Base revision: da746643f7b8f9bf7b774c84f4501c1c16874927
- Issue body read: 2026-12-15 12:05:30 UTC

| # | Acceptance item (verbatim) | Command or inspection | Success observation | Negative observation |
| --- | --- | --- | --- | --- |
| S1 | Refresh the default-branch analysis and confirm the revision and project key GuicedEE_microprofile-config. Report any material change to the baseline or estimate. | Inspect the issue evidence and linked SonarCloud default-branch analysis; compare its revision with `git rev-parse HEAD` in the owning repository and its metrics with the issue's 2026-03-13 baseline. | Evidence identifies the refreshed analysis URL, project key and exact scanned default-branch revision, and explains material baseline or estimate changes. | Missing, stale, mismatched or unexplained analysis fails this check. |
| S2 | Match the Maven test counts and JaCoCo report to the scanned module and revision. Explain any missing metric. | Inspect the issue evidence, CI Maven test results, JaCoCo XML and Sonar scanner import log for the analysis in S1; compare source paths, module, revision and test counts. | Evidence reconciles the scanned module and revision with test counts and the XML import and source mapping, explaining missing metrics. | Absent XML/import evidence, unmatched sources or counts, or unexplained missing metrics fail. |
| S3 | Demonstrate the affected branches with assertions and reduce uncovered executable lines where gaps exist. Record the before and after counts. | Inspect tests and assertions under `src/test`, JaCoCo XML line and branch counters for the three named classes, and before/after evidence on the issue; run `mvn verify` from the repository root. | Passing assertions exercise relevant success, failure and boundary branches; comparable before/after executable uncovered-line counts show reductions where gaps exist, with any absence of gaps supported by evidence. | Tests without behavioral assertions, unexplained uncovered gaps, missing comparable counts or failing tests fail. |
| S4 | Confirm at least 80% coverage on measurable new code and no overall regression. If no new lines qualify, document the denominator and separately verify the tests locally. | Inspect the refreshed Sonar analysis and issue evidence against the measured before baseline; compare new-code numerator/denominator and overall coverage; inspect local test results if the denominator is zero. | Measurable new code is at least 80% covered and overall coverage does not regress; alternatively a zero denominator is documented and local tests are separately verified, with no overall regression. | Below 80% for measurable new code, overall regression, or an unsupported zero-denominator claim fails. |
| S5 | Run the owning module's Maven verify lifecycle and all existing tests. Record exact revisions, commands, results, analysis URL and limitations on this issue. Separate local results from CI evidence and report blocked checks explicitly. | Run `mvn verify` from the repository root; inspect its exit status and test reports, then inspect the issue's local and CI evidence and analysis link. | Verify succeeds with all existing tests executed; issue evidence gives exact revisions, commands, results, analysis URL and limitations, and distinguishes local from CI. Blocked checks are identified rather than reported as passing. | Failed or skipped existing tests, missing evidence, conflated local/CI results or undisclosed blocked checks fail. |

## Fixtures

`fixtures/m2/` was created by the base run as an empty, isolated Maven local repository; Maven created lock files there. It contains no dependency artifacts and is not a test input for the implementer.

## Result at the base revision

At the repository root, `git rev-parse HEAD` returned `da746643f7b8f9bf7b774c84f4501c1c16874927`. Inspection of `.sonarlint/connectedMode.json` and `.github/workflows/build.yml` found the stated project key, but this does not establish a refreshed analysis (S1). Inspection of the POM, workflow and existing tests alone did not provide the CI import, comparable counters or issue evidence required by S2–S5. These inspections cannot pass the acceptance checks at base.

The root command `mvn -o '-Dmaven.repo.local=factory/scenarios/microprofile-config-4/fixtures/m2' verify` exited 1 before project execution: the isolated empty repository did not contain `guiced.net:parent:pom:2.7.0-SNAPSHOT`. No tests or JaCoCo report ran. This is an isolated dependency-resolution limitation, not evidence that the ordinary build fails. S3 and S5 are blocked at base; S2 and S4 lack measurable local results. No coverage improvement or gate result is claimed.

## Gaps

All five acceptance items have rows. A refreshed Sonar analysis, its revision, source mapping and XML import, CI and issue evidence were not available to this author under the supplied work scope. The isolated offline Maven run could not resolve the snapshot parent, so base test counts, before counters and branch execution remain unmeasured. The checker must obtain comparable baseline and final evidence and run the normal verify lifecycle in a provisioned environment. The specified `AGENTS.md` is absent at the base revision. Production behavior and unchanged exclusions also require review of the delivered changes and analysis configuration; this scenario cannot establish them from the base alone.
