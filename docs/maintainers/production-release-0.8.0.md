# Test Lens 0.8.0 production release

This document records the release process and the pre-publication evidence for **Selenium Test Lens 0.8.0 —
The whole test in one report**. 0.8.0 follows 0.7.2 directly.

**Status: published on 2027-01-02.** The owner published the deployment of the release source `88a79a07`. Three
corrections were merged between the release pull request and the release source; they are described in
[Corrections after the merge](#corrections-after-the-merge). The publication receipts are listed at the end of this
document.

## Scope

| Area | Change | Evidence |
| --- | --- | --- |
| WebDriver commands | A session records every command of the attached driver once, whichever API sent it, with target, duration, outcome, origin, calling code and step | [Command history](../observability/command-history.md), [architecture and measurements](webdriver-command-history.md) |
| Reports | Commands in steps and operations, grouped polls of a wait, a chronological axis with filters, measured setup, test body and teardown | [Reports](../observability/reports.md) |
| FAST | Limits the live presentation, not the recorded data | [Performance audit](../performance-audit.md) |
| Waits | One more sample of an element after a wait timeout, off by default | [What is new](../whats-new-0.8.0.md) |
| Network bodies | Request and response bodies through WebDriver BiDi data collectors, observation of the response to a request, assertions on status and JSON content, redacted publication | [Network bodies and response assertions](../advanced/network-bodies.md) |
| Redaction | Payload rules for JSON, form and text bodies; stricter redaction of selectors, URLs and Selenium's exception text | [Redaction](../security/redaction.md) |

## Release process

The process is unchanged from [0.7.2](production-release-0.7.2.md):

1. Pull request with the reactor at 0.8.0; every blocking job of CI and Documentation passes.
2. Merge; CI, Documentation and **Release Check** pass on the merged commit.
3. Signed Central deployment from a clean worktree at the merged commit with `autoPublish=false`. The owner unlocks the
   signing key.
4. Verification of the validated bundle: signatures, checksums, POMs, bytecode, and the consumer projects against the
   staged files.
5. The owner publishes the deployment in the Central Portal.
6. Verification of the public artifacts, the signed tag `v0.8.0`, versioned documentation, the GitHub Release and the
   consumer projects against Maven Central with empty local repositories.
7. Pull request with the receipts, which also refreshes the Pages deployment.

Steps 2 to 4 were run twice. The consumer projects of step 4 found a defect in the first deployment, which was not
published; see [Corrections after the merge](#corrections-after-the-merge).

## Pre-publication evidence

Local qualification on Windows 11 with Chrome 159 and Firefox 162, on the code of the pull request. Production classes
were compiled with JDK 17 against Selenium 4.39.0. Hosted runs are those of
[PR #13](https://github.com/Test-Lens/selenium-test-lens/pull/13).

| Check | Result |
| --- | --- |
| Unit tests of the reactor, JDK 17 | 2373 tests, 0 failures, 39 skipped |
| Unit tests of the reactor, JDK 21, built from nothing | 2373 tests, 0 failures, 39 skipped |
| Selenium runtime matrix: 4.39.0, 4.40.0, 4.41.0, 4.45.0, 4.46.0, 4.47.0, 4.51.0, 4.52.0, 4.53.0, 4.55.0 | 1575 tests of the runtime and both adapters for each version, 0 failures, with the same production classes |
| Browser suite, Chrome 159 headless, with Selenium Grid 4.53.0 for the Grid tests | 214 tests, 0 failures, 5 skipped |
| Browser suite, Firefox 162 headless | 171 tests, 0 failures, 5 skipped |
| Headed Chrome 159 and Firefox 162: network, body capture, command history, mixed journey, failure evidence | 41 tests in each browser, 0 failures, 5 skipped |
| Performance suites, Chrome 159 headless, run alone | 11 tests, 0 failures, 7 skipped without the audit flag. The workload audit with the flag sent 87, 176 and 190 WebDriver commands in FAST, DEFAULT and DEBUG, the same as 0.7.2 |
| External consumer certification (Maven consumer against staged 0.8.0 artifacts) | Pass, with the artifacts staged from this code into an isolated repository |
| Public API against `v0.7.2` | 35 types and 304 callables added, none removed; every added type has `@since 0.8.0` |
| Documentation | Three strict MkDocs builds, links, 580 documented signatures against the API manifest, version boundary, versioned-site simulation: pass |

Skipped tests are those that need a tool or an account that is not part of the run, for example the real Codex
workflow, and tests for one browser only.

### Network body capture

`NetworkBodyCaptureBrowserIT` runs a local synthetic application. Its seven tests passed on Chrome 159 local, Chrome 159
through Selenium Grid 4.53.0, and Firefox 162, headless and headed. They cover a business success and a business error
inside HTTP 200, HTTP 400 and 500 with JSON, an empty response, text and invalid JSON, parallel requests to one
endpoint, redirects, a timeout, nested sensitive data in every artifact of a failed session, assertions on content
that is not exported, the release of collected data in the browser, a collector and a listener of another component
that survive the stop, and a lost BiDi connection.

What was established without a browser, in unit tests with scripted protocol answers: a remote end that refuses data
collectors, one that collects responses only, a session that is gone when the collector is removed, and a full read
queue. These are simulations and are not evidence about any provider.

Measured costs are in the [performance audit](../performance-audit.md#network-body-capture). With body capture off, no
command is sent and no collector is installed; page time and settle time are within the spread of 0.7.2.

### Command history

Sizes, report opening times and the browser workload of 0.7.2 and 0.8.0 are in
[the architecture document](webdriver-command-history.md#measurements). Recording the history adds no WebDriver
command: the number of commands sent is the same as in 0.7.2 in every measured profile.

### Independent review

A read-only review of the network body code before the release found defects. They were corrected with regression
tests:

- A body could be reported as empty from a size the browser announced, without a read. An assertion on an empty
  response could then pass for a body that was not empty. Empty is now stated only after an empty read, or where HTTP
  rules a body out.
- A response delivered before its request event lost its body, because the body was released before the exchange was
  bound to the observation.
- `stop()` and a restart left content that was already read in memory and counted ended observations as open.
- Text that began like JSON, was not valid JSON and was not announced as JSON was redacted with text rules, which
  cannot protect fields. It is withheld now; one document a line is redacted by field. JSON inside a form value gets the
  field rules.
- After the event limit of a capture was reached, an old request could be taken for a new one.
- Smaller findings: a number with a huge exponent, a parsed document that outlived `release()`, a body that was not
  reported when the limit of captured bodies was reached, the character set of a response.

After the review, a read that an observation waits for was given priority over background reads, and the observation
gets its content before the copy for artifacts is prepared.

### A Firefox behaviour found by a probe

Firefox answered about one in 120 releases that directly followed a response with `no such network data` and stored the
body afterwards. Test Lens repeats such a release once after 400 ms. A read does not have this gap.

### Not covered

- No run against BrowserStack or another hosted provider was made. Tests of the BrowserStack SDK scenario use a driver
  and an agent that behave like the SDK; see the [qualification scenario](browserstack-qualification-0.8.0.md).
- Safari and Edge were not tested.
- A browser without WebDriver BiDi data collectors was simulated only.
- No test ran against a production system.

### Corrections after the merge

The release pull request was merged as `f22ec6c9`. Three pull requests followed before the release source.

| Pull request | Kind | What it corrected |
| --- | --- | --- |
| [PR #14](https://github.com/Test-Lens/selenium-test-lens/pull/14), merged as `530506c3` | Tests only | CI of `f22ec6c9` failed on Windows with Selenium 4.51.0 in `NetworkBodyCaptureTest.redirectsAreFollowedToTheFinalResponse`. An observation gets the content of a body before the redacted copy is listed, and two unit tests and four places of `NetworkBodyCaptureBrowserIT` read `capturedBodies()` directly after `await()`. They wait for the copy now. |
| [PR #15](https://github.com/Test-Lens/selenium-test-lens/pull/15), merged as `065ecbf7` | Product | The command history recorded the lookups of visual masks with their locator. [Visual redaction](../security/visual-redaction.md) has stated since 0.7.2 that this locator is never reported, because it can contain the sensitive value. Such a lookup is recorded with its strategy and `locator not recorded`. |
| [PR #16](https://github.com/Test-Lens/selenium-test-lens/pull/16), merged as `88a79a07` | Tests only | CI of `065ecbf7` failed in two jobs in `NetworkBodyCaptureTest.resourcesAreReleased`. The scripted browser of the test did not wait in `awaitIdle()` for the answer that was being handled, as the real channel does, so the test could stop the capture before the copy of a body was listed. |

**The defect of #15 was found by a consumer project, after the first deployment.** Deployment
`68aaf193-b800-4952-af10-0ada0b749878` was built from `530506c3` and validated. Its bundle passed the checks of
signatures, checksums, POMs and bytecode. Against its staged files, the check
`maskThatCannotBeAppliedWithholdsTheImagesAndIsNamed` of the consumer project for TestNG without the adapter failed
with Selenium 4.39.0 and 4.55.0: the report contained the locator of the mask. The deployment was not published, and
the owner was asked to drop it. No test of the reactor had compared the command history with a mask locator; #15 adds
a unit test for configured masks, supplied masks and the lookups of a provider, and an assertion in
`FailureEvidenceContextIT`.

After #15 the reactor has 2375 unit tests (0 failures, 39 skipped, JDK 17). The browser tests of failure evidence,
full-page capture, command history, the mixed journey and body capture passed on Chrome 159 and Firefox 162, and the
public API check reports 875 types and 6355 callables.

The race corrected by #16 did not occur locally: not in 300 runs of the test class in one JVM with 20 busy threads,
and not in 140 new JVMs limited to one or two processor cores. It was confirmed another way: with a body of 250 KB in
the test, the previous version fails at the assertion that failed in CI, and the corrected version passes. With
publication delayed by 150 ms in a local build, the 148 network unit tests pass, and so do `NetworkBodyCaptureBrowserIT`
and `NetworkBiDiBrowserIT` on Chrome 159.

One more failure was seen once and not again: `TestEngineeringStudioBrowserIT` exceeded its 30 s limit in the Firefox
job of `f22ec6c9`. The test starts Chrome in a child process without Test Lens, the Studio module is unchanged in
0.8.0, and the test passed in every later run.

### Publication receipts

| Item | Receipt |
| --- | --- |
| Release source | `88a79a070805099811be5f6faca7b73b1b902f53`, the merge of [PR #16](https://github.com/Test-Lens/selenium-test-lens/pull/16). Its tree is identical to the PR head `6e936aaa`. |
| Hosted checks on the release pull request | CI [53002203496](https://github.com/Test-Lens/selenium-test-lens/actions/runs/53002203496) and Documentation [53002203486](https://github.com/Test-Lens/selenium-test-lens/actions/runs/53002203486) on the head `109ae9bf` of [PR #13](https://github.com/Test-Lens/selenium-test-lens/pull/13): success. |
| Hosted checks on the heads of the corrections | #14: CI [53044518621](https://github.com/Test-Lens/selenium-test-lens/actions/runs/53044518621); #15: CI [53273502010](https://github.com/Test-Lens/selenium-test-lens/actions/runs/53273502010); #16: CI [53280170546](https://github.com/Test-Lens/selenium-test-lens/actions/runs/53280170546). Every blocking job passed. One non-blocking Chrome 158 canary failed in the runs of #14 and #15; both passed in the run of #16. |
| Hosted checks on the release source | CI [53282218536](https://github.com/Test-Lens/selenium-test-lens/actions/runs/53282218536), Documentation [53282218576](https://github.com/Test-Lens/selenium-test-lens/actions/runs/53282218576) and Release Check [53282222585](https://github.com/Test-Lens/selenium-test-lens/actions/runs/53282222585): success, including both non-blocking Chrome 158 canaries. |
| Failed hosted runs before the release source | CI [53042270629](https://github.com/Test-Lens/selenium-test-lens/actions/runs/53042270629) on `f22ec6c9` and CI [53275487683](https://github.com/Test-Lens/selenium-test-lens/actions/runs/53275487683) on `065ecbf7`; see the corrections above. |
| Signing | Built with JDK 17.0.20 and the `central-release` profile from a clean worktree at the release source, with key `7C21B14451B2C876E87796C2723272178ED7A876` (gpg-agent and pinentry; no passphrase stored) |
| Central deployment | `b9125949-7c40-4d60-9dc5-4f7e350f4c99`: VALIDATED with `autoPublish=false`, then published by the owner in the Central Portal |
| Superseded deployment | `68aaf193-b800-4952-af10-0ada0b749878`, bundle SHA-256 `839592f162a560b73b2a99ee25896756e2a62d6b4329a019987cea21199d4d55`: validated, not published. The published main JAR differs from the JAR of this bundle. |
| Uploaded bundle | SHA-256 `c6fcbfcc6ec029f8a2e29446c6c14dbd87a4bd418070948ab85050f4d61e68e5` |
| Public artifacts | 16 coordinates under `io.github.test-lens`, the same set as 0.7.2. All 366 files downloaded from `repo1.maven.org` are byte-identical with the uploaded bundle. |
| Artifact checks | 61/61 signatures valid against the full fingerprint; 244/244 checksums valid; 16/16 POMs at 0.8.0; 46 files byte-identical with the build of the release source; 15 JARs with maximum class-file major 61 (Java 17); `maven-metadata.xml` reports `release` 0.8.0 for all 16 coordinates |
| Tag | Signed annotated tag [`v0.8.0`](https://github.com/Test-Lens/selenium-test-lens/tree/v0.8.0) on the release source. Its signature is valid for the full fingerprint above. GitHub shows `unknown_key`, as for the previous releases, because the public key is not registered there. |
| Documentation | Documentation run [53289284392](https://github.com/Test-Lens/selenium-test-lens/actions/runs/53289284392) published `/0.8.0/` with the `latest` alias (`gh-pages` `fe5377af`). |
| Pages deployment | As with the previous releases, the Pages deployment of the tag run reused a build version that had already been deployed from `main`, and `/0.8.0/` returned 404 afterwards. The next deployment from `main` serves the complete `gh-pages` tree. |
| GitHub Release | [Selenium Test Lens 0.8.0 — The whole test in one report](https://github.com/Test-Lens/selenium-test-lens/releases/tag/v0.8.0) |
| Post-release consumer smoke | See the next section |

### Post-release consumer smoke (2027-01-02)

The four consumer projects resolved 0.8.0 from Maven Central only: an empty local repository per Maven run, an empty
`GRADLE_USER_HOME` per Gradle run, no mirrors and no local installation. All 76 resolved Test Lens JAR and POM files are
byte-identical with the published bundle. Tests ran on Windows with JDK 17 and local headless Chrome 159.

| Consumer | Selenium 4.39.0 | Selenium 4.55.0 |
| --- | --- | --- |
| Maven, TestNG without the adapter | 5/5 PASS | 5/5 PASS |
| Maven, JUnit 5 extension and Allure | 17/17 PASS | 17/17 PASS |
| Maven, TestNG listener and factory | 2/2 PASS | 2/2 PASS |
| Gradle 8.10.2, JUnit 5 and Allure | 17/17 PASS | 17/17 PASS |

The checks of 0.7.2 were kept. Two checks are new in the JUnit 5 projects: native Selenium commands of a test appear in
the command history and in the report, and a response body is asserted through an observation and is published
redacted. The three Maven consumers also passed against the staged files of the published deployment before
publication.
