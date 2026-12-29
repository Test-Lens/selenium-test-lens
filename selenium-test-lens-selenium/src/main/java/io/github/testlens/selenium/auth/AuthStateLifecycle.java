package io.github.testlens.selenium.auth;

import io.github.testlens.core.OverlayLogger;
import io.github.testlens.core.logging.UiTestLensEventType;
import io.github.testlens.core.logging.UiTestLensLogEntry;
import io.github.testlens.core.logging.UiTestLensLogLevel;
import io.github.testlens.core.logging.UiTestLensStatus;
import org.openqa.selenium.WebDriver;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;

/*
 * Managed lifecycle invariants:
 * I1 INCONCLUSIVE never triggers login. I2 one invocation logs in at most once.
 * I3/I4 persistence happens only after authenticated capture and failed replacement preserves old bytes.
 * I5 every decision and mutation is inside the canonical-path JVM + filesystem lock.
 * I6/I7 no logout and no driver close/replacement exist in this layer.
 * I8 managed events contain no request/state data. I9 every restored state is application-validated.
 * I10 low-level capture/restore/save/load remain separate and backward compatible.
 */
final class AuthStateLifecycle {
    private final WebDriver driver;
    private final AuthStateManager primitives;
    private final OverlayLogger logger;
    private final AuthStateStore store;
    private final AuthStateLockManager locks;
    private final AuthStateRegistrationRegistry registry;

    AuthStateLifecycle(WebDriver driver, AuthStateManager primitives, OverlayLogger logger,
                       AuthStateStore store, AuthStateLockManager locks,
                       AuthStateRegistrationRegistry registry) {
        this.driver = driver;
        this.primitives = primitives;
        this.logger = logger;
        this.store = store;
        this.locks = locks;
        this.registry = registry;
    }

    AuthStateEnsureResult ensure(AuthStateRequest request) {
        if (request == null) throw new IllegalArgumentException("request must not be null");
        Instant started = Instant.now();
        Path canonical = locks.canonicalize(request.path());
        AuthStateRegistrationRegistry.Registration registration =
                attributed(ManagedAuthStateStage.REGISTRATION, () -> registry.register(request, canonical));
        return attributed(ManagedAuthStateStage.LOCK, () ->
                locks.withLock(canonical, () -> ensureLocked(registration.request(), canonical, started)));
    }

    AuthStateEnsureResult refresh(String key) {
        Instant started = Instant.now();
        AuthStateRegistrationRegistry.Registration registration =
                attributed(ManagedAuthStateStage.REGISTRATION, () -> registry.require(key));
        return attributed(ManagedAuthStateStage.LOCK, () -> locks.withLock(registration.canonicalPath(), () ->
                recreate(registration.request(), registration.canonicalPath(), true, started)));
    }

    void invalidate(String key) {
        Instant started = Instant.now();
        AuthStateRegistrationRegistry.Registration registration =
                attributed(ManagedAuthStateStage.REGISTRATION, () -> registry.require(key));
        attributed(ManagedAuthStateStage.LOCK, () -> locks.withLock(registration.canonicalPath(), () -> {
            stage(ManagedAuthStateStage.INVALIDATE, () -> {
                store.invalidate(registration.canonicalPath());
                return null;
            });
            emit(UiTestLensEventType.AUTH_STATE_INVALIDATED, UiTestLensStatus.PASSED,
                    UiTestLensLogLevel.INFO, null, null, elapsed(started));
            return null;
        }));
    }

    private AuthStateEnsureResult ensureLocked(AuthStateRequest request, Path path, Instant started) {
        if (!store.exists(path)) return create(request, path, started);
        AuthState state;
        try {
            state = store.load(path);
        } catch (RuntimeException corrupt) {
            if (corrupt.getCause() instanceof java.io.IOException) {
                throw failed(ManagedAuthStateStage.RESTORE, System.nanoTime(),
                        failure(ManagedAuthStateFailureReason.RESTORE_FAILED,
                                "Managed auth state could not be read", corrupt));
            }
            return recreate(request, path, true, started);
        }

        AuthRestoreResult restore = stage(ManagedAuthStateStage.RESTORE, () -> {
            AuthRestoreResult result = primitives.restoreState(state, AuthRestoreOptions.defaults());
            switch (result.status()) {
                case FAILED, SKIPPED -> throw failure(ManagedAuthStateFailureReason.RESTORE_FAILED,
                        "Managed auth state restore failed", result.exception());
                default -> { }
            }
            return result;
        });
        return switch (restore.status()) {
            case RESTORED -> afterRestore(request, path, started);
            case EXPIRED, ORIGIN_MISMATCH -> recreate(request, path, true, started);
            case FAILED, SKIPPED -> throw failure(ManagedAuthStateFailureReason.RESTORE_FAILED,
                    "Managed auth state restore failed", restore.exception());
        };
    }

    private AuthStateEnsureResult afterRestore(AuthStateRequest request, Path path, Instant started) {
        // An inconclusive result fails the validation stage itself, so the report shows one failed stage.
        AuthStateValidation validation = stage(ManagedAuthStateStage.SESSION_VALIDATION, () -> {
            AuthStateValidation result = validateCallback(request);
            if (result == AuthStateValidation.INCONCLUSIVE) inconclusive(started, ManagedAuthStateStage.SESSION_VALIDATION);
            return result;
        });
        return switch (validation) {
            case AUTHENTICATED -> success(AuthStateEnsureOutcome.RESTORED, started);
            case UNAUTHENTICATED -> recreate(request, path, true, started);
            case INCONCLUSIVE -> inconclusive(started, ManagedAuthStateStage.SESSION_VALIDATION);
        };
    }

    private AuthStateEnsureResult create(AuthStateRequest request, Path path, Instant started) {
        login(request, ManagedAuthStateStage.LOGIN);
        requireAuthenticatedAfterLogin(request, started);
        AuthState state = capture();
        persist(path, state);
        return success(AuthStateEnsureOutcome.CREATED, started);
    }

    private AuthStateEnsureResult recreate(AuthStateRequest request, Path path, boolean oldStateExists, Instant started) {
        clearManagedBrowserState();
        login(request, ManagedAuthStateStage.RELOGIN);
        requireAuthenticatedAfterLogin(request, started);
        AuthState state = capture();
        persist(path, state);
        return success(oldStateExists ? AuthStateEnsureOutcome.REFRESHED : AuthStateEnsureOutcome.CREATED, started);
    }

    private void login(AuthStateRequest request, ManagedAuthStateStage stage) {
        stage(stage, () -> {
            try {
                request.login().login(driver);
            } catch (RuntimeException e) {
                throw failure(ManagedAuthStateFailureReason.LOGIN_FAILED, "Managed auth state login failed", e);
            }
            return null;
        });
    }

    private void persist(Path path, AuthState state) {
        stage(ManagedAuthStateStage.PERSIST, () -> {
            store.atomicReplace(path, state);
            return null;
        });
    }

    private AuthStateValidation validateCallback(AuthStateRequest request) {
        try {
            AuthStateValidation result = request.validator().validate(driver);
            if (result == null) {
                throw failure(ManagedAuthStateFailureReason.VALIDATION_FAILED,
                        "Managed auth state validation returned no result", null);
            }
            return result;
        } catch (ManagedAuthStateException e) {
            throw e;
        } catch (RuntimeException e) {
            throw failure(ManagedAuthStateFailureReason.VALIDATION_FAILED,
                    "Managed auth state validation failed", e);
        }
    }

    private void requireAuthenticatedAfterLogin(AuthStateRequest request, Instant started) {
        // Every outcome other than AUTHENTICATED fails the validation stage itself.
        stage(ManagedAuthStateStage.LOGIN_VALIDATION, () -> {
            switch (validateCallback(request)) {
                case AUTHENTICATED -> { }
                case UNAUTHENTICATED -> throw failure(ManagedAuthStateFailureReason.LOGIN_DID_NOT_AUTHENTICATE,
                        "Managed auth state login was not authenticated", null);
                case INCONCLUSIVE -> inconclusive(started, ManagedAuthStateStage.LOGIN_VALIDATION);
            }
            return null;
        });
    }

    private AuthStateEnsureResult inconclusive(Instant started, ManagedAuthStateStage stage) {
        emit(UiTestLensEventType.AUTH_STATE_VALIDATION_INCONCLUSIVE, UiTestLensStatus.FAILED,
                UiTestLensLogLevel.WARN, null, ManagedAuthStateFailureReason.VALIDATION_INCONCLUSIVE, elapsed(started));
        throw failure(ManagedAuthStateFailureReason.VALIDATION_INCONCLUSIVE,
                "Managed auth state validation was inconclusive", null).inStage(stage);
    }

    private AuthState capture() {
        return stage(ManagedAuthStateStage.CAPTURE, () -> {
            try {
                return primitives.captureState(AuthStateOptions.defaults());
            } catch (RuntimeException e) {
                throw failure(ManagedAuthStateFailureReason.CAPTURE_FAILED,
                        "Managed auth state capture failed", e);
            }
        });
    }

    private void clearManagedBrowserState() {
        stage(ManagedAuthStateStage.RECOVERY, () -> {
            try {
                primitives.clearManagedBrowserState();
            } catch (RuntimeException e) {
                throw failure(ManagedAuthStateFailureReason.BROWSER_STATE_CLEAR_FAILED,
                        "Managed browser auth state clearing failed", e);
            }
            return null;
        });
    }

    private AuthStateEnsureResult success(AuthStateEnsureOutcome outcome, Instant started) {
        Duration duration = elapsed(started);
        UiTestLensEventType type = switch (outcome) {
            case RESTORED -> UiTestLensEventType.AUTH_STATE_RESTORED;
            case CREATED -> UiTestLensEventType.AUTH_STATE_CREATED;
            case REFRESHED -> UiTestLensEventType.AUTH_STATE_REFRESHED;
        };
        emit(type, UiTestLensStatus.PASSED, UiTestLensLogLevel.INFO, outcome, null, duration);
        return new AuthStateEnsureResult(outcome, duration);
    }

    private void emit(UiTestLensEventType type, UiTestLensStatus status, UiTestLensLogLevel level,
                      AuthStateEnsureOutcome outcome, ManagedAuthStateFailureReason reason, Duration duration) {
        try {
            UiTestLensLogEntry.Builder entry = UiTestLensLogEntry.builder().eventType(type).status(status).level(level)
                    .action("auth.state.managed").message("Managed auth state lifecycle event")
                    .metadata("durationMs", String.valueOf(Math.max(0, duration.toMillis())));
            if (outcome != null) entry.metadata("outcome", outcome.name());
            if (reason != null) entry.metadata("reason", reason.name());
            logger.emit(entry.build());
        } catch (RuntimeException ignored) {}
    }

    /**
     * Runs one lifecycle stage and reports it. A failure is attributed to the stage and logged with its reason
     * and cause before it propagates unchanged; reporting never replaces the failure.
     */
    private <T> T stage(ManagedAuthStateStage stage, java.util.function.Supplier<T> body) {
        long startedNanos = System.nanoTime();
        String operationId = "auth-stage:" + java.util.UUID.randomUUID();
        emitStage(UiTestLensEventType.AUTH_STATE_STAGE_STARTED, UiTestLensStatus.STARTED, UiTestLensLogLevel.INFO,
                stage, operationId, -1L, null);
        try {
            T result = body.get();
            emitStage(UiTestLensEventType.AUTH_STATE_STAGE_PASSED, UiTestLensStatus.PASSED, UiTestLensLogLevel.INFO,
                    stage, operationId, System.nanoTime() - startedNanos, null);
            return result;
        } catch (ManagedAuthStateException managed) {
            managed.inStage(stage);
            emitStage(UiTestLensEventType.AUTH_STATE_STAGE_FAILED, UiTestLensStatus.FAILED, UiTestLensLogLevel.ERROR,
                    stage, operationId, System.nanoTime() - startedNanos, managed);
            throw managed;
        } catch (RuntimeException | Error unexpected) {
            emitStage(UiTestLensEventType.AUTH_STATE_STAGE_FAILED, UiTestLensStatus.FAILED, UiTestLensLogLevel.ERROR,
                    stage, operationId, System.nanoTime() - startedNanos, unexpected);
            throw unexpected;
        }
    }

    /** Attributes a failure raised outside a reported stage and logs it as that stage. */
    private ManagedAuthStateException failed(ManagedAuthStateStage stage, long startedNanos,
                                             ManagedAuthStateException failure) {
        failure.inStage(stage);
        emitStage(UiTestLensEventType.AUTH_STATE_STAGE_FAILED, UiTestLensStatus.FAILED, UiTestLensLogLevel.ERROR,
                stage, "", Math.max(0L, System.nanoTime() - startedNanos), failure);
        return failure;
    }

    /** Attributes failures of infrastructure stages that are not reported as operations of their own. */
    private static <T> T attributed(ManagedAuthStateStage stage, java.util.function.Supplier<T> body) {
        try {
            return body.get();
        } catch (ManagedAuthStateException managed) {
            throw managed.inStage(stage);
        }
    }

    private void emitStage(UiTestLensEventType type, UiTestLensStatus status, UiTestLensLogLevel level,
                           ManagedAuthStateStage stage, String operationId, long durationNanos, Throwable failure) {
        try {
            UiTestLensLogEntry.Builder entry = UiTestLensLogEntry.builder().eventType(type).status(status).level(level)
                    .action("auth.state.stage")
                    .message("Managed auth state stage " + stage + " " + status.name().toLowerCase(java.util.Locale.ROOT))
                    .metadata("stage", stage.name());
            if (!operationId.isEmpty()) entry.metadata("operationId", operationId);
            if (durationNanos >= 0) entry.metadata("durationMs", String.valueOf(durationNanos / 1_000_000L));
            if (failure instanceof ManagedAuthStateException managed) entry.metadata("reason", managed.reason().name());
            if (failure != null) entry.throwable(failure);
            logger.emit(entry.build());
        } catch (RuntimeException ignored) {
            // Stage reporting must not change the lifecycle outcome.
        }
    }

    private static ManagedAuthStateException failure(ManagedAuthStateFailureReason reason,
                                                      String safeMessage, Throwable cause) {
        return new ManagedAuthStateException(reason, safeMessage, cause);
    }

    private static Duration elapsed(Instant started) { return Duration.between(started, Instant.now()); }
}
