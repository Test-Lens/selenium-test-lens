# Test Lens 0.8.0 production release

This document records the release process and the pre-publication evidence for **Selenium Test Lens 0.8.0 —
The whole test in one report**. 0.8.0 follows 0.7.2 directly.

**Status: release candidate. Nothing was published.** Publication to Maven Central needs the approval of the owner.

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

Steps 2 to 7 have not started.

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
