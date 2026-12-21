package io.github.hurelhuyag.protobuf.generator;

import com.google.protobuf.DescriptorProtos.FileDescriptorProto;
import com.google.protobuf.DescriptorProtos.FileDescriptorSet;
import com.google.protobuf.TextFormat;
import com.google.protobuf.TimestampProto;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@code --jspecify}: what may be null is declared, and everything else is not null. */
class JSpecifyTest {

    @Test
    void onlyOptionalFieldsAndOneofsAreNullable(@TempDir Path dir) throws Exception {
        FileDescriptorProto.Builder file = FileDescriptorProto.newBuilder();
        TextFormat.merge("""
            name: "shop.proto" package: "shop" syntax: "proto3" dependency: "google/protobuf/timestamp.proto"
            message_type { name: "Order"
              field { name: "id" json_name: "id" number: 1 type: TYPE_STRING }
              field { name: "discount" json_name: "discount" number: 2 type: TYPE_INT32 proto3_optional: true
                oneof_index: 1 }
              field { name: "item" json_name: "item" number: 3 type: TYPE_MESSAGE type_name: ".shop.Cart.Item"
                proto3_optional: true oneof_index: 2 }
              field { name: "signature" json_name: "signature" number: 4 type: TYPE_BYTES proto3_optional: true
                oneof_index: 3 }
              field { name: "card" json_name: "card" number: 5 type: TYPE_STRING oneof_index: 0 }
              field { name: "blob" json_name: "blob" number: 6 type: TYPE_BYTES oneof_index: 0 }
              field { name: "tags" json_name: "tags" number: 7 type: TYPE_STRING label: LABEL_REPEATED }
              field { name: "at" json_name: "at" number: 8 type: TYPE_MESSAGE type_name: ".google.protobuf.Timestamp"
                proto3_optional: true oneof_index: 4 }
              field { name: "labels" json_name: "labels" number: 9 type: TYPE_STRING proto3_optional: true
                oneof_index: 5 }
              field { name: "required_item" json_name: "requiredItem" number: 10 type: TYPE_MESSAGE
                type_name: ".shop.Cart.Item" }
              oneof_decl { name: "payment" }
              oneof_decl { name: "_discount" }
              oneof_decl { name: "_item" }
              oneof_decl { name: "_signature" }
              oneof_decl { name: "_at" }
              oneof_decl { name: "_labels" }
            }
            message_type { name: "Cart" nested_type { name: "Item" } }
            message_type { name: "Instant" }
            enum_type { name: "Color" value { name: "NONE" number: 0 } }
            """, file);
        Map<String, String> sources = Generator.generate(
            FileDescriptorSet.newBuilder().addFile(TimestampProto.getDescriptor().toProto()).addFile(file).build(),
            List.of("shop.proto"), null, new Customizations(List.of(), List.of(), List.of(new Customizations.Conversion(
                "shop.Order.labels", "java.util.Set<java.lang.String>", "com.acme.LabelsConverter"
            )), true)
        );
        for (Map<String, String> files : List.of(sources, Map.of("com/acme/LabelsConverter.java", """
            package com.acme;
            import java.util.Set;
            public class LabelsConverter implements io.github.hurelhuyag.protobuf.ProtoConverter<String, Set<String>> {
                public Set<String> fromWire(String wire) { return Set.of(wire.split(",")); }
                public String toWire(Set<String> value) { return String.join(",", value); }
            }
            """))) {
            for (Map.Entry<String, String> source : files.entrySet()) {
                Path path = dir.resolve("sources").resolve(source.getKey());
                Files.createDirectories(path.getParent());
                Files.writeString(path, source.getValue());
            }
        }
        Compilation compiled = Compilation.compile(dir.resolve("sources"), dir.resolve("classes"));
        assertTrue(compiled.success(), compiled.messages());

        String order = sources.get("shop/Order.java");
        for (String expected : List.of(
            "@NullMarked\npublic record Order(",
            "    String id,",
            "    @Nullable Integer discount,",
            // a type-use annotation on a nested or qualified type goes on its simple name
            "    Cart.@Nullable Item item,",
            "    @Nullable ByteBuffer signature,",
            "    @Nullable Payment payment,",
            "    List<String> tags,",
            "    java.time.@Nullable Instant at,",
            "    @Nullable Set<String> labels,",
            "    Cart.Item requiredItem",
            "public @Nullable ByteBuffer signature() {",
            // a case is present by being the case
            "record Card(String value) implements Payment {}",
            "public ByteBuffer value() {"
        )) {
            assertTrue(order.contains(expected), expected + " in\n" + order);
        }
        assertTrue(sources.get("shop/Color.java").contains("@NullMarked\npublic enum Color {"));
        assertFalse(sources.get("shop/OrderProtoCodec.java").contains("jspecify"));
    }

    /** In the package of a message called {@code Nullable}, that is what the simple name means. */
    @Test
    void aMessageNamedLikeTheAnnotation(@TempDir Path dir) throws Exception {
        FileDescriptorProto.Builder file = FileDescriptorProto.newBuilder();
        TextFormat.merge("""
            name: "shop.proto" package: "shop" syntax: "proto3"
            message_type { name: "Nullable"
              field { name: "text" json_name: "text" number: 1 type: TYPE_STRING proto3_optional: true oneof_index: 0 }
              field { name: "next" json_name: "next" number: 2 type: TYPE_MESSAGE type_name: ".shop.Nullable.Next"
                proto3_optional: true oneof_index: 1 }
              oneof_decl { name: "_text" }
              oneof_decl { name: "_next" }
              nested_type { name: "Next" }
            }
            message_type { name: "NullMarked"
              field { name: "other" json_name: "other" number: 1 type: TYPE_MESSAGE type_name: ".shop.Nullable.Next"
                proto3_optional: true oneof_index: 0 }
              oneof_decl { name: "_other" }
            }
            """, file);
        Map<String, String> sources = Generator.generate(
            FileDescriptorSet.newBuilder().addFile(file).build(), List.of("shop.proto"), null,
            new Customizations(List.of(), List.of(), List.of(), true)
        );
        for (Map.Entry<String, String> source : sources.entrySet()) {
            Path path = dir.resolve("sources").resolve(source.getKey());
            Files.createDirectories(path.getParent());
            Files.writeString(path, source.getValue());
        }
        Compilation compiled = Compilation.compile(dir.resolve("sources"), dir.resolve("classes"));
        assertTrue(compiled.success(), compiled.messages());

        String nullMarked = sources.get("shop/NullMarked.java");
        assertTrue(nullMarked.contains("@org.jspecify.annotations.NullMarked\npublic record NullMarked("), nullMarked);
        assertTrue(nullMarked.contains("Nullable.@org.jspecify.annotations.Nullable Next other"), nullMarked);
        String nullable = sources.get("shop/Nullable.java");
        assertTrue(nullable.contains("@org.jspecify.annotations.Nullable String text"), nullable);
    }

    @Test
    void offUnlessAskedFor() throws Exception {
        FileDescriptorProto.Builder file = FileDescriptorProto.newBuilder();
        TextFormat.merge("""
            name: "shop.proto" package: "shop" syntax: "proto3"
            message_type { name: "Order"
              field { name: "discount" json_name: "discount" number: 1 type: TYPE_INT32 proto3_optional: true
                oneof_index: 0 }
              oneof_decl { name: "_discount" }
            }
            enum_type { name: "Color" value { name: "NONE" number: 0 } }
            """, file);
        Map<String, String> sources = Generator.generate(
            FileDescriptorSet.newBuilder().addFile(file).build(), List.of("shop.proto"), null, Customizations.NONE
        );
        for (String source : sources.values()) assertFalse(source.contains("jspecify"), source);
    }
}
