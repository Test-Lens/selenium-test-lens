# Page Health Guard public API review (0.6.0)

This review was done before publishing 0.6.0. Once 0.6.0 is published, every type and callable in the
compatibility manifest (`USER_API` and `ADVANCED_API`) becomes a maintained contract. The goal was not a smaller
number. Each exported element must have a real use, and implementation details must stay out of the contract.

Source of truth: `docs/reference/public-api-manifest.txt`, compared with `v0.5.2` by `check-public-api.ps1` and
`check-public-api-since.ps1`.

## Result

- **Compatibility manifest.** 18 new types and 134 new callables, all `@since 0.6.0`. No existing signature
  changed or was removed.
- **Counting.** The 134 callables include the compiler-generated `values()` and `valueOf(String)` of the 6 new
  enums, which are 12 callables.
- **Binary-public types outside the contract.** `PageHealthGuard` and `PageHealthGuard.Checkpoint` are classified
  `INTERNAL`: published implementation surfaces without a compatibility promise. Without JPMS, Java needs them to be
  public, because the locator, assertion and wait packages call them.

### Changes made by this review

| Finding | Change |
| --- | --- |
| New public constructors `UiExpect(..., PageHealthGuard)` and `UiPageExpect(..., PageHealthGuard)` put the internal runtime type into the compatibility manifest | They now take the public `PageHealth` facade (for example `lens.pageHealth()`), and the guard is resolved internally. `PageHealthGuard` no longer appears in any contract signature. |
| The public `PageHealthException` constructor froze an internal argument list; only the guard creates the exception | Made package-private (-1 callable) |
| `PageHealthGuard.isClosed()` had no caller outside its package | Made package-private |
| `PageHealthGuard` and `Checkpoint` were classified `INTERNAL_STYLE_PUBLIC`, which is the legacy category for pre-0.2.0 types | Reclassified `INTERNAL`, which states that there is no compatibility promise. The Javadoc says the same. |

## Classification of the 134 callables

| Group | Types and members | Callables | Justification |
| --- | --- | ---: | --- |
| User API (entry and runtime) | `TestLens.pageHealth()`, `JsOverlayDebug.pageHealth()`, `PageHealth` (13), `PageHealthScope` (2) | 17 | Explicit checks, assertions (`assertHealthy`, `assertUnhealthy`, `assertHttpStatus`), last diagnosis and the scoped expectations and overrides described in the guide |
| Configuration | `TestLensOptions.pageHealth()`, `TestLensOptions.Builder.pageHealth(...)`, `PageHealthOptions` (16), `PageHealthMode` (2), `PageHealthPolicy` (2), `PageHealthSignature` (5) | 27 | Immutable options with mode, policies, thresholds, ignored URLs, custom signatures and detectors. `policyFor(category, status)` exposes the documented precedence: status policy, then category policy, then default. The four detector-name constants exist for `disableDetector(...)`. |
| Builders | `PageHealthOptions.Builder` (12), `PageHealthSignature.Builder` (8), `PageHealthDiagnosis.Builder` (6), `PageHealthSnapshot.Builder` (11) | 37 | Options and signature builders configure the guard. The diagnosis builder is how a custom detector returns a result. The snapshot builder lets users unit-test their own detectors without a browser. |
| Result models | `PageHealthDiagnosis` (23), `PageHealthCategory` (3), `PageHealthConfidence` (3), `PageHealthSource` (2), `PageHealthState` (2) | 33 | What assertions, reports and exceptions expose. `documentId()`, `frameContext()`, `detector()` and `supportingSignals()` are shown in reports and explain why a decision was made. `describe()` produces the exception message body. |
| Records and accessors | None | 0 | No Java records were added. Value types are immutable final classes with accessors, counted in their groups above. |
| Extensible detector contracts | `PageHealthDetector` (2), `PageHealthSnapshot` (11) | 13 | `ADVANCED_API` SPI for application-specific detection. The snapshot is the read-only input, and `MAX_VISIBLE_TEXT` documents its text bound. |
| Exceptions | `PageHealthException` (5) | 5 | Accessors only: `diagnosis()`, `category()`, `operation()`, `target()`, `elapsed()`. See [Exception propagation](../features/page-health-guard.md#exception-propagation). |
| Implementation components in contract types | `UiExpect` and `UiPageExpect` constructors with a `PageHealth` parameter | 2 | Follows the existing public plumbing constructors of these types (0.5.2 has five). They let users who construct assertions directly enable page health checks. They use only public user types. |
| **Total** | 18 types | **134** | |

## Checklist of accidental exposure

| Concern | Result |
| --- | --- |
| Runtime classes | `PageHealthGuard` is binary-public, classified `INTERNAL`, and documented as internal. `PageHealthProbe`, `PageHealthClassifier`, `BrowserErrorCodes` and `HttpStatusCategories` are package-private. |
| Cache mechanisms | None public. Throttling timestamps, the per-operation budget, report de-duplication keys and the scope stack are private fields of the guard. |
| Internal detectors | The built-in detectors are not types. Only their names are public, as `String` constants used to disable them. |
| Event correlation | No public type. Event emission is private. `documentId()` is a report attribute, not a correlation API. |
| Technical diagnostic methods | No probe, timing or counter methods are public. Counters such as `probeCount()` are package-private and used only by tests. |
| Retry integration | No public hook. `PageHealthException` is final for an operation, and locator recovery explicitly never retries it. |
| Lifecycle internals | `PageHealthGuard.close()` is `INTERNAL`. Users control lifecycle only through `PageHealthScope` (`AutoCloseable`). |

## Verification

- `check-public-api.ps1`: manifest regenerated and verified.
- `check-public-api-since.ps1` against `v0.5.2`.
- Selenium module tests and the full reactor run, recorded in the
  [0.6.0 production release record](production-release-0.6.0.md).
