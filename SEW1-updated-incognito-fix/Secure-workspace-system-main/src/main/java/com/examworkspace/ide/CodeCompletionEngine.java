package com.examworkspace.ide;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Offline VS Code-style code completion engine for Keystone's Code IDE.
 * Combines language keywords, built-in types/functions, snippets, common member
 * completions (after '.', '::', '->'), and live identifiers from the active file.
 */
public final class CodeCompletionEngine {

    public enum Kind {
        SNIPPET("SN"),
        KEYWORD("KW"),
        TYPE("TY"),
        FUNCTION("FN"),
        VARIABLE("VAR");

        private final String badge;

        Kind(String badge) {
            this.badge = badge;
        }

        public String badge() {
            return badge;
        }
    }

    public record Suggestion(
            String label,
            String insertText,
            int caretOffsetBack,
            Kind kind,
            String detail
    ) {}

    public record CompletionContext(
            int replaceStart,
            int replaceEnd,
            String prefix,
            boolean memberTriggered,
            List<Suggestion> suggestions
    ) {}

    private static final int MAX_RESULTS = 14;
    private static final Pattern IDENTIFIER_PATTERN = Pattern.compile("\\b[A-Za-z_][A-Za-z0-9_]{2,}\\b");

    private static final Map<CodeLanguage, List<Suggestion>> LANGUAGE_CATALOG = new EnumMap<>(CodeLanguage.class);
    private static final Map<CodeLanguage, Map<String, List<Suggestion>>> MEMBER_CATALOG = new EnumMap<>(CodeLanguage.class);

    static {
        initJavaCatalog();
        initPythonCatalog();
        initCCatalog();
        initCppCatalog();
        initJavaScriptCatalog();
    }

    private CodeCompletionEngine() {}

    /**
     * Computes ranked completion suggestions at {@code caretPos}.
     */
    public static CompletionContext complete(CodeLanguage language, String code, int caretPos) {
        if (code == null) {
            code = "";
        }
        int clampedCaret = Math.max(0, Math.min(caretPos, code.length()));

        // Walk back to start of current identifier prefix
        int start = clampedCaret;
        while (start > 0 && isIdentPart(code.charAt(start - 1))) {
            start--;
        }
        String prefix = code.substring(start, clampedCaret);

        // Check if preceded by member trigger: '.', '::', or '->'
        String receiver = null;
        boolean memberTriggered = false;
        if (start >= 1 && code.charAt(start - 1) == '.') {
            memberTriggered = true;
            receiver = extractReceiver(code, start - 1);
        } else if (start >= 2 && (code.startsWith("::", start - 2) || code.startsWith("->", start - 2))) {
            memberTriggered = true;
            receiver = extractReceiver(code, start - 2);
        }

        List<Suggestion> pool = new ArrayList<>();
        if (memberTriggered) {
            Map<String, List<Suggestion>> members = MEMBER_CATALOG.getOrDefault(language, Map.of());
            if (receiver != null) {
                List<Suggestion> exact = members.get(receiver);
                if (exact != null) {
                    pool.addAll(exact);
                } else {
                    // Check last segment (e.g. System.out -> out)
                    int dot = receiver.lastIndexOf('.');
                    if (dot >= 0 && dot + 1 < receiver.length()) {
                        List<Suggestion> tail = members.get(receiver.substring(dot + 1));
                        if (tail != null) {
                            pool.addAll(tail);
                        }
                    }
                }
            }
            if (pool.isEmpty()) {
                List<Suggestion> generic = members.get("*");
                if (generic != null) {
                    pool.addAll(generic);
                }
            }
        } else {
            pool.addAll(LANGUAGE_CATALOG.getOrDefault(language, List.of()));
            addDocumentIdentifiers(pool, code, start, clampedCaret);
        }

        List<Suggestion> ranked = filterAndRank(pool, prefix);
        return new CompletionContext(start, clampedCaret, prefix, memberTriggered, ranked);
    }

    private static void addDocumentIdentifiers(List<Suggestion> pool, String code, int excludeStart, int excludeEnd) {
        Set<String> seen = new LinkedHashSet<>();
        for (Suggestion s : pool) {
            seen.add(s.label());
        }
        Matcher m = IDENTIFIER_PATTERN.matcher(code);
        while (m.find()) {
            // Skip the incomplete word currently being typed
            if (m.start() == excludeStart && m.end() == excludeEnd) {
                continue;
            }
            String word = m.group();
            if (seen.add(word)) {
                pool.add(new Suggestion(word, word, 0, Kind.VARIABLE, "local identifier"));
            }
        }
    }

    private static List<Suggestion> filterAndRank(List<Suggestion> pool, String prefix) {
        String lowerPrefix = prefix.toLowerCase(Locale.ROOT);
        Map<String, Suggestion> dedup = new LinkedHashMap<>();
        for (Suggestion s : pool) {
            dedup.putIfAbsent(s.label(), s);
        }

        List<Suggestion> matches = new ArrayList<>();
        for (Suggestion s : dedup.values()) {
            if (lowerPrefix.isEmpty()) {
                matches.add(s);
                continue;
            }
            String lowerLabel = s.label().toLowerCase(Locale.ROOT);
            if (lowerLabel.equals(lowerPrefix) && s.kind() != Kind.SNIPPET) {
                continue; // Already fully typed
            }
            if (lowerLabel.startsWith(lowerPrefix)) {
                matches.add(s);
            } else if (lowerPrefix.length() >= 2 && lowerLabel.contains(lowerPrefix)) {
                matches.add(s);
            }
        }

        matches.sort(Comparator
                .comparingInt((Suggestion s) -> matchRank(s, prefix, lowerPrefix))
                .thenComparingInt(s -> s.kind().ordinal())
                .thenComparing(Suggestion::label, String.CASE_INSENSITIVE_ORDER));

        if (matches.size() > MAX_RESULTS) {
            return List.copyOf(matches.subList(0, MAX_RESULTS));
        }
        return List.copyOf(matches);
    }

    private static int matchRank(Suggestion s, String prefix, String lowerPrefix) {
        if (lowerPrefix.isEmpty()) {
            return 0;
        }
        if (s.label().startsWith(prefix)) {
            return 0;
        }
        if (s.label().toLowerCase(Locale.ROOT).startsWith(lowerPrefix)) {
            return 1;
        }
        return 2;
    }

    private static String extractReceiver(String code, int triggerPos) {
        int end = triggerPos;
        int start = end;
        while (start > 0) {
            char c = code.charAt(start - 1);
            if (isIdentPart(c) || c == '.') {
                start--;
            } else {
                break;
            }
        }
        return start < end ? code.substring(start, end) : null;
    }

    private static boolean isIdentPart(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$';
    }

    // ---- Language Catalogs ----

    private static void initJavaCatalog() {
        List<Suggestion> items = new ArrayList<>();
        // Snippets
        items.add(new Suggestion("sout", "System.out.println();", 2, Kind.SNIPPET, "System.out.println(...)"));
        items.add(new Suggestion("psvm", "public static void main(String[] args) {\n    \n}", 2, Kind.SNIPPET, "main method"));
        items.add(new Suggestion("fori", "for (int i = 0; i < n; i++) {\n    \n}", 2, Kind.SNIPPET, "indexed for loop"));
        items.add(new Suggestion("scanner", "Scanner sc = new Scanner(System.in);", 0, Kind.SNIPPET, "stdin Scanner"));
        // Keywords
        addKeywords(items, "public", "private", "protected", "static", "final", "abstract",
                "class", "interface", "enum", "record", "extends", "implements", "new", "void",
                "return", "if", "else", "for", "while", "do", "switch", "case", "default",
                "break", "continue", "try", "catch", "finally", "throw", "throws",
                "import", "package", "this", "super", "true", "false", "null", "instanceof");
        // Types
        addTypes(items, "int", "long", "double", "float", "boolean", "char", "byte", "short",
                "String", "Scanner", "System", "Math", "Arrays", "Collections",
                "List", "ArrayList", "LinkedList", "Map", "HashMap", "Set", "HashSet",
                "Queue", "Deque", "ArrayDeque", "Stack", "PriorityQueue", "StringBuilder",
                "Integer", "Double", "Character", "Object", "Optional");
        LANGUAGE_CATALOG.put(CodeLanguage.JAVA, List.copyOf(items));

        Map<String, List<Suggestion>> members = new LinkedHashMap<>();
        members.put("System", List.of(
                fn("out", "out", 0, "PrintStream"),
                fn("in", "in", 0, "InputStream"),
                fn("err", "err", 0, "PrintStream"),
                fn("currentTimeMillis", "currentTimeMillis()", 0, "long"),
                fn("exit", "exit(0)", 1, "void")));
        members.put("out", List.of(
                fn("println", "println()", 1, "print line"),
                fn("print", "print()", 1, "print inline"),
                fn("printf", "printf(\"%s\\n\", )", 1, "formatted print")));
        members.put("sc", List.of(
                fn("nextInt", "nextInt()", 0, "int"),
                fn("nextLong", "nextLong()", 0, "long"),
                fn("nextDouble", "nextDouble()", 0, "double"),
                fn("nextLine", "nextLine()", 0, "String"),
                fn("next", "next()", 0, "String"),
                fn("hasNext", "hasNext()", 0, "boolean"),
                fn("hasNextInt", "hasNextInt()", 0, "boolean")));
        members.put("Math", List.of(
                fn("max", "max()", 1, "max(a, b)"),
                fn("min", "min()", 1, "min(a, b)"),
                fn("abs", "abs()", 1, "abs(x)"),
                fn("pow", "pow()", 1, "pow(a, b)"),
                fn("sqrt", "sqrt()", 1, "sqrt(x)"),
                fn("floor", "floor()", 1, "floor(x)"),
                fn("ceil", "ceil()", 1, "ceil(x)")));
        members.put("Arrays", List.of(
                fn("sort", "sort()", 1, "sort(arr)"),
                fn("fill", "fill()", 1, "fill(arr, val)"),
                fn("toString", "toString()", 1, "toString(arr)"),
                fn("copyOf", "copyOf()", 1, "copyOf(arr, len)"),
                fn("binarySearch", "binarySearch()", 1, "binarySearch(arr, key)")));
        members.put("Collections", List.of(
                fn("sort", "sort()", 1, "sort(list)"),
                fn("reverse", "reverse()", 1, "reverse(list)"),
                fn("max", "max()", 1, "max(col)"),
                fn("min", "min()", 1, "min(col)")));
        members.put("*", List.of(
                fn("length", "length()", 0, "int"),
                fn("size", "size()", 0, "int"),
                fn("add", "add()", 1, "boolean"),
                fn("get", "get()", 1, "element"),
                fn("put", "put()", 1, "map put"),
                fn("contains", "contains()", 1, "boolean"),
                fn("isEmpty", "isEmpty()", 0, "boolean"),
                fn("equals", "equals()", 1, "boolean"),
                fn("toString", "toString()", 0, "String"),
                fn("substring", "substring()", 1, "String"),
                fn("charAt", "charAt()", 1, "char"),
                fn("split", "split()", 1, "String[]"),
                fn("trim", "trim()", 0, "String")));
        MEMBER_CATALOG.put(CodeLanguage.JAVA, members);
    }

    private static void initPythonCatalog() {
        List<Suggestion> items = new ArrayList<>();
        items.add(new Suggestion("def", "def name():\n    ", 0, Kind.SNIPPET, "function definition"));
        items.add(new Suggestion("fori", "for i in range(n):\n    ", 0, Kind.SNIPPET, "for i in range"));
        items.add(new Suggestion("ifmain", "if __name__ == \"__main__\":\n    main()", 0, Kind.SNIPPET, "entry point"));
        addKeywords(items, "if", "elif", "else", "for", "while", "return", "break", "continue",
                "try", "except", "finally", "raise", "with", "as", "import", "from",
                "class", "lambda", "pass", "yield", "in", "is", "not", "and", "or",
                "True", "False", "None", "global", "nonlocal", "async", "await");
        addFunctions(items, "print", "input", "len", "range", "int", "float", "str", "bool",
                "list", "dict", "set", "tuple", "enumerate", "zip", "map", "filter",
                "sorted", "reversed", "sum", "min", "max", "abs", "round", "pow",
                "open", "type", "isinstance", "any", "all", "chr", "ord");
        LANGUAGE_CATALOG.put(CodeLanguage.PYTHON, List.copyOf(items));

        Map<String, List<Suggestion>> members = new LinkedHashMap<>();
        members.put("*", List.of(
                fn("append", "append()", 1, "list append"),
                fn("extend", "extend()", 1, "list extend"),
                fn("pop", "pop()", 1, "remove & return"),
                fn("sort", "sort()", 0, "in-place sort"),
                fn("split", "split()", 1, "str split"),
                fn("strip", "strip()", 0, "str strip"),
                fn("join", "join()", 1, "str join"),
                fn("replace", "replace()", 1, "str replace"),
                fn("lower", "lower()", 0, "str lower"),
                fn("upper", "upper()", 0, "str upper"),
                fn("keys", "keys()", 0, "dict keys"),
                fn("values", "values()", 0, "dict values"),
                fn("items", "items()", 0, "dict items"),
                fn("get", "get()", 1, "dict get")));
        MEMBER_CATALOG.put(CodeLanguage.PYTHON, members);
    }

    private static void initCCatalog() {
        List<Suggestion> items = new ArrayList<>();
        items.add(new Suggestion("printf", "printf(\"%d\\n\", );", 2, Kind.SNIPPET, "formatted output"));
        items.add(new Suggestion("scanf", "scanf(\"%d\", &);", 2, Kind.SNIPPET, "formatted input"));
        items.add(new Suggestion("fori", "for (int i = 0; i < n; i++) {\n    \n}", 2, Kind.SNIPPET, "indexed for loop"));
        items.add(new Suggestion("include", "#include <stdio.h>", 0, Kind.SNIPPET, "standard I/O header"));
        addKeywords(items, "if", "else", "for", "while", "do", "switch", "case", "default",
                "return", "break", "continue", "struct", "union", "enum", "typedef",
                "const", "static", "extern", "sizeof", "void", "signed", "unsigned", "NULL");
        addTypes(items, "int", "long", "short", "char", "float", "double", "size_t", "FILE", "bool");
        addFunctions(items, "malloc", "calloc", "realloc", "free", "strlen", "strcpy", "strcmp",
                "memset", "memcpy", "fgets", "puts", "getchar", "putchar", "qsort", "abs", "sqrt");
        LANGUAGE_CATALOG.put(CodeLanguage.C, List.copyOf(items));
        MEMBER_CATALOG.put(CodeLanguage.C, Map.of());
    }

    private static void initCppCatalog() {
        List<Suggestion> items = new ArrayList<>();
        items.add(new Suggestion("cout", "cout <<  << endl;", 9, Kind.SNIPPET, "std::cout line"));
        items.add(new Suggestion("cin", "cin >> ;", 1, Kind.SNIPPET, "std::cin input"));
        items.add(new Suggestion("fori", "for (int i = 0; i < n; i++) {\n    \n}", 2, Kind.SNIPPET, "indexed for loop"));
        items.add(new Suggestion("vec", "vector<int> v;", 0, Kind.SNIPPET, "std::vector<int>"));
        items.add(new Suggestion("include", "#include <iostream>", 0, Kind.SNIPPET, "iostream header"));
        addKeywords(items, "if", "else", "for", "while", "do", "switch", "case", "default",
                "return", "break", "continue", "try", "catch", "throw", "using", "namespace",
                "class", "struct", "public", "private", "protected", "const", "constexpr",
                "static", "auto", "void", "new", "delete", "this", "nullptr", "true", "false",
                "template", "typename", "virtual", "override", "sizeof");
        addTypes(items, "int", "long", "short", "char", "float", "double", "bool", "size_t",
                "string", "vector", "map", "unordered_map", "set", "unordered_set",
                "pair", "queue", "priority_queue", "stack", "deque", "std", "endl");
        addFunctions(items, "sort", "reverse", "min", "max", "swap", "abs", "sqrt", "pow",
                "getline", "to_string", "stoi", "make_pair");
        LANGUAGE_CATALOG.put(CodeLanguage.CPP, List.copyOf(items));

        Map<String, List<Suggestion>> members = new LinkedHashMap<>();
        members.put("std", List.of(
                fn("cout", "cout", 0, "ostream"),
                fn("cin", "cin", 0, "istream"),
                fn("endl", "endl", 0, "newline flush"),
                fn("string", "string", 0, "std::string"),
                fn("vector", "vector<>", 1, "std::vector<T>"),
                fn("sort", "sort()", 1, "algorithm"),
                fn("max", "max()", 1, "algorithm"),
                fn("min", "min()", 1, "algorithm")));
        members.put("*", List.of(
                fn("push_back", "push_back()", 1, "append element"),
                fn("pop_back", "pop_back()", 0, "remove last"),
                fn("size", "size()", 0, "size_t"),
                fn("empty", "empty()", 0, "bool"),
                fn("begin", "begin()", 0, "iterator"),
                fn("end", "end()", 0, "iterator"),
                fn("front", "front()", 0, "first element"),
                fn("back", "back()", 0, "last element"),
                fn("clear", "clear()", 0, "clear container"),
                fn("find", "find()", 1, "iterator"),
                fn("substr", "substr()", 1, "string")));
        MEMBER_CATALOG.put(CodeLanguage.CPP, members);
    }

    private static void initJavaScriptCatalog() {
        List<Suggestion> items = new ArrayList<>();
        items.add(new Suggestion("clg", "console.log();", 2, Kind.SNIPPET, "console.log(...)"));
        items.add(new Suggestion("fori", "for (let i = 0; i < n; i++) {\n    \n}", 2, Kind.SNIPPET, "indexed for loop"));
        items.add(new Suggestion("fn", "function name() {\n    \n}", 2, Kind.SNIPPET, "function declaration"));
        items.add(new Suggestion("arrow", "const fn = () => {\n    \n};", 3, Kind.SNIPPET, "arrow function"));
        addKeywords(items, "const", "let", "var", "function", "return", "if", "else",
                "for", "while", "do", "switch", "case", "default", "break", "continue",
                "try", "catch", "finally", "throw", "class", "extends", "new",
                "async", "await", "import", "export", "from", "this", "super",
                "typeof", "instanceof", "true", "false", "null", "undefined");
        addTypes(items, "Array", "Object", "String", "Number", "Boolean", "Map", "Set",
                "Promise", "Date", "Math", "JSON", "RegExp", "Error", "console", "process");
        addFunctions(items, "parseInt", "parseFloat", "isNaN", "require", "setTimeout");
        LANGUAGE_CATALOG.put(CodeLanguage.JAVASCRIPT, List.copyOf(items));

        Map<String, List<Suggestion>> members = new LinkedHashMap<>();
        members.put("console", List.of(
                fn("log", "log()", 1, "stdout"),
                fn("error", "error()", 1, "stderr"),
                fn("warn", "warn()", 1, "warning"),
                fn("table", "table()", 1, "tabular view")));
        members.put("Math", List.of(
                fn("max", "max()", 1, "max(...)"),
                fn("min", "min()", 1, "min(...)"),
                fn("floor", "floor()", 1, "floor(x)"),
                fn("ceil", "ceil()", 1, "ceil(x)"),
                fn("round", "round()", 1, "round(x)"),
                fn("abs", "abs()", 1, "abs(x)"),
                fn("sqrt", "sqrt()", 1, "sqrt(x)")));
        members.put("JSON", List.of(
                fn("parse", "parse()", 1, "parse JSON"),
                fn("stringify", "stringify()", 1, "to JSON string")));
        members.put("*", List.of(
                fn("length", "length", 0, "number"),
                fn("push", "push()", 1, "array push"),
                fn("pop", "pop()", 0, "array pop"),
                fn("map", "map()", 1, "array map"),
                fn("filter", "filter()", 1, "array filter"),
                fn("reduce", "reduce()", 1, "array reduce"),
                fn("forEach", "forEach()", 1, "iterate"),
                fn("includes", "includes()", 1, "boolean"),
                fn("slice", "slice()", 1, "sub-array / string"),
                fn("split", "split()", 1, "string split"),
                fn("join", "join()", 1, "array join"),
                fn("trim", "trim()", 0, "string trim"),
                fn("sort", "sort()", 1, "array sort")));
        MEMBER_CATALOG.put(CodeLanguage.JAVASCRIPT, members);
    }

    private static void addKeywords(List<Suggestion> list, String... words) {
        for (String w : words) {
            list.add(new Suggestion(w, w, 0, Kind.KEYWORD, "keyword"));
        }
    }

    private static void addTypes(List<Suggestion> list, String... types) {
        for (String t : types) {
            list.add(new Suggestion(t, t, 0, Kind.TYPE, "type"));
        }
    }

    private static void addFunctions(List<Suggestion> list, String... funcs) {
        for (String f : funcs) {
            list.add(new Suggestion(f, f + "()", 1, Kind.FUNCTION, "function"));
        }
    }

    private static Suggestion fn(String label, String insertText, int back, String detail) {
        return new Suggestion(label, insertText, back, Kind.FUNCTION, detail);
    }
}
