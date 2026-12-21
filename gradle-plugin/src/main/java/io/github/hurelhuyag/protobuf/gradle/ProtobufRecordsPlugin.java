package io.github.hurelhuyag.protobuf.gradle;

import com.google.protobuf.gradle.GenerateProtoTask;
import com.google.protobuf.gradle.ProtobufExtension;
import com.google.protobuf.gradle.ProtobufPlugin;
import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.artifacts.DependencyScopeConfiguration;
import org.gradle.api.artifacts.ResolvableConfiguration;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.TaskProvider;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Properties;

/**
 * The Gradle counterpart of the Maven wiring in {@code example/pom.xml}: {@code com.google.protobuf} runs protoc
 * for a descriptor set only, a {@link GenerateRecords} task per source set turns it into records and codecs, and
 * its output becomes a Java source directory of that source set. The api jar, which the generated code needs at
 * runtime, is added to {@code implementation}.
 */
public final class ProtobufRecordsPlugin implements Plugin<Project> {

    @Override
    public void apply(Project project) {
        Properties versions = new Properties();
        try (InputStream in = ProtobufRecordsPlugin.class.getResourceAsStream("/protobuf-records.properties")) {
            versions.load(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        String version = versions.getProperty("version");
        ProtobufRecordsExtension extension = project.getExtensions()
            .create("proto", ProtobufRecordsExtension.class);
        extension.getJspecify().convention(false);
        // declared here, defaulting to the generator of the plugin's own version; resolved through the classpath
        Provider<DependencyScopeConfiguration> generatorDependencies = project.getConfigurations().dependencyScope(
            "protoGenerator",
            configuration -> configuration.defaultDependencies(dependencies -> dependencies.add(
                project.getDependencies().create("io.github.hurelhuyag:protobuf-records-generator:" + version)
            ))
        );
        Provider<ResolvableConfiguration> generator = project.getConfigurations().resolvable(
            "protoGeneratorClasspath",
            configuration -> configuration.extendsFrom(generatorDependencies.get())
        );

        project.getPluginManager().apply(ProtobufPlugin.class);
        ProtobufExtension protobuf = project.getExtensions().getByType(ProtobufExtension.class);
        // the protoc the api was built against; a protobuf { protoc { ... } } block in the build script overrides it
        protobuf.protoc(protoc -> protoc.setArtifact("com.google.protobuf:protoc:" + versions.getProperty(
            "protobufVersion"
        )));
        protobuf.generateProtoTasks(tasks -> tasks.all().configureEach(task -> {
            task.setGenerateDescriptorSet(true);
            task.getDescriptorSetOptions().setIncludeImports(true);
            // protoc's own Java classes would collide with the records by name, and nothing here needs them
            task.builtins(builtins -> builtins.removeIf(builtin -> builtin.getName().equals("java")));
        }));

        project.getPluginManager().withPlugin("java", java -> {
            project.getDependencies().add("implementation", "io.github.hurelhuyag:protobuf-records-api:" + version);
            project.getExtensions().getByType(SourceSetContainer.class).configureEach(sourceSet -> {
                TaskProvider<GenerateRecords> records = project.getTasks().register(
                    sourceSet.getTaskName("generate", "Records"), GenerateRecords.class, task -> {
                        TaskProvider<GenerateProtoTask> proto = project.getTasks().named(
                            sourceSet.getTaskName("generate", "Proto"), GenerateProtoTask.class
                        );
                        task.setDescription("Generates records and codecs from the '" + sourceSet.getName()
                            + "' .proto files.");
                        task.dependsOn(proto);
                        task.getDescriptorSet().from(proto.map(GenerateProtoTask::getDescriptorPath));
                        task.getGeneratorClasspath().from(generator);
                        task.getJavaPackage().set(extension.getJavaPackage());
                        task.getJspecify().set(extension.getJspecify());
                        task.getInterfaces().set(extension.getInterfaces());
                        task.getAnnotations().set(extension.getAnnotations());
                        task.getConversions().set(extension.getConversions());
                        task.getOutputDirectory().set(project.getLayout().getBuildDirectory().dir(
                            "generated/sources/records/" + sourceSet.getName()
                        ));
                    }
                );
                sourceSet.getJava().srcDir(records);
            });
        });
    }
}
