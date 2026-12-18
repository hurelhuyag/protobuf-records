package io.github.hurelhuyag.protobuf.internal;

import java.io.Serializable;
import java.nio.ByteBuffer;
import java.util.AbstractList;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.RandomAccess;
import java.util.Set;

/**
 * What keeps a generated record immutable; called by generated code, not by applications. A record's constructor
 * passes its collections and buffers through here. What an application hands in is copied, since it may keep a
 * reference; what a codec decoded is not, since the codec wrapped it with {@code adopt} and dropped its own. The
 * constructor tells them apart by type: nothing outside this class can create an instance of those wrappers.
 */
public final class ImmutableFields {

    private ImmutableFields() {
    }

    /** An immutable list of the same elements, empty for null; refuses null elements. */
    public static <E> List<E> list(List<E> value) {
        if (value instanceof AdoptedList) return value;
        return value == null ? List.of() : List.copyOf(value);
    }

    /** An immutable map of the same entries in the same order, so that it always encodes to the same bytes. */
    public static <K, V> Map<K, V> map(Map<K, V> value) {
        if (value instanceof AdoptedMap) return value;
        return value == null || value.isEmpty() ? Map.of() : new AdoptedMap<>(new LinkedHashMap<>(value));
    }

    /** A read-only buffer over a copy of the remaining bytes, null for null; the argument is not moved. */
    public static ByteBuffer byteBuffer(ByteBuffer value) {
        if (value == null) return null;
        if (!value.hasRemaining()) return Wire.EMPTY_BUFFER;
        byte[] copy = new byte[value.remaining()];
        value.get(value.position(), copy);
        return ByteBuffer.wrap(copy).asReadOnlyBuffer();
    }

    /** {@link #list} for buffers, which are copied as well. */
    public static List<ByteBuffer> byteBufferList(List<ByteBuffer> value) {
        if (value instanceof AdoptedByteBufferList) return value;
        if (value == null || value.isEmpty()) return List.of();
        ArrayList<ByteBuffer> copy = new ArrayList<>(value.size());
        for (ByteBuffer element : value) copy.add(byteBuffer(Objects.requireNonNull(element)));
        return new AdoptedByteBufferList(copy);
    }

    /** {@link #map} for buffers, which are copied as well. */
    public static <K> Map<K, ByteBuffer> byteBufferMap(Map<K, ByteBuffer> value) {
        if (value instanceof AdoptedByteBufferMap) return value;
        if (value == null || value.isEmpty()) return Map.of();
        LinkedHashMap<K, ByteBuffer> copy = new LinkedHashMap<>(value);
        copy.replaceAll((key, element) -> byteBuffer(element));
        return new AdoptedByteBufferMap<>(copy);
    }

    /** Takes over a list its only owner will not touch again; null for null. */
    public static <E> List<E> adopt(ArrayList<E> value) {
        return value == null ? null : new AdoptedList<>(value);
    }

    /** Takes over a map its only owner will not touch again; null for null. */
    public static <K, V> Map<K, V> adopt(LinkedHashMap<K, V> value) {
        return value == null ? null : new AdoptedMap<>(value);
    }

    /** Takes over a list of buffers over private copies; null for null. */
    public static List<ByteBuffer> adoptByteBuffers(ArrayList<ByteBuffer> value) {
        return value == null ? null : new AdoptedByteBufferList(value);
    }

    /** Takes over a map of buffers over private copies; null for null. */
    public static <K> Map<K, ByteBuffer> adoptByteBuffers(LinkedHashMap<K, ByteBuffer> value) {
        return value == null ? null : new AdoptedByteBufferMap<>(value);
    }

    /** A buffer's content is read-only, its position is not: everyone gets a position of their own. */
    private static ByteBuffer view(ByteBuffer value) {
        return value == null ? null : value.duplicate();
    }

    private static final class AdoptedList<E> extends AbstractList<E> implements RandomAccess, Serializable {

        private static final long serialVersionUID = 1L;

        private final ArrayList<E> elements;

        AdoptedList(ArrayList<E> elements) {
            this.elements = elements;
        }

        @Override
        public E get(int index) {
            return elements.get(index);
        }

        @Override
        public int size() {
            return elements.size();
        }

        @Override
        public Object[] toArray() {
            return elements.toArray();
        }

        @Override
        public <T> T[] toArray(T[] array) {
            return elements.toArray(array);
        }
    }

    private static final class AdoptedMap<K, V> extends AbstractMap<K, V> implements Serializable {

        private static final long serialVersionUID = 1L;

        private final LinkedHashMap<K, V> entries;

        AdoptedMap(LinkedHashMap<K, V> entries) {
            this.entries = entries;
        }

        @Override
        public V get(Object key) {
            return entries.get(key);
        }

        @Override
        public boolean containsKey(Object key) {
            return entries.containsKey(key);
        }

        @Override
        public int size() {
            return entries.size();
        }

        @Override
        public Set<K> keySet() {
            return Collections.unmodifiableSet(entries.keySet());
        }

        @Override
        public Collection<V> values() {
            return Collections.unmodifiableCollection(entries.values());
        }

        @Override
        public Set<Entry<K, V>> entrySet() {
            return Collections.unmodifiableMap(entries).entrySet();
        }
    }

    private static final class AdoptedByteBufferList extends AbstractList<ByteBuffer> implements RandomAccess {

        private final ArrayList<ByteBuffer> elements;

        AdoptedByteBufferList(ArrayList<ByteBuffer> elements) {
            this.elements = elements;
        }

        @Override
        public ByteBuffer get(int index) {
            return view(elements.get(index));
        }

        @Override
        public int size() {
            return elements.size();
        }
    }

    private static final class AdoptedByteBufferMap<K> extends AbstractMap<K, ByteBuffer> {

        private final LinkedHashMap<K, ByteBuffer> entries;

        AdoptedByteBufferMap(LinkedHashMap<K, ByteBuffer> entries) {
            this.entries = entries;
        }

        @Override
        public ByteBuffer get(Object key) {
            return view(entries.get(key));
        }

        @Override
        public boolean containsKey(Object key) {
            return entries.containsKey(key);
        }

        @Override
        public Set<Entry<K, ByteBuffer>> entrySet() {
            return new AbstractSet<>() {
                @Override
                public Iterator<Entry<K, ByteBuffer>> iterator() {
                    Iterator<Entry<K, ByteBuffer>> all = entries.entrySet().iterator();
                    return new Iterator<>() {
                        @Override
                        public boolean hasNext() {
                            return all.hasNext();
                        }

                        @Override
                        public Entry<K, ByteBuffer> next() {
                            Entry<K, ByteBuffer> entry = all.next();
                            return new SimpleImmutableEntry<>(entry.getKey(), view(entry.getValue()));
                        }
                    };
                }

                @Override
                public int size() {
                    return entries.size();
                }
            };
        }
    }
}
