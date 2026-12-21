package io.github.hurelhuyag.protobuf.generator;

import com.google.protobuf.DescriptorProtos.FileDescriptorProto;
import com.google.protobuf.DescriptorProtos.FileDescriptorSet;
import com.google.protobuf.DurationProto;
import com.google.protobuf.TextFormat;
import com.google.protobuf.TimestampProto;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Type names the schema or the build may choose freely, and which must not change what the generated code means. */
class TypeNamesTest {

    /** {@code Token} and {@code TokenConverter}: importing the one must not shorten the other. */
    @Test
    void aConverterNamedAfterItsType(@TempDir Path dir) throws Exception {
        Map<String, String> sources = generate(List.of(new Customizations.Conversion(
            "shop.Card.token", "com.acme.Token", "com.acme.TokenConverter"
        )), """
            message_type { name: "Card" field { name: "token" json_name: "token" number: 1 type: TYPE_STRING } }
            """);
        assertCompiles(dir, sources, Map.of(
            "com/acme/Token.java", "package com.acme; public record Token(String text) {}",
            "com/acme/TokenConverter.java", """
                package com.acme;
                public class TokenConverter implements io.github.hurelhuyag.protobuf.ProtoConverter<String, Token> {
                    public Token fromWire(String wire) { return new Token(wire); }
                    public String toWire(Token value) { return value.text(); }
                }
                """
        ));
        assertTrue(sources.get("shop/Card.java").contains("import com.acme.Token;"), sources.get("shop/Card.java"));
    }

    @Test
    void aGenericJavaType(@TempDir Path dir) throws Exception {
        Map<String, String> sources = generate(List.of(new Customizations.Conversion(
            "shop.Card.tags", "java.util.Map<java.lang.String, java.util.Optional<com.acme.Tag>>",
            "com.acme.TagConverter"
        )), """
            message_type { name: "Card" field { name: "tags" json_name: "tags" number: 1 type: TYPE_STRING } }
            """);
        assertCompiles(dir, sources, Map.of(
            "com/acme/Tag.java", "package com.acme; public record Tag(String text) {}",
            "com/acme/TagConverter.java", """
                package com.acme;
                import java.util.Map;
                import java.util.Optional;
                public class TagConverter implements
                    io.github.hurelhuyag.protobuf.ProtoConverter<String, Map<String, Optional<Tag>>> {
                    public Map<String, Optional<Tag>> fromWire(String wire) { return Map.of(); }
                    public String toWire(Map<String, Optional<Tag>> value) { return ""; }
                }
                """
        ));
        assertTrue(
            sources.get("shop/Card.java").contains("Map<String, Optional<Tag>> tags"), sources.get("shop/Card.java")
        );
    }

    /** {@code shop.money.Money} is not in {@code shop}, and {@code workshop.Tool} even less so. */
    @Test
    void packagesThatStartOrEndLikeTheRecords(@TempDir Path dir) throws Exception {
        assertCompiles(dir, generate(List.of(
            new Customizations.Conversion("shop.Card.cents", "shop.money.Money", "shop.money.Converter"),
            new Customizations.Conversion("shop.Card.tool", "workshop.Tool", "workshop.Converter")
        ), """
            message_type { name: "Card"
              field { name: "cents" json_name: "cents" number: 1 type: TYPE_INT64 }
              field { name: "tool" json_name: "tool" number: 2 type: TYPE_STRING }
            }
            """), Map.of(
            "shop/money/Money.java", "package shop.money; public record Money(long cents) {}",
            "shop/money/Converter.java", """
                package shop.money;
                public class Converter implements io.github.hurelhuyag.protobuf.ProtoConverter<Long, Money> {
                    public Money fromWire(Long wire) { return new Money(wire); }
                    public Long toWire(Money value) { return value.cents(); }
                }
                """,
            "workshop/Tool.java", "package workshop; public record Tool(String name) {}",
            "workshop/Converter.java", """
                package workshop;
                public class Converter implements io.github.hurelhuyag.protobuf.ProtoConverter<String, Tool> {
                    public Tool fromWire(String wire) { return new Tool(wire); }
                    public String toWire(Tool value) { return value.name(); }
                }
                """
        ));
    }

    /** {@code java.lang.} goes only from types of that package itself, not from its subpackages. */
    @Test
    void aTypeInASubpackageOfJavaLang(@TempDir Path dir) throws Exception {
        assertCompiles(dir, generate(List.of(new Customizations.Conversion(
            "shop.Card.kind", "java.lang.annotation.ElementType", "com.acme.KindConverter"
        ), new Customizations.Conversion(
            "shop.Card.other", "com.acme.ElementType", "com.acme.OtherConverter"
        )), """
            message_type { name: "Card"
              field { name: "kind" json_name: "kind" number: 1 type: TYPE_STRING }
              field { name: "other" json_name: "other" number: 2 type: TYPE_STRING }
            }
            """), Map.of(
            "com/acme/ElementType.java", "package com.acme; public record ElementType(String text) {}",
            "com/acme/KindConverter.java", """
                package com.acme;
                import java.lang.annotation.ElementType;
                public class KindConverter implements
                    io.github.hurelhuyag.protobuf.ProtoConverter<String, java.lang.annotation.ElementType> {
                    public java.lang.annotation.ElementType fromWire(String wire) {
                        return java.lang.annotation.ElementType.TYPE;
                    }
                    public String toWire(java.lang.annotation.ElementType value) { return value.name(); }
                }
                """,
            "com/acme/OtherConverter.java", """
                package com.acme;
                public class OtherConverter implements
                    io.github.hurelhuyag.protobuf.ProtoConverter<String, com.acme.ElementType> {
                    public com.acme.ElementType fromWire(String wire) { return new com.acme.ElementType(wire); }
                    public String toWire(com.acme.ElementType value) { return value.text(); }
                }
                """
        ));
    }

    /** An application type called like one the generated code uses itself. */
    @Test
    void aJavaTypeNamedLikeOneOfTheJdk(@TempDir Path dir) throws Exception {
        assertCompiles(dir, generate(List.of(
            new Customizations.Conversion("shop.Card.items", "com.acme.List", "com.acme.ListConverter"),
            new Customizations.Conversion("shop.Card.name", "com.acme.String", "com.acme.StringConverter")
        ), """
            message_type { name: "Card"
              field { name: "items" json_name: "items" number: 1 type: TYPE_STRING }
              field { name: "name" json_name: "name" number: 2 type: TYPE_STRING }
              field { name: "ids" json_name: "ids" number: 3 type: TYPE_STRING label: LABEL_REPEATED }
            }
            """), Map.of(
            "com/acme/List.java", "package com.acme; public record List(java.lang.String text) {}",
            "com/acme/String.java", "package com.acme; public record String(java.lang.String text) {}",
            "com/acme/ListConverter.java", """
                package com.acme;
                public class ListConverter implements
                    io.github.hurelhuyag.protobuf.ProtoConverter<java.lang.String, com.acme.List> {
                    public com.acme.List fromWire(java.lang.String wire) { return new com.acme.List(wire); }
                    public java.lang.String toWire(com.acme.List value) { return value.text(); }
                }
                """,
            "com/acme/StringConverter.java", """
                package com.acme;
                public class StringConverter implements
                    io.github.hurelhuyag.protobuf.ProtoConverter<java.lang.String, com.acme.String> {
                    public com.acme.String fromWire(java.lang.String wire) { return new com.acme.String(wire); }
                    public java.lang.String toWire(com.acme.String value) { return value.text(); }
                }
                """
        ));
    }

    /** The case of a member {@code duration} is a record {@code Duration}, whose value is another Duration. */
    @Test
    void aOneofMemberNamedLikeItsType(@TempDir Path dir) throws Exception {
        assertCompiles(dir, generate(List.of(
            new Customizations.Conversion("shop.Offer.token", "com.acme.Token", "com.acme.TokenConverter")
        ), """
            message_type { name: "Offer"
              field { name: "duration" json_name: "duration" number: 1 type: TYPE_MESSAGE oneof_index: 0
                type_name: ".google.protobuf.Duration" }
              field { name: "instant" json_name: "instant" number: 2 type: TYPE_MESSAGE oneof_index: 0
                type_name: ".google.protobuf.Timestamp" }
              field { name: "string" json_name: "string" number: 3 type: TYPE_STRING oneof_index: 0 }
              field { name: "byte_buffer" json_name: "byteBuffer" number: 4 type: TYPE_BYTES oneof_index: 0 }
              field { name: "token" json_name: "token" number: 5 type: TYPE_STRING oneof_index: 0 }
              field { name: "line" json_name: "line" number: 6 type: TYPE_MESSAGE oneof_index: 0
                type_name: ".shop.Line" }
              oneof_decl { name: "until" }
            }
            message_type { name: "Line" }
            """), Map.of(
            "com/acme/Token.java", "package com.acme; public record Token(String text) {}",
            "com/acme/TokenConverter.java", """
                package com.acme;
                public class TokenConverter implements io.github.hurelhuyag.protobuf.ProtoConverter<String, Token> {
                    public Token fromWire(String wire) { return new Token(wire); }
                    public String toWire(Token value) { return value.text(); }
                }
                """
        ));
    }

    /** Messages may be called what the JDK, protobuf or this library call their types. */
    @Test
    void messagesNamedLikeTypesTheGeneratedCodeUses(@TempDir Path dir) throws Exception {
        StringBuilder messages = new StringBuilder();
        for (String name : List.of(
            "List", "Map", "ArrayList", "LinkedHashMap", "Objects", "ByteBuffer", "Instant", "Duration", "String",
            "Integer", "Long", "Object", "Override", "IllegalArgumentException", "Generated", "IOException", "Wire",
            "EmbeddedSizes", "TwoPassCodec", "WellKnownCodecs", "ImmutableFields", "CodedInputStream",
            "CodedOutputStream"
        )) {
            messages.append("""
                message_type { name: "%1$s"
                  field { name: "self" json_name: "self" number: 1 type: TYPE_MESSAGE type_name: ".shop.%1$s"
                    label: LABEL_REPEATED }
                  field { name: "text" json_name: "text" number: 2 type: TYPE_STRING }
                  field { name: "blob" json_name: "blob" number: 3 type: TYPE_BYTES }
                  field { name: "at" json_name: "at" number: 4 type: TYPE_MESSAGE
                    type_name: ".google.protobuf.Timestamp" }
                  field { name: "ids" json_name: "ids" number: 5 type: TYPE_INT64 label: LABEL_REPEATED }
                  field { name: "by_name" json_name: "byName" number: 6 type: TYPE_MESSAGE label: LABEL_REPEATED
                    type_name: ".shop.%1$s.ByNameEntry" }
                  nested_type { name: "ByNameEntry" options { map_entry: true }
                    field { name: "key" json_name: "key" number: 1 type: TYPE_STRING label: LABEL_OPTIONAL }
                    field { name: "value" json_name: "value" number: 2 type: TYPE_INT32 label: LABEL_OPTIONAL } }
                }
                """.formatted(name));
        }
        messages.append("""
            enum_type { name: "Color" value { name: "NONE" number: 0 } }
            """);
        assertCompiles(dir, generate(List.of(), messages.toString()), Map.of());
    }

    /** A nested type hides the top-level one of the same name, and any import. */
    @Test
    void nestedMessagesNamedLikeOtherTypes(@TempDir Path dir) throws Exception {
        assertCompiles(dir, generate(List.of(), """
            message_type { name: "Line" field { name: "sku" json_name: "sku" number: 1 type: TYPE_STRING } }
            message_type { name: "Order"
              nested_type { name: "Line" field { name: "n" json_name: "n" number: 1 type: TYPE_INT32 } }
              nested_type { name: "List" field { name: "n" json_name: "n" number: 1 type: TYPE_INT32 } }
              nested_type { name: "Instant" field { name: "n" json_name: "n" number: 1 type: TYPE_INT32 } }
              field { name: "outer" json_name: "outer" number: 1 type: TYPE_MESSAGE type_name: ".shop.Line" }
              field { name: "inner" json_name: "inner" number: 2 type: TYPE_MESSAGE type_name: ".shop.Order.Line" }
              field { name: "list" json_name: "list" number: 3 type: TYPE_MESSAGE type_name: ".shop.Order.List"
                label: LABEL_REPEATED }
              field { name: "at" json_name: "at" number: 4 type: TYPE_MESSAGE
                type_name: ".google.protobuf.Timestamp" }
              field { name: "instant" json_name: "instant" number: 5 type: TYPE_MESSAGE
                type_name: ".shop.Order.Instant" }
            }
            """), Map.of());
    }

    private static Map<String, String> generate(
        List<Customizations.Conversion> conversions, String types
    ) throws Exception {
        FileDescriptorProto.Builder file = FileDescriptorProto.newBuilder();
        TextFormat.merge("""
            name: "shop.proto" package: "shop" syntax: "proto3"
            dependency: "google/protobuf/timestamp.proto" dependency: "google/protobuf/duration.proto"
            """ + types, file);
        return Generator.generate(
            FileDescriptorSet.newBuilder()
                .addFile(TimestampProto.getDescriptor().toProto())
                .addFile(DurationProto.getDescriptor().toProto())
                .addFile(file)
                .build(),
            List.of("shop.proto"), null, new Customizations(List.of(), List.of(), conversions, false)
        );
    }

    private static void assertCompiles(
        Path dir, Map<String, String> generated, Map<String, String> handWritten
    ) throws Exception {
        for (Map<String, String> sources : List.of(generated, handWritten)) {
            for (Map.Entry<String, String> source : sources.entrySet()) {
                Path file = dir.resolve("sources").resolve(source.getKey());
                Files.createDirectories(file.getParent());
                Files.writeString(file, source.getValue());
            }
        }
        Compilation compiled = Compilation.compile(dir.resolve("sources"), dir.resolve("classes"));
        assertTrue(compiled.success(), compiled.messages());
    }
}
