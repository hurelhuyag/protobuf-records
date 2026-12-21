package io.github.hurelhuyag.protobuf.generator;

import com.google.protobuf.Descriptors.Descriptor;
import com.google.protobuf.Descriptors.EnumDescriptor;

import java.util.ArrayList;
import java.util.List;

/**
 * Emits the record for one top-level message, with its nested messages, enums and oneof interfaces nested inside
 * it exactly as the schema nests them.
 */
final class RecordWriter {

    private static final String IMMUTABLE = "io.github.hurelhuyag.protobuf.internal.ImmutableFields.";
    private static final String NULLABLE = "@org.jspecify.annotations.Nullable ";

    private final SourceWriter w = new SourceWriter();
    private final Customizations customizations;

    private RecordWriter(Customizations customizations) {
        this.customizations = customizations;
    }

    static String write(Descriptor message, Customizations customizations) {
        RecordWriter writer = new RecordWriter(customizations);
        String packageName = Names.javaPackage(message.getFile());
        if (!packageName.isEmpty()) writer.w.line("package " + packageName + ";").line("");
        writer.record(message, true);
        return writer.w.toString();
    }

    /** Inside the record, its own nested types are in scope, so they need no qualifier at all. */
    private String type(Field field, Descriptor message) {
        return field.type().replaceAll(
            "(?<![\\w.])" + java.util.regex.Pattern.quote(Names.javaName(message, customizations) + "."), ""
        );
    }

    private void record(Descriptor message, boolean topLevel) {
        List<Field> fields = TypeMapper.fields(message, customizations);
        w.line("/** Generated from {@code " + message.getFullName() + "}. */");
        if (topLevel) w.line("@javax.annotation.processing.Generated(\"" + Generator.NAME + "\")");
        if (topLevel && customizations.jspecify()) w.line("@org.jspecify.annotations.NullMarked");
        for (String annotation : customizations.annotationsFor(message)) w.line("@" + annotation);
        String declaration = "public record " + Names.recordName(message, customizations) + "(";
        List<String> interfaces = customizations.interfacesFor(message);
        String body = (interfaces.isEmpty() ? "" : " implements " + String.join(", ", interfaces)) + " {";
        if (fields.isEmpty()) {
            w.open(declaration + ")" + body);
        } else {
            w.open(declaration);
            for (int i = 0; i < fields.size(); i++) {
                Field field = fields.get(i);
                String comma = i < fields.size() - 1 ? "," : "";
                // the schema name only earns a comment where it differs from the component name
                String comment = field.name().equals(field.protoName()) ? "" : " // " + field.protoName();
                boolean nullable = field instanceof Field.Oneof
                    || field instanceof Field.Singular s && s.descriptor().toProto().getProto3Optional();
                w.line(
                    (nullable && customizations.jspecify() ? NULLABLE : "") + type(field, message) + " " + field.name()
                        + comma + comment
                );
            }
            w.close(")" + body);
            w.indent();
        }
        compactConstructor(message, fields);
        for (Field field : fields) {
            if (field instanceof Field.Singular s && s.value().isByteBuffer()) {
                byteBufferAccessor(
                    s.name(), s.descriptor().toProto().getProto3Optional(), s.descriptor().toProto().getProto3Optional()
                );
            }
        }
        for (Field field : fields) {
            if (field instanceof Field.Oneof oneof) oneof(oneof);
        }
        for (EnumDescriptor nested : message.getEnumTypes()) {
            w.line("");
            EnumWriter.body(w, nested, false, false);
        }
        for (Descriptor nested : message.getNestedTypes()) {
            if (nested.getOptions().getMapEntry()) continue;
            w.line("");
            record(nested, false);
        }
        w.close();
    }

    /**
     * Rejects null for every singular field the schema did not mark {@code optional}, so a record that would be an
     * invalid message cannot be built, and passes collections and buffers through {@code ImmutableFields}, so that
     * nothing outside the record can change it; a null collection becomes an empty one. A primitive cannot be null;
     * a field with presence but no {@code optional} keyword is a message field, and is required like any other.
     */
    private void compactConstructor(Descriptor message, List<Field> fields) {
        List<Field.Singular> required = fields.stream()
            .filter(Field.Singular.class::isInstance)
            .map(Field.Singular.class::cast)
            .filter(field -> !field.descriptor().toProto().getProto3Optional())
            .filter(field -> field.presence() || field.value().type().equals(field.value().boxedType()))
            .toList();
        List<String> copies = new ArrayList<>();
        for (Field field : fields) {
            String method = null;
            if (field instanceof Field.Singular s && s.value().isByteBuffer()) method = "byteBuffer";
            else if (field instanceof Field.Repeated r) method = r.element().isByteBuffer() ? "byteBufferList" : "list";
            else if (field instanceof Field.MapField m) method = m.value().isByteBuffer() ? "byteBufferMap" : "map";
            if (method != null) copies.add(field.name() + " = " + IMMUTABLE + method + "(" + field.name() + ");");
        }
        if (required.isEmpty() && copies.isEmpty()) return;
        w.line("");
        w.open("public " + Names.recordName(message, customizations) + " {");
        for (Field.Singular field : required) {
            w.line("java.util.Objects.requireNonNull(" + field.name() + ", \"" + field.descriptor().getFullName()
                + " is not optional\");");
        }
        copies.forEach(w::line);
        w.close();
    }

    /**
     * A buffer's position moves as it is read, so each caller gets a buffer of its own over the same bytes.
     *
     * @param nullable whether the component may hold null, which the accessor then passes on
     * @param optional whether null is a value the schema allows, and so one JSpecify should declare
     */
    private void byteBufferAccessor(String name, boolean nullable, boolean optional) {
        w.line("");
        w.line("@java.lang.Override");
        w.open("public " + (optional && customizations.jspecify() ? NULLABLE : "") + "java.nio.ByteBuffer " + name
            + "() {");
        w.line("return " + (nullable ? name + " == null ? null : " : "") + name + ".duplicate();");
        w.close();
    }

    /**
     * A oneof as a sealed interface with one record per member: the type system carries which member is set, so
     * "at most one" cannot be violated. The permits clause is inferred from the nested declarations.
     */
    private void oneof(Field.Oneof oneof) {
        w.line("");
        w.line("/** Generated from {@code oneof " + oneof.protoName() + "}; null when no member is set. */");
        w.open("public sealed interface " + simpleName(oneof.type()) + " {");
        for (int i = 0; i < oneof.cases().size(); i++) {
            Field.Oneof.Case member = oneof.cases().get(i);
            if (i > 0) w.line("");
            w.line("/** Generated from {@code " + member.descriptor().getName() + "}. */");
            String declaration = "record " + simpleName(member.type()) + "(" + member.value().type()
                + " value) implements " + simpleName(oneof.type()) + " {";
            if (member.value().isByteBuffer()) {
                w.open(declaration);
                w.open("public " + simpleName(member.type()) + " {");
                w.line("value = " + IMMUTABLE + "byteBuffer(value);");
                w.close();
                byteBufferAccessor("value", true, false);
                w.close();
            } else {
                w.line(declaration + "}");
            }
        }
        w.close();
    }

    private static String simpleName(String qualifiedName) {
        return qualifiedName.substring(qualifiedName.lastIndexOf('.') + 1);
    }
}
