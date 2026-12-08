package io.github.testlens.migration.tooling;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Strict typed S10 intake for S11. Parsed maps never cross this boundary. */
public final class MigrationS10ArtifactReader {
    private static final int MAX_BYTES = 64 * 1024 * 1024;

    public MigrationCheckpoint readCheckpoint(byte[] bytes) {
        return new MigrationCheckpointJson().read(bytes);
    }

    public MigrationProposalSet readProposalSet(byte[] bytes) {
        Map<String, Object> m = obj(bytes);
        known(
                m,
                "schemaVersion",
                "algorithmVersion",
                "proposalSetId",
                "checkpointRef",
                "evidenceIndexRef",
                "proposals",
                "conflicts",
                "dependencies",
                "completeness",
                "issues");
        List<MigrationProposal> p =
                list(m, "proposals").stream().map(x -> proposal(map(x))).toList();
        List<MigrationProposalSet.Conflict> c =
                list(m, "conflicts").stream()
                        .map(
                                x -> {
                                    Map<String, Object> v = map(x);
                                    known(v, "code", "proposalIds", "sourceOrEvidenceRef");
                                    return new MigrationProposalSet.Conflict(
                                            str(v, "code"),
                                            strings(v, "proposalIds"),
                                            opt(v, "sourceOrEvidenceRef"));
                                })
                        .toList();
        List<MigrationProposalSet.Dependency> d =
                list(m, "dependencies").stream()
                        .map(
                                x -> {
                                    Map<String, Object> v = map(x);
                                    known(v, "fromProposalId", "code", "toProposalId");
                                    return new MigrationProposalSet.Dependency(
                                            str(v, "fromProposalId"),
                                            en(
                                                    MigrationProposalSet.DependencyCode.class,
                                                    str(v, "code")),
                                            opt(v, "toProposalId"));
                                })
                        .toList();
        return new MigrationProposalSet(
                integer(m, "schemaVersion"),
                integer(m, "algorithmVersion"),
                str(m, "proposalSetId"),
                str(m, "checkpointRef"),
                opt(m, "evidenceIndexRef"),
                p,
                c,
                d,
                en(MigrationProposalSet.Completeness.class, str(m, "completeness")),
                strings(m, "issues"));
    }

    public MigrationDecisionLedger readDecisionLedger(byte[] bytes) {
        Map<String, Object> m = obj(bytes);
        known(m, "schemaVersion", "algorithmVersion", "ledgerSemanticDigest", "decisions");
        List<MigrationDecisionLedger.DecisionRecord> d =
                list(m, "decisions").stream()
                        .map(
                                x -> {
                                    Map<String, Object> v = map(x);
                                    known(
                                            v,
                                            "decisionRef",
                                            "proposalId",
                                            "proposalSemanticDigest",
                                            "sourceCheckpointRef",
                                            "sourcePreconditionDigest",
                                            "decision",
                                            "decisionProvenance",
                                            "note",
                                            "supersedesDecisionRef",
                                            "evidenceDigests");
                                    return new MigrationDecisionLedger.DecisionRecord(
                                            str(v, "decisionRef"),
                                            str(v, "proposalId"),
                                            str(v, "proposalSemanticDigest"),
                                            str(v, "sourceCheckpointRef"),
                                            str(v, "sourcePreconditionDigest"),
                                            en(
                                                    MigrationDecisionLedger.Decision.class,
                                                    str(v, "decision")),
                                            str(v, "decisionProvenance"),
                                            opt(v, "note"),
                                            opt(v, "supersedesDecisionRef"),
                                            strings(v, "evidenceDigests"));
                                })
                        .toList();
        return new MigrationDecisionLedger(
                integer(m, "schemaVersion"),
                integer(m, "algorithmVersion"),
                str(m, "ledgerSemanticDigest"),
                d);
    }

    private static MigrationProposal proposal(Map<String, Object> m) {
        known(
                m,
                "schemaVersion",
                "algorithmVersion",
                "proposalId",
                "category",
                "eligibility",
                "problemCode",
                "evidenceRefs",
                "evidenceCompleteness",
                "causalState",
                "confidence",
                "sourceTargets",
                "declarationRefs",
                "useSiteRefs",
                "currentSemantics",
                "proposedSemantics",
                "sourcePreconditions",
                "sourceEdits",
                "patchPreview",
                "blastRadius",
                "requiredVerification",
                "rollbackPlan",
                "limitations",
                "conflicts",
                "proposalDependencies",
                "alreadyAppliedSemanticState");
        List<MigrationEvidenceRef> e =
                list(m, "evidenceRefs").stream().map(x -> evidence(map(x))).toList();
        List<MigrationSourcePrecondition> pre =
                list(m, "sourcePreconditions").stream().map(x -> precondition(map(x))).toList();
        List<MigrationSourceEdit> edits =
                list(m, "sourceEdits").stream()
                        .map(
                                x -> {
                                    Map<String, Object> v = map(x);
                                    known(
                                            v,
                                            "logicalPath",
                                            "startUtf16",
                                            "endUtf16Exclusive",
                                            "originalConstructDigest",
                                            "replacementText",
                                            "semanticBeforeRef",
                                            "semanticAfterRef");
                                    return new MigrationSourceEdit(
                                            str(v, "logicalPath"),
                                            integer(v, "startUtf16"),
                                            integer(v, "endUtf16Exclusive"),
                                            str(v, "originalConstructDigest"),
                                            str(v, "replacementText"),
                                            str(v, "semanticBeforeRef"),
                                            str(v, "semanticAfterRef"));
                                })
                        .toList();
        MigrationProposal.PatchPreview patch = null;
        if (req(m, "patchPreview") != null) {
            Map<String, Object> v = map(req(m, "patchPreview"));
            known(v, "logicalRef", "digest", "byteCount");
            patch =
                    new MigrationProposal.PatchPreview(
                            str(v, "logicalRef"), str(v, "digest"), lng(v, "byteCount"));
        }
        Map<String, Object> b = map(req(m, "blastRadius"));
        known(
                b,
                "filesChanged",
                "declarationsChanged",
                "knownUseSiteCount",
                "detailedUseSiteRefs",
                "potentiallyAffectedTests",
                "sharedDeclaration",
                "usageCoverage",
                "sourceCoverageIssues");
        var blast =
                new MigrationProposal.BlastRadius(
                        integer(b, "filesChanged"),
                        integer(b, "declarationsChanged"),
                        integer(b, "knownUseSiteCount"),
                        strings(b, "detailedUseSiteRefs"),
                        strings(b, "potentiallyAffectedTests"),
                        bool(b, "sharedDeclaration"),
                        en(MigrationProposal.UsageCoverage.class, str(b, "usageCoverage")),
                        strings(b, "sourceCoverageIssues"));
        List<MigrationProposal.VerificationStep> verify =
                list(m, "requiredVerification").stream()
                        .map(
                                x -> {
                                    Map<String, Object> v = map(x);
                                    known(v, "kind", "sideEffect", "subjectRef");
                                    return new MigrationProposal.VerificationStep(
                                            en(
                                                    MigrationProposal.VerificationKind.class,
                                                    str(v, "kind")),
                                            en(
                                                    MigrationProposal.SideEffect.class,
                                                    str(v, "sideEffect")),
                                            opt(v, "subjectRef"));
                                })
                        .toList();
        Map<String, Object> r = map(req(m, "rollbackPlan"));
        known(r, "kind", "preconditionDigest", "reverseSemanticRef");
        var rollback =
                new MigrationProposal.RollbackPlan(
                        str(r, "kind"), opt(r, "preconditionDigest"), opt(r, "reverseSemanticRef"));
        return new MigrationProposal(
                integer(m, "schemaVersion"),
                integer(m, "algorithmVersion"),
                str(m, "proposalId"),
                en(MigrationProposal.Category.class, str(m, "category")),
                en(MigrationProposal.Eligibility.class, str(m, "eligibility")),
                str(m, "problemCode"),
                e,
                en(MigrationProposal.EvidenceCompleteness.class, str(m, "evidenceCompleteness")),
                en(MigrationProposal.CausalState.class, str(m, "causalState")),
                en(MigrationProposal.Confidence.class, str(m, "confidence")),
                strings(m, "sourceTargets"),
                strings(m, "declarationRefs"),
                strings(m, "useSiteRefs"),
                opt(m, "currentSemantics"),
                opt(m, "proposedSemantics"),
                pre,
                edits,
                patch,
                blast,
                verify,
                rollback,
                strings(m, "limitations"),
                strings(m, "conflicts"),
                strings(m, "proposalDependencies"),
                opt(m, "alreadyAppliedSemanticState"));
    }

    private static MigrationEvidenceRef evidence(Map<String, Object> m) {
        known(
                m,
                "type",
                "schemaVersion",
                "algorithmVersion",
                "canonicalDigest",
                "logicalArtifactRef",
                "trustClass",
                "completeness",
                "provenance");
        return new MigrationEvidenceRef(
                en(MigrationEvidenceRef.Type.class, str(m, "type")),
                integer(m, "schemaVersion"),
                integer(m, "algorithmVersion"),
                str(m, "canonicalDigest"),
                str(m, "logicalArtifactRef"),
                en(MigrationEvidenceRef.TrustClass.class, str(m, "trustClass")),
                en(MigrationEvidenceRef.Completeness.class, str(m, "completeness")),
                str(m, "provenance"));
    }

    private static MigrationSourcePrecondition precondition(Map<String, Object> m) {
        known(
                m,
                "logicalPath",
                "fileSha256",
                "encoding",
                "newline",
                "expectedNodeKind",
                "declarationRef",
                "constructIdentityDigest",
                "exactCharacterRange",
                "originalConstructDigest",
                "currentSemanticDigest",
                "proposedSemanticDigest",
                "symlinkState",
                "repositoryBindingRef",
                "worktreeBindingRef",
                "checkpointRef",
                "alreadyAppliedSemanticState");
        Map<String, Object> r = map(req(m, "exactCharacterRange"));
        known(r, "startUtf16", "endUtf16Exclusive");
        return new MigrationSourcePrecondition(
                str(m, "logicalPath"),
                str(m, "fileSha256"),
                en(MigrationSourcePrecondition.Encoding.class, str(m, "encoding")),
                en(MigrationSourcePrecondition.Newline.class, str(m, "newline")),
                str(m, "expectedNodeKind"),
                str(m, "declarationRef"),
                str(m, "constructIdentityDigest"),
                new MigrationSourcePrecondition.CharacterRange(
                        integer(r, "startUtf16"), integer(r, "endUtf16Exclusive")),
                str(m, "originalConstructDigest"),
                str(m, "currentSemanticDigest"),
                str(m, "proposedSemanticDigest"),
                en(MigrationSourcePrecondition.SymlinkState.class, str(m, "symlinkState")),
                str(m, "repositoryBindingRef"),
                str(m, "worktreeBindingRef"),
                str(m, "checkpointRef"),
                str(m, "alreadyAppliedSemanticState"));
    }

    private static Map<String, Object> obj(byte[] b) {
        return MigrationStrictJson.object(b, MAX_BYTES);
    }

    private static void known(Map<String, Object> m, String... names) {
        Set<String> a = Set.of(names);
        for (String k : m.keySet())
            if (!a.contains(k)) throw new IllegalArgumentException("unknown field " + k);
        for (String n : names)
            if (!m.containsKey(n)) throw new IllegalArgumentException("missing field " + n);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) {
        if (!(o instanceof Map<?, ?>)) throw new IllegalArgumentException("object required");
        return (Map<String, Object>) o;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Map<String, Object> m, String k) {
        Object o = req(m, k);
        if (!(o instanceof List<?>)) throw new IllegalArgumentException("array " + k);
        return (List<Object>) o;
    }

    private static List<String> strings(Map<String, Object> m, String k) {
        return list(m, k).stream()
                .map(
                        x -> {
                            if (!(x instanceof String s))
                                throw new IllegalArgumentException("string");
                            return s;
                        })
                .toList();
    }

    private static Object req(Map<String, Object> m, String k) {
        if (!m.containsKey(k)) throw new IllegalArgumentException("missing " + k);
        return m.get(k);
    }

    private static String str(Map<String, Object> m, String k) {
        Object o = req(m, k);
        if (!(o instanceof String s)) throw new IllegalArgumentException("string " + k);
        return s;
    }

    private static String opt(Map<String, Object> m, String k) {
        Object o = req(m, k);
        if (o == null) return null;
        if (!(o instanceof String s)) throw new IllegalArgumentException("string " + k);
        return s;
    }

    private static long lng(Map<String, Object> m, String k) {
        Object o = req(m, k);
        if (!(o instanceof Number n)) throw new IllegalArgumentException("number " + k);
        return n.longValue();
    }

    private static int integer(Map<String, Object> m, String k) {
        long v = lng(m, k);
        if (v < Integer.MIN_VALUE || v > Integer.MAX_VALUE)
            throw new IllegalArgumentException("integer");
        return (int) v;
    }

    private static boolean bool(Map<String, Object> m, String k) {
        Object o = req(m, k);
        if (!(o instanceof Boolean b)) throw new IllegalArgumentException("boolean");
        return b;
    }

    private static <E extends Enum<E>> E en(Class<E> t, String v) {
        try {
            return Enum.valueOf(t, v);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("enum " + v, e);
        }
    }
}
