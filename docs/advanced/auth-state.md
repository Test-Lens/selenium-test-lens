# Authentication state

Package: `io.github.testlens.selenium.auth`<br>
Module: `selenium-test-lens-selenium`<br>
API level: **User API for managed lifecycle; Advanced for low-level primitives**

## Managed Auth State (0.3.0)

For the normal workflow, define only where state is stored, how the application performs a real login, and how
the application unambiguously validates authentication:

```java
import static io.github.testlens.selenium.auth.AuthStateValidation.AUTHENTICATED;
import static io.github.testlens.selenium.auth.AuthStateValidation.UNAUTHENTICATED;

AuthStateEnsureResult result = lens.authState().ensure(
        AuthStateRequest.builder()
                .key("primary-user")
                .path(Path.of("target/ui-test-lens/authstate/primary.json"))
                .login(driver -> loginPage.login(username, password))
                .validate(driver -> accountMenu.isDisplayed()
                        ? AUTHENTICATED
                        : UNAUTHENTICATED)
                .build()
);
```

`key` is a process-local lifecycle identifier used by `refresh(key)` and `invalidate(key)`. It is not a
credential, but it can still contain personal data, so Test Lens does not include it in lifecycle events or result
strings. Requests are registered on their owning `AuthStateManager`/`TestLens` instance. Reusing a key for a
different canonical path fails fast; callback identity is deliberately not compared.

Validation is tri-state:

- `AUTHENTICATED` unambiguously confirms a valid application session.
- `UNAUTHENTICATED` unambiguously confirms that the application session is not valid.
- `INCONCLUSIVE` represents a timeout, unavailable application/backend, transient network failure, or any state
  where logged-out cannot be distinguished reliably from an outage. It fails the operation without login and
  without overwriting persisted state. A validator exception is a separate `VALIDATION_FAILED` execution failure;
  its original cause is retained and it never triggers login.

The bounded lifecycle is:

```text
missing: login once -> validate AUTHENTICATED -> capture -> atomic save -> CREATED
valid:   restore -> validate AUTHENTICATED -> RESTORED (no login, no write)
invalid: restore -> UNAUTHENTICATED -> clear managed browser state -> login once
         -> validate AUTHENTICATED -> capture -> atomic replace -> REFRESHED
inconclusive: fail -> no login -> no overwrite
corrupt/expired/wrong origin: clear managed browser state -> login once -> validate
                              -> capture -> atomic replace, or fail with old bytes preserved
```

Every `ensure` performs at most one login and has no retry loop. Technical restore success is never accepted as
authentication success without the application validator. Before recreation Test Lens clears only the browser
state it manages—cookies, local storage and session storage. It never performs a business logout, invokes a
logout callback, closes/restarts the WebDriver, creates another driver, or automatically logs out after a test.

The full decision is serialized by a canonical-path JVM lock and a stable sibling `.lock` file. Capture is
serialized to a temporary file in the target directory, flushed, parsed, and moved with
`ATOMIC_MOVE + REPLACE_EXISTING`. Unsupported atomic moves fail with `PERSIST_FAILED`; there is no silent
non-atomic fallback. Until that move succeeds, an existing file remains byte-for-byte unchanged.

Explicit lifecycle operations reuse the registered request:

```java
AuthStateEnsureResult refreshed = lens.authState().refresh("primary-user");
lens.authState().invalidate("primary-user");
```

`refresh` keeps the old file until login, validation, capture and atomic replacement all succeed. `invalidate`
deletes only the persisted file under the same lock; it retains registration and performs no login, logout, or
browser-state clearing. Unknown keys fail with `UNKNOWN_KEY`.

## Diagnosing a failed lifecycle (0.7.1)

`ManagedAuthStateException` keeps its secret-safe message, for example `Managed auth state login failed`. Since 0.7.1
it no longer hides what actually failed:

<!-- API SIGNATURES: io.github.testlens.selenium.auth.ManagedAuthStateException -->
```java
ManagedAuthStateFailureReason reason()
ManagedAuthStateStage stage()
```

`stage()` names the part of the lifecycle in which the failure happened:

| Stage | What was running |
| --- | --- |
| `REGISTRATION`, `LOCK` | Registering the request and acquiring the state lock. |
| `RESTORE` | Reading the saved state and restoring it into the browser. |
| `SESSION_VALIDATION` | The validator callback after a restore. |
| `RECOVERY` | Clearing the managed browser state before a new login. |
| `LOGIN` | The login callback when no usable state existed. |
| `RELOGIN` | The login callback after a rejected or unusable state, and during `refresh`. |
| `LOGIN_VALIDATION` | The validator callback after a login. |
| `CAPTURE` | Reading cookies and storage from the browser. |
| `PERSIST` | Writing the state file. |
| `INVALIDATE` | Deleting the state file. |

Each stage is recorded in the trace as a started event and a passed or failed event, so the HTML report shows the
lifecycle as rows such as **Managed Auth State :: Login** with the steps and operations that ran inside them. A failed
stage carries the reason, the stage and the cause chain of the exception. The report therefore shows the Selenium
`TimeoutException`, the selector and the wait condition under the wrapper instead of only the wrapper's message. Cause
messages pass through the central `RedactionPolicy` like every other recorded message; lifecycle events still never
contain the key, the state path, cookies or storage values.

### What Test Lens can observe inside a callback

The login and validator callbacks receive the plain `WebDriver`. What the report can say depends on how the callback
uses it:

- **Test Lens operations** (`lens.locator(...)`, `lens.step(...)`, `lens.expect(...)`) are recorded in full: the
  public method, the selector, the expected condition, the applied timeout, the elapsed time, the last observed
  element state and the number of matches. See [What a failed wait reports](../elements/waiting.md#what-a-failed-wait-reports-071).
- **Raw Selenium calls** (`driver.findElement(...)`, `new WebDriverWait(driver, ...)`) are recorded since 0.8.0 as
  WebDriver commands of their stage; see [WebDriver command history](../observability/command-history.md). The report
  names the last failed command, but does not invent an element state or a match count for it. Without a complete
  history it states that the failing command ran outside the Lens observability boundary.
- **Native Selenium through the observing facade.** A Page Object built on `lens.observeDriver()` has its native
  commands recorded by the existing native observation, command by command. Test Lens does not wrap the driver that
  is passed to the callback on its own, because that would change the object the callback receives and could record
  operations twice.

Test Lens cannot split the login callback into "preparing the form" and "submitting it", because the callback is one
opaque call. Wrap those parts in `lens.step(...)` to see them as separate steps of the `LOGIN` stage:

```java
.login(driver -> {
    lens.step("Login: form ready", () ->
            lens.locator(By.cssSelector("input[type='email']"), "Email").waitUntilVisible(Duration.ofSeconds(15)));
    lens.step("Login: submit", () -> loginPage.login(username, password));
})
```

### Page Objects on `lens.observeDriver()` (0.7.1)

When the login and the validation are written with existing Page Objects, build those Page Objects on the observed
driver once and use them inside the callbacks. Their native Selenium commands are then recorded inside the `LOGIN`,
`SESSION_VALIDATION` and `LOGIN_VALIDATION` stages, and a failure names the command, the selector and the Selenium
exception:

```java
import static io.github.testlens.selenium.auth.AuthStateValidation.AUTHENTICATED;
import static io.github.testlens.selenium.auth.AuthStateValidation.INCONCLUSIVE;
import static io.github.testlens.selenium.auth.AuthStateValidation.UNAUTHENTICATED;

WebDriver rawDriver = createDriver();
TestLens lens = TestLens.attach(rawDriver, options);

// One observed reference, created before the Page Objects that use it.
WebDriver observed = lens.observeDriver();
LoginPage loginPage = new LoginPage(observed);
AccountMenu accountMenu = new AccountMenu(observed);

lens.startSession("orders: place an order");
AuthStateEnsureResult auth = lens.authState().ensure(
        AuthStateRequest.builder()
                .key("primary-user")
                .path(Path.of("target/ui-test-lens/authstate/primary.json"))
                // The callback argument is the plain driver. The Page Objects already hold the observed one.
                .login(ignored -> loginPage.login(username, password))
                .validate(ignored -> {
                    try {
                        return accountMenu.isDisplayed() ? AUTHENTICATED : UNAUTHENTICATED;
                    } catch (TimeoutException pageDidNotAnswer) {
                        return INCONCLUSIVE;   // an outage is not a logged-out session: no login, no overwrite
                    }
                })
                .build());
```

The same with Lens steps, when the report should show the parts of the login as separate steps:

```java
.login(ignored -> {
    lens.step("Login: open the form", loginPage::open);
    lens.step("Login: submit credentials", () -> loginPage.login(username, password));
    lens.step("Login: wait for the account menu", () ->
            lens.locator(By.id("account-menu"), "Account menu").waitUntilVisible(Duration.ofSeconds(15)));
})
```

Rules that keep this safe and accurate:

- **Create the observed driver before the Page Objects.** `observeDriver()` does not instrument references that
  already exist, and repeated calls return the same facade.
- **Do not wrap the callback argument.** Calling `lens.observeDriver()` again inside a callback returns the same
  facade and is harmless; wrapping the argument with another decorator records every command twice.
- **Typed values are not recorded.** A native `sendKeys(...)` is recorded as an operation on its element, without the
  characters that were typed. Do not put a password or a token into a step name, a locator label or a custom event;
  those texts are recorded and only the central `RedactionPolicy` protects them.
- **State files stay out of reports.** The lifecycle events never contain the key, the state path, cookies or storage
  values, with or without the observed driver.
- **Quitting the driver is still yours.** Managed Auth State never closes, restarts or replaces the WebDriver.

## AuthStateManager

<!-- API SIGNATURES: io.github.testlens.selenium.auth.AuthStateManager -->
```java
AuthStateManager(WebDriver driver)
AuthStateManager(WebDriver driver, OverlayLogger logger)
AuthStateEnsureResult ensure(AuthStateRequest request)
AuthStateEnsureResult refresh(String key)
void invalidate(String key)
AuthState captureState(AuthStateOptions options)
AuthRestoreResult restoreState(AuthState state, AuthRestoreOptions options)
AuthState load(Path path)
AuthRestoreResult restoreState(Path path, AuthRestoreOptions options)
```

Capture reads selected cookies/local/session storage for an origin and returns `AuthState`. JSON export/parser types serialize it. Restore can navigate to the origin, clear existing cookies/storage, restore chosen components, validate origin, and reject expired state. Browser origin/security rules and WebDriver cookie rules still apply; restore results report counts/status/exception/elapsed time.

Auth state is a controlled same-origin test setup mechanism, not automatic login federation. In particular, it does not copy application credentials into cross-origin SSO storage.

With the default `validateOrigin(true)`, restore follows a mutation-before-validation-safe sequence:

```text
preflight state origins
-> optional navigation
-> post-navigation origin validation
-> origin recheck and cookie restore
-> atomically origin-guarded storage clear/write
```

Origin comparison canonicalizes scheme and host case and treats the HTTP/HTTPS default ports as equivalent, while preserving non-default ports. Paths, query strings, and fragments do not affect the comparison. A redirect to another scheme, host, or effective port—including an SSO origin—returns `ORIGIN_MISMATCH` with zero restored counters before cookies or storage on that origin are changed. Empty, opaque, malformed, and `about:blank` URLs do not authorize restore. Storage entries that explicitly name a different origin are rejected during preflight before navigation.

Storage JavaScript checks `window.location.origin` in the same script invocation that performs `clear()` or `setItem()`. This closes the gap in which the active origin could change after the Java-side check. Cookie mutation remains implemented by Selenium and receives an additional current-origin check immediately before that stage.

`validateOrigin(false)` is an explicit security opt-out. It permits restore to mutate cookies and storage for whichever origin is active, so use it only when the surrounding navigation and origin are independently controlled. Test Lens does not restore application auth data into cross-origin SSO storage automatically; restore state only on the origin from which it was captured.

Supporting public types have these roles: `AuthStateJsonExporter` writes state JSON, while `AuthStateJsonParser` reads it; malformed or unsupported state data can surface as `AuthStateException`. `AuthStorageType` distinguishes `LOCAL_STORAGE` from `SESSION_STORAGE`. `AuthRestoreStatus` distinguishes `RESTORED`, `FAILED`, `SKIPPED`, `EXPIRED`, and `ORIGIN_MISMATCH`; inspect the full `AuthRestoreResult` rather than treating every non-restored status as the same failure.

## Security

Auth-state JSON can contain live session cookies, bearer-like storage values, user identifiers, domains, and expiry data. Never commit it, paste it into docs/logs, or expose it as an unrestricted CI artifact. Keep generated state under an ignored, access-controlled path; use short expiry and test-only accounts.

Managed lifecycle events contain only outcome/reason/duration fields. They omit key, path, callbacks, URLs,
cookies and storage contents, and still pass through the central `RedactionPolicy`. The persisted state file itself
is replayable authentication material and is outside report redaction; consumers must protect it with their own
filesystem permissions, CI artifact policy and secret-handling controls.

## Options

Every builder option/default is tabulated in [Configuration](../reference/configuration.md#authentication-options). `AuthCookie`, `AuthStorageEntry`, `AuthStateMetadata`, and result/status/storage enums are documented by signature in the [catalog](../reference/public-api-catalog.md).
