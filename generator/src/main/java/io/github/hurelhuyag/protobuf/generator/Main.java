package io.github.hurelhuyag.protobuf.generator;

import com.google.protobuf.DescriptorProtos.FileDescriptorSet;
import com.google.protobuf.compiler.PluginProtos.CodeGeneratorRequest;
import com.google.protobuf.compiler.PluginProtos.CodeGeneratorResponse;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Two ways to run the generator:
 * <ul>
 *   <li>{@code java -jar generator.jar [option...] <descriptor-set.pb> <output-dir> [proto-file...]} — reads a
 *       descriptor set written by {@code protoc --descriptor_set_out=... --include_imports} and writes sources to a
 *       directory. The options, each but the first repeatable:
 *       <ul>
 *         <li>{@code --package=<java package>} puts everything generated in one package;</li>
 *         <li>{@code --jspecify} marks what may be null with JSpecify's annotations;</li>
 *         <li>{@code --implements=<message pattern>=<interface>} adds an interface to matching records;</li>
 *         <li>{@code --annotate=<message pattern>=<annotation>} adds a marker annotation to matching records;</li>
 *         <li>{@code --convert=<message or field>=<java type>:<converter>} declares fields of that message type, or
 *             that one field, as a Java type of the application's own, mapped by a {@code ProtoConverter}.</li>
 *       </ul>
 *       A message pattern is a full name ({@code example.orders.Order}), a prefix ending in {@code .*}, or
 *       {@code *}; a conversion names one message or field by its full name
 *       ({@code example.orders.Order.created_millis});</li>
 *   <li>without the paths, as a protoc plugin: a {@code CodeGeneratorRequest} on stdin, a
 *       {@code CodeGeneratorResponse} on stdout. It takes the same options, as arguments or from protoc's
 *       {@code --java-records_opt}.</li>
 * </ul>
 */
public final class Main {

    private Main() {
    }

    /** The options, and the arguments that are none. */
    private record Options(String packageOverride, Customizations customizations, List<String> rest) {

        static Options parse(List<String> args) {
            String packageOverride = null;
            boolean jspecify = false;
            List<Customizations.Rule> interfaces = new ArrayList<>();
            List<Customizations.Rule> annotations = new ArrayList<>();
            List<Customizations.Conversion> conversions = new ArrayList<>();
            List<String> rest = new ArrayList<>();
            for (String arg : args) {
                if (arg.equals("--jspecify")) {
                    jspecify = true;
                } else if (arg.startsWith("--package=")) {
                    packageOverride = arg.substring("--package=".length());
                } else if (arg.startsWith("--implements=")) {
                    interfaces.add(Customizations.Rule.parse("--implements", arg.substring("--implements=".length())));
                } else if (arg.startsWith("--annotate=")) {
                    annotations.add(Customizations.Rule.parse("--annotate", arg.substring("--annotate=".length())));
                } else if (arg.startsWith("--convert=")) {
                    conversions.add(Customizations.Conversion.parse(arg.substring("--convert=".length())));
                } else {
                    rest.add(arg);
                }
            }
            return new Options(
                packageOverride, new Customizations(interfaces, annotations, conversions, jspecify), rest
            );
        }
    }

    public static void main(String[] args) throws Exception {
        Options options = Options.parse(List.of(args));
        List<String> rest = options.rest();
        if (rest.isEmpty()) {
            plugin(List.of(args));
        } else if (rest.size() >= 2) {
            cli(
                Path.of(rest.get(0)), Path.of(rest.get(1)), rest.subList(2, rest.size()), options.packageOverride(),
                options.customizations()
            );
        } else {
            System.err.println("usage: [--package=<java package>] [--jspecify]"
                + " [--implements=<message pattern>=<interface>]..."
                + " [--annotate=<message pattern>=<annotation>]..."
                + " [--convert=<message or field>=<java type>:<converter>]..."
                + " <descriptor-set.pb> <output-dir> [proto-file...]");
            System.exit(2);
        }
    }

    private static void cli(
        Path descriptorSet, Path outputDirectory, List<String> filesToGenerate, String packageOverride,
        Customizations customizations
    ) throws Exception {
        FileDescriptorSet set = FileDescriptorSet.parseFrom(Files.readAllBytes(descriptorSet));
        Map<String, String> sources = Generator.generate(set, filesToGenerate, packageOverride, customizations);
        Set<Path> written = new HashSet<>();
        for (Map.Entry<String, String> source : sources.entrySet()) {
            Path file = outputDirectory.resolve(source.getKey());
            Files.createDirectories(file.getParent());
            write(file, source.getValue());
            written.add(file.toAbsolutePath().normalize());
        }
        int removed = prune(outputDirectory, written);
        System.out.println("generated " + sources.size() + " files in " + outputDirectory
            + (removed == 0 ? "" : " (" + removed + " stale removed)"));
    }

    /**
     * Removes sources left over from an earlier run, so renaming or deleting a message does not leave a stale
     * record behind to be compiled. The output directory belongs to the generator; only {@code .java} files in it
     * are touched.
     */
    private static int prune(Path outputDirectory, Set<Path> written) throws IOException {
        if (!Files.isDirectory(outputDirectory)) return 0;
        List<Path> stale;
        try (Stream<Path> files = Files.walk(outputDirectory)) {
            stale = files
                .filter(path -> path.toString().endsWith(".java"))
                .filter(path -> !written.contains(path.toAbsolutePath().normalize()))
                .toList();
        }
        for (Path file : stale) Files.delete(file);
        try (Stream<Path> directories = Files.walk(outputDirectory)) {
            for (Path directory : directories.sorted(Comparator.reverseOrder()).toList()) {
                if (!Files.isDirectory(directory) || directory.equals(outputDirectory)) continue;
                try (Stream<Path> entries = Files.list(directory)) {
                    if (entries.findAny().isEmpty()) Files.delete(directory);
                }
            }
        }
        return stale.size();
    }

    /** Writes only when the content changed, so unchanged sources keep their timestamps and builds stay up to date. */
    private static void write(Path file, String source) throws IOException {
        if (Files.exists(file) && Files.readString(file).equals(source)) return;
        Files.writeString(file, source);
    }

    private static void plugin(List<String> args) throws Exception {
        CodeGeneratorRequest request = CodeGeneratorRequest.parseFrom(System.in.readAllBytes());
        CodeGeneratorResponse.Builder response = CodeGeneratorResponse.newBuilder()
            .setSupportedFeatures(CodeGeneratorResponse.Feature.FEATURE_PROTO3_OPTIONAL.getNumber());
        try {
            // protoc joins its --java-records_opt values with commas, but a comma may also be part of a generic type
            Options options = Options.parse(Stream.concat(
                args.stream(), Stream.of(request.getParameter().split(",(?=--)")).filter(arg -> !arg.isEmpty())
            ).toList());
            if (!options.rest().isEmpty()) {
                throw new IllegalArgumentException("unknown option '" + options.rest().get(0) + "'");
            }
            Generator.generate(
                FileDescriptorSet.newBuilder().addAllFile(request.getProtoFileList()).build(),
                request.getFileToGenerateList(), options.packageOverride(), options.customizations()
            ).forEach((path, content) -> response.addFileBuilder().setName(path).setContent(content));
        } catch (Exception e) {
            response.setError(e.getMessage() == null ? e.toString() : e.getMessage());
        }
        System.out.write(response.build().toByteArray());
        System.out.flush();
    }
}
