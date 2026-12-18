package io.github.hurelhuyag.protobuf.example;

import io.github.hurelhuyag.protobuf.Proto;
import io.github.hurelhuyag.protobuf.example.alltypes.Blobs;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.nio.ByteBuffer;
import java.nio.ReadOnlyBufferException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Nothing a caller holds, before or after, can change a generated record. */
class ImmutabilityTest {

    @Test
    void buffersAreCopiedWhenARecordIsBuilt() {
        byte[] bytes = {1, 2, 3};
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        Blobs blobs = new Blobs(
            buffer, buffer, new ArrayList<>(List.of(buffer)), new HashMap<>(Map.of("a", buffer)), buffer,
            new Blobs.Choice.Data(buffer)
        );
        Arrays.fill(bytes, (byte) 9);
        buffer.position(2);
        ByteBuffer expected = ByteBuffer.wrap(new byte[]{1, 2, 3});
        assertEquals(new Blobs(
            expected, expected, List.of(expected), Map.of("a", expected), expected, new Blobs.Choice.Data(expected)
        ), blobs);
    }

    /** Decoding reads views of the input to save a copy; none of them may survive in the record. */
    @Test
    void theInputCanBeReusedAfterDecoding() throws IOException {
        ByteBuffer buffer = ByteBuffer.wrap(new byte[]{1, 2, 3});
        Blobs blobs = new Blobs(
            buffer, buffer, List.of(buffer), Map.of("a", buffer), buffer, new Blobs.Choice.Data(buffer)
        );
        byte[] array = Proto.encode(blobs);
        ByteBuffer direct = ByteBuffer.allocateDirect(array.length).put(array).flip();
        Blobs fromDirect = Proto.decode(direct, Blobs.class);
        Blobs fromStream = Proto.decode(new ByteArrayInputStream(array), Blobs.class);
        Blobs fromArray = Proto.decode(array, Blobs.class);
        Arrays.fill(array, (byte) 9);
        direct.put(array);
        assertEquals(blobs, fromArray);
        assertEquals(blobs, fromDirect);
        assertEquals(blobs, fromStream);
    }

    @Test
    void readingABufferDoesNotMoveTheRecords() throws IOException {
        ByteBuffer buffer = ByteBuffer.wrap(new byte[]{1, 2, 3});
        Blobs built = new Blobs(
            buffer, buffer, List.of(buffer), Map.of("a", buffer), buffer, new Blobs.Choice.Data(buffer)
        );
        for (Blobs blobs : List.of(built, Proto.decode(Proto.encode(built), Blobs.class))) {
            List<ByteBuffer> handedOut = new ArrayList<>(List.of(
                blobs.plain(), blobs.maybe(), blobs.wrapped(), ((Blobs.Choice.Data) blobs.choice()).value(),
                blobs.many().get(0), blobs.many().iterator().next(), blobs.byName().get("a"),
                blobs.byName().values().iterator().next(), blobs.byName().entrySet().iterator().next().getValue()
            ));
            for (ByteBuffer each : handedOut) {
                assertThrows(ReadOnlyBufferException.class, () -> each.put(0, (byte) 9));
                assertEquals(1, each.get());
            }
            assertEquals(built, blobs);
            assertEquals(ByteBuffer.wrap(new byte[]{1, 2, 3}), blobs.plain());
            assertThrows(UnsupportedOperationException.class, () -> blobs.many().clear());
            assertThrows(UnsupportedOperationException.class, () -> blobs.byName().clear());
            assertThrows(
                UnsupportedOperationException.class,
                () -> blobs.byName().entrySet().iterator().next().setValue(ByteBuffer.allocate(0))
            );
        }
    }

    @Test
    void absentBuffers() throws IOException {
        Blobs empty = new Blobs(ByteBuffer.allocate(0), null, null, null, null, null);
        assertEquals(0, Proto.encode(empty).length);
        assertEquals(empty, Proto.decode(new byte[0], Blobs.class));
    }

    /** Every way into a decoded collection is closed, not only the obvious one. */
    @Test
    void decodedCollectionsHaveNoBackDoor() throws IOException {
        Order order = Proto.decode(Proto.encode(Main.sample()), Order.class);
        assertThrows(UnsupportedOperationException.class, () -> order.lines().set(0, new Line("x", 1, 1L)));
        Iterator<Line> lines = order.lines().iterator();
        lines.next();
        assertThrows(UnsupportedOperationException.class, lines::remove);
        assertThrows(UnsupportedOperationException.class, () -> order.lines().sort(Comparator.comparing(Line::sku)));
        assertThrows(UnsupportedOperationException.class, () -> order.lines().subList(0, 1).clear());
        assertThrows(UnsupportedOperationException.class, () -> order.lines().removeIf(line -> true));
        assertThrows(UnsupportedOperationException.class, () -> order.attributes().keySet().clear());
        assertThrows(UnsupportedOperationException.class, () -> order.attributes().values().clear());
        assertThrows(UnsupportedOperationException.class, () -> order.attributes().merge("gift", "no", String::concat));
        assertThrows(UnsupportedOperationException.class, () -> order.attributes().replaceAll((k, v) -> ""));
        assertThrows(
            UnsupportedOperationException.class, () -> order.attributes().entrySet().iterator().next().setValue("")
        );
        order.lines().toArray()[0] = null;
        assertEquals(Main.sample(), order);
        assertEquals(Main.sample().hashCode(), order.hashCode());
    }

    /** A record made from another one shares its collections instead of copying them again. */
    @Test
    void immutableCollectionsAreNotCopiedAgain() throws IOException {
        Order order = Proto.decode(Proto.encode(Main.sample()), Order.class);
        Order other = new Order(
            new UUID(0, 1), "bob", Status.NEW, Instant.EPOCH, null, order.lines(), order.attributes(), null,
            ByteBuffer.allocate(0), null
        );
        assertSame(order.lines(), other.lines());
        assertSame(order.attributes(), other.attributes());
    }

    /** A record may be given {@code Serializable} by the build, so its collections have to be. */
    @Test
    void decodedCollectionsAreSerializable() throws Exception {
        Order order = Proto.decode(Proto.encode(Main.sample()), Order.class);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new ObjectOutputStream(out).writeObject(order.attributes());
        assertEquals(
            order.attributes(), new ObjectInputStream(new ByteArrayInputStream(out.toByteArray())).readObject()
        );
    }
}
