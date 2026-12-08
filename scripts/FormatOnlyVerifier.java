import com.sun.tools.javac.file.JavacFileManager;
import com.sun.tools.javac.parser.Scanner;
import com.sun.tools.javac.parser.ScannerFactory;
import com.sun.tools.javac.parser.Tokens.Token;
import com.sun.tools.javac.parser.Tokens.TokenKind;
import com.sun.tools.javac.util.Context;
import com.sun.tools.javac.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Verifies that a set of Java files differs from a Git revision only in formatting.
 *
 * <p>For every file it checks that (1) both versions are identical after removing all whitespace and (2) both
 * versions produce the same javac token stream, comparing token kinds, identifiers, operators and the decoded
 * values of string, text-block, character and numeric literals. Literal values are compared after javac decoding,
 * so a whitespace change inside a string literal or a semantic change of a text block is reported even though
 * the whitespace-free comparison alone could not detect it. Comments are compared through check (1).
 *
 * <p>Usage (JDK 17+):
 * <pre>
 * java --add-exports jdk.compiler/com.sun.tools.javac.parser=ALL-UNNAMED \
 *      --add-exports jdk.compiler/com.sun.tools.javac.util=ALL-UNNAMED \
 *      --add-exports jdk.compiler/com.sun.tools.javac.file=ALL-UNNAMED \
 *      scripts/FormatOnlyVerifier.java &lt;git-revision&gt; &lt;file&gt;...
 * </pre>
 * Exit status 0 means every file passed both checks.
 */
public final class FormatOnlyVerifier {
    private FormatOnlyVerifier() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.err.println("usage: FormatOnlyVerifier <git-revision> <file>...");
            System.exit(2);
        }
        String revision = args[0];
        int failures = 0;
        long tokens = 0;
        long literals = 0;
        for (int index = 1; index < args.length; index++) {
            String file = args[index].replace('\\', '/');
            String before = gitShow(revision, file);
            String after = Files.readString(Path.of(file), StandardCharsets.UTF_8);
            List<String> problems = new ArrayList<>();
            if (!stripWhitespace(before).equals(stripWhitespace(after))) {
                problems.add("content differs after whitespace removal");
            }
            List<String> beforeTokens = tokens(before, file + "@" + revision);
            List<String> afterTokens = tokens(after, file);
            if (!beforeTokens.equals(afterTokens)) {
                problems.add("token stream differs: " + firstDifference(beforeTokens, afterTokens));
            }
            tokens += afterTokens.size();
            literals += afterTokens.stream().filter(token -> token.startsWith("LIT:")).count();
            if (problems.isEmpty()) {
                System.out.println("OK   " + file + " tokens=" + afterTokens.size());
            } else {
                failures++;
                System.out.println("FAIL " + file + " " + problems);
            }
        }
        System.out.println("files=" + (args.length - 1) + " failures=" + failures + " tokens=" + tokens
                + " literals=" + literals);
        System.exit(failures == 0 ? 0 : 1);
    }

    private static String stripWhitespace(String value) {
        StringBuilder out = new StringBuilder(value.length());
        value.codePoints().filter(codePoint -> !Character.isWhitespace(codePoint)).forEach(out::appendCodePoint);
        return out.toString();
    }

    private static List<String> tokens(String source, String name) {
        Context context = new Context();
        StringWriter diagnostics = new StringWriter();
        context.put(Log.errKey, new PrintWriter(diagnostics));
        new JavacFileManager(context, true, StandardCharsets.UTF_8);
        Scanner scanner = ScannerFactory.instance(context).newScanner(source, true);
        List<String> result = new ArrayList<>();
        for (scanner.nextToken(); scanner.token().kind != TokenKind.EOF; scanner.nextToken()) {
            result.add(describe(scanner.token()));
        }
        if (!diagnostics.toString().isBlank()) {
            throw new IllegalStateException("javac scanner reported problems for " + name + ": " + diagnostics);
        }
        return result;
    }

    private static String describe(Token token) {
        // Token.Tag is not exported, so the tag is compared by its name.
        return switch (String.valueOf((Object) token.kind.tag)) {
            case "NAMED" -> "ID:" + token.name();
            case "STRING" -> "LIT:" + token.kind + ":" + token.stringVal();
            case "NUMERIC" -> "LIT:" + token.kind + ":" + token.stringVal() + ":radix" + token.radix();
            default -> "TOK:" + token.kind;
        };
    }

    private static String firstDifference(List<String> before, List<String> after) {
        int limit = Math.min(before.size(), after.size());
        for (int index = 0; index < limit; index++) {
            if (!before.get(index).equals(after.get(index))) {
                return "#" + index + " before=" + abbreviate(before.get(index)) + " after=" + abbreviate(after.get(index));
            }
        }
        return "length before=" + before.size() + " after=" + after.size();
    }

    private static String abbreviate(String value) {
        return value.length() <= 120 ? value : value.substring(0, 117) + "...";
    }

    private static String gitShow(String revision, String file) throws IOException, InterruptedException {
        Process process = new ProcessBuilder("git", "show", revision + ":" + file).redirectErrorStream(false).start();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        process.getInputStream().transferTo(out);
        if (process.waitFor() != 0) {
            throw new IllegalStateException("git show failed for " + revision + ":" + file);
        }
        return out.toString(StandardCharsets.UTF_8);
    }
}
