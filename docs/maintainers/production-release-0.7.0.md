# Test Lens 0.7.0 production release

This document records the release process and the pre-publication evidence for **Selenium Test Lens 0.7.0 — Reports
that explain the failure**. 0.7.0 follows 0.6.0 directly.

**Status: prepared, not published.** Publication receipts are added after the owner publishes the staged deployment.

## Scope

| Area | Change | Evidence |
| --- | --- | --- |
| HTML reports | Answer-first session, suite and log-exported reports | [Reports](../observability/reports.md), [What's new](../whats-new-0.7.0.md) |
| Sensor final failure | `SensorFailure` and `SensorDiagnostics` snapshots, public API additions | [Sensor final failure](../observability/reports.md#sensor-final-failure) |
| Runtime details | Allowlisted `runtime.*` attributes on the configuration event | [CHANGELOG](https://github.com/Test-Lens/selenium-test-lens/blob/main/CHANGELOG.md) |
| Fixes | Failure bundle attributes, page wait durations | [CHANGELOG](https://github.com/Test-Lens/selenium-test-lens/blob/main/CHANGELOG.md) |
| Release metadata | Reactor `0.7.0`, publication policy, MkDocs release fields, documentation | This document |

## Release process

The process is unchanged from [0.6.0](production-release-0.6.0.md):

1. Review and merge the verified source. Hosted CI and the manual **Release Check** workflow run on the merged commit.
2. Stage locally with the existing `central-release` profile. The profile signs with the existing key
   `7C21B14451B2C876E87796C2723272178ED7A876` through `gpg-agent` and pinentry, and uses `autoPublish=false` and
   `waitUntil=validated`. No passphrase is stored in any file, log or setting.
3. Validate the staged deployment, then publish it in the Central Portal after owner approval.
4. Verify the public Central artifacts and signatures.
5. Create the annotated tag `v0.7.0` on the published commit. The tag triggers the **Documentation** workflow, which
   publishes `/0.7.0/` and moves `latest`. Older versions stay unchanged.
6. Create the GitHub Release from the prepared [release notes](release-notes-0.7.0.md) and run the post-release
   consumer smoke test.

## Pre-publication evidence

Results are recorded below as each check completes.

### Page Health Guard performance: 0.6.0 and 0.7.0 under identical conditions

The full local Chrome `browser-it` run once reported a P2 failure in `PageHealthPerformanceIT`. The median overhead
of the guard on the success path was 15.9 ms against a limit of 12.9 ms. The test passed when run alone, and its code
path is unchanged since 0.6.0. The Page Health Guard and network packages have no source changes since `v0.6.0`.

To separate load from a regression, the unchanged test was run three times for each version. The runs alternated
between clean worktrees of `v0.6.0` (`69f6c407`) and the 0.7.0 candidate (`79b2e8a2`). The machine, headless
Chrome 158 and JDK 17 were the same, and nothing else was running. The limit is the larger of 5% of the median
without the guard and 2 ms, so it follows the machine's speed.

| Run | Median without guard | Median with guard | Median overhead | Limit | Commands per operation |
| --- | --- | --- | --- | --- | --- |
| 0.6.0, run 1 | 334.9 ms | 341.2 ms | 6.4 ms | 16.7 ms | 15.00 = 15.00 |
| 0.6.0, run 2 | 310.5 ms | 307.9 ms | -2.6 ms | 15.5 ms | 15.00 = 15.00 |
| 0.6.0, run 3 | 236.9 ms | 239.6 ms | 2.7 ms | 11.8 ms | 15.00 = 15.00 |
| 0.7.0, run 1 | 285.6 ms | 291.4 ms | 5.8 ms | 14.3 ms | 15.00 = 15.00 |
| 0.7.0, run 2 | 322.5 ms | 324.8 ms | 2.3 ms | 16.1 ms | 15.00 = 15.00 |
| 0.7.0, run 3 | 282.1 ms | 281.8 ms | -0.3 ms | 14.1 ms | 15.00 = 15.00 |

Every run passed, with no probe on the success path. The mean overhead was 2.1 ms for 0.6.0 and 2.6 ms for 0.7.0.
Both ranges lie within the same noise band of about 9 ms, and the guard issues no extra WebDriver command.

**Conclusion.** The earlier failure came from load on the machine during the full browser run. A CPU-bound
neighbour widens the measured spread and lowers the limit. It is not a regression, and the threshold was not changed.
