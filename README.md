# protobuf-records

[![CI](https://github.com/hurelhuyag/protobuf-records/actions/workflows/ci.yml/badge.svg)](https://github.com/hurelhuyag/protobuf-records/actions/workflows/ci.yml)

Protobuf messages as Java records. **The `.proto` files are the only input**: the records are generated from them,
together with their codecs. No annotations of our own — the only marker is `@Generated`, which has `SOURCE` retention
and so does not even reach the class files.

```proto
message Order {
  Uuid id = 1;
  string customer = 2;
  Status status = 3;
  google.protobuf.Timestamp created_at = 4;
  optional Address shipping = 5;
  repeated Line lines = 6;
  map<string, string> attributes = 7;
  optional int32 discount_percent = 8;
  bytes signature = 11;
  oneof payment {
    string card_token = 9;
    string invoice_ref = 10;
  }
}
```

becomes

```java
public record Order(
    Uuid id,                          // required: the constructor refuses null
    String customer,
    Status status,
    Instant createdAt,                // google.protobuf.Timestamp
    Address shipping,                 // optional: null = absent
    List<Line> lines,                 // never null, immutable
    Map<String, String> attributes,   // never null, immutable, keeps its order
    Integer discountPercent,          // optional: null = absent
    ByteBuffer signature,             // bytes: read-only, compared by content
    Order.Payment payment             // oneof: null, or exactly one case
) {
    public Order {
        Objects.requireNonNull(id, "example.orders.Order.id is not optional");
        Objects.requireNonNull(customer, "example.orders.Order.customer is not optional");
        Objects.requireNonNull(status, "example.orders.Order.status is not optional");
        Objects.requireNonNull(createdAt, "example.orders.Order.created_at is not optional");
        Objects.requireNonNull(signature, "example.orders.Order.signature is not optional");
        lines = ImmutableFields.list(lines);          // a copy, unless it is immutable already
        attributes = ImmutableFields.map(attributes);
        signature = ImmutableFields.byteBuffer(signature);
    }

    @Override
    public ByteBuffer signature() {
        return signature.duplicate();                 // a position of the caller's own
    }

    public sealed interface Payment {
        record CardToken(String value) implements Payment {}
        record InvoiceRef(String value) implements Payment {}
    }
}
```

and you use it through JDK types only:

```java
byte[] bytes = Proto.encode(order);
Order back = Proto.decode(bytes, Order.class);
Proto.encode(outputStream, order);
Order fromStream = Proto.decode(inputStream, Order.class);
```

## The type mapping is automatic

Because both the record and its codec are generated, there is nothing to configure: one Java type per proto type
is enough, and the choice is the lossless one in every case.

| Schema | Java |
|---|---|
| `int32` `sint32` `sfixed32` | `int` |
| `uint32` `fixed32` | `int` — two's complement, as protoc does; read with `Integer.toUnsignedLong` |
| `int64` `sint64` `sfixed64` | `long` |
| `uint64` `fixed64` | `long` — two's complement; print with `Long.toUnsignedString` |
| `float` `double` `bool` `string` | `float` `double` `boolean` `String` |
| `bytes` | `ByteBuffer`, read-only, compared by content |
| `optional T` (explicit presence) | the boxed type; `null` = absent |
| message field | the generated record; required, the constructor refuses `null` |
| `optional` message field | the generated record; `null` = absent |
| `repeated T` | `List<T>`, immutable, never null — an absent field is `List.of()` |
| `map<K, V>` | `Map<K, V>`, immutable, in insertion order, never null |
| enum | a generated enum plus `UNRECOGNIZED`, with `number()` / `forNumber(int)` on it |
| `oneof` | a nested **sealed interface** with one record per member |
| nested message / enum | a record or enum nested inside the outer record, as the schema nests it |
| `google.protobuf.Timestamp` / `Duration` | `Instant` / `java.time.Duration` |
| `google.protobuf.*Value` wrappers | the boxed Java type; `null` = absent when the field is `optional` |
| a message or field the build converts | the Java type you named, through your converter — see below |

Names follow protoc: `java_package` (or the proto package) for the package, `json_name` — lowerCamelCase — for
components, schema spelling for enum constants. A name that would collide with a keyword or with an `Object`
method gets a trailing underscore.

The two choices worth arguing about are `uint32`/`uint64` (int/long with two's complement, matching protoc and
every other Java protobuf, rather than widening) and `bytes` (`ByteBuffer` rather than `byte[]`, so that record
`equals` compares content).

## What the sealed-interface oneof buys

If the members were separate nullable components, "at most one" would be a runtime check on encode. Here it is a type:

```java
if (order.payment() instanceof Order.Payment.CardToken card) charge(card.value());
```

`null` means no member is set. A member holding its type's default (`""`, `0`) is still written to the wire,
because being a case *is* the presence — the same semantics protobuf has.

## Custom Java types

A generated record is a fine DTO, but sometimes the schema's shape is not the type you want to hold. The schema
is a contract shared with other languages, so it names no Java class: the build does, with a repeatable generator
argument `--convert=<message or field>=<java type>:<converter>`.

```proto
message Uuid {
  fixed64 msb = 1;
  fixed64 lsb = 2;
}

message Order {
  Uuid id = 1;                    // the record component is a java.util.UUID
  repeated Uuid related = 2;      // List<UUID>
  map<string, Uuid> owners = 3;   // Map<String, UUID>
  int64 created_millis = 4;       // java.time.Instant, through the field's own conversion below
}
```

```xml
<argument>--convert=example.orders.Uuid=java.util.UUID:com.acme.UuidConverter</argument>
<argument>--convert=example.orders.Order.created_millis=java.time.Instant:com.acme.MillisConverter</argument>
```

```java
public final class UuidConverter implements ProtoConverter<ProtoUuid, UUID> {
    public UUID fromWire(ProtoUuid wire) { return new UUID(wire.msb(), wire.lsb()); }
    public ProtoUuid toWire(UUID value) {
        return new ProtoUuid(value.getMostSignificantBits(), value.getLeastSignificantBits());
    }
}
```

Naming a **message** converts every field of that type, wherever it is used: declare it once, not per field.
Naming a **field** converts that field alone and takes precedence over its message type's conversion; it is also
the way to convert a scalar. Names are schema full names, so `--package` does not change them, and a message of
an imported file can be converted too. The Java type may be generic (`java.util.Set<java.lang.String>`). A name
that is not in the schema, a map field or a map entry, or the same name converted twice, fails the build.

`W` is what the generator would otherwise have used — the generated record for a message field, the boxed scalar
type for a scalar field, the JDK type for a well-known type (`Instant` for `Timestamp`) — and the generated codec
still does all the wire work, calling the converter once per value on the way in and out. The wire record is still
generated, because the converter needs it, and a converted message's record is named with a `Proto` prefix
(`ProtoUuid` above): it is only the wire side of your type, and the prefix keeps the two from being mistaken for
each other. A schema type that already has that name next to it fails the build. A conversion of a single field
leaves its message's record unprefixed, since that record is still used as itself elsewhere. Converters need a public no-arg constructor and must
be stateless; one instance is shared per codec.

## Nullness annotations (JSpecify)

With `--jspecify` (Gradle: `jspecify = true`), the records say in their types what may be null, using
[JSpecify](https://jspecify.dev). IntelliJ, NullAway and other checkers then warn about a missed null check, and Kotlin
sees `Address?` where it would otherwise see a platform type:

```java
@NullMarked                          // nothing here is null unless marked
public record Order(
    Uuid id,
    @Nullable Address shipping,      // optional
    List<Line> lines,
    @Nullable Integer discountPercent,
    @Nullable Payment payment        // oneof
) { ... }
```

Only `optional` fields and oneofs are `@Nullable`, which is exactly what the constructor already allows: it refuses
null for every other field, and collections are never null. The annotations change no behaviour.

It is off by default, because the generated sources then refer to JSpecify and your project has to compile against
it. Add `org.jspecify:jspecify` (1.0.1, a few kilobytes of annotations with no dependencies of its own) as a normal
dependency. The codecs are not annotated; they are generated internals that checkers skip.

## Maven

Put your `.proto` files in `src/main/proto` and add this to `pom.xml`. It works as it is; only the versions may need
changing.

```xml
<properties>
    <maven.compiler.release>17</maven.compiler.release>
    <protobuf-records.version>0.1.0</protobuf-records.version>
    <protobuf.version>4.35.1</protobuf.version>
</properties>

<dependencies>
    <dependency>
        <groupId>io.github.hurelhuyag</groupId>
        <artifactId>protobuf-records-api</artifactId>
        <version>${protobuf-records.version}</version>
    </dependency>
</dependencies>

<build>
    <plugins>
        <plugin>
            <groupId>io.github.ascopes</groupId>
            <artifactId>protobuf-maven-plugin</artifactId>
            <version>5.1.8</version>
            <configuration>
                <protoc>${protobuf.version}</protoc>
                <javaEnabled>false</javaEnabled>
                <sourceDirectories>
                    <sourceDirectory>${project.basedir}/src/main/proto</sourceDirectory>
                </sourceDirectories>
                <embedSourcesInClassOutputs>false</embedSourcesInClassOutputs>
                <!-- incremental builds miss changed options and deleted .proto files -->
                <incrementalCompilation>false</incrementalCompilation>
                <cleanOutputDirectories>true</cleanOutputDirectories>
                <plugins>
                    <plugin kind="jvm-maven">
                        <groupId>io.github.hurelhuyag</groupId>
                        <artifactId>protobuf-records-generator</artifactId>
                        <version>${protobuf-records.version}</version>
                        <mainClass>io.github.hurelhuyag.protobuf.generator.Main</mainClass>
                    </plugin>
                </plugins>
            </configuration>
            <executions>
                <execution>
                    <goals>
                        <goal>generate</goal>
                    </goals>
                </execution>
            </executions>
        </plugin>
    </plugins>
</build>
```

Options go below `<mainClass>`. Each is optional, and `--convert`, `--implements` and `--annotate` can be repeated.
Replace the names with your own: a rule that matches nothing in your schema fails the build.

```xml
<jvmArgs>
    <!-- the Java package of everything generated, instead of each file's java_package -->
    <jvmArg>--package=com.acme.wire</jvmArg>
    <!-- JSpecify annotations that say what may be null; needs the org.jspecify:jspecify dependency -->
    <jvmArg>--jspecify</jvmArg>
    <!-- a message or a field as a Java type of your own, through your converter -->
    <jvmArg>--convert=example.orders.Uuid=java.util.UUID:com.acme.UuidConverter</jvmArg>
    <jvmArg>--convert=example.orders.Order.created_millis=java.time.Instant:com.acme.MillisConverter</jvmArg>
    <!-- an interface for the records to implement -->
    <jvmArg>--implements=example.orders.Order=com.acme.Identified</jvmArg>
    <!-- an annotation for the records to carry -->
    <jvmArg>--annotate=*=com.acme.WireRecord</jvmArg>
</jvmArgs>
```

`example/pom.xml` is a complete project that uses them.

Without Maven or Gradle, run `io.github.hurelhuyag.protobuf.generator.Main` yourself. It takes the same options in
both of its modes:

- as a protoc plugin, reading a `CodeGeneratorRequest` from stdin: `protoc --java-records_out=...` with a one-line
  wrapper script, options in the script or in `--java-records_opt`;
- with `<descriptors.pb> <output-dir>` after the options, on a descriptor set written by
  `protoc --descriptor_set_out=... --include_imports`. `benchmark/` does this, to put records and protoc's own classes
  side by side.

### Interfaces and annotations from the build

Like conversions, what only your Java code cares about comes from the build, not the schema: `--implements` and
`--annotate`, each `<message pattern>=<java type>`. With the two above,

```java
// generated
@WireRecord
public record Order(UUID id, ...) implements Identified { ... }
```

A pattern is a message's schema full name (`example.orders.Order`), a package or enclosing message followed by
`.*` for everything inside it, or `*` for every generated record; nested records are matched like top-level ones,
and `--package` does not change the names patterns see. `--implements` takes any interface the record can
satisfy — its accessors count, so `interface Identified { UUID id(); }` needs no code — and generic ones work
(`com.acme.Keyed<java.util.UUID>`). `--annotate` takes marker annotations, which must allow `ElementType.TYPE`.
A pattern that matches no generated message fails the build rather than doing nothing. The types are compiled
with the generated sources, so they live in the consuming module or its dependencies.

## Gradle

`gradle-plugin/` is a Gradle plugin that does the same for every source set:

```kotlin
plugins {
    java
    id("io.github.hurelhuyag.protobuf-records") version "0.1.0"
}

repositories {
    mavenCentral() // the api, the generator and protoc
}

proto {
    // --package: the Java package of everything generated; leave it out to keep each file's java_package
    javaPackage = "com.acme.wire"

    // --jspecify: JSpecify annotations that say what may be null; needs implementation("org.jspecify:jspecify:1.0.1")
    jspecify = true

    // --convert: convert(<message or field>, <java type>, <converter>)
    convert("example.orders.Uuid", "java.util.UUID", "com.acme.UuidConverter")                      // a message
    convert("example.orders.Order.created_millis", "java.time.Instant", "com.acme.MillisConverter") // a field

    // --implements: implement(<message pattern>, <interface>)
    implement("example.orders.Order", "com.acme.Keyed<java.util.UUID>") // one message; the interface may be generic
    implement("example.orders.*", "java.io.Serializable")               // everything in a package or a message

    // --annotate: annotate(<message pattern>, <annotation>), with the same patterns
    annotate("*", "com.acme.WireRecord")                                // every generated record
}
```

Every line is optional, and `convert`, `implement` and `annotate` can be repeated. Converting a message converts every
field of that type, and works for nested messages and well-known types (`google.protobuf.Timestamp`) too. Converting a
field works for any field but a map — scalar, enum, message, `oneof` member, or `repeated`, where the Java type is the
element's — and wins over its message type's conversion. See [Custom Java types](#custom-java-types) for what a
converter receives, and [Interfaces and annotations](#interfaces-and-annotations-from-the-build) for the patterns.

`.proto` files go in `src/<sourceSet>/proto`. The plugin applies `com.google.protobuf` and has protoc write only a
descriptor set (protoc's own Java classes would collide with the records by name), runs the generator on it as
`generateRecords` / `generateTestRecords` into `build/generated/sources/records/<sourceSet>`, and adds that as a
Java source directory. It adds the api jar to `implementation`, and defaults protoc to the protobuf version the api
is built against; a
`protobuf { protoc { artifact = ... } }` block overrides it. The generator runs in a JVM of its own, so its
protobuf-java never meets the build's classpath, and the task is cacheable and configuration-cache safe.

Only the current Gradle is supported — the plugin is built and tested with 9.8.2 and uses its APIs freely. The
remaining deprecation warnings (`Configuration.setVisible`) come from `com.google.protobuf` 0.10.0, not from this
plugin.

The plugin is a Gradle build of its own, next to the Maven one, and takes its version from the root `pom.xml`.
Its functional tests build real projects against the generator and api in `~/.m2`, so install those first:

```sh
mvn install
gradle-plugin/gradlew -p gradle-plugin build                 # plugin + TestKit functional tests
gradle-plugin/gradlew -p gradle-plugin publishToMavenLocal   # to try it from another build via mavenLocal()
```

A consumer resolving the plugin from `mavenLocal()` lists it in `settings.gradle.kts`:

```kotlin
pluginManagement {
    repositories {
        mavenLocal()
        gradlePluginPortal()
    }
}
```

## Runtime dependency: protobuf-javalite

The generated codecs and the `Proto` facade use only `CodedInputStream`, `CodedOutputStream` and
`WireFormat`, all of which `protobuf-javalite` provides (1.0 MB instead of 1.8 MB). Full `protobuf-java` is needed
only by the generator, which runs at build time. Nothing in your source or on your runtime classpath mentions
`com.google.protobuf`; `example`'s `RuntimeFootprintTest` proves it with `jdeps` on every build.

If your project already has `protobuf-java` (gRPC, protoc-generated classes), exclude `protobuf-javalite` from
the api dependency — the two must not share a classpath.

## Runtime semantics

- Unknown fields are skipped; they are not preserved on re-encode.
- Repeated scalars are written packed and read in either form.
- Every singular field without `optional` is required: the canonical constructor throws `NullPointerException`
  naming the schema field (`example.orders.Order.id is not optional`) when it is given `null`, so a record that
  would be an invalid message cannot be built. Strings, bytes and enums decode to their defaults when absent, so
  only a missing message field can trip it on decode — and it does: proto3 has no `required`, so a peer that
  omits such a field (or predates it) produces bytes this side refuses. Mark the field `optional` to accept that.
- Records are immutable. The constructor copies every list, map and buffer it is given, so nothing the caller kept can
  change the record, and the accessors hand out nothing that can be changed. A list or map that already came from a
  decoded record is not copied again, nor is what decoding itself produces. The one thing the generator cannot vouch
  for is a type of your own: a converter should return an immutable one.
- Collections are never null: an absent field is empty, and so is one built from `null`. A list refuses `null`
  elements, and a map keeps its order, so a record encodes to the same bytes every time.
- An enum value this build does not know decodes to `UNRECOGNIZED`; encoding it throws `IllegalArgumentException`.
- Malformed input throws `IOException`.

## Performance

`benchmark/` takes the same `bench.Order` to bytes and back three ways, from one schema and with identical bytes:

- **generated records** — `Proto.encode` / `Proto.decode`;
- **protobuf-java** — protoc's own classes, used directly: builders and `toByteArray()`, `Order.parseFrom`;
- **reflective mapper** — the application has its own records, and a generic mapper copies them to and from protoc's
  classes by field name.

| ns/op, allocated bytes/op | small (111 B) | | large (775 B) | |
|---|---|---|---|---|
| **write** — generated records | **450 ns** | **835 B** | **4 439 ns** | **7 685 B** |
| write — protobuf-java | 610 ns | 1 048 B | 5 926 ns | 8 952 B |
| write — reflective mapper | 10 261 ns | 10 933 B | 55 608 ns | 70 446 B |
| **read** — generated records | **421 ns** | **824 B** | **3 362 ns** | **6 152 B** |
| read — protobuf-java | 560 ns | 1 128 B | 4 341 ns | 7 877 B |
| read — reflective mapper | 5 972 ns | 9 344 B | 33 978 ns | 52 088 B |

Write is building the value and encoding it; read is decoding into an object. Generated records take 25–26% less time
than protobuf-java to write and 22–25% less to read: fields land in locals and one constructor call, with no builder,
no unknown-field set and no memoized-hash slots, a scratch table sizes each embedded message exactly once, and
decoded collections go into the record without being copied.

The reflective mapper is the one in `benchmark/`, which looks methods up on every call. One that caches them would be
faster, but would still build every protobuf-java message on the way.

protobuf-java wins one case: encoding the *same* message object again (230 ns against 360 small, 2 372 against 3 114
large), because it remembers the size it computed the first time. Keep the `byte[]` if you send one value repeatedly.

Measured with JDK 25 and protobuf-java 4.35.1 on an i7-1355U laptop running on battery, with the full run below pinned
to the performance cores. Compare the rows with each other, not with numbers from another machine.

### Running it yourself

You need JDK 17 or newer and Maven; the build downloads protoc. From the root of the repository:

```sh
mvn -pl benchmark -am package -DskipTests
```

A quick look, about half a minute, good enough to see that it works:

```sh
java -jar benchmark/target/benchmarks.jar code_ -p size=small -f 1 -wi 3 -w 500ms -i 3 -r 500ms
```

The full run behind the table, about four minutes:

```sh
java -jar benchmark/target/benchmarks.jar code_ -f 3 -wi 4 -w 500ms -i 5 -r 500ms -prof gc
```

`code_` is a pattern that picks the encode and decode benchmarks; use `decode_` for the reads alone, or leave it out to
include building the value without encoding it. `-f` is the number of fresh JVMs, and `-prof gc` adds the allocation
columns.

| In the output | In the table |
|---|---|
| `buildAndEncode_*` | write |
| `decode_*` | read |
| `*_records` / `*_protobufJava` / `*_reflectiveMapper` | generated records / protobuf-java / reflective mapper |
| `encode_records`, `encode_protobufJava_memoized` | encoding the same object again |
| `Score`, `Error` | average ns per operation and its margin; lower is better |
| `gc.alloc.rate.norm` | allocated bytes per operation |

For numbers worth quoting, plug a laptop in and leave the machine alone while it runs. If the margins of two rows
overlap, raise `-f` before concluding anything. On a CPU with fast and slow cores, pin the run to the fast ones, for
example `taskset -c 0-3 java -jar ...` on Linux; `lscpu -e` lists each core's maximum speed.

## proto3 coverage

Generated and tested: all 15 scalar types, messages (nested, recursive), `optional`, `repeated` (packed and
unpacked), `map`, enums (open, with `UNRECOGNIZED`), `oneof` as a sealed interface, imports, `java_package`,
`Timestamp`, `Duration` and the wrapper types.

Not supported: unknown-field preservation, `Any`, `Struct`/`Value`/`ListValue`, `FieldMask`, `Empty` (a field of
one of those is a generation error naming it), services, extensions, proto2 `required`/groups, JSON and text
format.

## What it does not do

Converters give you custom types, but two things are out of reach: a record with only *some* of a message's fields (a
projection), and a record whose component names or shape differ from the schema's. The records are generated from the
schema, so a domain model that does not match it is the application's job
to map — the same trade protoc's Java output makes, except these are immutable records with JDK types, no
builders, and about a tenth of the generated code.

## Releasing

Push a tag `vX.Y.Z`. `.github/workflows/release.yml` sets that version, runs the full build with its tests, signs
the artifacts and publishes the parent pom, `protobuf-records-api` and `protobuf-records-generator` to Maven
Central. It then creates a GitHub Release for the tag and, in a job of its own, publishes the Gradle plugin to the
Gradle Plugin Portal. `pom.xml` stays a `-SNAPSHOT` in git. The example and the benchmark are built and tested but
not published.

The workflow reads these secrets from the repository's `deploy` environment:

| Secret | From |
|---|---|
| `MAVEN_CENTRAL_USERNAME`, `MAVEN_CENTRAL_PASSWORD` | a user token from central.sonatype.com |
| `GPG_PRIVATE_KEY`, `GPG_PASSPHRASE` | the signing key, its public half on a keyserver |
| `GRADLE_PUBLISH_KEY`, `GRADLE_PUBLISH_SECRET` | an API key from plugins.gradle.org |

A published version can never be replaced, so to approve each release by hand, give the environment a required
reviewer.
