package io.github.testlens.selenium.health;

/** Maps HTTP status codes of the main document to categories without inferring the responsible component. */
final class HttpStatusCategories {
    private HttpStatusCategories() {
    }

    static PageHealthCategory categoryFor(int status) {
        if (status == 502 || status == 504) return PageHealthCategory.GATEWAY_ERROR;
        if (status == 503) return PageHealthCategory.SERVICE_UNAVAILABLE;
        if (status >= 500 && status <= 599) return PageHealthCategory.HTTP_SERVER_ERROR;
        if (status == 429) return PageHealthCategory.RATE_LIMITED;
        if (status >= 400 && status <= 499) return PageHealthCategory.HTTP_CLIENT_ERROR;
        return null;
    }
}
