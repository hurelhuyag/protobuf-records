package io.github.hurelhuyag.protobuf.benchmark;

import com.google.protobuf.MessageLite;
import io.github.hurelhuyag.protobuf.Proto;
import io.github.hurelhuyag.protobuf.benchmark.records.Order;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;

/**
 * Encode/decode of the same {@code bench.Order} three ways: the generated record codec ("declarative"),
 * protoc-generated protobuf-java messages used directly ("protobufJava"), and an application record carried to and
 * from those messages by reflection ("reflectiveMapper"). The README says how to run it and shows results.
 * <p>
 * The rows to compare are {@code buildAndEncode_*}, from loose values to bytes, and {@code decode_*}, from bytes to
 * an object. {@code encode_declarative} and {@code encode_protobufJava_memoized} encode one object over and over:
 * protobuf-java keeps the size it computed the first time and skips that pass, a record has nowhere to keep it.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 3, time = 2)
@Measurement(iterations = 5, time = 2)
@Fork(1)
@State(Scope.Benchmark)
public class CodecBenchmark {

    /** small: 1 line, no attributes/coupons (~90 bytes). large: 20 lines, 10 attributes, 8 coupons (~1 KB). */
    @Param({"small", "large"})
    public String size;

    Order record;
    io.github.hurelhuyag.protobuf.benchmark.proto.Order message;
    byte[] bytes;
    int lines;
    int attributes;
    int coupons;

    @Setup
    public void setup() throws Exception {
        boolean large = size.equals("large");
        lines = large ? 20 : 1;
        attributes = large ? 10 : 0;
        coupons = large ? 8 : 0;
        record = Workload.record(lines, attributes, coupons);
        message = Workload.message(lines, attributes, coupons);
        bytes = message.toByteArray();
        // both sides must agree on the wire before any number means anything
        if (!Arrays.equals(bytes, Proto.encode(record))) {
            throw new IllegalStateException("encodings differ");
        }
        if (!record.equals(Proto.decode(bytes, Order.class))) {
            throw new IllegalStateException("decode differs");
        }
        if (!Arrays.equals(bytes, buildAndEncode_reflectiveMapper()) || !record.equals(decode_reflectiveMapper())) {
            throw new IllegalStateException("reflective mapper differs");
        }
        System.out.printf("%n# %s payload: %d bytes%n", size, bytes.length);
    }

    @Benchmark
    public Order build_declarative() {
        return Workload.record(lines, attributes, coupons);
    }

    @Benchmark
    public io.github.hurelhuyag.protobuf.benchmark.proto.Order build_protobufJava() {
        return Workload.message(lines, attributes, coupons);
    }

    @Benchmark
    public byte[] buildAndEncode_declarative() {
        return Proto.encode(Workload.record(lines, attributes, coupons));
    }

    @Benchmark
    public byte[] buildAndEncode_protobufJava() {
        return Workload.message(lines, attributes, coupons).toByteArray();
    }

    @Benchmark
    public byte[] buildAndEncode_reflectiveMapper() throws ReflectiveOperationException {
        return ((MessageLite) ReflectiveMapper.toMessage(
            Workload.record(lines, attributes, coupons), io.github.hurelhuyag.protobuf.benchmark.proto.Order.class
        )).toByteArray();
    }

    @Benchmark
    public byte[] encode_declarative() {
        return Proto.encode(record);
    }

    @Benchmark
    public byte[] encode_protobufJava_memoized() {
        return message.toByteArray();
    }

    @Benchmark
    public Order decode_declarative() throws IOException {
        return Proto.decode(bytes, Order.class);
    }

    @Benchmark
    public io.github.hurelhuyag.protobuf.benchmark.proto.Order decode_protobufJava() throws IOException {
        return io.github.hurelhuyag.protobuf.benchmark.proto.Order.parseFrom(bytes);
    }

    @Benchmark
    public Order decode_reflectiveMapper() throws IOException, ReflectiveOperationException {
        return (Order) ReflectiveMapper.toRecord(
            io.github.hurelhuyag.protobuf.benchmark.proto.Order.parseFrom(bytes), Order.class
        );
    }
}
