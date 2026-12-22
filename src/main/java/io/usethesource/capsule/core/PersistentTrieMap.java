/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import java.text.DecimalFormat;
import java.util.AbstractCollection;
import java.util.AbstractSet;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.Iterator;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;

import io.usethesource.capsule.StableHashCode;
import io.usethesource.capsule.annotation.VisibleForTesting;
import io.usethesource.capsule.core.trie.ArrayView;
import io.usethesource.capsule.core.trie.MapNode;
import io.usethesource.capsule.core.trie.MapNodeResult;

import static io.usethesource.capsule.util.collection.AbstractSpecialisedImmutableMap.entryOf;

/**
 * Persistent hash map, as a compressed hash-array mapped prefix tree (CHAMP). Keys and values can
 * be {@code null}, with hash code 0. A {@code null} key shares its path in the trie with the other
 * keys of hash code 0, for example {@code 0} and the empty string.
 *
 * <p>Hash code and equality costs for a map of {@code n} entries:
 * <ul>
 *   <li>{@code hashCode}: O(1) if every value has a stable hash code (see below). The map and
 *       its transient builder then cache the hash code, and each edit updates it. Otherwise
 *       each call computes the hash code from all entries, in O(n). So the result shows a
 *       change of a value.
 *   <li>{@code equals}: between two maps of this class, or two of their transient builders, it
 *       returns {@code false} in O(1) if both cache different hash codes. Otherwise it compares
 *       the entries. Between two such operands, it skips each subtree that both hold. So two
 *       versions of one map compare in time that depends on the subtrees that they do not
 *       share. Two maps built separately compare in O(n). If their {@code n} keys have equal
 *       hash codes, the comparison takes time quadratic in {@code n}.
 *   <li>{@code __put}, {@code __remove}, {@code __putAll} and {@code __mergeAll} call
 *       {@code hashCode} on a value that they add or remove only if that value has a stable
 *       hash code. A {@link PersistentRelaxedVector} value is the exception. If nothing called
 *       {@code hashCode} on that vector before, the edit calls it, to decide whether the vector
 *       has a stable hash code.
 * </ul>
 *
 * <p>A value has a stable hash code if one of these holds:
 * <ul>
 *   <li>It is {@code null}.
 *   <li>It is an enum constant.
 *   <li>Its class uses the {@code hashCode} and {@code equals} methods of {@link Object}, as
 *       arrays do.
 *   <li>Its class is exactly {@code String}, a boxed primitive type, {@code BigInteger},
 *       {@code BigDecimal}, {@code UUID} or {@link PersistentTrieSet}.
 *   <li>Its class is exactly one of the {@code java.time} classes {@code Instant},
 *       {@code Duration}, {@code Period}, {@code LocalDate}, {@code LocalTime},
 *       {@code LocalDateTime}, {@code OffsetTime}, {@code OffsetDateTime}, {@code ZonedDateTime},
 *       {@code ZoneOffset}, {@code Year}, {@code YearMonth} or {@code MonthDay}.
 *   <li>Its class implements {@link StableHashCode}.
 *   <li>It is a {@link PersistentRelaxedVector} whose elements all have stable hash codes.
 *   <li>It is a map of this class whose values all have stable hash codes.
 * </ul>
 * The cached hash code also uses the hash code of each key. As in any hash map, the hash code
 * of a key must not change while the key is in the map.
 *
 * <p>A map serializes through the nested proxy class {@code PersistentTrieMap$SerializationProxy}.
 * The serialized form is format 1, and later releases read streams of format 1. The proxy writes
 * the format version 1 and the size as {@code int}s. Then it writes each key and its value in
 * iteration order through {@code writeObject}. The stream holds no hash codes and no trie nodes.
 * Writing a subclass of this class, or the transient that {@link #asTransient()} returns, throws
 * {@link java.io.NotSerializableException}.
 *
 * <p>The reading JVM computes the hash codes again, so a read in another JVM finds keys with
 * identity hash codes, for example enum constants. For equal keys in the stream, for example
 * mutable keys that became equal, the map keeps the first key and the last value. The empty map
 * reads back as the instance that {@link #of()} returns. Reading throws
 * {@link java.io.InvalidObjectException} for a stream that:
 * <ul>
 *   <li>has another format version,
 *   <li>has a negative size,
 *   <li>names this class.
 * </ul>
 * Earlier releases wrote streams that name this class. To migrate such a stream, read it with the
 * release that wrote it, then write its content as a {@code java.util} collection.
 *
 * <p>A key or value that refers back to its map reads back with a reference to the proxy in place
 * of the map. Reading throws {@link ClassCastException} if the field that holds this reference has
 * a type other than {@code Object} or {@code java.io.Serializable}. If an array holds this
 * reference, reading throws {@link ArrayStoreException} for any other component type.
 *
 * <p>Reading calls {@code hashCode} on each key and can call {@code equals} on it, as
 * {@link java.util.HashMap} does. Unlike {@code HashMap}, it also calls {@code hashCode} on each
 * value that has a stable hash code, and on each {@link PersistentRelaxedVector} value, which
 * calls {@code hashCode} on each of its elements. These methods can use a field that the stream
 * restores only after the map, for example in a cycle through the map. Reading can then throw
 * {@link NullPointerException}. If the methods do not throw, the map can keep only one of two keys
 * that are not equal. It can also fail to find a key, and its {@code equals} method can return
 * {@code false} for a map with the same entries.
 *
 * <p>Reading {@code n} keys with equal hash codes takes time quadratic in {@code n}, as putting
 * them does. To limit the time to read a stream from an untrusted source, limit the number of bytes
 * that reading takes from it. The time can grow with the square of that limit. A
 * {@link java.io.ObjectInputFilter} can also limit the number of objects or bytes. The filter does
 * not run for strings. So for a map whose keys and values are strings, the filter can reject the
 * stream only after the whole read.
 */
public class PersistentTrieMap<K, V> implements io.usethesource.capsule.Map.Immutable<K, V>,
    java.io.Serializable {

  private static final long serialVersionUID = 42L;

  private static final java.io.ObjectStreamField[] serialPersistentFields = {};

  private static final CompactMapNode EMPTY_NODE = new BitmapIndexedMapNode<>(null, (0), (0),
      new Object[]{});

  private static final PersistentTrieMap EMPTY_MAP = new PersistentTrieMap(EMPTY_NODE, 0, 0, 0);

  private static final boolean DEBUG = false;

  static final Object NOT_FOUND = new Object();

  private final AbstractMapNode<K, V> rootNode;
  // The sum of key.hashCode() ^ value.hashCode() over the entries whose value has a stable hash
  // code, with 0 as the hash code of null.
  private final int cachedHashCode;
  private final int cachedSize;
  private final int unstableValueCount;

  PersistentTrieMap(AbstractMapNode<K, V> rootNode, int cachedHashCode, int cachedSize,
      int unstableValueCount) {
    this.rootNode = rootNode;
    this.cachedHashCode = cachedHashCode;
    this.cachedSize = cachedSize;
    this.unstableValueCount = unstableValueCount;
    if (DEBUG) {
      assert checkHashCodeAndSize(cachedHashCode, cachedSize, unstableValueCount);
    }
  }

  private Object writeReplace() {
    return new SerializationProxy(this);
  }

  private void writeObject(java.io.ObjectOutputStream out) throws java.io.IOException {
    throw new java.io.NotSerializableException(getClass().getName());
  }

  private void readObject(java.io.ObjectInputStream in) throws java.io.InvalidObjectException {
    throw releasedFormRejected();
  }

  private void readObjectNoData() throws java.io.InvalidObjectException {
    throw releasedFormRejected();
  }

  private java.io.InvalidObjectException releasedFormRejected() {
    return new java.io.InvalidObjectException("This release cannot read a stream that names the "
        + "class " + getClass().getName() + ". A prior release wrote this stream. Deserialize it "
        + "with the release that serialized it, then write its content as a java.util "
        + "collection.");
  }

  private static final class SerializationProxy implements java.io.Serializable {

    private static final long serialVersionUID = 1L;

    private static final int FORMAT_VERSION = 1;

    private transient io.usethesource.capsule.Map.Immutable<?, ?> map;

    SerializationProxy(io.usethesource.capsule.Map.Immutable<?, ?> map) {
      this.map = map;
    }

    private void writeObject(java.io.ObjectOutputStream out) throws java.io.IOException {
      out.defaultWriteObject();
      out.writeInt(FORMAT_VERSION);
      out.writeInt(map.size());
      for (Iterator<? extends Map.Entry<?, ?>> it = map.entryIterator(); it.hasNext(); ) {
        final Map.Entry<?, ?> entry = it.next();
        out.writeObject(entry.getKey());
        out.writeObject(entry.getValue());
      }
    }

    private void readObject(java.io.ObjectInputStream in)
        throws java.io.IOException, ClassNotFoundException {
      in.defaultReadObject();
      final int version = in.readInt();
      if (version != FORMAT_VERSION) {
        throw new java.io.InvalidObjectException(
            "Unsupported serialized map format version " + version);
      }
      final int size = in.readInt();
      if (size < 0) {
        throw new java.io.InvalidObjectException("Negative serialized map size " + size);
      }
      final io.usethesource.capsule.Map.Transient<Object, Object> builder =
          PersistentTrieMap.transientOf();
      for (int i = 0; i < size; i++) {
        final Object key = in.readObject();
        final Object value = in.readObject();
        builder.__put(key, value);
      }
      map = size == 0 ? PersistentTrieMap.of() : builder.freeze();
    }

    private Object readResolve() {
      return map;
    }
  }

  public static final <K, V> io.usethesource.capsule.Map.Immutable<K, V> of() {
    return PersistentTrieMap.EMPTY_MAP;
  }

  public static final <K, V> io.usethesource.capsule.Map.Immutable<K, V> of(
      Object... keyValuePairs) {
    if (keyValuePairs.length % 2 != 0) {
      throw new IllegalArgumentException("Length of argument list is uneven: no key/value pairs.");
    }

    io.usethesource.capsule.Map.Immutable<K, V> result = PersistentTrieMap.EMPTY_MAP;

    for (int i = 0; i < keyValuePairs.length; i += 2) {
      final K key = (K) keyValuePairs[i];
      final V val = (V) keyValuePairs[i + 1];

      result = result.__put(key, val);
    }

    return result;
  }

  public static final <K, V> io.usethesource.capsule.Map.Transient<K, V> transientOf() {
    return PersistentTrieMap.EMPTY_MAP.asTransient();
  }

  public static final <K, V> io.usethesource.capsule.Map.Transient<K, V> transientOf(
      Object... keyValuePairs) {
    if (keyValuePairs.length % 2 != 0) {
      throw new IllegalArgumentException("Length of argument list is uneven: no key/value pairs.");
    }

    final io.usethesource.capsule.Map.Transient<K, V> result = PersistentTrieMap.EMPTY_MAP
        .asTransient();

    for (int i = 0; i < keyValuePairs.length; i += 2) {
      final K key = (K) keyValuePairs[i];
      final V val = (V) keyValuePairs[i + 1];

      result.__put(key, val);
    }

    return result;
  }

  private boolean checkHashCodeAndSize(final int targetHash, final int targetSize,
      final int targetUnstableValueCount) {
    return new EntryTally(rootNode).matches(targetHash, targetSize, targetUnstableValueCount);
  }

  static boolean hasStableHashCode(final Object value) {
    return value == null || hasStableHashCode(value, value.getClass());
  }

  static boolean hasStableHashCode(final Object value, final Class<?> type) {
    if (StableHashCodes.isDecidedPerInstance(type)) {
      return StableHashCodes.isStableInstance(value);
    }
    return StableHashCodes.isStableClass(type);
  }

  private static <K, V> void recordReplacedValue(final MapNodeResult<K, V> details, final V value) {
    if (details.storedValuesHaveStableHashCodes() || hasStableHashCode(value)) {
      details.updated(value, (value == null ? 0 : value.hashCode()));
    } else {
      details.updatedWithoutHash(value);
    }
  }

  private static int entriesHashCode(final AbstractMapNode<?, ?> node) {
    int hash = 0;
    final int payloadArity = node.payloadArity();
    for (int i = 0; i < payloadArity; i++) {
      final Object key = node.getKey(i);
      final Object val = node.getValue(i);
      hash += (key == null ? 0 : key.hashCode()) ^ (val == null ? 0 : val.hashCode());
    }
    final int nodeArity = node.nodeArity();
    for (int i = 0; i < nodeArity; i++) {
      hash += entriesHashCode(node.getNode(i));
    }
    return hash;
  }

  private static final class EntryTally {

    private int stableHashCode;
    private int size;
    private int unstableValueCount;

    EntryTally(final AbstractMapNode<?, ?> rootNode) {
      add(rootNode);
    }

    private void add(final AbstractMapNode<?, ?> node) {
      final int payloadArity = node.payloadArity();
      for (int i = 0; i < payloadArity; i++) {
        final Object key = node.getKey(i);
        final Object val = node.getValue(i);
        if (hasStableHashCode(val)) {
          stableHashCode += (key == null ? 0 : key.hashCode()) ^ (val == null ? 0 : val.hashCode());
        } else {
          unstableValueCount += 1;
        }
        size += 1;
      }
      final int nodeArity = node.nodeArity();
      for (int i = 0; i < nodeArity; i++) {
        add(node.getNode(i));
      }
    }

    boolean matches(final int targetHash, final int targetSize,
        final int targetUnstableValueCount) {
      return stableHashCode == targetHash && size == targetSize
          && unstableValueCount == targetUnstableValueCount;
    }
  }

  @Override
  public boolean containsKey(final Object o) {
    try {
      final K key = (K) o;
      if (key == null) {
        return rootNode.containsKey(null, 0, 0);
      }
      return rootNode.containsKey(key, key.hashCode(), 0);
    } catch (ClassCastException unused) {
      return false;
    }
  }

  @Override
  public boolean containsValue(final Object o) {
    for (Iterator<V> iterator = valueIterator(); iterator.hasNext(); ) {
      if (Objects.equals(iterator.next(), o)) {
        return true;
      }
    }
    return false;
  }

  @Override
  public V get(final Object o) {
    try {
      final K key = (K) o;
      final Object result =
          key == null
              ? rootNode.findValue(null, 0, 0)
              : rootNode.findValue(key, key.hashCode(), 0);
      return result == NOT_FOUND ? null : (V) result;
    } catch (ClassCastException unused) {
      return null;
    }
  }

  @Override
  public io.usethesource.capsule.Map.Immutable<K, V> __put(final K key, final V val) {
    final int keyHash = key == null ? 0 : key.hashCode();
    final MapNodeResult<K, V> details = MapNodeResult.unchanged(unstableValueCount == 0);

    final AbstractMapNode<K, V> newRootNode = rootNode.updated(null, key, val,
        keyHash, 0, details);

    if (details.isModified()) {
      if (details.hasReplacedValue()) {

        int hash = cachedHashCode;
        int unstable = unstableValueCount;
        if (details.hasReplacedValueHash()) {
          hash -= keyHash ^ details.getReplacedValueHash();
        } else {
          unstable -= 1;
        }
        if (hasStableHashCode(val)) {
          hash += keyHash ^ (val == null ? 0 : val.hashCode());
        } else {
          unstable += 1;
        }
        return new PersistentTrieMap<K, V>(newRootNode, hash, cachedSize, unstable);
      }

      if (hasStableHashCode(val)) {
        return new PersistentTrieMap<K, V>(newRootNode,
            cachedHashCode + ((keyHash ^ (val == null ? 0 : val.hashCode()))), cachedSize + 1,
                unstableValueCount);
      }
      return new PersistentTrieMap<K, V>(newRootNode, cachedHashCode, cachedSize + 1,
          unstableValueCount + 1);
    }

    return this;
  }

  @Override
  public io.usethesource.capsule.Map.Immutable<K, V> __putAll(
      final Map<? extends K, ? extends V> map) {
    final PersistentTrieMap<K, V> trie = trieOperand(map);
    if (trie != null) {
      return TrieMapOverlay.putAll(this, trie);
    }

    final io.usethesource.capsule.Map.Transient<K, V> tmpTransient = this.asTransient();
    if (tmpTransient.__putAll(map)) {
      return tmpTransient.freeze();
    } else {
      return this;
    }
  }

  @Override
  public io.usethesource.capsule.Map.Immutable<K, V> __mergeAll(
      final Map<? extends K, ? extends V> incoming,
      final BiFunction<? super V, ? super V, ? extends V> resolver) {
    Objects.requireNonNull(incoming, "incoming");
    Objects.requireNonNull(resolver, "resolver");
    if (getClass() != PersistentTrieMap.class) {
      return io.usethesource.capsule.Map.Immutable.super.__mergeAll(incoming, resolver);
    }

    PersistentTrieMap<K, V> trie = trieOperand(incoming);
    if (trie == null) {
      if (incoming.isEmpty()) {
        return this;
      }
      trie = copyOfDistinctEntries(incoming);
    }
    return TrieMapOverlay.mergeAll(this, trie, resolver);
  }

  // A map with equal keys, such as an IdentityHashMap, has no unambiguous merge. The copy rejects
  // it before the resolver runs.
  private static <K, V> PersistentTrieMap<K, V> copyOfDistinctEntries(
      final Map<? extends K, ? extends V> map) {
    final io.usethesource.capsule.Map.Transient<K, V> entries = transientOf();
    map.forEach((key, value) -> {
      final int sizeBefore = entries.size();
      entries.__put(key, value);
      if (entries.size() == sizeBefore) {
        throw new IllegalArgumentException("incoming keys must be distinct under equals");
      }
    });
    return (PersistentTrieMap<K, V>) entries.freeze();
  }

  // Only exact tries take the structural path: a subclass could redefine its mappings.
  @SuppressWarnings("unchecked")
  private PersistentTrieMap<K, V> trieOperand(final Map<? extends K, ? extends V> map) {
    if (getClass() != PersistentTrieMap.class || map.getClass() != PersistentTrieMap.class) {
      return null;
    }
    return (PersistentTrieMap<K, V>) map;
  }

  @Override
  public io.usethesource.capsule.Map.Immutable<K, V> __remove(final K key) {
    final int keyHash = key == null ? 0 : key.hashCode();
    final MapNodeResult<K, V> details = MapNodeResult.unchanged(unstableValueCount == 0);

    final AbstractMapNode<K, V> newRootNode = rootNode.removed(null, key,
        keyHash, 0, details);

    if (details.isModified()) {
      assert details.hasReplacedValue();
      if (details.hasReplacedValueHash()) {
        return new PersistentTrieMap<K, V>(newRootNode,
            cachedHashCode - ((keyHash ^ details.getReplacedValueHash())), cachedSize - 1,
            unstableValueCount);
      }
      return new PersistentTrieMap<K, V>(newRootNode, cachedHashCode, cachedSize - 1,
          unstableValueCount - 1);
    }

    return this;
  }

  @Override
  public V put(final K key, final V val) {
    throw new UnsupportedOperationException();
  }

  @Override
  public void putAll(final Map<? extends K, ? extends V> m) {
    throw new UnsupportedOperationException();
  }

  @Override
  public void clear() {
    throw new UnsupportedOperationException();
  }

  @Override
  public V remove(final Object key) {
    throw new UnsupportedOperationException();
  }

  @Override
  public int size() {
    return cachedSize;
  }

  @Override
  public boolean isEmpty() {
    return cachedSize == 0;
  }

  @Override
  public Iterator<K> keyIterator() {
    return new MapKeyIterator<>(rootNode);
  }

  @Override
  public Iterator<V> valueIterator() {
    return new MapValueIterator<>(rootNode);
  }

  @Override
  public Iterator<Map.Entry<K, V>> entryIterator() {
    return new MapEntryIterator<>(rootNode);
  }

  @Override
  public Set<K> keySet() {
    Set<K> keySet = null;

    if (keySet == null) {
      keySet = new AbstractSet<K>() {
        @Override
        public Iterator<K> iterator() {
          return PersistentTrieMap.this.keyIterator();
        }

        @Override
        public int size() {
          return PersistentTrieMap.this.size();
        }

        @Override
        public boolean isEmpty() {
          return PersistentTrieMap.this.isEmpty();
        }

        @Override
        public void clear() {
          PersistentTrieMap.this.clear();
        }

        @Override
        public boolean contains(Object k) {
          return PersistentTrieMap.this.containsKey(k);
        }
      };
    }

    return keySet;
  }

  @Override
  public Collection<V> values() {
    Collection<V> values = null;

    if (values == null) {
      values = new AbstractCollection<V>() {
        @Override
        public Iterator<V> iterator() {
          return PersistentTrieMap.this.valueIterator();
        }

        @Override
        public int size() {
          return PersistentTrieMap.this.size();
        }

        @Override
        public boolean isEmpty() {
          return PersistentTrieMap.this.isEmpty();
        }

        @Override
        public void clear() {
          PersistentTrieMap.this.clear();
        }

        @Override
        public boolean contains(Object v) {
          return PersistentTrieMap.this.containsValue(v);
        }
      };
    }

    return values;
  }

  @Override
  public Set<java.util.Map.Entry<K, V>> entrySet() {
    Set<java.util.Map.Entry<K, V>> entrySet = null;

    if (entrySet == null) {
      entrySet = new AbstractSet<java.util.Map.Entry<K, V>>() {
        @Override
        public Iterator<java.util.Map.Entry<K, V>> iterator() {
          return new Iterator<Map.Entry<K, V>>() {
            private final Iterator<Map.Entry<K, V>> i = entryIterator();

            @Override
            public boolean hasNext() {
              return i.hasNext();
            }

            @Override
            public Map.Entry<K, V> next() {
              return i.next();
            }

            @Override
            public void remove() {
              i.remove();
            }
          };
        }

        @Override
        public int size() {
          return PersistentTrieMap.this.size();
        }

        @Override
        public boolean isEmpty() {
          return PersistentTrieMap.this.isEmpty();
        }

        @Override
        public void clear() {
          PersistentTrieMap.this.clear();
        }

        @Override
        public boolean contains(Object k) {
          return PersistentTrieMap.this.containsKey(k);
        }
      };
    }

    return entrySet;
  }

  @Override
  public boolean equals(final Object other) {
    if (other == this) {
      return true;
    }
    if (other == null) {
      return false;
    }

    if (other instanceof PersistentTrieMap) {
      PersistentTrieMap<?, ?> that = (PersistentTrieMap<?, ?>) other;

      if (this.cachedSize != that.cachedSize) {
        return false;
      }

      if (this.unstableValueCount == 0 && that.unstableValueCount == 0
          && this.cachedHashCode != that.cachedHashCode) {
        return false;
      }

      return rootNode.equals(that.rootNode);
    } else if (other instanceof Map) {
      Map that = (Map) other;

      if (this.size() != that.size()) {
        return false;
      }

      for (
          Iterator<Map.Entry> it = that.entrySet().iterator(); it.hasNext(); ) {
        Map.Entry entry = it.next();

        try {
          final K key = (K) entry.getKey();
          final Object result = rootNode.findValue(key, key == null ? 0 : key.hashCode(), 0);

          if (result == NOT_FOUND) {
            return false;
          } else {
            final V val = (V) entry.getValue();

            if (!Objects.equals(result, val)) {
              return false;
            }
          }
        } catch (ClassCastException unused) {
          return false;
        }
      }

      return true;
    }

    return false;
  }

  @Override
  public int hashCode() {
    return unstableValueCount == 0 ? cachedHashCode : entriesHashCode(rootNode);
  }

  boolean hasCachedHashCode() {
    return unstableValueCount == 0;
  }

  int stableEntriesHashCode() {
    return cachedHashCode;
  }

  int unstableValueCount() {
    return unstableValueCount;
  }

  @Override
  public String toString() {
    String body = entrySet().stream()
        .map(entry -> String.format("%s: %s", entry.getKey(), entry.getValue()))
        .reduce((left, right) -> String.join(", ", left, right))
        .orElse("");
    return String.format("{%s}", body);
  }

  @Override
  public boolean isTransientSupported() {
    return true;
  }

  @Override
  public io.usethesource.capsule.Map.Transient<K, V> asTransient() {
    return new TransientTrieMap<K, V>(this);
  }

  protected AbstractMapNode<K, V> getRootNode() {
    return rootNode;
  }

  // Shares the key array of a collision node for TrieMapOverlay.
  static <K, V> CompactMapNode<K, V> collisionNodeWithValues(
      final CompactMapNode<K, V> node, final V[] vals) {
    final HashCollisionMapNode<K, V> collisions = (HashCollisionMapNode<K, V>) node;
    return new HashCollisionMapNode<>(collisions.hash, collisions.keys, vals);
  }

  /*
   * For analysis purposes only.
   */
  protected Iterator<AbstractMapNode<K, V>> nodeIterator() {
    return new TrieMapNodeIterator<>(rootNode);
  }

  /*
   * For analysis purposes only.
   */
  protected int getNodeCount() {
    final Iterator<AbstractMapNode<K, V>> it = nodeIterator();
    int sumNodes = 0;

    for (; it.hasNext(); it.next()) {
      sumNodes += 1;
    }

    return sumNodes;
  }

  /*
   * For analysis purposes only. Payload X Node
   */
  protected int[][] arityCombinationsHistogram() {
    final Iterator<AbstractMapNode<K, V>> it = nodeIterator();
    final int[][] sumArityCombinations = new int[33][33];

    while (it.hasNext()) {
      final AbstractMapNode<K, V> node = it.next();
      sumArityCombinations[node.payloadArity()][node.nodeArity()] += 1;
    }

    return sumArityCombinations;
  }

  /*
   * For analysis purposes only.
   */
  protected int[] arityHistogram() {
    final int[][] sumArityCombinations = arityCombinationsHistogram();
    final int[] sumArity = new int[33];

    final int maxArity = 32; // TODO: factor out constant

    for (int j = 0; j <= maxArity; j++) {
      for (int maxRestArity = maxArity - j, k = 0; k <= maxRestArity - j; k++) {
        sumArity[j + k] += sumArityCombinations[j][k];
      }
    }

    return sumArity;
  }

  /*
   * For analysis purposes only.
   */
  public void printStatistics() {
    final int[][] sumArityCombinations = arityCombinationsHistogram();
    final int[] sumArity = arityHistogram();
    final int sumNodes = getNodeCount();

    final int[] cumsumArity = new int[33];
    for (int cumsum = 0, i = 0; i < 33; i++) {
      cumsum += sumArity[i];
      cumsumArity[i] = cumsum;
    }

    final float threshhold = 0.01f; // for printing results
    for (int i = 0; i < 33; i++) {
      float arityPercentage = (float) (sumArity[i]) / sumNodes;
      float cumsumArityPercentage = (float) (cumsumArity[i]) / sumNodes;

      if (arityPercentage != 0 && arityPercentage >= threshhold) {
        // details per level
        StringBuilder bldr = new StringBuilder();
        int max = i;
        for (int j = 0; j <= max; j++) {
          for (int k = max - j; k <= max - j; k++) {
            float arityCombinationsPercentage = (float) (sumArityCombinations[j][k]) / sumNodes;

            if (arityCombinationsPercentage != 0 && arityCombinationsPercentage >= threshhold) {
              bldr.append(String.format("%d/%d: %s, ", j, k,
                  new DecimalFormat("0.00%").format(arityCombinationsPercentage)));
            }
          }
        }
        final String detailPercentages = bldr.toString();

        // overview
        System.out.println(String.format("%2d: %s\t[cumsum = %s]\t%s", i,
            new DecimalFormat("0.00%").format(arityPercentage),
            new DecimalFormat("0.00%").format(cumsumArityPercentage), detailPercentages));
      }
    }
  }

  // TODO: support {@code Iterable} interface like AbstractSetNode
  protected static abstract class AbstractMapNode<K, V> implements
      MapNode<K, V, AbstractMapNode<K, V>> {

    abstract Object findValue(final K key, final int keyHash, final int shift);

    static final int TUPLE_LENGTH = 2;

    static final <T> boolean isAllowedToEdit(AtomicReference<?> x, AtomicReference<?> y) {
      return x != null && y != null && (x == y || x.get() == y.get());
    }

    @Override
    public <T> ArrayView<T> dataArray(final int category, final int component) {
      if (category == 0) {
        switch (component) {
          case 0:
            return categoryArrayView0();
          case 1:
            return categoryArrayView1();
        }
      }
      throw new IllegalArgumentException("Category %i component %i is not supported.");
    }

    private <T> ArrayView<T> categoryArrayView0() {
      return new ArrayView<T>() {
        @Override
        public int size() {
          return payloadArity();
        }

        @Override
        public T get(int index) {
          return (T) getKey(index);
        }
      };
    }

    private <T> ArrayView<T> categoryArrayView1() {
      return new ArrayView<T>() {
        @Override
        public int size() {
          return payloadArity();
        }

        @Override
        public T get(int index) {
          return (T) getValue(index);
        }
      };
    }

    @Override
    public abstract ArrayView<AbstractMapNode<K, V>> nodeArray();

    abstract boolean hasNodes();

    abstract int nodeArity();

    abstract AbstractMapNode<K, V> getNode(final int index);

    @Deprecated
    Iterator<? extends AbstractMapNode<K, V>> nodeIterator() {
      return new Iterator<AbstractMapNode<K, V>>() {

        int nextIndex = 0;
        final int nodeArity = AbstractMapNode.this.nodeArity();

        @Override
        public void remove() {
          throw new UnsupportedOperationException();
        }

        @Override
        public AbstractMapNode<K, V> next() {
          if (!hasNext()) {
            throw new NoSuchElementException();
          }
          return AbstractMapNode.this.getNode(nextIndex++);
        }

        @Override
        public boolean hasNext() {
          return nextIndex < nodeArity;
        }
      };
    }

    abstract boolean hasPayload();

    abstract int payloadArity();

    abstract K getKey(final int index);

    abstract V getValue(final int index);

    abstract Map.Entry<K, V> getKeyValueEntry(final int index);

    @Deprecated
    abstract boolean hasSlots();

    abstract int slotArity();

    abstract Object getSlot(final int index);

    /**
     * The arity of this trie node (i.e. number of values and nodes stored on this level).
     *
     * @return sum of nodes and values stored within
     */

    int arity() {
      return payloadArity() + nodeArity();
    }

    int size() {
      final Iterator<K> it = new MapKeyIterator<>(this);

      int size = 0;
      while (it.hasNext()) {
        size += 1;
        it.next();
      }

      return size;
    }
  }

  protected static abstract class CompactMapNode<K, V> extends AbstractMapNode<K, V> {

    static final int HASH_CODE_LENGTH = 32;

    static final int BIT_PARTITION_SIZE = 5;
    static final int BIT_PARTITION_MASK = 0b11111;

    static final int mask(final int keyHash, final int shift) {
      return (keyHash >>> shift) & BIT_PARTITION_MASK;
    }

    static final int bitpos(final int mask) {
      return 1 << mask;
    }

    abstract int nodeMap();

    abstract int dataMap();

    @Override
    abstract CompactMapNode<K, V> getNode(final int index);

    boolean nodeInvariant() {
      boolean inv1 = (size() - payloadArity() >= 2 * (arity() - payloadArity()));
      boolean inv2 = (this.arity() == 0) ? sizePredicate() == SIZE_EMPTY : true;
      boolean inv3 =
          (this.arity() == 1 && payloadArity() == 1) ? sizePredicate() == SIZE_ONE : true;
      boolean inv4 = (this.arity() >= 2) ? sizePredicate() == SIZE_MORE_THAN_ONE : true;

      boolean inv5 = (this.nodeArity() >= 0) && (this.payloadArity() >= 0)
          && ((this.payloadArity() + this.nodeArity()) == this.arity());

      return inv1 && inv2 && inv3 && inv4 && inv5;
    }

    abstract CompactMapNode<K, V> copyAndSetValue(final AtomicReference<Thread> mutator,
        final int bitpos, final V val);

    abstract CompactMapNode<K, V> copyAndInsertValue(final AtomicReference<Thread> mutator,
        final int bitpos, final K key, final V val);

    abstract CompactMapNode<K, V> copyAndRemoveValue(final AtomicReference<Thread> mutator,
        final int bitpos);

    abstract CompactMapNode<K, V> copyAndSetNode(final AtomicReference<Thread> mutator,
        final int bitpos, final AbstractMapNode<K, V> node);

    abstract CompactMapNode<K, V> copyAndMigrateFromInlineToNode(
        final AtomicReference<Thread> mutator, final int bitpos, final AbstractMapNode<K, V> node);

    abstract CompactMapNode<K, V> copyAndMigrateFromNodeToInline(
        final AtomicReference<Thread> mutator, final int bitpos, final AbstractMapNode<K, V> node);

    static final <K, V> CompactMapNode<K, V> mergeTwoKeyValPairs(final K key0, final V val0,
        final int keyHash0, final K key1, final V val1, final int keyHash1, final int shift) {
      assert !Objects.equals(key0, key1);

      if (shift >= HASH_CODE_LENGTH) {
        // throw new
        // IllegalStateException("Hash collision not yet fixed.");
        return new HashCollisionMapNode<>(keyHash0, (K[]) new Object[]{key0, key1},
            (V[]) new Object[]{val0, val1});
      }

      final int mask0 = mask(keyHash0, shift);
      final int mask1 = mask(keyHash1, shift);

      if (mask0 != mask1) {
        // both nodes fit on same level
        final int dataMap = bitpos(mask0) | bitpos(mask1);

        if (mask0 < mask1) {
          return nodeOf(null, (0), dataMap, new Object[]{key0, val0, key1, val1});
        } else {
          return nodeOf(null, (0), dataMap, new Object[]{key1, val1, key0, val0});
        }
      } else {
        final CompactMapNode<K, V> node = mergeTwoKeyValPairs(key0, val0, keyHash0, key1, val1,
            keyHash1, shift + BIT_PARTITION_SIZE);
        // values fit on next level

        final int nodeMap = bitpos(mask0);
        return nodeOf(null, nodeMap, (0), new Object[]{node});
      }
    }

    static final <K, V> CompactMapNode<K, V> nodeOf(final AtomicReference<Thread> mutator,
        final int nodeMap, final int dataMap, final Object[] nodes) {
      return new BitmapIndexedMapNode<>(mutator, nodeMap, dataMap, nodes);
    }

    static final <K, V> CompactMapNode<K, V> nodeOf(AtomicReference<Thread> mutator) {
      return EMPTY_NODE;
    }

    static final <K, V> CompactMapNode<K, V> nodeOf(AtomicReference<Thread> mutator,
        final int nodeMap, final int dataMap, final K key, final V val) {
      assert nodeMap == 0;
      return nodeOf(mutator, (0), dataMap, new Object[]{key, val});
    }

    static final int index(final int bitmap, final int bitpos) {
      return java.lang.Integer.bitCount(bitmap & (bitpos - 1));
    }

    static final int index(final int bitmap, final int mask, final int bitpos) {
      return (bitmap == -1) ? mask : index(bitmap, bitpos);
    }

    int dataIndex(final int bitpos) {
      return java.lang.Integer.bitCount(dataMap() & (bitpos - 1));
    }

    int nodeIndex(final int bitpos) {
      return java.lang.Integer.bitCount(nodeMap() & (bitpos - 1));
    }

    CompactMapNode<K, V> nodeAt(final int bitpos) {
      return getNode(nodeIndex(bitpos));
    }

    @Override
    public boolean containsKey(final K key, final int keyHash, final int shift) {
      final int mask = mask(keyHash, shift);
      final int bitpos = bitpos(mask);

      final int dataMap = dataMap();
      if ((dataMap & bitpos) != 0) {
        final int index = index(dataMap, mask, bitpos);
        return Objects.equals(getKey(index), key);
      }

      final int nodeMap = nodeMap();
      if ((nodeMap & bitpos) != 0) {
        final int index = index(nodeMap, mask, bitpos);
        return getNode(index).containsKey(key, keyHash, shift + BIT_PARTITION_SIZE);
      }

      return false;
    }

    @Override
    Object findValue(final K key, final int keyHash, final int shift) {
      final int mask = mask(keyHash, shift);
      final int bitpos = bitpos(mask);

      if ((dataMap() & bitpos) != 0) {
        final int index = dataIndex(bitpos);
        return Objects.equals(getKey(index), key) ? getValue(index) : NOT_FOUND;
      }

      if ((nodeMap() & bitpos) != 0) {
        return nodeAt(bitpos).findValue(key, keyHash, shift + BIT_PARTITION_SIZE);
      }

      return NOT_FOUND;
    }

    @Override
    public AbstractMapNode<K, V> updated(final AtomicReference<Thread> mutator, final K key, final V val,
                                         final int keyHash, final int shift, final MapNodeResult<K, V> details) {
      final int mask = mask(keyHash, shift);
      final int bitpos = bitpos(mask);

      if ((dataMap() & bitpos) != 0) { // inplace value
        final int dataIndex = dataIndex(bitpos);
        final K currentKey = getKey(dataIndex);

        if (Objects.equals(currentKey, key)) {
          final V currentVal = getValue(dataIndex);

          if (currentVal == val) {
            return this;
          }

          // Hash a stored value with a stable hash code before any node on the path changes in
          // place, so that a throwing hashCode leaves a transient unchanged.
          recordReplacedValue(details, currentVal);
          return copyAndSetValue(mutator, bitpos, val);
        } else {
          final V currentVal = getValue(dataIndex);
          final AbstractMapNode<K, V> subNodeNew =
              mergeTwoKeyValPairs(currentKey, currentVal,
                  (currentKey == null ? 0 : currentKey.hashCode()),
                  key, val, keyHash, shift + BIT_PARTITION_SIZE);

          details.modified();
          return copyAndMigrateFromInlineToNode(mutator, bitpos, subNodeNew);
        }
      } else if ((nodeMap() & bitpos) != 0) { // node (not value)
        final AbstractMapNode<K, V> subNode = nodeAt(bitpos);
        final AbstractMapNode<K, V> subNodeNew =
            subNode.updated(mutator, key, val, keyHash, shift + BIT_PARTITION_SIZE, details);

        if (details.isModified()) {
          return copyAndSetNode(mutator, bitpos, subNodeNew);
        } else {
          return this;
        }
      } else {
        // no value
        details.modified();
        return copyAndInsertValue(mutator, bitpos, key, val);
      }
    }

    @Override
    public AbstractMapNode<K, V> removed(final AtomicReference<Thread> mutator, final K key,
                                         final int keyHash, final int shift, final MapNodeResult<K, V> details) {
      final int mask = mask(keyHash, shift);
      final int bitpos = bitpos(mask);

      if ((dataMap() & bitpos) != 0) { // inplace value
        final int dataIndex = dataIndex(bitpos);

        if (Objects.equals(getKey(dataIndex), key)) {
          final V currentVal = getValue(dataIndex);
          // Hash a stored value with a stable hash code before any node on the path changes in
          // place, so that a throwing hashCode leaves a transient unchanged.
          recordReplacedValue(details, currentVal);

          if (this.payloadArity() == 2 && this.nodeArity() == 0) {
            /*
             * Create new node with remaining pair. The new node will a) either become the new root
             * returned, or b) unwrapped and inlined during returning.
             */
            final int newDataMap =
                (shift == 0) ? (int) (dataMap() ^ bitpos) : bitpos(mask(keyHash, 0));

            if (dataIndex == 0) {
              return CompactMapNode.<K, V>nodeOf(mutator, 0, newDataMap, getKey(1), getValue(1));
            } else {
              return CompactMapNode.<K, V>nodeOf(mutator, 0, newDataMap, getKey(0), getValue(0));
            }
          } else {
            return copyAndRemoveValue(mutator, bitpos);
          }
        } else {
          return this;
        }
      } else if ((nodeMap() & bitpos) != 0) { // node (not value)
        final AbstractMapNode<K, V> subNode = nodeAt(bitpos);
        final AbstractMapNode<K, V> subNodeNew =
            subNode.removed(mutator, key, keyHash, shift + BIT_PARTITION_SIZE, details);

        if (!details.isModified()) {
          return this;
        }

        switch (subNodeNew.sizePredicate()) {
          case 0: {
            throw new IllegalStateException("Sub-node must have at least one element.");
          }
          case 1: {
            if (this.payloadArity() == 0 && this.nodeArity() == 1) {
              // escalate (singleton or empty) result
              return subNodeNew;
            } else {
              // inline value (move to front)
              return copyAndMigrateFromNodeToInline(mutator, bitpos, subNodeNew);
            }
          }
          default: {
            // modify current node (set replacement node)
            return copyAndSetNode(mutator, bitpos, subNodeNew);
          }
        }
      }

      return this;
    }

    /**
     * @return 0 <= mask <= 2^BIT_PARTITION_SIZE - 1
     */
    static byte recoverMask(int map, byte i_th) {
      assert 1 <= i_th && i_th <= 32;

      byte cnt1 = 0;
      byte mask = 0;

      while (mask < 32) {
        if ((map & 0x01) == 0x01) {
          cnt1 += 1;

          if (cnt1 == i_th) {
            return mask;
          }
        }

        map = map >> 1;
        mask += 1;
      }

      assert cnt1 != i_th;
      throw new RuntimeException("Called with invalid arguments.");
    }

    @Override
    public String toString() {
      final StringBuilder bldr = new StringBuilder();
      bldr.append('[');

      for (byte i = 0; i < payloadArity(); i++) {
        final byte pos = recoverMask(dataMap(), (byte) (i + 1));
        bldr.append(String.format("@%d<#%d,#%d>", pos, Objects.hashCode(getKey(i)),
            Objects.hashCode(getValue(i))));

        if (!((i + 1) == payloadArity())) {
          bldr.append(", ");
        }
      }

      if (payloadArity() > 0 && nodeArity() > 0) {
        bldr.append(", ");
      }

      for (byte i = 0; i < nodeArity(); i++) {
        final byte pos = recoverMask(nodeMap(), (byte) (i + 1));
        bldr.append(String.format("@%d: %s", pos, getNode(i)));

        if (!((i + 1) == nodeArity())) {
          bldr.append(", ");
        }
      }

      bldr.append(']');
      return bldr.toString();
    }

  }

  protected static abstract class CompactMixedMapNode<K, V> extends CompactMapNode<K, V> {

    private final int nodeMap;
    private final int dataMap;

    CompactMixedMapNode(final AtomicReference<Thread> mutator, final int nodeMap,
        final int dataMap) {
      this.nodeMap = nodeMap;
      this.dataMap = dataMap;
    }

    @Override
    public int nodeMap() {
      return nodeMap;
    }

    @Override
    public int dataMap() {
      return dataMap;
    }

  }

  static final class BitmapIndexedMapNode<K, V> extends CompactMixedMapNode<K, V> {

    transient final AtomicReference<Thread> mutator;
    final Object[] nodes;

    private BitmapIndexedMapNode(final AtomicReference<Thread> mutator, final int nodeMap,
        final int dataMap, final Object[] nodes) {
      super(mutator, nodeMap, dataMap);

      this.mutator = mutator;
      this.nodes = nodes;

      if (DEBUG) {
        assert (TUPLE_LENGTH * java.lang.Integer.bitCount(dataMap)
            + java.lang.Integer.bitCount(nodeMap) == nodes.length);

        for (int i = 0; i < TUPLE_LENGTH * payloadArity(); i++) {
          assert ((nodes[i] instanceof CompactMapNode) == false);
        }
        for (int i = TUPLE_LENGTH * payloadArity(); i < nodes.length; i++) {
          assert ((nodes[i] instanceof CompactMapNode) == true);
        }

        assert nodeInvariant();
      }
    }

    @Override
    public ArrayView<AbstractMapNode<K, V>> nodeArray() {
      return new ArrayView<AbstractMapNode<K, V>>() {
        @Override
        public int size() {
          return BitmapIndexedMapNode.this.nodeArity();
        }

        @Override
        public AbstractMapNode<K, V> get(int index) {
          return BitmapIndexedMapNode.this.getNode(index);
        }

        /**
         * TODO: replace with {{@link #set(int, AbstractMapNode, AtomicReference)}}
         */
        @Override
        public void set(int index, AbstractMapNode<K, V> item) {
          // if (!isAllowedToEdit(BitmapIndexedSetNode.this.mutator, writeCapabilityToken)) {
          // throw new IllegalStateException();
          // }

          nodes[nodes.length - 1 - index] = item;
        }

        @Override
        public void set(int index, AbstractMapNode<K, V> item,
            AtomicReference<?> writeCapabilityToken) {
          if (!isAllowedToEdit(BitmapIndexedMapNode.this.mutator, writeCapabilityToken)) {
            throw new IllegalStateException();
          }

          nodes[nodes.length - 1 - index] = item;
        }
      };
    }

    @Override
    K getKey(final int index) {
      return (K) nodes[TUPLE_LENGTH * index];
    }

    @Override
    V getValue(final int index) {
      return (V) nodes[TUPLE_LENGTH * index + 1];
    }

    @Override
    Map.Entry<K, V> getKeyValueEntry(final int index) {
      return entryOf((K) nodes[TUPLE_LENGTH * index], (V) nodes[TUPLE_LENGTH * index + 1]);
    }

    @Override
    CompactMapNode<K, V> getNode(final int index) {
      return (CompactMapNode<K, V>) nodes[nodes.length - 1 - index];
    }

    @Override
    boolean hasPayload() {
      return dataMap() != 0;
    }

    @Override
    int payloadArity() {
      return java.lang.Integer.bitCount(dataMap());
    }

    @Override
    boolean hasNodes() {
      return nodeMap() != 0;
    }

    @Override
    int nodeArity() {
      return java.lang.Integer.bitCount(nodeMap());
    }

    @Override
    Object getSlot(final int index) {
      return nodes[index];
    }

    @Override
    boolean hasSlots() {
      return nodes.length != 0;
    }

    @Override
    int slotArity() {
      return nodes.length;
    }

    @Override
    public int hashCode() {
      final int prime = 31;
      int result = 0;
      result = prime * result + (nodeMap());
      result = prime * result + (dataMap());
      result = prime * result + Arrays.hashCode(nodes);
      return result;
    }

    @Override
    public boolean equals(final Object other) {
      if (null == other) {
        return false;
      }
      if (this == other) {
        return true;
      }
      if (getClass() != other.getClass()) {
        return false;
      }
      BitmapIndexedMapNode<?,?> that = (BitmapIndexedMapNode<?,?>) other;
      if (nodeMap() != that.nodeMap()) {
        return false;
      }
      if (dataMap() != that.dataMap()) {
        return false;
      }
      if (!deepContentEquality(nodes, that.nodes, 2 * payloadArity(), slotArity())) {
        return false;
      }
      return true;
    }

    private final boolean deepContentEquality(
        /* @NotNull */ Object[] a1, /* @NotNull */ Object[] a2, int splitAt, int length) {

//      assert a1 != null && a2 != null;
//      assert a1.length == a2.length;

      if (a1 == a2) {
        return true;
      }

      // compare local payload
      for (int i = 0; i < splitAt; i++) {
        Object o1 = a1[i];
        Object o2 = a2[i];

        if (!Objects.equals(o1, o2)) {
          return false;
        }
      }

      // recursively compare nested nodes
      for (int i = splitAt; i < length; i++) {
        AbstractMapNode o1 = (AbstractMapNode) a1[i];
        AbstractMapNode o2 = (AbstractMapNode) a2[i];

        if (!Objects.equals(o1, o2)) {
          return false;
        }
      }

      return true;
    }

    @Override
    public byte sizePredicate() {
      if (this.nodeArity() == 0) {
        switch (this.payloadArity()) {
          case 0:
            return SIZE_EMPTY;
          case 1:
            return SIZE_ONE;
          default:
            return SIZE_MORE_THAN_ONE;
        }
      } else {
        return SIZE_MORE_THAN_ONE;
      }
    }

    @Override
    CompactMapNode<K, V> copyAndSetValue(final AtomicReference<Thread> mutator, final int bitpos,
        final V val) {
      final int idx = TUPLE_LENGTH * dataIndex(bitpos) + 1;

      if (isAllowedToEdit(this.mutator, mutator)) {
        // no copying if already editable
        this.nodes[idx] = val;
        return this;
      } else {
        final Object[] src = this.nodes;
        final Object[] dst = new Object[src.length];

        // copy 'src' and set 1 element(s) at position 'idx'
        System.arraycopy(src, 0, dst, 0, src.length);
        dst[idx + 0] = val;

        return nodeOf(mutator, nodeMap(), dataMap(), dst);
      }
    }

    @Override
    CompactMapNode<K, V> copyAndSetNode(final AtomicReference<Thread> mutator, final int bitpos,
        final AbstractMapNode<K, V> node) {

      final int idx = this.nodes.length - 1 - nodeIndex(bitpos);

      if (isAllowedToEdit(this.mutator, mutator)) {
        // no copying if already editable
        this.nodes[idx] = node;
        return this;
      } else {
        final Object[] src = this.nodes;
        final Object[] dst = new Object[src.length];

        // copy 'src' and set 1 element(s) at position 'idx'
        System.arraycopy(src, 0, dst, 0, src.length);
        dst[idx + 0] = node;

        return nodeOf(mutator, nodeMap(), dataMap(), dst);
      }
    }

    @Override
    CompactMapNode<K, V> copyAndInsertValue(final AtomicReference<Thread> mutator, final int bitpos,
        final K key, final V val) {
      final int idx = TUPLE_LENGTH * dataIndex(bitpos);

      final Object[] src = this.nodes;
      final Object[] dst = new Object[src.length + 2];

      // copy 'src' and insert 2 element(s) at position 'idx'
      System.arraycopy(src, 0, dst, 0, idx);
      dst[idx + 0] = key;
      dst[idx + 1] = val;
      System.arraycopy(src, idx, dst, idx + 2, src.length - idx);

      return nodeOf(mutator, nodeMap(), dataMap() | bitpos, dst);
    }

    @Override
    CompactMapNode<K, V> copyAndRemoveValue(final AtomicReference<Thread> mutator,
        final int bitpos) {
      final int idx = TUPLE_LENGTH * dataIndex(bitpos);

      final Object[] src = this.nodes;
      final Object[] dst = new Object[src.length - 2];

      // copy 'src' and remove 2 element(s) at position 'idx'
      System.arraycopy(src, 0, dst, 0, idx);
      System.arraycopy(src, idx + 2, dst, idx, src.length - idx - 2);

      return nodeOf(mutator, nodeMap(), dataMap() ^ bitpos, dst);
    }

    @Override
    CompactMapNode<K, V> copyAndMigrateFromInlineToNode(final AtomicReference<Thread> mutator,
        final int bitpos, final AbstractMapNode<K, V> node) {

      final int idxOld = TUPLE_LENGTH * dataIndex(bitpos);
      final int idxNew = this.nodes.length - TUPLE_LENGTH - nodeIndex(bitpos);

      final Object[] src = this.nodes;
      final Object[] dst = new Object[src.length - 2 + 1];

      // copy 'src' and remove 2 element(s) at position 'idxOld' and
      // insert 1 element(s) at position 'idxNew' (TODO: carefully test)
      assert idxOld <= idxNew;
      System.arraycopy(src, 0, dst, 0, idxOld);
      System.arraycopy(src, idxOld + 2, dst, idxOld, idxNew - idxOld);
      dst[idxNew + 0] = node;
      System.arraycopy(src, idxNew + 2, dst, idxNew + 1, src.length - idxNew - 2);

      return nodeOf(mutator, nodeMap() | bitpos, dataMap() ^ bitpos, dst);
    }

    @Override
    CompactMapNode<K, V> copyAndMigrateFromNodeToInline(final AtomicReference<Thread> mutator,
        final int bitpos, final AbstractMapNode<K, V> node) {

      final int idxOld = this.nodes.length - 1 - nodeIndex(bitpos);
      final int idxNew = TUPLE_LENGTH * dataIndex(bitpos);

      final Object[] src = this.nodes;
      final Object[] dst = new Object[src.length - 1 + 2];

      // copy 'src' and remove 1 element(s) at position 'idxOld' and
      // insert 2 element(s) at position 'idxNew' (TODO: carefully test)
      assert idxOld >= idxNew;
      System.arraycopy(src, 0, dst, 0, idxNew);
      dst[idxNew + 0] = node.getKey(0);
      dst[idxNew + 1] = node.getValue(0);
      System.arraycopy(src, idxNew, dst, idxNew + 2, idxOld - idxNew);
      System.arraycopy(src, idxOld + 1, dst, idxOld + 2, src.length - idxOld - 1);

      return nodeOf(mutator, nodeMap() ^ bitpos, dataMap() | bitpos, dst);
    }

  }

  static final class HashCollisionMapNode<K, V> extends CompactMapNode<K, V> {

    private final K[] keys;
    private final V[] vals;
    private final int hash;

    HashCollisionMapNode(final int hash, final K[] keys, final V[] vals) {
      this.keys = keys;
      this.vals = vals;
      this.hash = hash;

      assert payloadArity() >= 2;
    }

    @Override
    public ArrayView<AbstractMapNode<K, V>> nodeArray() {
      return ArrayView.empty();
    }

    @Override
    public boolean containsKey(final K key, final int keyHash, final int shift) {
      if (this.hash == keyHash) {
        for (K k : keys) {
          if (Objects.equals(k, key)) {
            return true;
          }
        }
      }
      return false;
    }

    @Override
    Object findValue(final K key, final int keyHash, final int shift) {
      for (int i = 0; i < keys.length; i++) {
        if (Objects.equals(key, keys[i])) {
          return vals[i];
        }
      }
      return NOT_FOUND;
    }

    @Override
    public AbstractMapNode<K, V> updated(final AtomicReference<Thread> mutator, final K key, final V val,
                                         final int keyHash, final int shift, final MapNodeResult<K, V> details) {
      assert this.hash == keyHash;

      for (int idx = 0; idx < keys.length; idx++) {
        if (Objects.equals(keys[idx], key)) {
          final V currentVal = vals[idx];

          if (currentVal == val) {
            return this;
          } else {
            // update mapping
            final V[] src = this.vals;
            final V[] dst = (V[]) new Object[src.length];

            // copy 'src' and set 1 element(s) at position 'idx'
            System.arraycopy(src, 0, dst, 0, src.length);
            dst[idx + 0] = val;

            final CompactMapNode<K, V> thisNew =
                new HashCollisionMapNode<>(this.hash, this.keys, dst);

            // Hash a stored value with a stable hash code before any node on the path changes in
            // place, so that a throwing hashCode leaves a transient unchanged.
            recordReplacedValue(details, currentVal);
            return thisNew;
          }
        }
      }

      final K[] keysNew = (K[]) new Object[this.keys.length + 1];

      // copy 'this.keys' and insert 1 element(s) at position
      // 'keys.length'
      System.arraycopy(this.keys, 0, keysNew, 0, keys.length);
      keysNew[keys.length + 0] = key;
      System.arraycopy(this.keys, keys.length, keysNew, keys.length + 1,
          this.keys.length - keys.length);

      final V[] valsNew = (V[]) new Object[this.vals.length + 1];

      // copy 'this.vals' and insert 1 element(s) at position
      // 'vals.length'
      System.arraycopy(this.vals, 0, valsNew, 0, vals.length);
      valsNew[vals.length + 0] = val;
      System.arraycopy(this.vals, vals.length, valsNew, vals.length + 1,
          this.vals.length - vals.length);

      details.modified();
      return new HashCollisionMapNode<>(keyHash, keysNew, valsNew);
    }

    @Override
    public AbstractMapNode<K, V> removed(final AtomicReference<Thread> mutator, final K key,
                                         final int keyHash, final int shift, final MapNodeResult<K, V> details) {
      for (int idx = 0; idx < keys.length; idx++) {
        if (Objects.equals(keys[idx], key)) {
          final V currentVal = vals[idx];
          // Hash a stored value with a stable hash code before any node on the path changes in
          // place, so that a throwing hashCode leaves a transient unchanged.
          recordReplacedValue(details, currentVal);

          if (this.arity() == 1) {
            return nodeOf(mutator);
          } else if (this.arity() == 2) {
            /*
             * Create root node with singleton element. This node will be a) either be the new root
             * returned, or b) unwrapped and inlined.
             */
            final K theOtherKey = (idx == 0) ? keys[1] : keys[0];
            final V theOtherVal = (idx == 0) ? vals[1] : vals[0];
            return CompactMapNode.<K, V>nodeOf(mutator).updated(mutator, theOtherKey, theOtherVal,
                keyHash, 0, details);
          } else {
            final K[] keysNew = (K[]) new Object[this.keys.length - 1];

            // copy 'this.keys' and remove 1 element(s) at position
            // 'idx'
            System.arraycopy(this.keys, 0, keysNew, 0, idx);
            System.arraycopy(this.keys, idx + 1, keysNew, idx, this.keys.length - idx - 1);

            final V[] valsNew = (V[]) new Object[this.vals.length - 1];

            // copy 'this.vals' and remove 1 element(s) at position
            // 'idx'
            System.arraycopy(this.vals, 0, valsNew, 0, idx);
            System.arraycopy(this.vals, idx + 1, valsNew, idx, this.vals.length - idx - 1);

            return new HashCollisionMapNode<>(keyHash, keysNew, valsNew);
          }
        }
      }
      return this;
    }

    @Override
    boolean hasPayload() {
      return true;
    }

    @Override
    int payloadArity() {
      return keys.length;
    }

    @Override
    boolean hasNodes() {
      return false;
    }

    @Override
    int nodeArity() {
      return 0;
    }

    @Override
    int arity() {
      return payloadArity();
    }

    @Override
    public byte sizePredicate() {
      return SIZE_MORE_THAN_ONE;
    }

    @Override
    K getKey(final int index) {
      return keys[index];
    }

    @Override
    V getValue(final int index) {
      return vals[index];
    }

    @Override
    Map.Entry<K, V> getKeyValueEntry(final int index) {
      return entryOf(keys[index], vals[index]);
    }

    @Override
    public CompactMapNode<K, V> getNode(int index) {
      throw new IllegalStateException("Is leaf node.");
    }

    @Override
    Object getSlot(final int index) {
      throw new UnsupportedOperationException();
    }

    @Override
    boolean hasSlots() {
      throw new UnsupportedOperationException();
    }

    @Override
    int slotArity() {
      throw new UnsupportedOperationException();
    }

    @Override
    public int hashCode() {
      final int prime = 31;
      int result = 0;
      result = prime * result + hash;
      result = prime * result + Arrays.hashCode(keys);
      result = prime * result + Arrays.hashCode(vals);
      return result;
    }

    @Override
    public boolean equals(final Object other) {
      if (null == other) {
        return false;
      }
      if (this == other) {
        return true;
      }
      if (getClass() != other.getClass()) {
        return false;
      }

      HashCollisionMapNode<?, ?> that = (HashCollisionMapNode<?, ?>) other;

      if (hash != that.hash) {
        return false;
      }

      if (arity() != that.arity()) {
        return false;
      }

      /*
       * Linear scan for each key, because of arbitrary element order.
       */
      outerLoop:
      for (int i = 0; i < that.payloadArity(); i++) {
        final Object otherKey = that.getKey(i);
        final Object otherVal = that.getValue(i);

        for (int j = 0; j < keys.length; j++) {
          final K key = keys[j];
          final V val = vals[j];

          if (Objects.equals(key, otherKey) && Objects.equals(val, otherVal)) {
            continue outerLoop;
          }
        }
        return false;
      }

      return true;
    }

    @Override
    CompactMapNode<K, V> copyAndSetValue(final AtomicReference<Thread> mutator, final int bitpos,
        final V val) {
      throw new UnsupportedOperationException();
    }

    @Override
    CompactMapNode<K, V> copyAndInsertValue(final AtomicReference<Thread> mutator, final int bitpos,
        final K key, final V val) {
      throw new UnsupportedOperationException();
    }

    @Override
    CompactMapNode<K, V> copyAndRemoveValue(final AtomicReference<Thread> mutator,
        final int bitpos) {
      throw new UnsupportedOperationException();
    }

    @Override
    CompactMapNode<K, V> copyAndSetNode(final AtomicReference<Thread> mutator, final int bitpos,
        final AbstractMapNode<K, V> node) {
      throw new UnsupportedOperationException();
    }

    @Override
    CompactMapNode<K, V> copyAndMigrateFromInlineToNode(final AtomicReference<Thread> mutator,
        final int bitpos, final AbstractMapNode<K, V> node) {
      throw new UnsupportedOperationException();
    }

    @Override
    CompactMapNode<K, V> copyAndMigrateFromNodeToInline(final AtomicReference<Thread> mutator,
        final int bitpos, final AbstractMapNode<K, V> node) {
      throw new UnsupportedOperationException();
    }

    @Override
    int nodeMap() {
      throw new UnsupportedOperationException();
    }

    @Override
    int dataMap() {
      throw new UnsupportedOperationException();
    }

  }

  /**
   * Iterator skeleton that uses a fixed stack in depth.
   */
  private static abstract class AbstractMapIterator<K, V> {

    private static final int MAX_DEPTH = 7;

    protected int currentValueCursor;
    protected int currentValueLength;
    protected AbstractMapNode<K, V> currentValueNode;

    private int currentStackLevel = -1;
    private final int[] nodeCursorsAndLengths = new int[MAX_DEPTH * 2];

    AbstractMapNode<K, V>[] nodes = new AbstractMapNode[MAX_DEPTH];

    AbstractMapIterator(AbstractMapNode<K, V> rootNode) {
      if (rootNode.hasNodes()) {
        currentStackLevel = 0;

        nodes[0] = rootNode;
        nodeCursorsAndLengths[0] = 0;
        nodeCursorsAndLengths[1] = rootNode.nodeArity();
      }

      if (rootNode.hasPayload()) {
        currentValueNode = rootNode;
        currentValueCursor = 0;
        currentValueLength = rootNode.payloadArity();
      }
    }

    /*
     * search for next node that contains values
     */
    private boolean searchNextValueNode() {
      while (currentStackLevel >= 0) {
        final int currentCursorIndex = currentStackLevel * 2;
        final int currentLengthIndex = currentCursorIndex + 1;

        final int nodeCursor = nodeCursorsAndLengths[currentCursorIndex];
        final int nodeLength = nodeCursorsAndLengths[currentLengthIndex];

        if (nodeCursor < nodeLength) {
          final AbstractMapNode<K, V> nextNode = nodes[currentStackLevel].getNode(nodeCursor);
          nodeCursorsAndLengths[currentCursorIndex]++;

          if (nextNode.hasNodes()) {
            /*
             * put node on next stack level for depth-first traversal
             */
            final int nextStackLevel = ++currentStackLevel;
            final int nextCursorIndex = nextStackLevel * 2;
            final int nextLengthIndex = nextCursorIndex + 1;

            nodes[nextStackLevel] = nextNode;
            nodeCursorsAndLengths[nextCursorIndex] = 0;
            nodeCursorsAndLengths[nextLengthIndex] = nextNode.nodeArity();
          }

          if (nextNode.hasPayload()) {
            /*
             * found next node that contains values
             */
            currentValueNode = nextNode;
            currentValueCursor = 0;
            currentValueLength = nextNode.payloadArity();
            return true;
          }
        } else {
          currentStackLevel--;
        }
      }

      return false;
    }

    public boolean hasNext() {
      if (currentValueCursor < currentValueLength) {
        return true;
      } else {
        return searchNextValueNode();
      }
    }

    public void remove() {
      throw new UnsupportedOperationException();
    }
  }

  protected static class MapKeyIterator<K, V> extends AbstractMapIterator<K, V>
      implements Iterator<K> {

    MapKeyIterator(AbstractMapNode<K, V> rootNode) {
      super(rootNode);
    }

    @Override
    public K next() {
      if (!hasNext()) {
        throw new NoSuchElementException();
      } else {
        return currentValueNode.getKey(currentValueCursor++);
      }
    }

  }

  protected static class MapValueIterator<K, V> extends AbstractMapIterator<K, V>
      implements Iterator<V> {

    MapValueIterator(AbstractMapNode<K, V> rootNode) {
      super(rootNode);
    }

    @Override
    public V next() {
      if (!hasNext()) {
        throw new NoSuchElementException();
      } else {
        return currentValueNode.getValue(currentValueCursor++);
      }
    }

  }

  protected static class MapEntryIterator<K, V> extends AbstractMapIterator<K, V>
      implements Iterator<Map.Entry<K, V>> {

    MapEntryIterator(AbstractMapNode<K, V> rootNode) {
      super(rootNode);
    }

    @Override
    public Map.Entry<K, V> next() {
      if (!hasNext()) {
        throw new NoSuchElementException();
      } else {
        return currentValueNode.getKeyValueEntry(currentValueCursor++);
      }
    }

  }

  /**
   * Iterator that first iterates over inlined-values and then continues depth first recursively.
   */
  private static class TrieMapNodeIterator<K, V> implements Iterator<AbstractMapNode<K, V>> {

    final Deque<Iterator<? extends AbstractMapNode<K, V>>> nodeIteratorStack;

    TrieMapNodeIterator(AbstractMapNode<K, V> rootNode) {
      nodeIteratorStack = new ArrayDeque<>();
      nodeIteratorStack.push(Collections.singleton(rootNode).iterator());
    }

    @Override
    public boolean hasNext() {
      while (true) {
        if (nodeIteratorStack.isEmpty()) {
          return false;
        } else {
          if (nodeIteratorStack.peek().hasNext()) {
            return true;
          } else {
            nodeIteratorStack.pop();
            continue;
          }
        }
      }
    }

    @Override
    public AbstractMapNode<K, V> next() {
      if (!hasNext()) {
        throw new NoSuchElementException();
      }

      AbstractMapNode<K, V> innerNode = nodeIteratorStack.peek().next();

      if (innerNode.hasNodes()) {
        nodeIteratorStack.push(innerNode.nodeIterator());
      }

      return innerNode;
    }

    @Override
    public void remove() {
      throw new UnsupportedOperationException();
    }
  }

  static final class TransientTrieMap<K, V> implements
      io.usethesource.capsule.Map.Transient<K, V> {

    final private AtomicReference<Thread> mutator;
    private AbstractMapNode<K, V> rootNode;
    private int cachedHashCode;
    private int cachedSize;
    private int unstableValueCount;
    private Class<?> lastStableValueClass;

    TransientTrieMap(PersistentTrieMap<K, V> trieMap) {
      this.mutator = new AtomicReference<Thread>(Thread.currentThread());
      this.rootNode = trieMap.rootNode;
      this.cachedHashCode = trieMap.cachedHashCode;
      this.cachedSize = trieMap.cachedSize;
      this.unstableValueCount = trieMap.unstableValueCount;
      if (DEBUG) {
        assert checkHashCodeAndSize(cachedHashCode, cachedSize, unstableValueCount);
      }
    }

    private boolean checkHashCodeAndSize(final int targetHash, final int targetSize,
        final int targetUnstableValueCount) {
      return new EntryTally(rootNode).matches(targetHash, targetSize, targetUnstableValueCount);
    }

    private boolean valueHasStableHashCode(final Object value) {
      if (value == null) {
        return true;
      }
      final Class<?> type = value.getClass();
      if (type == lastStableValueClass) {
        return true;
      }
      if (!hasStableHashCode(value, type)) {
        return false;
      }
      if (!StableHashCodes.isDecidedPerInstance(type)) {
        lastStableValueClass = type;
      }
      return true;
    }

    @Override
    public V put(final K key, final V val) {
      /**
       * Delegation added to support {@link Map#compute(Object, BiFunction)}.
       */
      return __put(key, val);

      // throw new UnsupportedOperationException();
    }

    @Override
    public void putAll(final Map<? extends K, ? extends V> m) {
      throw new UnsupportedOperationException();
    }

    @Override
    public void clear() {
      throw new UnsupportedOperationException();
    }

    @Override
    public V remove(final Object key) {
      throw new UnsupportedOperationException();
    }

    @Override
    public boolean containsKey(final Object o) {
      try {
        final K key = (K) o;
        if (key == null) {
          return rootNode.containsKey(null, 0, 0);
        }
        return rootNode.containsKey(key, key.hashCode(), 0);
      } catch (ClassCastException unused) {
        return false;
      }
    }

    @Override
    public boolean containsValue(final Object o) {
      for (Iterator<V> iterator = valueIterator(); iterator.hasNext(); ) {
        if (Objects.equals(iterator.next(), o)) {
          return true;
        }
      }
      return false;
    }

    Object findValue(final Object o) {
      final K key = (K) o;
      return rootNode.findValue(key, key == null ? 0 : key.hashCode(), 0);
    }

    @Override
    public V get(final Object o) {
      try {
        final K key = (K) o;
        final Object result =
            key == null
                ? rootNode.findValue(null, 0, 0)
                : rootNode.findValue(key, key.hashCode(), 0);
        return result == NOT_FOUND ? null : (V) result;
      } catch (ClassCastException unused) {
        return null;
      }
    }

    @Override
    public V __put(final K key, final V val) {
      if (mutator.get() == null) {
        throw new IllegalStateException("Transient already frozen.");
      }

      final int keyHash = key == null ? 0 : key.hashCode();
      // A failing hashCode throws here, before rootNode.updated changes the nodes that this
      // transient owns.
      final boolean valHasStableHashCode = valueHasStableHashCode(val);
      final int valHashNew = valHasStableHashCode ? (val == null ? 0 : val.hashCode()) : 0;
      final MapNodeResult<K, V> details = MapNodeResult.unchanged(unstableValueCount == 0);

      final AbstractMapNode<K, V> newRootNode =
          rootNode.updated(mutator, key, val, keyHash, 0, details);

      if (details.isModified()) {
        if (details.hasReplacedValue()) {
          final V old = details.getReplacedValue();

          if (details.hasReplacedValueHash()) {
            cachedHashCode -= keyHash ^ details.getReplacedValueHash();
          } else {
            unstableValueCount -= 1;
          }
          if (valHasStableHashCode) {
            cachedHashCode += keyHash ^ valHashNew;
          } else {
            unstableValueCount += 1;
          }
          rootNode = newRootNode;

          if (DEBUG) {
            assert checkHashCodeAndSize(cachedHashCode, cachedSize, unstableValueCount);
          }
          return old;
        } else {
          if (valHasStableHashCode) {
            cachedHashCode += (keyHash ^ valHashNew);
          } else {
            unstableValueCount += 1;
          }
          rootNode = newRootNode;
          cachedSize += 1;

          if (DEBUG) {
            assert checkHashCodeAndSize(cachedHashCode, cachedSize, unstableValueCount);
          }
          return null;
        }
      }

      if (DEBUG) {
        assert checkHashCodeAndSize(cachedHashCode, cachedSize, unstableValueCount);
      }
      return val;
    }

    @Override
    public boolean __putAll(final Map<? extends K, ? extends V> map) {
      boolean modified = false;

      for (Map.Entry<? extends K, ? extends V> entry : map.entrySet()) {
        final int sizeBefore = cachedSize;
        final V value = entry.getValue();
        final V replaced = this.__put(entry.getKey(), value);

        // for a new key, __put returns null, so only the size shows the change if the value is null
        if (cachedSize != sizeBefore || replaced != value) {
          modified = true;
        }
      }

      return modified;
    }

    @Override
    public V __remove(final K key) {
      if (mutator.get() == null) {
        throw new IllegalStateException("Transient already frozen.");
      }

      final int keyHash = key == null ? 0 : key.hashCode();
      final MapNodeResult<K, V> details = MapNodeResult.unchanged(unstableValueCount == 0);

      final AbstractMapNode<K, V> newRootNode = rootNode.removed(mutator, key,
          keyHash, 0, details);

      if (details.isModified()) {
        assert details.hasReplacedValue();
        final V old = details.getReplacedValue();

        if (details.hasReplacedValueHash()) {
          cachedHashCode = cachedHashCode - (keyHash ^ details.getReplacedValueHash());
        } else {
          unstableValueCount -= 1;
        }
        rootNode = newRootNode;
        cachedSize = cachedSize - 1;

        if (DEBUG) {
          assert checkHashCodeAndSize(cachedHashCode, cachedSize, unstableValueCount);
        }
        return old;
      }

      if (DEBUG) {
        assert checkHashCodeAndSize(cachedHashCode, cachedSize, unstableValueCount);
      }

      return null;
    }

    @Override
    public int size() {
      return cachedSize;
    }

    @Override
    public boolean isEmpty() {
      return cachedSize == 0;
    }

    @Override
    public Iterator<K> keyIterator() {
      return new TransientMapKeyIterator<>(this);
    }

    @Override
    public Iterator<V> valueIterator() {
      return new TransientMapValueIterator<>(this);
    }

    @Override
    public Iterator<Map.Entry<K, V>> entryIterator() {
      return new TransientMapEntryIterator<>(this);
    }

    public static class TransientMapKeyIterator<K, V> extends MapKeyIterator<K, V> {

      final TransientTrieMap<K, V> collection;
      K lastKey;
      boolean canRemove;

      public TransientMapKeyIterator(final TransientTrieMap<K, V> collection) {
        super(collection.rootNode);
        this.collection = collection;
      }

      @Override
      public K next() {
        lastKey = super.next();
        canRemove = true;
        return lastKey;
      }

      @Override
      public void remove() {
        // TODO: test removal at iteration rigorously
        if (!canRemove) {
          throw new IllegalStateException();
        }
        canRemove = false;
        collection.__remove(lastKey);
      }
    }

    public static class TransientMapValueIterator<K, V> extends MapValueIterator<K, V> {

      final TransientTrieMap<K, V> collection;

      public TransientMapValueIterator(final TransientTrieMap<K, V> collection) {
        super(collection.rootNode);
        this.collection = collection;
      }

      @Override
      public V next() {
        return super.next();
      }

      @Override
      public void remove() {
        throw new UnsupportedOperationException();
      }
    }

    public static class TransientMapEntryIterator<K, V> extends MapEntryIterator<K, V> {

      final TransientTrieMap<K, V> collection;

      public TransientMapEntryIterator(final TransientTrieMap<K, V> collection) {
        super(collection.rootNode);
        this.collection = collection;
      }

      @Override
      public Map.Entry<K, V> next() {
        return super.next();
      }

      @Override
      public void remove() {
        throw new UnsupportedOperationException();
      }
    }

    @Override
    public Set<K> keySet() {
      Set<K> keySet = null;

      if (keySet == null) {
        keySet = new AbstractSet<K>() {
          @Override
          public Iterator<K> iterator() {
            return TransientTrieMap.this.keyIterator();
          }

          @Override
          public int size() {
            return TransientTrieMap.this.size();
          }

          @Override
          public boolean isEmpty() {
            return TransientTrieMap.this.isEmpty();
          }

          @Override
          public void clear() {
            TransientTrieMap.this.clear();
          }

          @Override
          public boolean contains(Object k) {
            return TransientTrieMap.this.containsKey(k);
          }
        };
      }

      return keySet;
    }

    @Override
    public Collection<V> values() {
      Collection<V> values = null;

      if (values == null) {
        values = new AbstractCollection<V>() {
          @Override
          public Iterator<V> iterator() {
            return TransientTrieMap.this.valueIterator();
          }

          @Override
          public int size() {
            return TransientTrieMap.this.size();
          }

          @Override
          public boolean isEmpty() {
            return TransientTrieMap.this.isEmpty();
          }

          @Override
          public void clear() {
            TransientTrieMap.this.clear();
          }

          @Override
          public boolean contains(Object v) {
            return TransientTrieMap.this.containsValue(v);
          }
        };
      }

      return values;
    }

    @Override
    public Set<java.util.Map.Entry<K, V>> entrySet() {
      Set<java.util.Map.Entry<K, V>> entrySet = null;

      if (entrySet == null) {
        entrySet = new AbstractSet<java.util.Map.Entry<K, V>>() {
          @Override
          public Iterator<java.util.Map.Entry<K, V>> iterator() {
            return new Iterator<Map.Entry<K, V>>() {
              private final Iterator<Map.Entry<K, V>> i = entryIterator();

              @Override
              public boolean hasNext() {
                return i.hasNext();
              }

              @Override
              public Map.Entry<K, V> next() {
                return i.next();
              }

              @Override
              public void remove() {
                i.remove();
              }
            };
          }

          @Override
          public int size() {
            return TransientTrieMap.this.size();
          }

          @Override
          public boolean isEmpty() {
            return TransientTrieMap.this.isEmpty();
          }

          @Override
          public void clear() {
            TransientTrieMap.this.clear();
          }

          @Override
          public boolean contains(Object k) {
            return TransientTrieMap.this.containsKey(k);
          }
        };
      }

      return entrySet;
    }

    public boolean equals(final Object other) {
      if (other == this) {
        return true;
      }
      if (other == null) {
        return false;
      }

      if (other instanceof PersistentTrieMap.TransientTrieMap) {
        TransientTrieMap<?, ?> that = (TransientTrieMap<?, ?>) other;

        if (this.cachedSize != that.cachedSize) {
          return false;
        }

        if (this.unstableValueCount == 0 && that.unstableValueCount == 0
            && this.cachedHashCode != that.cachedHashCode) {
          return false;
        }

        return rootNode.equals(that.rootNode);
      } else if (other instanceof Map) {
        Map that = (Map) other;

        if (this.size() != that.size()) {
          return false;
        }

        for (
            Iterator<Map.Entry> it = that.entrySet().iterator(); it.hasNext(); ) {
          Map.Entry entry = it.next();

          try {
            final K key = (K) entry.getKey();
            final Object result = rootNode.findValue(key, key == null ? 0 : key.hashCode(), 0);

            if (result == NOT_FOUND) {
              return false;
            } else {
              final V val = (V) entry.getValue();

              if (!Objects.equals(result, val)) {
                return false;
              }
            }
          } catch (ClassCastException unused) {
            return false;
          }
        }

        return true;
      }

      return false;
    }

    @Override
    public int hashCode() {
      return unstableValueCount == 0 ? cachedHashCode : entriesHashCode(rootNode);
    }

    @VisibleForTesting
    boolean hasCachedHashCode() {
      return unstableValueCount == 0;
    }

    @Override
    public String toString() {
      String body = entrySet().stream()
          .map(entry -> String.format("%s: %s", entry.getKey(), entry.getValue()))
          .reduce((left, right) -> String.join(", ", left, right))
          .orElse("");
      return String.format("{%s}", body);
    }

    @Override
    public io.usethesource.capsule.Map.Immutable<K, V> freeze() {
      if (mutator.get() == null) {
        throw new IllegalStateException("Transient already frozen.");
      }

      mutator.set(null);
      return new PersistentTrieMap<K, V>(rootNode, cachedHashCode, cachedSize, unstableValueCount);
    }
  }

}
