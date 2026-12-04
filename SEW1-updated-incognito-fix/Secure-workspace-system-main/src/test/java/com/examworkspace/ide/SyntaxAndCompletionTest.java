package com.examworkspace.ide;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class SyntaxAndCompletionTest {

    @Test
    void highlightsJavaTokensAccurately() {
        String code = """
                // Greeting demo
                @Override
                public class Main {
                    public static void main(String[] args) {
                        int count = 42;
                        if (count > 0) {
                            System.out.println("Hello!");
                        }
                    }
                }
                """;
        List<SyntaxHighlighter.TokenSpan> spans = SyntaxHighlighter.tokenize(CodeLanguage.JAVA, code);
        Set<String> classes = spans.stream().map(SyntaxHighlighter.TokenSpan::styleClass).collect(Collectors.toSet());

        assertTrue(classes.contains("syntax-comment"));
        assertTrue(classes.contains("syntax-annotation"));
        assertTrue(classes.contains("syntax-keyword"));
        assertTrue(classes.contains("syntax-control"));
        assertTrue(classes.contains("syntax-type"));
        assertTrue(classes.contains("syntax-number"));
        assertTrue(classes.contains("syntax-string"));
        assertTrue(classes.contains("syntax-function"));
        assertTrue(classes.contains("syntax-bracket"));
    }

    @Test
    void highlightsPythonCCppAndJavaScript() {
        assertHasClass(CodeLanguage.PYTHON, "# comment\ndef solve(x):\n    return \"ok\" if x == 1 else None", "syntax-comment", "syntax-keyword", "syntax-control", "syntax-string");
        assertHasClass(CodeLanguage.C, "#include <stdio.h>\nint main() { printf(\"hi\"); return 0; }", "syntax-annotation", "syntax-type", "syntax-function", "syntax-control");
        assertHasClass(CodeLanguage.CPP, "#include <iostream>\nusing namespace std;\nvector<int> v;", "syntax-annotation", "syntax-control", "syntax-keyword", "syntax-type");
        assertHasClass(CodeLanguage.JAVASCRIPT, "const msg = `hi`;\nconsole.log(msg);", "syntax-keyword", "syntax-string", "syntax-type", "syntax-function");
    }

    @Test
    void findsMatchingBracketsAndIgnoresStringsAndComments() {
        String code = "if (a == \")\" /* ) */) { return 1; }";
        int openParen = code.indexOf('(');
        int closeParen = code.lastIndexOf(')');

        Optional<SyntaxHighlighter.BracketMatch> match =
                SyntaxHighlighter.findMatchingBracket(CodeLanguage.JAVA, code, openParen + 1);
        assertTrue(match.isPresent());
        assertEquals(openParen, match.get().openIndex());
        assertEquals(closeParen, match.get().closeIndex());

        // Caret on bracket inside string literal should NOT match
        int fakeParen = code.indexOf("\")\"") + 1;
        assertTrue(SyntaxHighlighter.findMatchingBracket(CodeLanguage.JAVA, code, fakeParen + 1).isEmpty());
    }

    @Test
    void suggestsSnippetsKeywordsAndLiveIdentifiers() {
        String code = """
                public class Main {
                    int studentTotalScore = 100;
                    void run() {
                        stu
                    }
                }
                """;
        int caret = code.indexOf("stu") + 3;
        CodeCompletionEngine.CompletionContext ctx = CodeCompletionEngine.complete(CodeLanguage.JAVA, code, caret);

        assertEquals("stu", ctx.prefix());
        assertFalse(ctx.memberTriggered());
        assertTrue(ctx.suggestions().stream().anyMatch(s -> s.label().equals("studentTotalScore")
                && s.kind() == CodeCompletionEngine.Kind.VARIABLE));

        // Snippet test: "sou" -> "sout"
        CodeCompletionEngine.CompletionContext snippetCtx = CodeCompletionEngine.complete(CodeLanguage.JAVA, "sou", 3);
        assertTrue(snippetCtx.suggestions().stream().anyMatch(s -> s.label().equals("sout")
                && s.insertText().contains("System.out.println")));
    }

    @Test
    void suggestsMemberCompletionsAfterDotAndScopeOperator() {
        String javaCode = "System.out.pr";
        CodeCompletionEngine.CompletionContext javaCtx =
                CodeCompletionEngine.complete(CodeLanguage.JAVA, javaCode, javaCode.length());
        assertTrue(javaCtx.memberTriggered());
        assertTrue(javaCtx.suggestions().stream().anyMatch(s -> s.label().equals("println")));

        String cppCode = "std::co";
        CodeCompletionEngine.CompletionContext cppCtx =
                CodeCompletionEngine.complete(CodeLanguage.CPP, cppCode, cppCode.length());
        assertTrue(cppCtx.memberTriggered());
        assertTrue(cppCtx.suggestions().stream().anyMatch(s -> s.label().equals("cout")));
    }

    private static void assertHasClass(CodeLanguage lang, String code, String... expectedClasses) {
        Set<String> actual = SyntaxHighlighter.tokenize(lang, code).stream()
                .map(SyntaxHighlighter.TokenSpan::styleClass)
                .collect(Collectors.toSet());
        for (String expected : expectedClasses) {
            assertTrue(actual.contains(expected), lang + " missing " + expected + " in " + actual);
        }
    }
}
