package io.github.hurelhuyag.protobuf.generator;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Post-processing that makes generated sources read like hand-written ones. The writers name every type by its
 * qualified name; here each is shortened where the short name can mean nothing else, and left alone where it could:
 * the schema and the build are free to call a type {@code List}, {@code Duration} or {@code String}. String literals
 * and comments are left exactly as written.
 */
final class Sources {

    /** Types the generated code uses of its own accord; each becomes an import when it is used. */
    private static final List<String> COMMON = List.of(
        "java.util.List", "java.util.Map", "java.util.ArrayList", "java.util.LinkedHashMap", "java.util.Objects",
        "java.nio.ByteBuffer", "java.time.Instant", "java.time.Duration", "javax.annotation.processing.Generated",
        "io.github.hurelhuyag.protobuf.internal.ImmutableFields", "org.jspecify.annotations.NullMarked",
        "org.jspecify.annotations.Nullable"
    );

    /** What every codec imports and names without its package, so that no other type may be called that there. */
    private static final Set<String> CODEC_IMPORTS = Set.of(
        "CodedInputStream", "CodedOutputStream", "EmbeddedSizes", "TwoPassCodec", "WellKnownCodecs", "Wire",
        "IOException"
    );

    /** A name of two segments or more, taken whole: {@code com.acme.Token} is no part of {@code com.acme.Tokens}. */
    private static final Pattern QUALIFIED = Pattern.compile(
        "(?<![\\p{javaJavaIdentifierPart}.])\\p{javaJavaIdentifierStart}\\p{javaJavaIdentifierPart}*"
            + "(?:\\.\\p{javaJavaIdentifierStart}\\p{javaJavaIdentifierPart}*)+"
    );

    /**
     * The names that decide what may be shortened in the sources of one schema file.
     *
     * @param ownPackage the package the file's types are generated into
     * @param nested     simple names declared inside the file's types, which hide any other type of that name there
     * @param importable qualified names to import when they are used, by simple name
     * @param taken      simple names that mean a type of the package or a nested one, and so cannot mean another
     */
    record Scope(String ownPackage, Set<String> nested, Map<String, String> importable, Set<String> taken) {

        /**
         * @param topLevel   simple names of everything generated into the package, from any file
         * @param introduced qualified names of the types the build brought in
         */
        static Scope of(String ownPackage, Set<String> topLevel, Set<String> nested, Set<String> introduced) {
            Set<String> taken = new HashSet<>(topLevel);
            taken.addAll(nested);
            for (String type : introduced) {
                if (packageOf(type).equals(ownPackage)) taken.add(simpleName(type));
            }
            Map<String, String> importable = new HashMap<>();
            for (String type : COMMON) {
                if (!taken.contains(simpleName(type))) importable.put(simpleName(type), type);
            }
            Set<String> ambiguous = new HashSet<>(CODEC_IMPORTS);
            Map<String, String> wanted = new HashMap<>();
            for (String type : introduced) {
                if (packageOf(type).equals(ownPackage) || packageOf(type).equals("java.lang")) continue;
                String other = wanted.putIfAbsent(simpleName(type), type);
                if (other != null && !other.equals(type)) ambiguous.add(simpleName(type));
            }
            wanted.forEach((simpleName, type) -> {
                if (!taken.contains(simpleName) && !ambiguous.contains(simpleName)) {
                    importable.putIfAbsent(simpleName, type);
                }
            });
            return new Scope(ownPackage, nested, importable, taken);
        }
    }

    private Sources() {
    }

    /** The qualified names in a type as the build wrote it, type arguments included. */
    static List<String> typeNames(String type) {
        return QUALIFIED.matcher(type).results().map(MatchResult::group).toList();
    }

    static String simplify(String source, Scope scope) {
        TreeSet<String> imports = new TreeSet<>();
        List<String> lines = new ArrayList<>(List.of(source.split("\n", -1)));
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            String trimmed = line.stripLeading();
            boolean comment = trimmed.startsWith("//") || trimmed.startsWith("/*") || trimmed.startsWith("*");
            if (comment || line.startsWith("import ") || line.startsWith("package ")) continue;
            // a type-use annotation goes on the simple name of a qualified type: Order.@Nullable Payment
            lines.set(i, rewrite(line, scope, imports).replaceAll(
                "(@(?:org\\.jspecify\\.annotations\\.)?Nullable) ((?:\\p{javaJavaIdentifierPart}+\\.)+)"
                    + "(?=\\p{javaJavaIdentifierStart})",
                "$2$1 "
            ));
        }
        return withImports(lines, imports);
    }

    /** Rewrites the parts of a line that are not inside a string literal. */
    private static String rewrite(String line, Scope scope, TreeSet<String> imports) {
        StringBuilder out = new StringBuilder(line.length());
        StringBuilder code = new StringBuilder();
        boolean inString = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (inString) {
                out.append(c);
                if (c == '\\' && i + 1 < line.length()) {
                    out.append(line.charAt(++i));
                } else if (c == '"') {
                    inString = false;
                }
            } else if (c == '"') {
                out.append(shorten(code.toString(), scope, imports));
                code.setLength(0);
                out.append(c);
                inString = true;
            } else if (c == '/' && i + 1 < line.length() && line.charAt(i + 1) == '/') {
                // a trailing comment holds proto names; leave it exactly as written
                out.append(shorten(code.toString(), scope, imports)).append(line.substring(i));
                return out.toString();
            } else {
                code.append(c);
            }
        }
        return out.append(shorten(code.toString(), scope, imports)).toString();
    }

    private static String shorten(String code, Scope scope, TreeSet<String> imports) {
        return QUALIFIED.matcher(code).replaceAll(match -> Matcher.quoteReplacement(
            shortName(match.group(), scope, imports)
        ));
    }

    /** The shortest way to write a qualified name, which may go on past the type: {@code java.util.List.of}. */
    private static String shortName(String name, Scope scope, TreeSet<String> imports) {
        for (int end = name.length(); end > 0; end = name.lastIndexOf('.', end - 1)) {
            String type = name.substring(0, end);
            if (type.equals(scope.importable().get(simpleName(type)))) {
                imports.add(type);
                return simpleName(type) + name.substring(end);
            }
        }
        String withoutLang = withoutPackage(name, "java.lang");
        if (withoutLang != null) {
            String first = firstSegment(withoutLang);
            return scope.taken().contains(first) || scope.importable().containsKey(first) ? name : withoutLang;
        }
        String withoutOwn = withoutPackage(name, scope.ownPackage());
        if (withoutOwn == null) return name;
        String first = firstSegment(withoutOwn);
        return scope.nested().contains(first) || CODEC_IMPORTS.contains(first) ? name : withoutOwn;
    }

    /** The name without its package, or null when it is in another one; a lower-case segment is a subpackage. */
    private static String withoutPackage(String name, String packageName) {
        if (packageName.isEmpty() || !name.startsWith(packageName + ".")) return null;
        String rest = name.substring(packageName.length() + 1);
        return Character.isUpperCase(rest.charAt(0)) ? rest : null;
    }

    private static String firstSegment(String name) {
        return name.contains(".") ? name.substring(0, name.indexOf('.')) : name;
    }

    private static String simpleName(String qualifiedName) {
        return qualifiedName.substring(qualifiedName.lastIndexOf('.') + 1);
    }

    private static String packageOf(String qualifiedName) {
        return qualifiedName.contains(".") ? qualifiedName.substring(0, qualifiedName.lastIndexOf('.')) : "";
    }

    /** Merges the collected imports into the file's existing import block and sorts it. */
    private static String withImports(List<String> lines, TreeSet<String> imports) {
        int first = -1;
        int last = -1;
        for (int i = 0; i < lines.size(); i++) {
            if (!lines.get(i).startsWith("import ")) continue;
            if (first < 0) first = i;
            last = i;
        }
        for (int i = first; i >= 0 && i <= last; i++) {
            String line = lines.get(i);
            imports.add(line.substring("import ".length(), line.length() - 1));
        }
        if (imports.isEmpty()) return String.join("\n", lines);
        List<String> importLines = imports.stream().map(name -> "import " + name + ";").toList();
        List<String> result = new ArrayList<>();
        if (first < 0) {
            // no import block yet: put one after the package declaration
            int packageLine = lines.get(0).startsWith("package ") ? 0 : -1;
            result.addAll(lines.subList(0, packageLine + 1));
            if (packageLine >= 0) result.add("");
            result.addAll(importLines);
            if (packageLine < 0) result.add("");
            result.addAll(lines.subList(packageLine + 1, lines.size()));
        } else {
            result.addAll(lines.subList(0, first));
            result.addAll(importLines);
            result.addAll(lines.subList(last + 1, lines.size()));
        }
        return String.join("\n", result);
    }
}
