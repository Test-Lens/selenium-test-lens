package io.github.testlens.selenium.network;

/** What a read returned: text, bytes, the browser's statement that it holds no data, or a failure. */
record BodyRead(Kind kind, String text, byte[] bytes, String reason) {
    enum Kind { TEXT, BYTES, NO_DATA, FAILED }

    static BodyRead text(String value) { return new BodyRead(Kind.TEXT, value, null, ""); }
    static BodyRead bytes(byte[] value) { return new BodyRead(Kind.BYTES, null, value, ""); }
    static BodyRead noData(String reason) { return new BodyRead(Kind.NO_DATA, null, null, reason); }
    static BodyRead failed(String reason) { return new BodyRead(Kind.FAILED, null, null, reason); }
}
