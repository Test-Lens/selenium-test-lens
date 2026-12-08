package io.github.testlens.selenium.health;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.openqa.selenium.ElementClickInterceptedException;
import org.openqa.selenium.NoSuchElementException;
import org.openqa.selenium.NoSuchSessionException;
import org.openqa.selenium.StaleElementReferenceException;
import org.openqa.selenium.TimeoutException;
import org.openqa.selenium.WebDriverException;
import org.openqa.selenium.remote.UnreachableBrowserException;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PageHealthClassifierTest {
    private static final PageHealthOptions DEFAULTS = PageHealthOptions.defaults();

    @ParameterizedTest
    @CsvSource({
            "net::ERR_NAME_NOT_RESOLVED, DNS_ERROR",
            "DNS_PROBE_FINISHED_NXDOMAIN, DNS_ERROR",
            "ERR_CONNECTION_REFUSED, CONNECTION_ERROR",
            "ERR_CONNECTION_RESET, CONNECTION_ERROR",
            "ERR_CONNECTION_CLOSED, CONNECTION_ERROR",
            "ERR_CONNECTION_ABORTED, CONNECTION_ERROR",
            "ERR_ADDRESS_UNREACHABLE, CONNECTION_ERROR",
            "ERR_EMPTY_RESPONSE, CONNECTION_ERROR",
            "ERR_CONNECTION_TIMED_OUT, CONNECTION_TIMEOUT",
            "ERR_NETWORK_CHANGED, NETWORK_ERROR",
            "ERR_INTERNET_DISCONNECTED, NETWORK_ERROR",
            "ERR_PROXY_CONNECTION_FAILED, PROXY_ERROR",
            "ERR_TUNNEL_CONNECTION_FAILED, PROXY_ERROR",
            "NET::ERR_CERT_AUTHORITY_INVALID, CERTIFICATE_ERROR",
            "ERR_CERT_COMMON_NAME_INVALID, CERTIFICATE_ERROR",
            "ERR_SSL_PROTOCOL_ERROR, TLS_ERROR",
            "ERR_SSL_VERSION_OR_CIPHER_MISMATCH, TLS_ERROR",
            "ERR_TOO_MANY_REDIRECTS, BROWSER_ERROR"
    })
    void chromiumErrorPagesAreClassifiedByStableCodes(String shownCode, PageHealthCategory expected) {
        PageHealthDiagnosis diagnosis = classify(chromeError(shownCode));

        assertEquals(PageHealthState.UNHEALTHY, diagnosis.state());
        assertEquals(expected, diagnosis.category());
        assertEquals(PageHealthConfidence.CONFIRMED, diagnosis.confidence());
        assertEquals(PageHealthSource.BROWSER_ERROR_CODE, diagnosis.source());
        assertFalse(diagnosis.browserErrorCode().contains("NET::"));
        assertTrue(diagnosis.httpStatus().isEmpty(), "a network error has no HTTP status");
    }

    @Test
    void chromiumHttpErrorPageCarriesTheBrowserReportedStatus() {
        PageHealthDiagnosis diagnosis = classify(chromeError("HTTP ERROR 500"));

        assertEquals(PageHealthCategory.HTTP_SERVER_ERROR, diagnosis.category());
        assertEquals(500, diagnosis.httpStatus().getAsInt());
    }

    @Test
    void unknownBrowserErrorPagesAreHighConfidenceButNotConfirmed() {
        PageHealthDiagnosis unknownCode = classify(chromeError("ERR_SOMETHING_NEW"));
        PageHealthDiagnosis noCode = classify(chromeError(""));

        assertEquals(PageHealthCategory.BROWSER_ERROR, unknownCode.category());
        assertEquals(PageHealthConfidence.HIGH, unknownCode.confidence());
        assertEquals(PageHealthCategory.UNKNOWN_PAGE_ERROR, noCode.category());
        assertEquals(PageHealthSource.BROWSER_INTERNAL_URL, noCode.source());
    }

    @ParameterizedTest
    @CsvSource({
            "about:neterror?e=dnsNotFound&u=https%3A//shop.invalid/, DNS_ERROR",
            "about:neterror?e=connectionFailure&u=http%3A//127.0.0.1%3A9/, CONNECTION_ERROR",
            "about:neterror?e=netReset&u=x, CONNECTION_ERROR",
            "about:neterror?e=netTimeout&u=x, CONNECTION_TIMEOUT",
            "about:neterror?e=netOffline&u=x, NETWORK_ERROR",
            "about:neterror?e=proxyConnectFailure&u=x, PROXY_ERROR",
            "about:certerror?e=nssBadCert&u=x, CERTIFICATE_ERROR",
            "about:neterror?e=nssFailure2&u=x, TLS_ERROR",
            "about:tabcrashed, BROWSER_CRASH"
    })
    void firefoxErrorPagesAreClassifiedByTheirErrorAddress(String documentUri, PageHealthCategory expected) {
        PageHealthSnapshot snapshot = PageHealthProbe.snapshot(java.util.Map.of(
                "href", documentUri, "uri", documentUri, "title", "Problem loading page",
                "internal", true, "status", -1, "text", "Hmm. We're having trouble finding that site."));

        assertEquals(expected, classify(snapshot).category());
    }

    @ParameterizedTest
    @CsvSource({
            "500, HTTP_SERVER_ERROR", "501, HTTP_SERVER_ERROR", "502, GATEWAY_ERROR", "503, SERVICE_UNAVAILABLE",
            "504, GATEWAY_ERROR", "429, RATE_LIMITED", "408, HTTP_CLIENT_ERROR", "403, HTTP_CLIENT_ERROR",
            "404, HTTP_CLIENT_ERROR", "401, HTTP_CLIENT_ERROR"
    })
    void mainDocumentStatusIsConfirmedEvidence(int status, PageHealthCategory expected) {
        PageHealthDiagnosis diagnosis = classify(page(status, "Shop", "Welcome"));

        assertEquals(expected, diagnosis.category());
        assertEquals(PageHealthConfidence.CONFIRMED, diagnosis.confidence());
        assertEquals(PageHealthSource.MAIN_DOCUMENT_HTTP_STATUS, diagnosis.source());
        assertEquals(status, diagnosis.httpStatus().getAsInt());
    }

    @Test
    void defaultPoliciesFailFastOnlyForServerAndNetworkFailures() {
        assertEquals(PageHealthPolicy.FAIL_FAST, DEFAULTS.policyFor(PageHealthCategory.GATEWAY_ERROR, 502));
        assertEquals(PageHealthPolicy.FAIL_FAST, DEFAULTS.policyFor(PageHealthCategory.DNS_ERROR, -1));
        assertEquals(PageHealthPolicy.REPORT_ONLY, DEFAULTS.policyFor(PageHealthCategory.HTTP_CLIENT_ERROR, 404));
        assertEquals(PageHealthPolicy.REPORT_ONLY, DEFAULTS.policyFor(PageHealthCategory.RATE_LIMITED, 429));
        assertEquals(PageHealthPolicy.REPORT_ONLY, DEFAULTS.policyFor(PageHealthCategory.APPLICATION_ERROR, -1));
        PageHealthOptions custom = PageHealthOptions.builder()
                .httpStatusPolicy(404, PageHealthPolicy.FAIL_FAST)
                .policy(PageHealthCategory.HTTP_CLIENT_ERROR, PageHealthPolicy.IGNORE)
                .build();
        assertEquals(PageHealthPolicy.FAIL_FAST, custom.policyFor(PageHealthCategory.HTTP_CLIENT_ERROR, 404));
        assertEquals(PageHealthPolicy.IGNORE, custom.policyFor(PageHealthCategory.HTTP_CLIENT_ERROR, 403));
    }

    @Test
    void healthyPagesThatDescribeErrorsAreNotUnhealthy() {
        String documentation = "This site can't be reached\nERR_CONNECTION_REFUSED\nYour connection is not private\n"
                + "502 Bad Gateway 503 Service Unavailable Something went wrong No healthy upstream";
        assertTrue(classify(page(200, "HTTP error reference", documentation)).isHealthy());
        assertTrue(classify(page(200, "502 Bad Gateway", "502 Bad Gateway")).isHealthy(),
                "a successful main-document status outranks text that looks like an error page");
        assertTrue(classify(page(-1, "Error handling guide", documentation)).isHealthy());
        assertTrue(classify(page(-1, "500 Internal Server Error", "500 Internal Server Error\n" + "x".repeat(1500)))
                .isHealthy(), "a long document with an error-like title is content, not an error page");
        assertTrue(classify(page(200, "Whitelabel Error Page", "Whitelabel Error Page")).isHealthy(),
                "generic application signatures are disabled by default");
    }

    @Test
    void textOnlyInfrastructureSignaturesAreSuspectedWithoutInventingAStatus() {
        PageHealthDiagnosis title = classify(page(-1, "502 Bad Gateway", "502 Bad Gateway\nnginx"));
        PageHealthDiagnosis envoy = classify(page(-1, "", "no healthy upstream"));

        assertEquals(PageHealthCategory.GATEWAY_ERROR, title.category());
        assertEquals(PageHealthConfidence.SUSPECTED, title.confidence());
        assertTrue(title.httpStatus().isEmpty(), "text never becomes an HTTP status");
        assertEquals(PageHealthConfidence.SUSPECTED, envoy.confidence());
    }

    @Test
    void applicationSignaturesAreOptInAndSuspected() {
        PageHealthOptions options = PageHealthOptions.builder().applicationErrorSignatures(true).build();
        PageHealthDiagnosis diagnosis = PageHealthClassifier.classify(
                page(200, "Error", "Whitelabel Error Page\nThis application has no explicit mapping for /error"), options);

        assertEquals(PageHealthCategory.APPLICATION_ERROR, diagnosis.category());
        assertEquals(PageHealthConfidence.SUSPECTED, diagnosis.confidence());
        assertTrue(PageHealthClassifier.classify(page(200, "Orders", "Order 17 failed validation: unexpected error in "
                + "field 'zip'. " + "Orders list ".repeat(40)), options).isHealthy());
    }

    @Test
    void customSignaturesRequireEveryConfiguredCondition() {
        PageHealthSignature signature = PageHealthSignature.builder("maintenance")
                .category(PageHealthCategory.SERVICE_UNAVAILABLE)
                .visibleSelector("#maintenance")
                .titleContains("MAINTENANCE")
                .build();
        PageHealthOptions options = PageHealthOptions.builder().signature(signature).build();
        PageHealthSnapshot matching = PageHealthSnapshot.builder().httpStatus(200).title("Planned maintenance")
                .matchedSignature("maintenance").build();
        PageHealthSnapshot hiddenBanner = PageHealthSnapshot.builder().httpStatus(200).title("Planned maintenance").build();

        PageHealthDiagnosis diagnosis = PageHealthClassifier.classify(matching, options);
        assertEquals(PageHealthCategory.SERVICE_UNAVAILABLE, diagnosis.category());
        assertEquals(PageHealthSource.DOM_SIGNATURE, diagnosis.source());
        assertEquals("maintenance", diagnosis.signature());
        assertEquals(200, diagnosis.httpStatus().getAsInt());
        assertTrue(PageHealthClassifier.classify(hiddenBanner, options).isHealthy());
        assertTrue(PageHealthClassifier.classify(matching, options.toBuilder().disableDetector("maintenance").build())
                .isHealthy());
    }

    @Test
    void customDetectorsAreIsolatedFromFailuresAndCanBeDisabled() {
        PageHealthDetector failing = new PageHealthDetector() {
            @Override public Optional<PageHealthDiagnosis> detect(PageHealthSnapshot snapshot) {
                throw new IllegalStateException("detector bug");
            }
            @Override public String name() { return "failing"; }
        };
        PageHealthDetector quota = new PageHealthDetector() {
            @Override public Optional<PageHealthDiagnosis> detect(PageHealthSnapshot snapshot) {
                return snapshot.title().contains("Quota")
                        ? Optional.of(PageHealthDiagnosis.unhealthy(PageHealthCategory.CUSTOM_ERROR,
                        PageHealthConfidence.HIGH, PageHealthSource.CUSTOM_DETECTOR).signature("quota").build())
                        : Optional.empty();
            }
            @Override public String name() { return "quota"; }
        };
        PageHealthOptions options = PageHealthOptions.builder().detector(failing).detector(quota).build();

        PageHealthDiagnosis diagnosis = PageHealthClassifier.classify(page(200, "Quota exceeded", ""), options);
        assertEquals(PageHealthCategory.CUSTOM_ERROR, diagnosis.category());
        assertEquals("quota", diagnosis.detector());
        assertTrue(PageHealthClassifier.classify(page(200, "Quota exceeded", ""),
                options.toBuilder().disableDetector("quota").build()).isHealthy());
    }

    @Test
    void conflictingEvidenceYieldsOneDiagnosisWithSupportingSignals() {
        PageHealthSignature signature = PageHealthSignature.builder("maintenance").titleContains("maintenance").build();
        PageHealthOptions options = PageHealthOptions.builder().signature(signature).build();

        PageHealthDiagnosis diagnosis = PageHealthClassifier.classify(page(503, "503 maintenance", "503 maintenance"), options);

        assertEquals(PageHealthCategory.SERVICE_UNAVAILABLE, diagnosis.category(), "confirmed status wins");
        assertEquals(PageHealthConfidence.CONFIRMED, diagnosis.confidence());
        assertTrue(diagnosis.supportingSignals().stream().anyMatch(signal -> signal.contains("maintenance")),
                diagnosis.supportingSignals().toString());
    }

    @Test
    void webDriverFailuresAreClassifiedOnlyWhenTheyIdentifyThePageOrSession() {
        assertEquals(PageHealthCategory.SESSION_LOST,
                PageHealthClassifier.classifyFailure(new NoSuchSessionException("invalid session id")).orElseThrow().category());
        assertEquals(PageHealthCategory.SESSION_LOST,
                PageHealthClassifier.classifyFailure(new UnreachableBrowserException("gone")).orElseThrow().category());
        assertEquals(PageHealthCategory.BROWSER_CRASH, PageHealthClassifier.classifyFailure(
                new WebDriverException("unknown error: session deleted because of page crash\nfrom tab crashed"))
                .orElseThrow().category());
        PageHealthDiagnosis firefox = PageHealthClassifier.classifyFailure(new WebDriverException(
                "Reached error page: about:neterror?e=dnsNotFound&u=https%3A//shop.invalid/%3Ftoken%3Dabc")).orElseThrow();
        assertEquals(PageHealthCategory.DNS_ERROR, firefox.category());
        assertEquals("dnsNotFound", firefox.browserErrorCode());
        assertFalse(firefox.describe().contains("token"), firefox.describe());

        assertTrue(PageHealthClassifier.classifyFailure(new NoSuchElementException("missing")).isEmpty());
        assertTrue(PageHealthClassifier.classifyFailure(new StaleElementReferenceException("stale")).isEmpty());
        assertTrue(PageHealthClassifier.classifyFailure(new ElementClickInterceptedException("covered")).isEmpty());
        assertTrue(PageHealthClassifier.classifyFailure(new TimeoutException("slow")).isEmpty());
        assertTrue(PageHealthClassifier.classifyFailure(new WebDriverException("unknown error: cannot focus")).isEmpty());
    }

    @Test
    void confidenceOrderingAndUnknownSemantics() {
        assertTrue(PageHealthConfidence.CONFIRMED.isAtLeast(PageHealthConfidence.HIGH));
        assertFalse(PageHealthConfidence.SUSPECTED.isAtLeast(PageHealthConfidence.HIGH));
        PageHealthDiagnosis unknown = PageHealthDiagnosis.unknown("probe failed");
        assertFalse(unknown.isHealthy());
        assertFalse(unknown.isUnhealthy());
    }

    private static PageHealthDiagnosis classify(PageHealthSnapshot snapshot) {
        return PageHealthClassifier.classify(snapshot, DEFAULTS);
    }

    private static PageHealthSnapshot chromeError(String code) {
        return PageHealthProbe.snapshot(java.util.Map.of("href", "chrome-error://chromewebdata/", "uri",
                "chrome-error://chromewebdata/", "title", "shop.invalid", "internal", true, "status", -1,
                "code", code, "text", "This site can't be reached"));
    }

    private static PageHealthSnapshot page(int status, String title, String text) {
        return PageHealthSnapshot.builder().documentUrl("https://shop.example/").httpStatus(status).title(title)
                .visibleText(text).readyState("complete").build();
    }
}
