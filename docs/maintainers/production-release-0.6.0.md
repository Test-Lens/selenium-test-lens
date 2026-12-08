# Test Lens 0.6.0 production release

This document records the release process and the pre-publication evidence for **Selenium Test Lens 0.6.0 — Runtime
Reliability & Automatic Page Health Guard**. 0.6.0 follows 0.5.2 directly; there is no 0.5.3.

**Status: release candidate, not published.** This document does not claim a Maven Central publication, a `v0.6.0`
tag, a GitHub Release or an update of the `/latest/` documentation alias. Each of these requires the owner's
approval of the exact candidate commit and is recorded here only after it has actually happened.

## Scope

| Area | Change | Evidence |
| --- | --- | --- |
| Runtime reliability | Real wait outcomes, cancellation, monotonic time, locale independence | [Runtime reliability audit](runtime-reliability-audit-0.6.0.md) |
| Code quality | Formatting-only commit for 105 long-line sources | [Source formatting](code-formatting-0.6.0.md) |
| Automatic Page Health Guard | New default-on guard, public API additions | [Feature guide](../features/page-health-guard.md), [performance campaign](page-health-guard-performance-0.6.0.md) |
| Release metadata | Reactor `0.6.0`, publication policy, MkDocs release fields, documentation | This document |

## Release process

The process is unchanged from [0.5.2](production-release-0.5.2.md) and
[documentation versioning](documentation-versioning.md):

1. Review and merge the verified source. Hosted CI and the manual **Release Check** workflow run on the merged commit.
   Release Check builds without signing.
2. Stage locally with the existing `central-release` profile. The profile signs with the existing key
   `7C21B14451B2C876E87796C2723272178ED7A876` through `gpg-agent` and pinentry, and uses `autoPublish=false` and
   `waitUntil=validated`. No passphrase is stored in any file, log or setting.
3. Validate the staged deployment, then publish it in the Central Portal after owner approval.
4. Verify the public Central artifacts and signatures.
5. Create the annotated tag `v0.6.0` on the published commit. The tag triggers the **Documentation** workflow:
   - Mike publishes `/0.6.0/` and moves `latest` to 0.6.0;
   - `/0.5.2/` and older versions stay unchanged;
   - there is no `mkdocs gh-deploy` and no force-push.
6. Create the GitHub Release from the prepared [release notes](release-notes-0.6.0.md) and run the post-release
   consumer smoke test.

## Pre-publication evidence

Results are recorded below as each check completes.
