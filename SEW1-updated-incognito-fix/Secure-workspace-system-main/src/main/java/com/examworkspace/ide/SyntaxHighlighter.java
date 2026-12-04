package com.examworkspace.ide;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure-Java regex lexer providing VS Code-style syntax highlighting tokens and
 * matching-bracket detection for all languages supported by Keystone's Code IDE.
 */
public final class SyntaxHighlighter {

    public record TokenSpan(int start, int end, String styleClass) {}

    public record BracketMatch(int openIndex, int closeIndex) {}

    private static final Map<CodeLanguage, Pattern> PATTERNS = new EnumMap<>(CodeLanguage.class);

    static {
        PATTERNS.put(CodeLanguage.JAVA, buildPattern(
                "//[^\\n]*|/\\*(?:.|\\R)*?\\*/",
                "\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])*'",
                "@[A-Za-z_][A-Za-z0-9_]*",
                new String[]{
                        "if", "else", "for", "while", "do", "switch", "case", "default",
                        "return", "break", "continue", "try", "catch", "finally",
                        "throw", "throws", "import", "package", "yield"
                },
                new String[]{
                        "public", "private", "protected", "static", "final", "abstract",
                        "class", "interface", "enum", "record", "extends", "implements",
                        "new", "void", "this", "super", "true", "false", "null",
                        "instanceof", "synchronized", "volatile", "transient", "native",
                        "sealed", "permits", "var"
                },
                new String[]{
                        "int", "long", "double", "float", "boolean", "char", "byte", "short",
                        "String", "Scanner", "System", "Math", "Arrays", "Collections",
                        "List", "ArrayList", "LinkedList", "Map", "HashMap", "TreeMap",
                        "Set", "HashSet", "Queue", "Deque", "ArrayDeque", "Stack",
                        "PriorityQueue", "StringBuilder", "Object", "Integer", "Long",
                        "Double", "Character", "Boolean", "Exception", "RuntimeException",
                        "Optional", "Stream", "Comparator", "Comparable", "Iterable"
                }
        ));

        PATTERNS.put(CodeLanguage.PYTHON, buildPattern(
                "#[^\\n]*",
                "\"\"\"(?:.|\\R)*?\"\"\"|'''(?:.|\\R)*?'''|\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])*'",
                "@[A-Za-z_][A-Za-z0-9_.]*",
                new String[]{
                        "if", "elif", "else", "for", "while", "return", "break", "continue",
                        "try", "except", "finally", "raise", "with", "as", "import", "from",
                        "yield", "pass", "await", "match", "case"
                },
                new String[]{
                        "def", "class", "lambda", "async", "global", "nonlocal", "del",
                        "in", "is", "not", "and", "or", "assert", "True", "False", "None", "self"
                },
                new String[]{
                        "int", "float", "str", "bool", "list", "dict", "set", "tuple",
                        "bytes", "object", "Exception", "ValueError", "TypeError",
                        "KeyError", "IndexError", "range", "len", "print", "input",
                        "enumerate", "zip", "map", "filter", "sorted", "sum", "min", "max", "abs"
                }
        ));

        PATTERNS.put(CodeLanguage.C, buildPattern(
                "//[^\\n]*|/\\*(?:.|\\R)*?\\*/",
                "\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])*'",
                "(?m)^[ \\t]*#[ \\t]*[A-Za-z_][A-Za-z0-9_]*",
                new String[]{
                        "if", "else", "for", "while", "do", "switch", "case", "default",
                        "return", "break", "continue", "goto"
                },
                new String[]{
                        "const", "static", "extern", "typedef", "struct", "union", "enum",
                        "sizeof", "volatile", "register", "inline", "void", "signed", "unsigned",
                        "NULL", "true", "false"
                },
                new String[]{
                        "int", "long", "short", "char", "float", "double", "bool",
                        "size_t", "ssize_t", "FILE", "int32_t", "int64_t", "uint32_t", "uint64_t"
                }
        ));

        PATTERNS.put(CodeLanguage.CPP, buildPattern(
                "//[^\\n]*|/\\*(?:.|\\R)*?\\*/",
                "\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])*'",
                "(?m)^[ \\t]*#[ \\t]*[A-Za-z_][A-Za-z0-9_]*",
                new String[]{
                        "if", "else", "for", "while", "do", "switch", "case", "default",
                        "return", "break", "continue", "try", "catch", "throw", "goto", "using"
                },
                new String[]{
                        "public", "private", "protected", "class", "struct", "union", "enum",
                        "namespace", "template", "typename", "virtual", "override", "final",
                        "const", "constexpr", "static", "extern", "inline", "new", "delete",
                        "this", "nullptr", "true", "false", "void", "auto", "signed", "unsigned",
                        "sizeof", "typedef", "friend", "operator", "explicit", "mutable"
                },
                new String[]{
                        "int", "long", "short", "char", "float", "double", "bool", "size_t",
                        "string", "vector", "map", "unordered_map", "set", "unordered_set",
                        "pair", "queue", "priority_queue", "stack", "deque", "array",
                        "std", "cout", "cin", "cerr", "endl", "iostream"
                }
        ));

        PATTERNS.put(CodeLanguage.JAVASCRIPT, buildPattern(
                "//[^\\n]*|/\\*(?:.|\\R)*?\\*/",
                "`(?:\\\\.|[^`\\\\])*`|\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])*'",
                "@[A-Za-z_][A-Za-z0-9_]*",
                new String[]{
                        "if", "else", "for", "while", "do", "switch", "case", "default",
                        "return", "break", "continue", "try", "catch", "finally", "throw",
                        "import", "export", "from", "await", "yield"
                },
                new String[]{
                        "const", "let", "var", "function", "class", "extends", "new",
                        "async", "this", "super", "static", "typeof", "instanceof",
                        "in", "of", "delete", "void", "true", "false", "null", "undefined", "NaN"
                },
                new String[]{
                        "Array", "Object", "String", "Number", "Boolean", "Map", "Set",
                        "Promise", "Date", "Math", "JSON", "RegExp", "Error", "BigInt",
                        "console", "process", "require", "module", "exports"
                }
        ));
    }

    private SyntaxHighlighter() {}

    private static Pattern buildPattern(String commentRegex, String stringRegex, String annotationRegex,
                                        String[] controlWords, String[] keywords, String[] types) {
        String regex =
                "(?<COMMENT>" + commentRegex + ")"
                        + "|(?<STRING>" + stringRegex + ")"
                        + "|(?<ANNOTATION>" + annotationRegex + ")"
                        + "|(?<CONTROL>\\b(?:" + String.join("|", controlWords) + ")\\b)"
                        + "|(?<KEYWORD>\\b(?:" + String.join("|", keywords) + ")\\b)"
                        + "|(?<TYPE>\\b(?:" + String.join("|", types) + ")\\b)"
                        + "|(?<NUMBER>\\b(?:0[xX][0-9a-fA-F_]+|0[bB][01_]+|\\d[\\d_]*(?:\\.[\\d_]+)?(?:[eE][+-]?\\d+)?[fFdDlLuU]*)\\b)"
                        + "|(?<FUNCTION>\\b[A-Za-z_$][A-Za-z0-9_$]*(?=\\s*\\())"
                        + "|(?<BRACKET>[()\\[\\]{}])";
        return Pattern.compile(regex);
    }

    /**
     * Tokenizes source code into non-overlapping highlighted spans in ascending order.
     */
    public static List<TokenSpan> tokenize(CodeLanguage language, String code) {
        if (code == null || code.isEmpty()) {
            return List.of();
        }
        Pattern pattern = PATTERNS.getOrDefault(language, PATTERNS.get(CodeLanguage.JAVA));
        Matcher matcher = pattern.matcher(code);
        List<TokenSpan> spans = new ArrayList<>();
        while (matcher.find()) {
            String styleClass =
                    matcher.group("COMMENT") != null ? "syntax-comment" :
                    matcher.group("STRING") != null ? "syntax-string" :
                    matcher.group("ANNOTATION") != null ? "syntax-annotation" :
                    matcher.group("CONTROL") != null ? "syntax-control" :
                    matcher.group("KEYWORD") != null ? "syntax-keyword" :
                    matcher.group("TYPE") != null ? "syntax-type" :
                    matcher.group("NUMBER") != null ? "syntax-number" :
                    matcher.group("FUNCTION") != null ? "syntax-function" :
                    matcher.group("BRACKET") != null ? "syntax-bracket" :
                    null;
            if (styleClass != null) {
                spans.add(new TokenSpan(matcher.start(), matcher.end(), styleClass));
            }
        }
        return spans;
    }

    /**
     * Finds the matching bracket pair if the caret is adjacent to (), [], or {},
     * ignoring brackets inside strings and comments.
     */
    public static Optional<BracketMatch> findMatchingBracket(CodeLanguage language, String code, int caretPos) {
        if (code == null || code.isEmpty()) {
            return Optional.empty();
        }
        int len = code.length();
        int idx = -1;
        if (caretPos > 0 && caretPos <= len && isBracket(code.charAt(caretPos - 1))) {
            idx = caretPos - 1;
        } else if (caretPos >= 0 && caretPos < len && isBracket(code.charAt(caretPos))) {
            idx = caretPos;
        }
        if (idx < 0) {
            return Optional.empty();
        }

        List<TokenSpan> tokens = tokenize(language, code);
        boolean[] ignored = new boolean[len];
        for (TokenSpan span : tokens) {
            if ("syntax-comment".equals(span.styleClass()) || "syntax-string".equals(span.styleClass())) {
                for (int i = span.start(); i < span.end() && i < len; i++) {
                    ignored[i] = true;
                }
            }
        }
        if (ignored[idx]) {
            return Optional.empty();
        }

        char ch = code.charAt(idx);
        if (ch == '(' || ch == '[' || ch == '{') {
            char target = closingFor(ch);
            int depth = 0;
            for (int i = idx; i < len; i++) {
                if (ignored[i]) {
                    continue;
                }
                char c = code.charAt(i);
                if (c == ch) {
                    depth++;
                } else if (c == target) {
                    depth--;
                    if (depth == 0) {
                        return Optional.of(new BracketMatch(idx, i));
                    }
                }
            }
        } else {
            char target = openingFor(ch);
            int depth = 0;
            for (int i = idx; i >= 0; i--) {
                if (ignored[i]) {
                    continue;
                }
                char c = code.charAt(i);
                if (c == ch) {
                    depth++;
                } else if (c == target) {
                    depth--;
                    if (depth == 0) {
                        return Optional.of(new BracketMatch(i, idx));
                    }
                }
            }
        }
        return Optional.empty();
    }

    private static boolean isBracket(char c) {
        return c == '(' || c == ')' || c == '[' || c == ']' || c == '{' || c == '}';
    }

    private static char closingFor(char open) {
        return switch (open) {
            case '(' -> ')';
            case '[' -> ']';
            case '{' -> '}';
            default -> 0;
        };
    }

    private static char openingFor(char close) {
        return switch (close) {
            case ')' -> '(';
            case ']' -> '[';
            case '}' -> '{';
            default -> 0;
        };
    }
}
