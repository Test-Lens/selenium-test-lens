package io.github.testlens.migration.tooling;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Read-only source/Git final inspection. Writes only sanitized artifacts through the safe state store. */
public final class MigrationApplyReportingService {
    private final MigrationGitService git;
    private final MigrationApplyService apply;
    private final MigrationApplyCodec applyCodec = new MigrationApplyCodec();
    private final MigrationApplyReportJson reportJson = new MigrationApplyReportJson();
    private final MigrationApplyReportHtml html = new MigrationApplyReportHtml();
    private final MigrationArtifactJson generic = new MigrationArtifactJson();

    public MigrationApplyReportingService() {
        this(new MigrationGitService(), new MigrationApplyService());
    }

    MigrationApplyReportingService(MigrationGitService git, MigrationApplyService apply) {
        this.git = git;
        this.apply = apply;
    }

    public Output generate(Input in) throws IOException {
        Objects.requireNonNull(in);
        validate(in);
        MigrationGitService.Result current = git.inspect(in.projectRoot());
        List<String> issues = new ArrayList<>();
        boolean binding =
                current.localContext() != null
                        && in.applyPlan()
                                .repositoryBindingRef()
                                .equals(current.preflight().repositoryBindingRef())
                        && in.applyPlan()
                                .worktreeBindingRef()
                                .equals(current.preflight().worktreeBindingRef());
        if (!binding) issues.add("CURRENT_REPOSITORY_OR_WORKTREE_BINDING_CHANGED");
        List<MigrationApplyTransaction.Event> events =
                events(in.store(), in.applyPlan().applyPlanId(), in.applyResult().transactionId());
        MigrationRecoveryPlan rawRecovery =
                apply.inspectRecovery(
                        in.applyResult().transactionId(), in.projectRoot(), in.store());
        Set<String> preDirty =
                in.preApplyCheckpoint().sourceState().files().stream()
                        .map(MigrationSourceStateFingerprint.FileState::logicalPath)
                        .collect(java.util.stream.Collectors.toSet());
        Map<String, MigrationApplyResult.FileResult> applyFiles = new HashMap<>();
        in.applyResult().files().forEach(x -> applyFiles.put(x.logicalPath(), x));
        Map<String, MigrationRecoveryPlan.FileState> states = new HashMap<>();
        rawRecovery.files().forEach(x -> states.put(x.logicalPath(), x));
        List<MigrationApplyReport.FileSummary> files = new ArrayList<>();
        Path root = current.localContext() == null ? null : current.localContext().worktreeRoot();
        boolean diffValid =
                artifactValid(
                        in.store(),
                        in.applyPlan().finalDiffRef(),
                        in.applyPlan().finalDiffDigest(),
                        in.applyPlan().finalDiffBytes(),
                        MigrationApplyPlan.MAX_DIFF_BYTES);
        if (!diffValid) issues.add("OWNED_DIFF_MISSING_OR_CHANGED");
        for (var f : in.applyPlan().filePlans()) {
            MigrationRecoveryPlan.FileState state = states.get(f.logicalPath());
            MigrationApplyReport.CurrentFileState currentState = currentState(state);
            boolean backupValid =
                    artifactValid(
                            in.store(),
                            f.originalArtifact().logicalRef(),
                            f.originalSha256(),
                            f.originalArtifact().byteCount(),
                            MigrationApplyPlan.MAX_FILE_BYTES);
            MigrationApplyReport.RollbackState rollback = rollback(currentState, backupValid);
            MigrationApplyResult.FileResult applied = applyFiles.get(f.logicalPath());
            MigrationApplyResult.FileStatus applyStatus =
                    applied == null
                            ? MigrationApplyResult.FileStatus.NOT_ATTEMPTED
                            : applied.status();
            List<String> fileIssues = new ArrayList<>();
            if (!backupValid) fileIssues.add("BACKUP_MISSING_OR_CHANGED");
            if (applied != null) fileIssues.addAll(applied.issues());
            files.add(
                    new MigrationApplyReport.FileSummary(
                            f.logicalPath(),
                            applyStatus,
                            currentState,
                            rollback,
                            state == null ? digest(root, f.logicalPath()) : state.observedDigest(),
                            f.approvedRanges().size(),
                            preDirty.contains(f.logicalPath()),
                            backupValid,
                            f.proposalIds(),
                            fileIssues));
        }
        MigrationVerificationResult accepted =
                accepted(
                        in.verificationHistory(),
                        in.acceptedVerificationResultRef(),
                        in.applyPlan().applyPlanId(),
                        in.applyResult().transactionId());
        MigrationApplyReport.VerificationCoverage coverage =
                coverage(in.verificationPlan(), accepted);
        MigrationApplyReport.CurrentStateRelation relation =
                relation(files, binding, current, accepted, in.verificationPlan());
        MigrationRecoverySummary recovery = recovery(rawRecovery, events, files);
        MigrationRecoveryActionPlan actionPlan =
                MigrationRecoveryActionPlan.create(
                        in.applyResult().transactionId(),
                        rawRecovery.situation(),
                        recovery.availableActions(),
                        recovery.availableActions()
                                        .contains(
                                                MigrationRecoveryActionPlan.Action
                                                        .ROLLBACK_TOOL_CHANGES)
                                ? List.of(
                                        MigrationTargetedAuthorization.Capability
                                                .ROLLBACK_TOOL_CHANGES
                                                .name())
                                : List.of(),
                        recovery.issues());
        ReleaseHardeningHandoff handoff =
                in.releaseHandoff() == null
                        ? ReleaseHardeningHandoff.current()
                        : in.releaseHandoff();
        MigrationApplyReport.IndexState index = index(current.preflight());
        MigrationApplyReport.PreExistingUserState pre = pre(in.preApplyCheckpoint());
        MigrationCommitReadiness readiness =
                readiness(
                        in.applyResult(),
                        accepted,
                        relation,
                        files,
                        index,
                        current.preflight(),
                        diffValid);
        MigrationApplyReport.Status status = status(in.applyResult(), accepted, relation, events);
        List<MigrationApplyReport.ProposalSummary> proposals =
                proposals(in.proposalSet(), in.applyPlan(), coverage);
        List<MigrationApplyReport.NextAction> next =
                next(status, relation, readiness, files, recovery);
        List<MigrationApplyReport.TransactionEventSummary> eventSummaries =
                events.stream()
                        .map(
                                e ->
                                        new MigrationApplyReport.TransactionEventSummary(
                                                e.sequence(),
                                                e.type(),
                                                e.logicalPath(),
                                                e.observedDigest(),
                                                e.issue()))
                        .toList();
        List<String> history =
                in.verificationHistory().stream()
                        .map(MigrationVerificationResult::verificationResultId)
                        .sorted()
                        .toList();
        List<String> evidence = accepted == null ? List.of() : accepted.manifestRefs();
        MigrationApplyReport report =
                MigrationApplyReport.create(
                        in.applyPlan().repositoryBindingRef(),
                        in.applyPlan().worktreeBindingRef(),
                        in.applyPlan().proposalSetId(),
                        in.applyPlan().selectedProposalIds(),
                        in.applyPlan().effectiveDecisionRefs(),
                        in.applyPlan().applyPlanId(),
                        in.applyResult().transactionId(),
                        status,
                        in.applyResult().status(),
                        proposals,
                        files,
                        eventSummaries,
                        in.applyResult().postApplyCheckpointRef(),
                        recovery,
                        actionPlan.actionPlanId(),
                        coverage,
                        accepted == null ? null : accepted.verificationResultId(),
                        history,
                        evidence,
                        in.applyPlan().finalDiffRef(),
                        in.applyPlan().finalDiffDigest(),
                        in.applyPlan().finalDiffBytes(),
                        pre,
                        index,
                        relation,
                        readiness,
                        next,
                        merge(
                                in.applyPlan().limitations(),
                                accepted == null ? List.of() : accepted.limitations()),
                        handoff.gaps(),
                        merge(issues, in.applyResult().issues()),
                        handoff.handoffId());
        byte[] json = reportJson.write(report);
        if (!reportJson.read(json).equals(report)) throw new IOException("report roundtrip failed");
        byte[] htmlBytes = html.render(report);
        String base = "apply/reports/" + in.applyResult().transactionId().replace(':', '-') + "/";
        String jsonRef = base + "migration-apply-report-v1.json",
                htmlRef = base + "migration-apply-report-v1.html",
                actionRef = base + "migration-recovery-action-plan-v1.json",
                handoffRef = "release/" + handoff.handoffId().replace(':', '-') + ".json";
        in.store().writeArtifact(jsonRef, json);
        in.store().writeArtifact(htmlRef, htmlBytes);
        in.store().writeArtifact(actionRef, generic.write(actionPlan));
        in.store().writeArtifact(handoffRef, generic.write(handoff));
        return new Output(
                report, jsonRef, htmlRef, actionRef, handoffRef, json.length, htmlBytes.length);
    }

    private static void validate(Input in) {
        if (!in.applyPlan().applyPlanId().equals(in.applyResult().applyPlanId())
                || !MigrationApplyTransaction.id(in.applyPlan())
                        .equals(in.applyResult().transactionId())
                || !in.applyPlan().proposalSetId().equals(in.proposalSet().proposalSetId())
                || !in.applyPlan()
                        .proposalCheckpointRef()
                        .equals(in.preApplyCheckpoint().checkpointId()))
            throw new IllegalArgumentException("REPORT_INPUT_MISMATCH");
        if (in.verificationPlan() != null
                && (!in.verificationPlan().applyPlanId().equals(in.applyPlan().applyPlanId())
                        || !in.verificationPlan()
                                .transactionId()
                                .equals(in.applyResult().transactionId())))
            throw new IllegalArgumentException("VERIFICATION_INPUT_MISMATCH");
    }

    private List<MigrationApplyTransaction.Event> events(
            MigrationStateStore store, String applyPlan, String tx) throws IOException {
        Path dir =
                store.root()
                        .resolve(
                                ("apply/transactions/" + tx.replace(':', '-') + "/events")
                                        .replace('/', java.io.File.separatorChar));
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(dir))
            return List.of();
        List<MigrationApplyTransaction.Event> out = new ArrayList<>();
        try (var s = Files.list(dir)) {
            for (Path p :
                    s.filter(x -> x.getFileName().toString().endsWith(".json")).sorted().toList())
                out.add(applyCodec.readEvent(Files.readAllBytes(p)));
        }
        String previous = null;
        long sequence = 0;
        for (var e : out) {
            if (e.sequence() != sequence++
                    || !Objects.equals(previous, e.previousEventDigest())
                    || !e.transactionId().equals(tx))
                throw new IOException("CORRUPT_JOURNAL_CHAIN");
            previous = e.eventDigest();
        }
        return List.copyOf(out);
    }

    private static MigrationVerificationResult accepted(
            List<MigrationVerificationResult> history, String accepted, String apply, String tx) {
        if (accepted == null) return null;
        List<MigrationVerificationResult> matches =
                history.stream().filter(x -> x.verificationResultId().equals(accepted)).toList();
        if (matches.size() != 1)
            throw new IllegalArgumentException("ACCEPTED_VERIFICATION_RESULT_NOT_UNIQUE");
        MigrationVerificationResult r = matches.get(0);
        if (!r.applyPlanId().equals(apply) || !r.transactionId().equals(tx))
            throw new IllegalArgumentException("ACCEPTED_VERIFICATION_RESULT_MISMATCH");
        return r;
    }

    private static MigrationApplyReport.VerificationCoverage coverage(
            MigrationVerificationPlan plan, MigrationVerificationResult result) {
        if (result != null) {
            if (plan == null
                    || !result.verificationPlanId().equals(plan.verificationPlanId())
                    || !result.sourceCheckpointRef().equals(plan.postApplyCheckpointRef()))
                throw new IllegalArgumentException("ACCEPTED_VERIFICATION_PLAN_MISMATCH");
            return new MigrationApplyReport.VerificationCoverage(
                    result.verificationPlanId(),
                    result.verificationResultId(),
                    result.status(),
                    result.requiredPassed(),
                    result.requiredTotal(),
                    result.stageResults().stream()
                            .map(
                                    x ->
                                            new MigrationApplyReport.StageCoverage(
                                                    x.stageRef(),
                                                    x.stageType(),
                                                    x.necessity(),
                                                    x.status(),
                                                    x.issues()))
                            .toList(),
                    result.proposalResults().stream()
                            .map(
                                    x ->
                                            new MigrationApplyReport.ProposalCoverage(
                                                    x.proposalId(),
                                                    x.status(),
                                                    x.stageRefs(),
                                                    x.issues()))
                            .toList(),
                    result.comparisonResults().stream()
                            .map(
                                    x ->
                                            new MigrationApplyReport.CompatibilityCoverage(
                                                    x.comparisonPlanRef(),
                                                    x.axis(),
                                                    x.outcome(),
                                                    x.comparability(),
                                                    x.status(),
                                                    x.targetedFindingStates(),
                                                    x.issues()))
                            .toList());
        }
        if (plan == null)
            return new MigrationApplyReport.VerificationCoverage(
                    null, null, null, 0, 0, List.of(), List.of(), List.of());
        List<MigrationApplyReport.StageCoverage> stages =
                plan.stages().stream()
                        .map(
                                x ->
                                        new MigrationApplyReport.StageCoverage(
                                                x.stageRef(),
                                                x.type(),
                                                x.necessity(),
                                                MigrationVerificationResult.StageStatus.NOT_RUN,
                                                List.of()))
                        .toList();
        return new MigrationApplyReport.VerificationCoverage(
                plan.verificationPlanId(),
                null,
                null,
                0,
                (int)
                        plan.stages().stream()
                                .filter(
                                        x ->
                                                x.necessity()
                                                        == MigrationVerificationPlan.Necessity
                                                                .REQUIRED)
                                .count(),
                stages,
                List.of(),
                List.of());
    }

    private static List<MigrationApplyReport.ProposalSummary> proposals(
            MigrationProposalSet set,
            MigrationApplyPlan plan,
            MigrationApplyReport.VerificationCoverage coverage) {
        Map<String, MigrationVerificationResult.ProposalStatus> status = new HashMap<>();
        coverage.proposals().forEach(x -> status.put(x.proposalId(), x.status()));
        Map<String, List<String>> stages = new HashMap<>();
        coverage.proposals().forEach(x -> stages.put(x.proposalId(), x.stageRefs()));
        Set<String> selected = Set.copyOf(plan.selectedProposalIds());
        return set.proposals().stream()
                .filter(x -> selected.contains(x.proposalId()))
                .map(
                        x ->
                                new MigrationApplyReport.ProposalSummary(
                                        x.proposalId(),
                                        x.category(),
                                        x.problemCode(),
                                        MigrationVerificationPlan.ref(
                                                "migration-semantic-target-v1",
                                                x.proposedSemantics() == null
                                                        ? ""
                                                        : x.proposedSemantics()),
                                        stages.getOrDefault(x.proposalId(), List.of()),
                                        status.get(x.proposalId())))
                .toList();
    }

    private static MigrationApplyReport.CurrentStateRelation relation(
            List<MigrationApplyReport.FileSummary> files,
            boolean binding,
            MigrationGitService.Result current,
            MigrationVerificationResult accepted,
            MigrationVerificationPlan plan) {
        if (!binding) return MigrationApplyReport.CurrentStateRelation.RECOVERY_REQUIRED;
        boolean
                allProposed =
                        files.stream()
                                .allMatch(
                                        x ->
                                                x.currentState()
                                                        == MigrationApplyReport.CurrentFileState
                                                                .CURRENT_TOOL_APPLIED),
                allOriginal =
                        files.stream()
                                .allMatch(
                                        x ->
                                                x.currentState()
                                                        == MigrationApplyReport.CurrentFileState
                                                                .CURRENT_ORIGINAL),
                unknown =
                        files.stream()
                                .anyMatch(
                                        x ->
                                                List.of(
                                                                MigrationApplyReport
                                                                        .CurrentFileState
                                                                        .CURRENT_USER_MODIFIED,
                                                                MigrationApplyReport
                                                                        .CurrentFileState
                                                                        .CURRENT_MISSING,
                                                                MigrationApplyReport
                                                                        .CurrentFileState
                                                                        .CURRENT_UNKNOWN)
                                                        .contains(x.currentState()));
        if (unknown) return MigrationApplyReport.CurrentStateRelation.USER_MODIFIED_AFTER_APPLY;
        if (allOriginal) return MigrationApplyReport.CurrentStateRelation.RESTORED_TO_ORIGINAL;
        if (!allProposed) return MigrationApplyReport.CurrentStateRelation.PARTIAL_APPLY_STATE;
        if (accepted != null && accepted.status() == MigrationVerificationResult.Status.VERIFIED) {
            if (plan != null
                    && plan.postApplySourceStateDigest()
                            .equals(current.sourceState().sourceStateDigest()))
                return MigrationApplyReport.CurrentStateRelation.MATCHES_VERIFIED_STATE;
            return MigrationApplyReport.CurrentStateRelation.USER_MODIFIED_AFTER_APPLY;
        }
        return MigrationApplyReport.CurrentStateRelation.MATCHES_APPLIED_UNVERIFIED_STATE;
    }

    private static MigrationRecoverySummary recovery(
            MigrationRecoveryPlan raw,
            List<MigrationApplyTransaction.Event> events,
            List<MigrationApplyReport.FileSummary> files) {
        boolean
                completed =
                        events.stream()
                                .anyMatch(
                                        x ->
                                                x.type()
                                                                == MigrationApplyTransaction
                                                                        .EventType.APPLY_COMPLETED
                                                        || x.type()
                                                                == MigrationApplyTransaction
                                                                        .EventType
                                                                        .VERIFICATION_PENDING),
                rolledBack =
                        events.stream()
                                .anyMatch(
                                        x ->
                                                x.type()
                                                        == MigrationApplyTransaction.EventType
                                                                .ROLLBACK_COMPLETED);
        MigrationRecoverySummary.Situation situation =
                MigrationRecoverySummary.Situation.MANUAL_RECOVERY_REQUIRED;
        List<MigrationRecoveryActionPlan.Action> actions =
                List.of(MigrationRecoveryActionPlan.Action.MANUAL_RECOVERY);
        if ((completed
                        && files.stream()
                                .allMatch(
                                        x ->
                                                x.currentState()
                                                        == MigrationApplyReport.CurrentFileState
                                                                .CURRENT_TOOL_APPLIED))
                || (rolledBack
                        && files.stream()
                                .allMatch(
                                        x ->
                                                x.currentState()
                                                        == MigrationApplyReport.CurrentFileState
                                                                .CURRENT_ORIGINAL))) {
            situation = MigrationRecoverySummary.Situation.NO_RECOVERY_REQUIRED;
            actions = List.of();
        } else
            switch (raw.situation()) {
                case SAFE_TO_ABANDON -> {
                    situation = MigrationRecoverySummary.Situation.ABANDON_SAFE;
                    actions =
                            List.of(
                                    MigrationRecoveryActionPlan.Action.ABANDON_TRANSACTION,
                                    MigrationRecoveryActionPlan.Action.CLEAN_REGISTERED_TEMPS);
                }
                case ALL_APPLIED_NEEDS_RECONCILIATION -> {
                    situation = MigrationRecoverySummary.Situation.RECONCILE_METADATA_AVAILABLE;
                    actions = List.of(MigrationRecoveryActionPlan.Action.RECONCILE_APPLIED_STATE);
                }
                case GUARDED_ROLLBACK_AVAILABLE -> {
                    situation = MigrationRecoverySummary.Situation.GUARDED_ROLLBACK_AVAILABLE;
                    actions = List.of(MigrationRecoveryActionPlan.Action.ROLLBACK_TOOL_CHANGES);
                }
                case ROLLBACK_PARTIALLY_BLOCKED -> {
                    situation =
                            MigrationRecoverySummary.Situation.GUARDED_ROLLBACK_PARTIALLY_BLOCKED;
                    actions =
                            List.of(
                                    MigrationRecoveryActionPlan.Action.ROLLBACK_TOOL_CHANGES,
                                    MigrationRecoveryActionPlan.Action.MANUAL_RECOVERY);
                }
                case RECOVERY_REQUIRED -> {
                    situation = MigrationRecoverySummary.Situation.MANUAL_RECOVERY_REQUIRED;
                    actions = List.of(MigrationRecoveryActionPlan.Action.MANUAL_RECOVERY);
                }
            }
        List<MigrationRecoverySummary.FileRecovery> f =
                files.stream()
                        .map(
                                x ->
                                        new MigrationRecoverySummary.FileRecovery(
                                                x.logicalPath(),
                                                switch (x.currentState()) {
                                                    case CURRENT_ORIGINAL ->
                                                            MigrationRecoveryPlan.TargetState
                                                                    .ORIGINAL;
                                                    case CURRENT_TOOL_APPLIED ->
                                                            MigrationRecoveryPlan.TargetState
                                                                    .TOOL_APPLIED;
                                                    case CURRENT_MISSING ->
                                                            MigrationRecoveryPlan.TargetState
                                                                    .MISSING;
                                                    default ->
                                                            MigrationRecoveryPlan.TargetState
                                                                    .UNKNOWN_MODIFIED;
                                                },
                                                x.rollbackState()
                                                        == MigrationApplyReport.RollbackState
                                                                .AVAILABLE,
                                                x.rollbackState().name()))
                        .toList();
        return new MigrationRecoverySummary(situation, f, actions, raw.issues());
    }

    private static MigrationCommitReadiness readiness(
            MigrationApplyResult apply,
            MigrationVerificationResult verification,
            MigrationApplyReport.CurrentStateRelation relation,
            List<MigrationApplyReport.FileSummary> files,
            MigrationApplyReport.IndexState index,
            MigrationGitPreflight current,
            boolean diffValid) {
        List<String> reasons = new ArrayList<>();
        if (!List.of(
                        MigrationApplyResult.Status.APPLIED,
                        MigrationApplyResult.Status.ALREADY_APPLIED)
                .contains(apply.status())) reasons.add("APPLY_NOT_COMPLETE");
        if (verification == null
                || verification.status() != MigrationVerificationResult.Status.VERIFIED)
            reasons.add("VERIFICATION_NOT_VERIFIED");
        if (relation != MigrationApplyReport.CurrentStateRelation.MATCHES_VERIFIED_STATE)
            reasons.add("CURRENT_STATE_NOT_VERIFIED");
        if (!diffValid) reasons.add("OWNED_DIFF_UNAVAILABLE");
        if (reasons.size() > 0)
            return new MigrationCommitReadiness(
                    MigrationCommitReadiness.State.COMMIT_BLOCKED,
                    reasons,
                    List.of("Resolve blocking state before considering a manual commit"),
                    null);
        boolean preDirty =
                files.stream().anyMatch(MigrationApplyReport.FileSummary::preDirtyTouched);
        Set<String> touched =
                files.stream()
                        .map(MigrationApplyReport.FileSummary::logicalPath)
                        .collect(java.util.stream.Collectors.toSet());
        boolean unrelated =
                !index.staged().isEmpty()
                        || java.util.stream.Stream.of(
                                        index.unstaged(), index.untracked(), index.conflicted())
                                .flatMap(List::stream)
                                .anyMatch(x -> !touched.contains(x));
        if (preDirty) reasons.add("TOUCHED_FILE_CONTAINED_PREEXISTING_USER_CHANGES");
        if (!index.staged().isEmpty()) reasons.add("INDEX_CONTAINS_STAGED_CONTENT");
        if (unrelated) reasons.add("UNRELATED_WORKTREE_CHANGES_PRESENT");
        MigrationCommitReadiness.State state =
                reasons.isEmpty()
                        ? MigrationCommitReadiness.State.COMMIT_READY_MANUAL
                        : MigrationCommitReadiness.State.MANUAL_COMMIT_REQUIRES_REVIEW;
        return new MigrationCommitReadiness(
                state,
                reasons,
                List.of(
                        "Review the exact owned diff",
                        "Inspect Git status and index",
                        "Stage only intended changes manually",
                        "Commit manually; never use a blanket add"),
                "migrate tests for headless compatibility");
    }

    private static MigrationApplyReport.Status status(
            MigrationApplyResult apply,
            MigrationVerificationResult verification,
            MigrationApplyReport.CurrentStateRelation relation,
            List<MigrationApplyTransaction.Event> events) {
        if (relation == MigrationApplyReport.CurrentStateRelation.USER_MODIFIED_AFTER_APPLY
                && verification != null
                && verification.status() == MigrationVerificationResult.Status.VERIFIED)
            return MigrationApplyReport.Status.CURRENT_STATE_DIVERGED;
        if (events.stream()
                .anyMatch(x -> x.type() == MigrationApplyTransaction.EventType.ROLLBACK_COMPLETED))
            return MigrationApplyReport.Status.ROLLED_BACK;
        if (apply.status() == MigrationApplyResult.Status.PARTIAL_APPLY)
            return MigrationApplyReport.Status.PARTIAL_APPLY;
        if (apply.status() == MigrationApplyResult.Status.PARTIAL_COMPENSATION)
            return MigrationApplyReport.Status.PARTIAL_ROLLBACK;
        if (apply.status() == MigrationApplyResult.Status.RECOVERY_REQUIRED)
            return MigrationApplyReport.Status.RECOVERY_REQUIRED;
        if (verification == null) return MigrationApplyReport.Status.APPLIED_VERIFICATION_BLOCKED;
        return switch (verification.status()) {
            case VERIFIED -> MigrationApplyReport.Status.APPLIED_VERIFIED;
            case FAILED -> MigrationApplyReport.Status.APPLIED_VERIFICATION_FAILED;
            case INCONCLUSIVE, INTERRUPTED ->
                    MigrationApplyReport.Status.APPLIED_VERIFICATION_INCONCLUSIVE;
            case BLOCKED -> MigrationApplyReport.Status.APPLIED_VERIFICATION_BLOCKED;
        };
    }

    private static List<MigrationApplyReport.NextAction> next(
            MigrationApplyReport.Status status,
            MigrationApplyReport.CurrentStateRelation relation,
            MigrationCommitReadiness readiness,
            List<MigrationApplyReport.FileSummary> files,
            MigrationRecoverySummary recovery) {
        Set<MigrationApplyReport.NextAction> n = new HashSet<>();
        n.add(MigrationApplyReport.NextAction.REVIEW_OWNED_DIFF);
        n.add(MigrationApplyReport.NextAction.RUN_RELEASE_HARDENING);
        if (readiness.state() != MigrationCommitReadiness.State.COMMIT_BLOCKED)
            n.add(MigrationApplyReport.NextAction.MANUAL_COMMIT);
        if (List.of(
                        MigrationApplyReport.Status.APPLIED_VERIFICATION_FAILED,
                        MigrationApplyReport.Status.APPLIED_VERIFICATION_INCONCLUSIVE,
                        MigrationApplyReport.Status.APPLIED_VERIFICATION_BLOCKED)
                .contains(status)) {
            n.add(MigrationApplyReport.NextAction.RESOLVE_VERIFICATION_FAILURE);
            n.add(MigrationApplyReport.NextAction.RERUN_VERIFICATION);
        }
        if (relation == MigrationApplyReport.CurrentStateRelation.USER_MODIFIED_AFTER_APPLY)
            n.add(MigrationApplyReport.NextAction.REVIEW_USER_MODIFICATIONS);
        if (files.stream()
                .anyMatch(x -> x.rollbackState() == MigrationApplyReport.RollbackState.AVAILABLE))
            n.add(MigrationApplyReport.NextAction.ROLLBACK_AVAILABLE);
        if (recovery.situation() != MigrationRecoverySummary.Situation.NO_RECOVERY_REQUIRED)
            n.add(MigrationApplyReport.NextAction.RECOVERY_REQUIRED);
        return n.stream().sorted().toList();
    }

    private static MigrationApplyReport.CurrentFileState currentState(
            MigrationRecoveryPlan.FileState s) {
        if (s == null) return MigrationApplyReport.CurrentFileState.CURRENT_UNKNOWN;
        return switch (s.state()) {
            case ORIGINAL -> MigrationApplyReport.CurrentFileState.CURRENT_ORIGINAL;
            case TOOL_APPLIED -> MigrationApplyReport.CurrentFileState.CURRENT_TOOL_APPLIED;
            case UNKNOWN_MODIFIED -> MigrationApplyReport.CurrentFileState.CURRENT_USER_MODIFIED;
            case MISSING -> MigrationApplyReport.CurrentFileState.CURRENT_MISSING;
        };
    }

    private static MigrationApplyReport.RollbackState rollback(
            MigrationApplyReport.CurrentFileState state, boolean backup) {
        if (!backup) return MigrationApplyReport.RollbackState.BACKUP_INVALID;
        return switch (state) {
            case CURRENT_TOOL_APPLIED -> MigrationApplyReport.RollbackState.AVAILABLE;
            case CURRENT_ORIGINAL -> MigrationApplyReport.RollbackState.ALREADY_ORIGINAL;
            case CURRENT_USER_MODIFIED ->
                    MigrationApplyReport.RollbackState.BLOCKED_USER_MODIFICATION;
            case CURRENT_MISSING -> MigrationApplyReport.RollbackState.BLOCKED_MISSING;
            case CURRENT_UNKNOWN -> MigrationApplyReport.RollbackState.UNKNOWN;
        };
    }

    private static boolean artifactValid(
            MigrationStateStore store, String ref, String digest, long size, long max) {
        try {
            byte[] b = read(store, ref, max);
            return b.length == size && MigrationSourceTransactionWriter.sha(b).equals(digest);
        } catch (Exception e) {
            return false;
        }
    }

    private static byte[] read(MigrationStateStore store, String ref, long max) throws IOException {
        String logical = MigrationRunPlan.logical(ref);
        Path root = store.root().toAbsolutePath().normalize(),
                p = root.resolve(logical.replace('/', java.io.File.separatorChar)).normalize();
        if (!p.startsWith(root)
                || Files.isSymbolicLink(p)
                || !Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)
                || Files.size(p) > max) throw new IOException("unsafe artifact");
        return Files.readAllBytes(p);
    }

    private static String digest(Path root, String logical) {
        try {
            if (root == null) return null;
            Path p = root.resolve(logical.replace('/', java.io.File.separatorChar)).normalize();
            if (!p.startsWith(root)
                    || Files.isSymbolicLink(p)
                    || !Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) return null;
            return MigrationSourceTransactionWriter.sha(Files.readAllBytes(p));
        } catch (IOException e) {
            return null;
        }
    }

    private static MigrationApplyReport.PreExistingUserState pre(MigrationCheckpoint c) {
        return new MigrationApplyReport.PreExistingUserState(
                role(c, "STAGED"),
                role(c, "UNSTAGED"),
                role(c, "UNTRACKED"),
                role(c, "CONFLICTED"));
    }

    private static List<String> role(MigrationCheckpoint c, String role) {
        return c.sourceState().files().stream()
                .filter(x -> x.roles().contains(role))
                .map(MigrationSourceStateFingerprint.FileState::logicalPath)
                .toList();
    }

    private static MigrationApplyReport.IndexState index(MigrationGitPreflight p) {
        return new MigrationApplyReport.IndexState(
                paths(p.staged()),
                paths(p.unstaged()),
                paths(p.untracked()),
                paths(p.conflicted()));
    }

    private static List<String> paths(List<MigrationGitPreflight.StatusEntry> e) {
        return e.stream().map(MigrationGitPreflight.StatusEntry::logicalPath).toList();
    }

    private static List<String> merge(List<String> a, List<String> b) {
        return java.util.stream.Stream.concat(a.stream(), b.stream()).distinct().sorted().toList();
    }

    public record Input(
            MigrationApplyPlan applyPlan,
            MigrationApplyResult applyResult,
            MigrationProposalSet proposalSet,
            MigrationCheckpoint preApplyCheckpoint,
            MigrationVerificationPlan verificationPlan,
            List<MigrationVerificationResult> verificationHistory,
            String acceptedVerificationResultRef,
            Path projectRoot,
            MigrationStateStore store,
            ReleaseHardeningHandoff releaseHandoff) {
        public Input {
            Objects.requireNonNull(applyPlan);
            Objects.requireNonNull(applyResult);
            Objects.requireNonNull(proposalSet);
            Objects.requireNonNull(preApplyCheckpoint);
            verificationHistory =
                    verificationHistory == null ? List.of() : List.copyOf(verificationHistory);
            projectRoot = projectRoot.toAbsolutePath().normalize();
            Objects.requireNonNull(store);
            if (acceptedVerificationResultRef != null)
                MigrationApplyPlan.require(
                        acceptedVerificationResultRef, "migration-verification-result-v1");
        }
    }

    public record Output(
            MigrationApplyReport report,
            String jsonRef,
            String htmlRef,
            String recoveryActionPlanRef,
            String releaseHandoffRef,
            long jsonBytes,
            long htmlBytes) {}
}
