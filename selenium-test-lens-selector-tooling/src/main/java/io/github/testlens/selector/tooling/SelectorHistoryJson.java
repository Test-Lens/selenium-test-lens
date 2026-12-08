package io.github.testlens.selector.tooling;

import io.github.testlens.selector.engine.*;
import tools.jackson.core.*;
import tools.jackson.core.json.JsonFactory;

import java.io.*;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;

import static io.github.testlens.selector.tooling.SelectorHistoryModel.*;

/** Strict streaming codec for the bounded local selector-history artifact. */
final class SelectorHistoryJson {
    static final int MAX_DOCUMENT_BYTES = 64 * 1024 * 1024,
            MAX_STRING = 16_384,
            MAX_RUNS = 100,
            MAX_SUBJECTS = 25_000,
            MAX_BUCKETS = 100_000,
            MAX_SEGMENTS = 32;
    private static final JsonFactory FACTORY =
            JsonFactory.builder()
                    .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                    .streamReadConstraints(
                            StreamReadConstraints.builder()
                                    .maxDocumentLength(MAX_DOCUMENT_BYTES)
                                    .maxNestingDepth(24)
                                    .maxStringLength(MAX_STRING)
                                    .maxNameLength(128)
                                    .maxNumberLength(20)
                                    .maxTokenCount(4_000_000)
                                    .build())
                    .build();

    private SelectorHistoryJson() {}

    static byte[] serialize(History history, long limit) {
        try {
            BoundedOutput out = new BoundedOutput(limit);
            try (JsonGenerator g = FACTORY.createGenerator(ObjectWriteContext.empty(), out)) {
                write(g, history);
            }
            return out.bytes();
        } catch (IOException e) {
            throw new HistoryFormatException(e.getMessage(), e);
        }
    }

    static History read(Path path) throws IOException {
        long size = Files.size(path);
        if (size > MAX_DOCUMENT_BYTES)
            throw new HistoryFormatException("History exceeds hard document limit");
        try (InputStream in = Files.newInputStream(path);
                JsonParser p = FACTORY.createParser(ObjectReadContext.empty(), in)) {
            return parse(p);
        } catch (RuntimeException e) {
            if (e instanceof HistoryFormatException h) throw h;
            throw new HistoryFormatException("Invalid selector history: " + e.getMessage(), e);
        }
    }

    static void writeLocal(
            SelectorHistoryAggregator aggregate, String projectKey, Path projectRoot, Path output)
            throws IOException {
        Path root = projectRoot.toAbsolutePath().normalize().toRealPath(),
                allowed = root.resolve("target").normalize();
        Path destination = (output.isAbsolute() ? output : root.resolve(output)).normalize();
        Path parent = destination.getParent();
        if (parent == null || !destination.startsWith(allowed))
            throw new IllegalArgumentException("History output must stay under project target/");
        Path allowedReal = safeDirectories(root, allowed, parent);
        Path parentReal = parent.toRealPath();
        if (!parentReal.startsWith(allowedReal)
                || (Files.exists(destination) && !destination.toRealPath().startsWith(allowedReal)))
            throw new IllegalArgumentException(
                    "History output escapes project target through a link");
        byte[] bytes = null;
        long byteLimit = aggregate.limits().maxSerializedBytes();
        for (int pass = 0; pass < 64; pass++) {
            try {
                History history = aggregate.snapshot(projectKey);
                for (int settle = 0; settle < 4; settle++) {
                    bytes = serialize(history, byteLimit);
                    long actual = bytes.length;
                    if (history.retention().serializedBytes() == actual) break;
                    Retention r = history.retention();
                    history =
                            new History(
                                    history.schemaVersion(),
                                    history.canonicalizationVersion(),
                                    history.detectorCatalogVersion(),
                                    history.familyFingerprintVersion(),
                                    history.correlationAlgorithmVersion(),
                                    history.generator(),
                                    history.project(),
                                    history.runs(),
                                    history.subjects(),
                                    history.coverage(),
                                    new Retention(
                                            r.runsRetained(),
                                            r.subjectsRetained(),
                                            r.bucketsRetained(),
                                            actual,
                                            r.pruned(),
                                            r.chronologyIncomplete(),
                                            r.issues()));
                }
                bytes = serialize(history, byteLimit);
                break;
            } catch (HistorySizeException tooLarge) {
                int remove = Math.max(1, aggregate.snapshot(projectKey).subjects().size() / 8);
                aggregate.removeDeterministicVictims(remove);
            }
        }
        if (bytes == null)
            throw new HistorySizeException(
                    "Unable to satisfy hard serialized byte bound after bounded pruning passes");
        Path temporary = Files.createTempFile(parent, "selector-history-", ".tmp");
        try {
            Files.write(temporary, bytes);
            try {
                Files.move(
                        temporary,
                        destination,
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static Path safeDirectories(Path root, Path allowed, Path parent) throws IOException {
        if (!Files.exists(allowed)) Files.createDirectory(allowed);
        Path allowedReal = allowed.toRealPath();
        if (!allowedReal.startsWith(root))
            throw new IllegalArgumentException("Project target escapes through a link");
        Path current = allowed;
        for (Path part : allowed.relativize(parent)) {
            current = current.resolve(part);
            if (!Files.exists(current)) Files.createDirectory(current);
            Path real = current.toRealPath();
            if (!real.startsWith(allowedReal))
                throw new IllegalArgumentException(
                        "History output escapes project target through a link");
        }
        return allowedReal;
    }

    private static void write(JsonGenerator g, History h) throws IOException {
        g.writeStartObject();
        g.writeNumberProperty("schemaVersion", h.schemaVersion());
        g.writeNumberProperty("canonicalizationVersion", h.canonicalizationVersion());
        g.writeNumberProperty("detectorCatalogVersion", h.detectorCatalogVersion());
        g.writeNumberProperty("familyFingerprintVersion", h.familyFingerprintVersion());
        g.writeNumberProperty("correlationAlgorithmVersion", h.correlationAlgorithmVersion());
        g.writeObjectPropertyStart("generator");
        g.writeStringProperty("name", h.generator().name());
        g.writeStringProperty("version", h.generator().version());
        g.writeEndObject();
        g.writeObjectPropertyStart("project");
        field(g, "projectFingerprint", h.project().projectFingerprint());
        g.writeEndObject();
        g.writeArrayPropertyStart("runs");
        for (Run r : h.runs().stream().sorted(Comparator.comparing(Run::runRef)).toList())
            writeRun(g, r);
        g.writeEndArray();
        g.writeArrayPropertyStart("subjects");
        for (Subject s :
                h.subjects().stream()
                        .sorted(Comparator.comparing(Subject::historySubjectId))
                        .toList()) writeSubject(g, s);
        g.writeEndArray();
        writeCoverage(g, h.coverage());
        writeRetention(g, h.retention());
        g.writeEndObject();
    }

    private static void writeRun(JsonGenerator g, Run r) throws IOException {
        g.writeStartObject();
        g.writeStringProperty("runRef", r.runRef());
        g.writeStringProperty("logicalTestIdentityRef", r.logicalTestIdentityRef());
        field(g, "framework", r.framework());
        field(g, "testClass", r.testClass());
        field(g, "testMethod", r.testMethod());
        field(g, "invocationDiscriminator", r.invocationDiscriminator());
        g.writeNumberProperty("attempt", r.attempt());
        field(g, "datasetKeyDigest", r.datasetKeyDigest());
        field(g, "testSourceRevision", r.testSourceRevision());
        field(g, "systemUnderTestRevision", r.systemUnderTestRevision());
        field(g, "environmentKeyDigest", r.environmentKeyDigest());
        field(g, "sourceReportDigest", r.sourceReportDigest());
        if (r.observedAt() != null) g.writeStringProperty("observedAt", r.observedAt().toString());
        field(g, "chronologyKey", r.chronologyKey());
        if (r.runSequence() != null) g.writeNumberProperty("runSequence", r.runSequence());
        g.writeBooleanProperty("chronologyKnown", r.chronologyKnown());
        g.writeEndObject();
    }

    private static void writeSubject(JsonGenerator g, Subject s) throws IOException {
        g.writeStartObject();
        g.writeStringProperty("historySubjectId", s.historySubjectId());
        g.writeStringProperty("strategy", s.strategy());
        g.writeStringProperty("componentRole", s.componentRole());
        strings(g, "componentPath", s.componentPath());
        g.writeStringProperty("componentRef", s.componentRef());
        field(g, "declarationRef", s.declarationRef());
        field(g, "templateFingerprint", s.templateFingerprint());
        field(g, "contextFingerprint", s.contextFingerprint());
        strings(g, "appearanceFamilies", s.appearanceFamilies());
        g.writeArrayPropertyStart("structuralFamilies");
        for (Family f : s.structuralFamilies()) {
            g.writeStartObject();
            g.writeStringProperty("fingerprint", f.fingerprint());
            field(g, "prefixFingerprint", f.prefixFingerprint());
            g.writeArrayPropertyStart("segments");
            for (FamilySegment x : f.segments()) {
                g.writeStartObject();
                g.writeStringProperty("kind", x.kind());
                g.writeNumberProperty("length", x.length());
                field(g, "literalDigest", x.literalDigest());
                g.writeEndObject();
            }
            g.writeEndArray();
            g.writeEndObject();
        }
        g.writeEndArray();
        g.writeArrayPropertyStart("valueDigests");
        for (ValueSummary v : s.valueDigests()) {
            g.writeStartObject();
            g.writeStringProperty("digest", v.digest());
            g.writeNumberProperty("observationCount", v.observationCount());
            g.writeNumberProperty("runCount", v.runCount());
            g.writeEndObject();
        }
        g.writeEndArray();
        g.writeArrayPropertyStart("domainSummaries");
        for (DomainSummary d : s.domainSummaries()) {
            g.writeStartObject();
            g.writeStringProperty("domain", d.domain().name());
            g.writeStringProperty("comparability", d.comparability().name());
            g.writeNumberProperty("comparableRuns", d.comparableRuns());
            g.writeNumberProperty("distinctValueDigests", d.distinctValueDigests());
            g.writeBooleanProperty("changed", d.changed());
            strings(g, "reasonCodes", d.reasonCodes());
            g.writeEndObject();
        }
        g.writeEndArray();
        g.writeObjectPropertyStart("usageSummary");
        g.writeNumberProperty("count", s.usageSummary().count());
        g.writeArrayPropertyStart("samples");
        for (SimilaritySubject.UsageReference u : s.usageSummary().samples()) {
            g.writeStartObject();
            g.writeStringProperty("usageRef", u.usageRef());
            field(g, "logicalPath", u.logicalPath());
            field(g, "usageClass", u.usageClass());
            field(g, "usageMethod", u.usageMethod());
            if (u.line() != null) g.writeNumberProperty("line", u.line());
            g.writeEndObject();
        }
        g.writeEndArray();
        g.writeEndObject();
        g.writeArrayPropertyStart("samples");
        for (Sample x : s.samples()) {
            g.writeStartObject();
            g.writeStringProperty("sampleRef", x.sampleRef());
            g.writeStringProperty("runRef", x.runRef());
            g.writeStringProperty("domain", x.domain().name());
            field(g, "valueDigest", x.valueDigest());
            g.writeStringProperty("valueState", x.valueState());
            g.writeNumberProperty("occurrenceCount", x.occurrenceCount());
            field(g, "declarationRef", x.declarationRef());
            g.writeStringProperty("correlationConfidence", x.correlationConfidence().name());
            strings(g, "reasonCodes", x.reasonCodes());
            g.writeBooleanProperty("conflictExemplar", x.conflictExemplar());
            g.writeEndObject();
        }
        g.writeEndArray();
        g.writeStringProperty("comparisonMode", s.comparisonMode().name());
        g.writeObjectPropertyStart("correlation");
        g.writeStringProperty("confidence", s.correlation().confidence().name());
        strings(g, "supportingSignals", s.correlation().supportingSignals());
        strings(g, "conflictingSignals", s.correlation().conflictingSignals());
        strings(g, "missingData", s.correlation().missingData());
        g.writeNumberProperty("algorithmVersion", s.correlation().algorithmVersion());
        g.writeEndObject();
        g.writeStringProperty("sourceState", s.sourceState().name());
        g.writeEndObject();
    }

    private static void writeCoverage(JsonGenerator g, Coverage c) throws IOException {
        g.writeObjectPropertyStart("coverage");
        g.writeNumberProperty("reportsImported", c.reportsImported());
        g.writeNumberProperty("reportsSkipped", c.reportsSkipped());
        g.writeNumberProperty("trustedObservations", c.trustedObservations());
        g.writeNumberProperty("observationsAccepted", c.observationsAccepted());
        g.writeNumberProperty("redactedObservations", c.redactedObservations());
        g.writeNumberProperty("ambiguousCorrelations", c.ambiguousCorrelations());
        g.writeNumberProperty("summaryOnlyRuns", c.summaryOnlyRuns());
        g.writeBooleanProperty("incomplete", c.incomplete());
        strings(g, "issues", c.issues());
        g.writeEndObject();
    }

    private static void writeRetention(JsonGenerator g, Retention r) throws IOException {
        g.writeObjectPropertyStart("retention");
        g.writeNumberProperty("runsRetained", r.runsRetained());
        g.writeNumberProperty("subjectsRetained", r.subjectsRetained());
        g.writeNumberProperty("bucketsRetained", r.bucketsRetained());
        g.writeNumberProperty("serializedBytes", r.serializedBytes());
        g.writeBooleanProperty("pruned", r.pruned());
        g.writeBooleanProperty("chronologyIncomplete", r.chronologyIncomplete());
        strings(g, "issues", r.issues());
        g.writeEndObject();
    }

    private static void strings(JsonGenerator g, String name, List<String> values)
            throws IOException {
        g.writeArrayPropertyStart(name);
        for (String v : values) g.writeString(v);
        g.writeEndArray();
    }

    private static void field(JsonGenerator g, String name, String value) throws IOException {
        if (value != null) g.writeStringProperty(name, value);
    }

    private static History parse(JsonParser p) throws IOException {
        expect(p.nextToken(), JsonToken.START_OBJECT, "root");
        Integer schema = null, canonical = null, detector = null, family = null, correlation = null;
        Generator generator = null;
        Project project = null;
        List<Run> runs = null;
        List<Subject> subjects = null;
        Coverage coverage = null;
        Retention retention = null;
        while (p.nextToken() != JsonToken.END_OBJECT) {
            String n = p.currentName();
            JsonToken v = p.nextToken();
            switch (n) {
                case "schemaVersion" -> schema = integer(p, v, n);
                case "canonicalizationVersion" -> canonical = integer(p, v, n);
                case "detectorCatalogVersion" -> detector = integer(p, v, n);
                case "familyFingerprintVersion" -> family = integer(p, v, n);
                case "correlationAlgorithmVersion" -> correlation = integer(p, v, n);
                case "generator" -> generator = parseGenerator(p, v);
                case "project" -> project = parseProject(p, v);
                case "runs" -> runs = parseRuns(p, v);
                case "subjects" -> subjects = parseSubjects(p, v);
                case "coverage" -> coverage = parseCoverage(p, v);
                case "retention" -> retention = parseRetention(p, v);
                default -> extension(p, n, v);
            }
        }
        if (schema == null || schema != SCHEMA_VERSION)
            throw error("Unsupported history schemaVersion");
        if (canonical == null || canonical != CanonicalDigests.CANONICALIZATION_VERSION)
            throw error("Unsupported canonicalizationVersion");
        if (detector == null || detector != AppearanceClassifier.DETECTOR_CATALOG_VERSION)
            throw error("Unsupported detectorCatalogVersion");
        if (family == null || family != FAMILY_VERSION)
            throw error("Unsupported familyFingerprintVersion");
        if (correlation == null || correlation != CORRELATION_VERSION)
            throw error("Unsupported correlationAlgorithmVersion");
        if (generator == null
                || project == null
                || runs == null
                || subjects == null
                || coverage == null
                || retention == null) throw error("Missing required history field");
        unique(runs.stream().map(Run::runRef).toList(), "runRef");
        unique(subjects.stream().map(Subject::historySubjectId).toList(), "historySubjectId");
        return new History(
                schema,
                canonical,
                detector,
                family,
                correlation,
                generator,
                project,
                runs,
                subjects,
                coverage,
                retention);
    }

    private static Generator parseGenerator(JsonParser p, JsonToken t) throws IOException {
        expect(t, JsonToken.START_OBJECT, "generator");
        String name = null, version = null;
        while (p.nextToken() != JsonToken.END_OBJECT) {
            String n = p.currentName();
            JsonToken v = p.nextToken();
            if (n.equals("name")) name = string(p, v, n);
            else if (n.equals("version")) version = string(p, v, n);
            else extension(p, n, v);
        }
        if (name == null || version == null) throw error("generator fields required");
        return new Generator(name, version);
    }

    private static Project parseProject(JsonParser p, JsonToken t) throws IOException {
        expect(t, JsonToken.START_OBJECT, "project");
        String fingerprint = null;
        while (p.nextToken() != JsonToken.END_OBJECT) {
            String n = p.currentName();
            JsonToken v = p.nextToken();
            if (n.equals("projectFingerprint")) fingerprint = string(p, v, n);
            else extension(p, n, v);
        }
        namedDigest(fingerprint, "selector-project-v1", "projectFingerprint");
        return new Project(fingerprint);
    }

    private static List<Run> parseRuns(JsonParser p, JsonToken t) throws IOException {
        expect(t, JsonToken.START_ARRAY, "runs");
        List<Run> out = new ArrayList<>();
        while (p.nextToken() != JsonToken.END_ARRAY) {
            if (out.size() >= MAX_RUNS) throw error("Too many runs");
            out.add(parseRun(p));
        }
        return List.copyOf(out);
    }

    private static Run parseRun(JsonParser p) throws IOException {
        expect(p.currentToken(), JsonToken.START_OBJECT, "run");
        Map<String, String> s = new HashMap<>();
        Integer attempt = null;
        Long sequence = null;
        Boolean known = null;
        while (p.nextToken() != JsonToken.END_OBJECT) {
            String n = p.currentName();
            JsonToken v = p.nextToken();
            switch (n) {
                case "attempt" -> attempt = integer(p, v, n);
                case "runSequence" -> sequence = longValue(p, v, n);
                case "chronologyKnown" -> known = bool(p, v, n);
                default -> {
                    if (Set.of(
                                    "runRef",
                                    "logicalTestIdentityRef",
                                    "framework",
                                    "testClass",
                                    "testMethod",
                                    "invocationDiscriminator",
                                    "datasetKeyDigest",
                                    "testSourceRevision",
                                    "systemUnderTestRevision",
                                    "environmentKeyDigest",
                                    "sourceReportDigest",
                                    "observedAt",
                                    "chronologyKey")
                            .contains(n)) s.put(n, string(p, v, n));
                    else extension(p, n, v);
                }
            }
        }
        if (s.get("runRef") == null
                || s.get("logicalTestIdentityRef") == null
                || attempt == null
                || attempt < 0
                || known == null) throw error("run required fields missing or invalid");
        namedDigest(s.get("runRef"), "selector-run-v1", "runRef");
        namedDigest(
                s.get("logicalTestIdentityRef"),
                "selector-logical-test-v1",
                "logicalTestIdentityRef");
        namedDigest(s.get("datasetKeyDigest"), "selector-dataset-key-v1", "datasetKeyDigest");
        namedDigest(
                s.get("environmentKeyDigest"),
                "selector-environment-key-v1",
                "environmentKeyDigest");
        namedDigest(s.get("sourceReportDigest"), "selector-report-import-v1", "sourceReportDigest");
        return new Run(
                s.get("runRef"),
                s.get("logicalTestIdentityRef"),
                s.get("framework"),
                s.get("testClass"),
                s.get("testMethod"),
                s.get("invocationDiscriminator"),
                attempt,
                s.get("datasetKeyDigest"),
                s.get("testSourceRevision"),
                s.get("systemUnderTestRevision"),
                s.get("environmentKeyDigest"),
                s.get("sourceReportDigest"),
                s.get("observedAt") == null ? null : Instant.parse(s.get("observedAt")),
                s.get("chronologyKey"),
                sequence,
                known);
    }

    private static List<Subject> parseSubjects(JsonParser p, JsonToken t) throws IOException {
        expect(t, JsonToken.START_ARRAY, "subjects");
        List<Subject> out = new ArrayList<>();
        int buckets = 0;
        while (p.nextToken() != JsonToken.END_ARRAY) {
            if (out.size() >= MAX_SUBJECTS) throw error("Too many subjects");
            Subject s = parseSubject(p);
            buckets += s.samples().size();
            if (buckets > MAX_BUCKETS) throw error("Too many history buckets");
            out.add(s);
        }
        return List.copyOf(out);
    }

    private static Subject parseSubject(JsonParser p) throws IOException {
        expect(p.currentToken(), JsonToken.START_OBJECT, "subject");
        Map<String, String> s = new HashMap<>();
        List<String> path = null, appearance = null;
        List<Family> families = null;
        List<ValueSummary> values = null;
        List<DomainSummary> domains = null;
        UsageSummary usage = null;
        List<Sample> samples = null;
        Comparability.ComparisonMode mode = null;
        SimilaritySubject.Correlation correlation = null;
        SimilaritySubject.SourceState state = null;
        while (p.nextToken() != JsonToken.END_OBJECT) {
            String n = p.currentName();
            JsonToken v = p.nextToken();
            switch (n) {
                case "componentPath" -> path = strings(p, v, n);
                case "appearanceFamilies" -> appearance = strings(p, v, n);
                case "structuralFamilies" -> families = parseFamilies(p, v);
                case "valueDigests" -> values = parseValues(p, v);
                case "domainSummaries" -> domains = parseDomains(p, v);
                case "usageSummary" -> usage = parseUsage(p, v);
                case "samples" -> samples = parseSamples(p, v);
                case "comparisonMode" ->
                        mode = enumValue(Comparability.ComparisonMode.class, string(p, v, n), n);
                case "correlation" -> correlation = parseCorrelation(p, v);
                case "sourceState" ->
                        state = enumValue(SimilaritySubject.SourceState.class, string(p, v, n), n);
                default -> {
                    if (Set.of(
                                    "historySubjectId",
                                    "strategy",
                                    "componentRole",
                                    "componentRef",
                                    "declarationRef",
                                    "templateFingerprint",
                                    "contextFingerprint")
                            .contains(n)) s.put(n, string(p, v, n));
                    else extension(p, n, v);
                }
            }
        }
        if (s.get("historySubjectId") == null
                || s.get("strategy") == null
                || s.get("strategy").isBlank()
                || s.get("componentRole") == null
                || s.get("componentRef") == null
                || path == null
                || appearance == null
                || families == null
                || values == null
                || domains == null
                || usage == null
                || samples == null
                || mode == null
                || correlation == null
                || state == null) throw error("subject required fields missing");
        namedDigest(s.get("historySubjectId"), "selector-history-subject-v1", "historySubjectId");
        namedDigest(s.get("componentRef"), "selector-component-v1", "componentRef");
        namedDigest(s.get("templateFingerprint"), "selector-template-v1", "templateFingerprint");
        if (s.get("contextFingerprint") != null
                && !s.get("contextFingerprint").matches("context-v1:sha256:[0-9a-f]{64}"))
            throw error("Malformed contextFingerprint");
        for (String name : appearance)
            enumValue(AppearanceSignal.Family.class, name, "appearanceFamily");
        return new Subject(
                s.get("historySubjectId"),
                s.get("strategy"),
                s.get("componentRole"),
                path,
                s.get("componentRef"),
                s.get("declarationRef"),
                s.get("templateFingerprint"),
                s.get("contextFingerprint"),
                appearance,
                families,
                values,
                domains,
                usage,
                samples,
                mode,
                correlation,
                state);
    }

    private static List<Family> parseFamilies(JsonParser p, JsonToken t) throws IOException {
        expect(t, JsonToken.START_ARRAY, "families");
        List<Family> out = new ArrayList<>();
        while (p.nextToken() != JsonToken.END_ARRAY) {
            if (out.size() >= 4) throw error("Too many structural families");
            expect(p.currentToken(), JsonToken.START_OBJECT, "family");
            String fp = null, prefix = null;
            List<FamilySegment> segments = null;
            while (p.nextToken() != JsonToken.END_OBJECT) {
                String n = p.currentName();
                JsonToken v = p.nextToken();
                if (n.equals("fingerprint")) fp = string(p, v, n);
                else if (n.equals("prefixFingerprint")) prefix = string(p, v, n);
                else if (n.equals("segments")) segments = parseSegments(p, v);
                else extension(p, n, v);
            }
            if (fp == null || segments == null) throw error("family required fields missing");
            namedDigest(fp, "selector-family-v1", "family fingerprint");
            namedDigest(prefix, "selector-prefix-v1", "prefix fingerprint");
            out.add(new Family(fp, prefix, segments));
        }
        return List.copyOf(out);
    }

    private static List<FamilySegment> parseSegments(JsonParser p, JsonToken t) throws IOException {
        expect(t, JsonToken.START_ARRAY, "segments");
        List<FamilySegment> out = new ArrayList<>();
        while (p.nextToken() != JsonToken.END_ARRAY) {
            if (out.size() >= MAX_SEGMENTS) throw error("Too many family segments");
            expect(p.currentToken(), JsonToken.START_OBJECT, "segment");
            String kind = null, digest = null;
            Integer length = null;
            while (p.nextToken() != JsonToken.END_OBJECT) {
                String n = p.currentName();
                JsonToken v = p.nextToken();
                if (n.equals("kind")) kind = string(p, v, n);
                else if (n.equals("length")) length = integer(p, v, n);
                else if (n.equals("literalDigest")) digest = string(p, v, n);
                else extension(p, n, v);
            }
            if (kind == null || length == null || length < 1)
                throw error("segment required fields missing or invalid");
            StructuralFamily.Kind parsed =
                    enumValue(StructuralFamily.Kind.class, kind, "family segment kind");
            if (parsed == StructuralFamily.Kind.LITERAL_DIGEST) {
                if (digest == null || !digest.matches("sha256:[0-9a-f]{64}"))
                    throw error("Malformed literalDigest");
            } else if (digest != null)
                throw error("Non-literal family segment cannot contain literalDigest");
            out.add(new FamilySegment(kind, length, digest));
        }
        return out;
    }

    private static List<ValueSummary> parseValues(JsonParser p, JsonToken t) throws IOException {
        expect(t, JsonToken.START_ARRAY, "values");
        List<ValueSummary> out = new ArrayList<>();
        while (p.nextToken() != JsonToken.END_ARRAY) {
            if (out.size() >= 16) throw error("Too many distinct value digests");
            expect(p.currentToken(), JsonToken.START_OBJECT, "value");
            String digest = null;
            Integer count = null, runs = null;
            while (p.nextToken() != JsonToken.END_OBJECT) {
                String n = p.currentName();
                JsonToken v = p.nextToken();
                if (n.equals("digest")) digest = string(p, v, n);
                else if (n.equals("observationCount")) count = integer(p, v, n);
                else if (n.equals("runCount")) runs = integer(p, v, n);
                else extension(p, n, v);
            }
            rawDigest(digest, "value digest");
            if (count == null || count < 1 || runs == null || runs < 1)
                throw error("Invalid value digest counts");
            out.add(new ValueSummary(digest, count, runs));
        }
        return out;
    }

    private static List<DomainSummary> parseDomains(JsonParser p, JsonToken t) throws IOException {
        expect(t, JsonToken.START_ARRAY, "domains");
        List<DomainSummary> out = new ArrayList<>();
        while (p.nextToken() != JsonToken.END_ARRAY) {
            expect(p.currentToken(), JsonToken.START_OBJECT, "domain");
            ObservationEvidence.Domain domain = null;
            Comparability.State state = null;
            Integer runs = null, distinct = null;
            Boolean changed = null;
            List<String> reasons = null;
            while (p.nextToken() != JsonToken.END_OBJECT) {
                String n = p.currentName();
                JsonToken v = p.nextToken();
                switch (n) {
                    case "domain" ->
                            domain =
                                    enumValue(ObservationEvidence.Domain.class, string(p, v, n), n);
                    case "comparability" ->
                            state = enumValue(Comparability.State.class, string(p, v, n), n);
                    case "comparableRuns" -> runs = integer(p, v, n);
                    case "distinctValueDigests" -> distinct = integer(p, v, n);
                    case "changed" -> changed = bool(p, v, n);
                    case "reasonCodes" -> reasons = strings(p, v, n);
                    default -> extension(p, n, v);
                }
            }
            out.add(
                    new DomainSummary(
                            required(domain, "domain"),
                            required(state, "state"),
                            required(runs, "runs"),
                            required(distinct, "distinct"),
                            required(changed, "changed"),
                            required(reasons, "reasons")));
        }
        return out;
    }

    private static UsageSummary parseUsage(JsonParser p, JsonToken t) throws IOException {
        expect(t, JsonToken.START_OBJECT, "usage");
        Integer count = null;
        List<SimilaritySubject.UsageReference> samples = null;
        while (p.nextToken() != JsonToken.END_OBJECT) {
            String n = p.currentName();
            JsonToken v = p.nextToken();
            if (n.equals("count")) count = integer(p, v, n);
            else if (n.equals("samples")) {
                expect(v, JsonToken.START_ARRAY, "usage samples");
                List<SimilaritySubject.UsageReference> x = new ArrayList<>();
                while (p.nextToken() != JsonToken.END_ARRAY) {
                    expect(p.currentToken(), JsonToken.START_OBJECT, "usage sample");
                    Map<String, String> s = new HashMap<>();
                    Integer line = null;
                    while (p.nextToken() != JsonToken.END_OBJECT) {
                        String k = p.currentName();
                        JsonToken z = p.nextToken();
                        if (k.equals("line")) line = integer(p, z, k);
                        else if (Set.of("usageRef", "logicalPath", "usageClass", "usageMethod")
                                .contains(k)) s.put(k, string(p, z, k));
                        else extension(p, k, z);
                    }
                    x.add(
                            new SimilaritySubject.UsageReference(
                                    required(s.get("usageRef"), "usageRef"),
                                    s.get("logicalPath"),
                                    s.get("usageClass"),
                                    s.get("usageMethod"),
                                    line));
                }
                samples = x;
            } else extension(p, n, v);
        }
        return new UsageSummary(required(count, "usage count"), required(samples, "usage samples"));
    }

    private static List<Sample> parseSamples(JsonParser p, JsonToken t) throws IOException {
        expect(t, JsonToken.START_ARRAY, "samples");
        List<Sample> out = new ArrayList<>();
        while (p.nextToken() != JsonToken.END_ARRAY) {
            expect(p.currentToken(), JsonToken.START_OBJECT, "sample");
            Map<String, String> s = new HashMap<>();
            ObservationEvidence.Domain domain = null;
            SimilaritySubject.Confidence confidence = null;
            Integer occurrences = null;
            Boolean conflict = null;
            List<String> reasons = null;
            while (p.nextToken() != JsonToken.END_OBJECT) {
                String n = p.currentName();
                JsonToken v = p.nextToken();
                switch (n) {
                    case "domain" ->
                            domain =
                                    enumValue(ObservationEvidence.Domain.class, string(p, v, n), n);
                    case "correlationConfidence" ->
                            confidence =
                                    enumValue(
                                            SimilaritySubject.Confidence.class, string(p, v, n), n);
                    case "occurrenceCount" -> occurrences = integer(p, v, n);
                    case "conflictExemplar" -> conflict = bool(p, v, n);
                    case "reasonCodes" -> reasons = strings(p, v, n);
                    default -> {
                        if (Set.of(
                                        "sampleRef",
                                        "runRef",
                                        "valueDigest",
                                        "valueState",
                                        "declarationRef")
                                .contains(n)) s.put(n, string(p, v, n));
                        else extension(p, n, v);
                    }
                }
            }
            out.add(
                    new Sample(
                            required(s.get("sampleRef"), "sampleRef"),
                            required(s.get("runRef"), "runRef"),
                            required(domain, "domain"),
                            s.get("valueDigest"),
                            required(s.get("valueState"), "valueState"),
                            required(occurrences, "occurrences"),
                            s.get("declarationRef"),
                            required(confidence, "confidence"),
                            required(reasons, "reasons"),
                            required(conflict, "conflict")));
        }
        return out;
    }

    private static SimilaritySubject.Correlation parseCorrelation(JsonParser p, JsonToken t)
            throws IOException {
        expect(t, JsonToken.START_OBJECT, "correlation");
        SimilaritySubject.Confidence confidence = null;
        List<String> support = null, conflict = null, missing = null;
        Integer version = null;
        while (p.nextToken() != JsonToken.END_OBJECT) {
            String n = p.currentName();
            JsonToken v = p.nextToken();
            switch (n) {
                case "confidence" ->
                        confidence =
                                enumValue(SimilaritySubject.Confidence.class, string(p, v, n), n);
                case "supportingSignals" -> support = strings(p, v, n);
                case "conflictingSignals" -> conflict = strings(p, v, n);
                case "missingData" -> missing = strings(p, v, n);
                case "algorithmVersion" -> version = integer(p, v, n);
                default -> extension(p, n, v);
            }
        }
        return new SimilaritySubject.Correlation(
                required(confidence, "confidence"),
                required(support, "support"),
                required(conflict, "conflict"),
                required(missing, "missing"),
                required(version, "version"));
    }

    private static Coverage parseCoverage(JsonParser p, JsonToken t) throws IOException {
        expect(t, JsonToken.START_OBJECT, "coverage");
        Map<String, Integer> n = new HashMap<>();
        Boolean incomplete = null;
        List<String> issues = null;
        while (p.nextToken() != JsonToken.END_OBJECT) {
            String k = p.currentName();
            JsonToken v = p.nextToken();
            if (k.equals("incomplete")) incomplete = bool(p, v, k);
            else if (k.equals("issues")) issues = strings(p, v, k);
            else if (Set.of(
                            "reportsImported",
                            "reportsSkipped",
                            "trustedObservations",
                            "observationsAccepted",
                            "redactedObservations",
                            "ambiguousCorrelations",
                            "summaryOnlyRuns")
                    .contains(k)) n.put(k, integer(p, v, k));
            else extension(p, k, v);
        }
        return new Coverage(
                num(n, "reportsImported"),
                num(n, "reportsSkipped"),
                num(n, "trustedObservations"),
                num(n, "observationsAccepted"),
                num(n, "redactedObservations"),
                num(n, "ambiguousCorrelations"),
                num(n, "summaryOnlyRuns"),
                required(incomplete, "incomplete"),
                required(issues, "issues"));
    }

    private static Retention parseRetention(JsonParser p, JsonToken t) throws IOException {
        expect(t, JsonToken.START_OBJECT, "retention");
        Map<String, Integer> n = new HashMap<>();
        Long bytes = null;
        Boolean pruned = null, chronology = null;
        List<String> issues = null;
        while (p.nextToken() != JsonToken.END_OBJECT) {
            String k = p.currentName();
            JsonToken v = p.nextToken();
            if (k.equals("serializedBytes")) bytes = longValue(p, v, k);
            else if (k.equals("pruned")) pruned = bool(p, v, k);
            else if (k.equals("chronologyIncomplete")) chronology = bool(p, v, k);
            else if (k.equals("issues")) issues = strings(p, v, k);
            else if (Set.of("runsRetained", "subjectsRetained", "bucketsRetained").contains(k))
                n.put(k, integer(p, v, k));
            else extension(p, k, v);
        }
        return new Retention(
                num(n, "runsRetained"),
                num(n, "subjectsRetained"),
                num(n, "bucketsRetained"),
                required(bytes, "bytes"),
                required(pruned, "pruned"),
                required(chronology, "chronology"),
                required(issues, "issues"));
    }

    private static List<String> strings(JsonParser p, JsonToken t, String name) throws IOException {
        expect(t, JsonToken.START_ARRAY, name);
        List<String> out = new ArrayList<>();
        while (p.nextToken() != JsonToken.END_ARRAY) {
            if (out.size() >= 256) throw error(name + " has too many entries");
            out.add(string(p, p.currentToken(), name));
        }
        return List.copyOf(out);
    }

    private static void unique(List<String> values, String name) {
        Set<String> seen = new HashSet<>();
        for (String value : values)
            if (!seen.add(value)) throw error("Duplicate " + name + ": " + value);
    }

    private static void namedDigest(String value, String prefix, String name) {
        if (value != null
                && !value.matches(java.util.regex.Pattern.quote(prefix) + ":sha256:[0-9a-f]{64}"))
            throw error("Malformed " + name);
    }

    private static void rawDigest(String value, String name) {
        if (value == null || !value.matches("[0-9a-f]{64}")) throw error("Malformed " + name);
    }

    private static int num(Map<String, Integer> m, String k) {
        return required(m.get(k), k);
    }

    private static <T> T required(T v, String n) {
        if (v == null) throw error(n + " is required");
        return v;
    }

    private static int integer(JsonParser p, JsonToken t, String n) throws IOException {
        expect(t, JsonToken.VALUE_NUMBER_INT, n);
        return p.getIntValue();
    }

    private static long longValue(JsonParser p, JsonToken t, String n) throws IOException {
        expect(t, JsonToken.VALUE_NUMBER_INT, n);
        return p.getLongValue();
    }

    private static boolean bool(JsonParser p, JsonToken t, String n) throws IOException {
        if (t != JsonToken.VALUE_TRUE && t != JsonToken.VALUE_FALSE)
            throw error(n + " must be boolean");
        return t == JsonToken.VALUE_TRUE;
    }

    private static String string(JsonParser p, JsonToken t, String n) throws IOException {
        expect(t, JsonToken.VALUE_STRING, n);
        return p.getString();
    }

    private static <E extends Enum<E>> E enumValue(Class<E> type, String v, String n) {
        try {
            return Enum.valueOf(type, v);
        } catch (IllegalArgumentException e) {
            throw error("Unsupported " + n + ": " + v);
        }
    }

    private static void extension(JsonParser p, String n, JsonToken t) throws IOException {
        if (!n.startsWith("x-")) throw error("Unknown field: " + n);
        if (t == JsonToken.START_ARRAY || t == JsonToken.START_OBJECT) p.skipChildren();
    }

    private static void expect(JsonToken a, JsonToken e, String n) {
        if (a != e) throw error("Expected " + n + " as " + e + " but found " + a);
    }

    private static HistoryFormatException error(String m) {
        return new HistoryFormatException(m);
    }

    static class HistoryFormatException extends IllegalArgumentException {
        HistoryFormatException(String m) {
            super(m);
        }

        HistoryFormatException(String m, Throwable c) {
            super(m, c);
        }
    }

    static final class HistorySizeException extends HistoryFormatException {
        HistorySizeException(String m) {
            super(m);
        }
    }

    private static final class BoundedOutput extends OutputStream {
        private final long limit;
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();
        private long count;

        BoundedOutput(long limit) {
            this.limit = limit;
        }

        public void write(int b) {
            ensure(1);
            out.write(b);
            count++;
        }

        public void write(byte[] b, int o, int l) {
            ensure(l);
            out.write(b, o, l);
            count += l;
        }

        private void ensure(int n) {
            if (count + n > limit)
                throw new HistorySizeException("Serialized history exceeds " + limit + " bytes");
        }

        byte[] bytes() {
            return out.toByteArray();
        }
    }
}
