# Sensitive-data redaction

Test Lens applies `RedactionPolicy.defaults()` before a structured log entry is fanned out to the HUD, the session trace, or any built-in or caller-provided `UiTestLensLogSink`. The same policy is applied at direct trace, network, API-overlay, report, and failure-bundle boundaries that do not pass through the logger.

This is the safety boundary that makes richer observability practical: consumers receive redacted diagnostic copies, while matching and test control continue to use the original runtime values. It does not make every artifact intrinsically safe; review the explicit limits below before publishing evidence.

Complete JSON documents are redacted structurally by a bounded, single-pass scanner. JSON apostrophes are ordinary string content, and escaped quotes, backslashes, control escapes, Unicode escapes, nested objects, arrays, duplicate keys, numbers, booleans, and null are parsed without treating them as delimiters. A sensitive key replaces its entire value—regardless of that value's JSON type—with one correctly escaped replacement string. Strings under non-sensitive keys still receive Bearer, Basic, JWT, structured-pair, and configured-literal redaction. Malformed or excessively nested JSON is never returned merely because structural parsing failed; it goes through the fail-closed plain-text and tolerant key/value fallback instead.

```java
RedactionPolicy redaction = RedactionPolicy.builder()
        .sensitiveKey("tenant-session")
        .secret(System.getenv("TEST_CLIENT_SECRET"))
        .build();

TestLensOptions options = TestLensOptions.builder()
        .redactionPolicy(redaction)
        .build();

TestLens lens = TestLens.attach(driver, options);
```

The default replacement is `[REDACTED]`. Matching of known key names is case-insensitive and token-based, including structural prefixes such as `request.headers.Authorization`; it does not classify ordinary names such as `tokenizer`, `passwordPolicy`, or `sessionName`. Defaults cover common authorization, cookie, password, secret, token, session, access key, CSRF, and XSRF keys. Text handling also recognizes HTTP header/key-value/JSON/form/query shapes, Bearer and Basic credentials, JWT-shaped values, and explicitly configured literal secrets. Custom keys extend rather than replace the safe defaults. The immutable policy is safe to share between parallel sessions, and configured literal values are never exposed by a getter or configuration export.

Since 0.8.0 `redactSelector(...)` and every field that holds a selector also remove e-mail addresses and numbers with nine or more digits, because tests select elements by the data they look for. The same applies to selectors inside messages, such as `By.xpath: ...` in a timeout. `RedactionPolicy.builder().maskSelectorLiterals(true)` removes every quoted literal and link text from selectors. Use it when tests select by names, which no pattern recognizes. `redactUrl(...)` removes e-mail addresses as well.

Selenium adds `Command: [session id, name {parameters}]`, the session id and the capabilities to its exception messages. Since 0.8.0 the policy keeps only the name of the command, a redacted selector for element lookups, and capabilities without access keys. Script sources, script arguments and typed text in that line are not stored. The original exception that your test receives is not changed.

`redactUrl(...)` accepts absolute and relative URLs. It removes userinfo and fragments, masks values of sensitive query keys (including percent-encoded key names), and applies literal-secret masking. A malformed URL fails closed as `url[length=N]`; raw input is never returned as a parser fallback. More restrictive local rules remain in force: network HUD messages and page-assertion diagnostics still omit the entire query and fragment.

Network matching and redirect correlation continue to use a private raw capture buffer. Public events, immutable summaries (including nested `firstFailure` data), wait results, assertion errors and their diagnostic throwable graphs, trace, network JSON, the HUD, reports, and failure evidence receive safe snapshots through the effective policy. URLs lose userinfo/fragments and mask sensitive query values; malformed URLs fail closed. `maskSensitiveHeaders(false)` disables only the network-specific mask; the central policy still protects public summaries and Test Lens artifacts. Raw header values are exposed only when both mechanisms are deliberately disabled.

Failure-bundle text components—including optional page source and browser console—receive the same best-effort redaction. The bundle configuration snapshot records only whether redaction is enabled, its replacement, and counts of added keys and literal secrets. It never records their values.

Explicit report upload does not add credentials or transport settings to the trace, report, bundle, or session-report manifest. Bearer tokens and custom header values are omitted from public `toString()` output and are always treated as exact transport secrets if an endpoint echoes them. Endpoint diagnostics omit query, userinfo, and fragment; bounded server-response previews also use the uploader's effective `RedactionPolicy`. This transport boundary cannot remove secrets already rendered into pixels. Configure the separate [visual-redaction layer](visual-redaction.md) for Test Lens screenshots; attached video remains outside that boundary.

Throwable redaction keeps content and identity separate. Logger sinks receive a newly built diagnostic throwable graph whose message, causes, suppressed failures, and textual stack representation are safe; they never receive the original throwable object. Before that copy is built, the logger records the original class name as structural provenance. Consequently `exceptionType` in trace, JSON, HTML, and plain-text diagnostics remains the real application exception type even though the runtime class of the safe copy is an internal wrapper. The original throwable remains owned by the execution path and runner and is neither mutated nor replaced there.

## Protection boundary

Redaction recognizes known structured secret formats and caller-provided literals; it is not a general personal-data detector.

- Screenshot pixels are protected only by explicitly configured [`VisualRedactionOptions`](visual-redaction.md) and its automatic password rule. Text redaction does not modify them. Video pixels are not modified.
- Page source and console redaction are best effort because arbitrary unknown secrets cannot be inferred.
- Structural parsing applies only to complete valid JSON documents; mixed HTML, console prose, and partial JSON use the tolerant text boundary. Recognized fields and configured literals remain protected, but this is not a general parser for arbitrary embedded application formats.
- Authentication/storage-state artifacts remain deliberately outside this transformation so they stay usable for session restoration, and are not automatically added to failure bundles.
- Existing limits, query stripping, and upload-path protections remain active even when central redaction is disabled.

`RedactionPolicy.disabled()` is an explicit opt-out and can expose messages, metadata, network values, page source, console output, and failure details. Use it only in a controlled environment. Redaction complements, but does not replace, avoiding secrets in test names, labels, screenshots, and application-visible content.

Auth-state restore separately validates origin by default; this is an isolation control, not text redaction. A cross-origin redirect is rejected before foreign cookies or storage are mutated, and storage writes carry an atomic in-page origin guard. Disabling `AuthRestoreOptions.validateOrigin` deliberately removes that protection and can write credentials into the currently active origin.
