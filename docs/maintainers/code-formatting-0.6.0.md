# Source formatting in 0.6.0

Test Lens 0.6.0 reformats Java sources whose lines were too long to review. This is a formatting-only change with no
behavior change, kept in its own commit separate from bug fixes and features.

## Scope

- Selection: every tracked `src/main` Java file that contained at least one line longer than 400 characters.
  The result is 105 files across 11 modules, mostly the tooling modules (`migration-tooling`, `selector-tooling`,
  `application-tooling`, `compatibility-tooling`, `test-engineering-studio`). One runtime file,
  `selenium-test-lens-core` `TraceHtmlExporter`, was in scope.
- Test sources (43 files) and script fixtures (2 files) with long lines were left unchanged to keep the change
  reviewable. They can be formatted in a later formatting-only change.
- Formatter: google-java-format 1.28.0 with the options below, chosen to change layout only:

```text
--aosp
--skip-sorting-imports
--skip-removing-unused-imports
--skip-reflowing-long-strings
--skip-javadoc-formatting
```

Lines that are still longer than 400 characters after formatting contain a single long string literal, usually
embedded HTML, CSS or JavaScript. `--skip-reflowing-long-strings` deliberately leaves those literals as they are.

## Evidence of no behavior change

| Check | Result |
| --- | --- |
| Whitespace-free comparison of every file with its pre-format revision | 105 of 105 identical |
| javac token stream comparison, including decoded string, text-block, character and numeric literal values | 105 of 105 identical; 267,516 tokens, 9,473 literals |
| Negative control: a changed numeric literal | Detected by both checks |
| Negative control: an extra space inside a string literal | Missed by the whitespace-free check, detected by the token check |
| `javap -c -p -constants` comparison of all classes compiled before and after formatting | 1,215 of 1,215 classes identical in all 11 affected modules |
| Full reactor `mvn -B -o install` on JDK 21 | BUILD SUCCESS; 1,866 tests, 0 failures, 0 errors, 39 skipped (the same skips as the 0.5.2 baseline) |
| Public API manifest (`scripts/check-public-api.ps1`) | Unchanged |

The bytecode comparison is the strongest evidence: the compiled instructions, constants and member signatures are
identical. Only debug line-number tables differ, so stack-trace line numbers in the reformatted files change.

## Reproducing the verification

`scripts/FormatOnlyVerifier.java` compares the working tree with a Git revision. It runs as a single-file Java
program on JDK 17 or newer:

```bash
java --add-exports jdk.compiler/com.sun.tools.javac.parser=ALL-UNNAMED \
     --add-exports jdk.compiler/com.sun.tools.javac.util=ALL-UNNAMED \
     --add-exports jdk.compiler/com.sun.tools.javac.file=ALL-UNNAMED \
     scripts/FormatOnlyVerifier.java <revision-before-formatting> <file>...
```

Exit status 0 means every file passed both the whitespace-free and the token comparison. To compare a formatting
commit, pass its parent as the revision and check out the commit.

## Proposal: automated formatting checks

No formatter plugin was added in this release. If the project adopts automated formatting later:

1. Add the Spotless Maven plugin with the same google-java-format version and options, applied only to files
   formatted by this change (an explicit include list), using `ratchetFrom` against the main branch so untouched
   files are not reformatted.
2. Run `spotless:check` in CI as a separate, non-blocking job first. Make it blocking once the remaining files have
   been formatted in dedicated formatting-only commits.
3. Keep every formatting batch separate from behavior changes and verify each batch with `FormatOnlyVerifier` and a
   bytecode comparison, as above.
