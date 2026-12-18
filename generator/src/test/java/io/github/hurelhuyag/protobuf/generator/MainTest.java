package io.github.hurelhuyag.protobuf.generator;

import com.google.protobuf.DescriptorProtos.FileDescriptorProto;
import com.google.protobuf.TextFormat;
import com.google.protobuf.compiler.PluginProtos.CodeGeneratorRequest;
import com.google.protobuf.compiler.PluginProtos.CodeGeneratorResponse;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The generator as protoc runs it: a process that reads a request and writes a response. */
class MainTest {

    @Test
    void aProtocPluginTakesOptionsAsArgumentsAndFromProtoc() throws Exception {
        FileDescriptorProto.Builder file = FileDescriptorProto.newBuilder();
        TextFormat.merge("""
            name: "shop.proto" package: "shop" syntax: "proto3"
            message_type { name: "Card"
              field { name: "tags" json_name: "tags" number: 1 type: TYPE_STRING }
              field { name: "owner" json_name: "owner" number: 2 type: TYPE_STRING }
            }
            """, file);
        Process process = new ProcessBuilder(
            Path.of(System.getProperty("java.home"), "bin", "java").toString(),
            "-cp", System.getProperty("java.class.path"), Main.class.getName(),
            "--package=com.acme.wire", "--implements=shop.Card=com.acme.Tagged"
        ).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try (var request = process.getOutputStream()) {
            CodeGeneratorRequest.newBuilder()
                .addFileToGenerate("shop.proto")
                .addProtoFile(file)
                .setParameter(
                    "--convert=shop.Card.tags=java.util.Map<java.lang.String, java.lang.Integer>:com.acme.TagConverter,"
                        + "--convert=shop.Card.owner=com.acme.Owner:com.acme.OwnerConverter,--annotate=*=com.acme.Wired"
                )
                .build()
                .writeTo(request);
        }
        CodeGeneratorResponse response = CodeGeneratorResponse.parseFrom(process.getInputStream());

        assertEquals("", response.getError());
        assertEquals(
            List.of("com/acme/wire/Card.java", "com/acme/wire/CardProtoCodec.java"),
            response.getFileList().stream().map(CodeGeneratorResponse.File::getName).sorted().toList()
        );
        String card = response.getFileList().stream()
            .filter(source -> source.getName().endsWith("Card.java"))
            .findFirst().orElseThrow().getContent();
        assertTrue(card.contains("@Wired\npublic record Card("), card);
        assertTrue(card.contains("Map<String, Integer> tags"), card);
        assertTrue(card.contains("Owner owner"), card);
        assertTrue(card.contains("implements Tagged"), card);
    }

    @Test
    void aProtocPluginReportsAnUnknownOptionToProtoc() throws Exception {
        Process process = new ProcessBuilder(
            Path.of(System.getProperty("java.home"), "bin", "java").toString(),
            "-cp", System.getProperty("java.class.path"), Main.class.getName()
        ).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try (var request = process.getOutputStream()) {
            CodeGeneratorRequest.newBuilder().setParameter("lite").build().writeTo(request);
        }

        assertEquals(
            "unknown option 'lite'", CodeGeneratorResponse.parseFrom(process.getInputStream()).getError()
        );
        assertEquals(0, process.waitFor());
    }
}
