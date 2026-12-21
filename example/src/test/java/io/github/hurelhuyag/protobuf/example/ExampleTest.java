package io.github.hurelhuyag.protobuf.example;

import io.github.hurelhuyag.protobuf.Proto;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExampleTest {

    /** With --jspecify, what tools and Kotlin see: optional fields and the oneof may be null, nothing else. */
    @Test
    void nullness() {
        assertTrue(Order.class.isAnnotationPresent(NullMarked.class));
        Map<String, Boolean> nullable = new LinkedHashMap<>();
        for (var component : Order.class.getRecordComponents()) {
            nullable.put(component.getName(), component.getAnnotatedType().isAnnotationPresent(Nullable.class));
        }
        assertTrue(nullable.get("shipping"));
        assertTrue(nullable.get("discountPercent"));
        assertTrue(nullable.get("payment"));
        assertFalse(nullable.get("id"));
        assertFalse(nullable.get("customer"));
        assertFalse(nullable.get("lines"));
        assertFalse(nullable.get("attributes"));
    }

    @Test
    void roundTrip() throws IOException {
        Order order = Main.sample();
        assertEquals(order, Proto.decode(Proto.encode(order), Order.class));
    }

    @Test
    void streams() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Proto.encode(out, Main.sample());
        assertEquals(Main.sample(), Proto.decode(new ByteArrayInputStream(out.toByteArray()), Order.class));
    }

    /** Absent fields come back as null (optional) or empty (collections), never as a surprise. */
    @Test
    void absentFields() throws IOException {
        Order minimal = new Order(
            new UUID(0, 0), "", Status.STATUS_UNSPECIFIED, Instant.EPOCH, null, null, null, null,
            ByteBuffer.allocate(0), null
        );
        Order decoded = Proto.decode(Proto.encode(minimal), Order.class);
        assertEquals(minimal, decoded);
        assertNull(decoded.shipping());
        assertNull(decoded.discountPercent());
        assertNull(decoded.payment());
        assertEquals("", decoded.customer());
        assertEquals(Status.STATUS_UNSPECIFIED, decoded.status());
        assertEquals(List.of(), decoded.lines());
        assertEquals(Map.of(), decoded.attributes());
        assertEquals(ByteBuffer.allocate(0), decoded.signature());
    }

    /** The record holds copies: changing the collections it was built from does not change it. */
    @Test
    void collectionsAreCopied() {
        List<Line> lines = new ArrayList<>(List.of(new Line("SKU-1", 1, 100L)));
        Map<String, String> attributes = new HashMap<>(Map.of("gift", "yes"));
        Order order = new Order(
            new UUID(0, 1), "ann", Status.NEW, Instant.EPOCH, null, lines, attributes, null,
            ByteBuffer.allocate(0), null
        );
        lines.clear();
        attributes.clear();
        assertEquals(List.of(new Line("SKU-1", 1, 100L)), order.lines());
        assertEquals(Map.of("gift", "yes"), order.attributes());
    }

    /** Neither a record that was built nor one that was decoded hands out a collection that can be changed. */
    @Test
    void collectionsAreUnmodifiable() throws IOException {
        Order built = new Order(
            new UUID(0, 1), "ann", Status.NEW, Instant.EPOCH, null,
            new ArrayList<>(List.of(new Line("SKU-1", 1, 100L))), new HashMap<>(Map.of("gift", "yes")), null,
            ByteBuffer.allocate(0), null
        );
        for (Order order : List.of(built, Proto.decode(Proto.encode(built), Order.class))) {
            assertThrows(UnsupportedOperationException.class, () -> order.lines().clear());
            assertThrows(UnsupportedOperationException.class, () -> order.attributes().clear());
        }
    }

    /** A map is copied in its own order, so the bytes do not depend on the JVM that wrote them. */
    @Test
    void mapsKeepTheirOrder() throws IOException {
        Map<String, String> attributes = new LinkedHashMap<>();
        for (String key : List.of("zulu", "alpha", "mike", "bravo", "yankee")) attributes.put(key, "");
        Order order = new Order(
            new UUID(0, 1), "ann", Status.NEW, Instant.EPOCH, null, null, attributes, null, ByteBuffer.allocate(0), null
        );
        assertEquals(List.copyOf(attributes.keySet()), List.copyOf(order.attributes().keySet()));
        assertEquals(
            List.copyOf(attributes.keySet()),
            List.copyOf(Proto.decode(Proto.encode(order), Order.class).attributes().keySet())
        );
    }

    /** A field without {@code optional} is required: the record cannot be built without it. */
    @Test
    void requiredFieldRejectsNull() {
        NullPointerException e = assertThrows(NullPointerException.class, () -> new Order(
            null, "ann", Status.NEW, Instant.EPOCH, null, List.of(), Map.of(), null, ByteBuffer.allocate(0), null
        ));
        assertEquals("example.orders.Order.id is not optional", e.getMessage());
    }

    /** Bytes missing a required message field do not decode into a record that breaks its own schema. */
    @Test
    void requiredFieldMissingOnTheWire() {
        NullPointerException e = assertThrows(NullPointerException.class, () -> Proto.decode(
            new byte[0], Order.class
        ));
        assertEquals("example.orders.Order.id is not optional", e.getMessage());
    }

    /** The oneof is a sealed interface: a value carries which member is set, and cannot carry two. */
    @Test
    void oneofIsASealedInterface() throws IOException {
        Order invoice = new Order(
            new UUID(0, 7), "bob", Status.NEW, Instant.EPOCH, null, List.of(), Map.of(), null,
            ByteBuffer.allocate(0), new Order.Payment.InvoiceRef("INV-7")
        );
        Order decoded = Proto.decode(Proto.encode(invoice), Order.class);
        assertEquals("invoice INV-7", Main.describe(decoded.payment()));
        assertTrue(decoded.payment() instanceof Order.Payment.InvoiceRef);
        assertEquals("nothing yet", Main.describe(null));
    }

    /** The build added an interface and an annotation that the schema knows nothing about. */
    @Test
    void customizedFromTheBuild() {
        Identified identified = Main.sample();
        assertEquals(UUID.fromString("123e4567-e89b-12d3-a456-426614174000"), identified.id());
        assertTrue(Order.class.isAnnotationPresent(WireRecord.class));
        assertTrue(io.github.hurelhuyag.protobuf.example.alltypes.Outer.Inner.class.isAnnotationPresent(
            WireRecord.class
        ));
    }

    /** An enum value this build does not know decodes to UNRECOGNIZED instead of failing. */
    @Test
    void unknownEnumValue() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        Proto.encode(bytes, Main.sample());
        bytes.write(new byte[]{(byte) 0x18, (byte) 0x63}); // field 3 (status), varint 99: the last value wins
        assertEquals(Status.UNRECOGNIZED, Proto.decode(bytes.toByteArray(), Order.class).status());
    }
}
