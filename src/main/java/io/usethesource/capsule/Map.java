/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule;

import java.util.Iterator;
import java.util.Objects;
import java.util.function.BiFunction;

import io.usethesource.capsule.core.PersistentTrieMap;

/**
 * A map with persistent and transient (single-thread builder) variants. The edit operations of
 * {@link Immutable} return the result as a map, and those of {@link Transient} change the builder.
 *
 * <p>Keys and values can be {@code null}, with hash code 0. As in {@link java.util.Map},
 * {@code get} returns {@code null} for a missing key and for a key that maps to {@code null}.
 * {@code containsKey} tells the two apart.
 */
public interface Map<K, V> extends java.util.Map<K, V> {

  @Override
  int size();

  @Override
  boolean isEmpty();

  @Override
  boolean containsKey(final Object o);

  @Override
  boolean containsValue(final Object o);

  @Override
  V get(final Object o);

  Iterator<K> keyIterator();

  Iterator<V> valueIterator();

  Iterator<Entry<K, V>> entryIterator();

  @Override
  boolean equals(Object o);

  @Override
  int hashCode();

  interface Immutable<K, V> extends Map<K, V> {

    Map.Immutable<K, V> __put(final K key, final V val);

    Map.Immutable<K, V> __remove(final K key);

    /**
     * Returns a map with the mappings of this map and of {@code map}. For a key that both contain,
     * the result keeps the key object of this map and the value object of {@code map}, even if
     * it equals the value of this map. If two keys of {@code map} are equal under
     * {@link Object#equals(Object)}, the result holds the value of one of them. Returns this map if
     * every key of {@code map} is already a key of this map and maps to the value object that this
     * map holds.
     *
     * @param map the mappings to add
     * @return a map with the mappings of this map and of {@code map}
     */
    Map.Immutable<K, V> __putAll(final java.util.Map<? extends K, ? extends V> map);

    /**
     * Returns a map with the mappings of this map and of {@code incoming}, where {@code resolver}
     * determines the value of each key that both contain. The resolver receives the value of this
     * map and the value of {@code incoming}, in this order, once for each such key. The result
     * maps the key object of this map to the value object that the resolver returns. A key that
     * only one of the maps contains keeps its mapping. The order of the resolver calls is
     * unspecified. Returns this map if every key of {@code incoming} is already a key of this map
     * and the resolver returns the value object of this map for each of them.
     *
     * <p>The keys of {@code incoming} must be distinct under {@link Object#equals(Object)}, which,
     * for example, an {@link java.util.IdentityHashMap} does not ensure. The method rejects such
     * input before the first resolver call. An exception that the resolver throws propagates to
     * the caller.
     *
     * <p>Unlike {@link java.util.Map#merge}, this method treats {@code null} as an ordinary value:
     * <ul>
     *   <li>A key that maps to {@code null} is a key that the map contains. The resolver receives
     *       {@code null} as the value of this map.
     *   <li>A {@code null} value of {@code incoming} is a value like any other.
     *   <li>A {@code null} result of the resolver maps the key to {@code null}. It does not remove
     *       the mapping.
     * </ul>
     *
     * @param incoming the mappings to combine with this map
     * @param resolver computes the value for a key that both maps contain
     * @return the union of the mappings, with resolved values for common keys
     * @throws IllegalArgumentException if two keys of {@code incoming} are equal
     * @throws NullPointerException if {@code incoming} or {@code resolver} is {@code null}
     */
    default Map.Immutable<K, V> __mergeAll(
        final java.util.Map<? extends K, ? extends V> incoming,
        final BiFunction<? super V, ? super V, ? extends V> resolver) {
      Objects.requireNonNull(incoming, "incoming");
      Objects.requireNonNull(resolver, "resolver");
      if (incoming.isEmpty()) {
        return this;
      }

      // A put into a trie keeps the stored key object. A put into another implementation can
      // replace it.
      final Map.Immutable<K, V> copy = PersistentTrieMap.<K, V>of().__putAll(this);
      final Map.Immutable<K, V> result = copy.__mergeAll(incoming, resolver);
      return result == copy ? this : result;
    }

    boolean isTransientSupported();

    Map.Transient<K, V> asTransient();

    static <K, V> Map.Immutable<K, V> of() {
      return PersistentTrieMap.of();
    }

    static <K, V> Map.Immutable<K, V> of(K key, V value) {
      return PersistentTrieMap.of(key, value);
    }

    static <K, V> Map.Immutable<K, V> of(K key0, V value0, K key1, V value1) {
      return PersistentTrieMap.of(key0, value0, key1, value1);
    }

  }

  interface Transient<K, V> extends Map<K, V> {

    V __put(final K key, final V val);

    V __remove(final K key);

    boolean __putAll(final java.util.Map<? extends K, ? extends V> map);

//    default boolean union(final Map<? extends K, ? extends V> map) {
//      boolean modified = false;
//
//      for (java.util.Map.Entry<? extends K, ? extends V> entry : map.entrySet()) {
//        // NOTE: does only work when map does not support `null` values
//        if (this.__put(entry.getKey(), entry.getValue()) != null) {
//          modified |= true;
//        }
//      }
//
//      return modified;
//    }
//
//    default boolean intersect(final Map<? extends K, ? extends V> map) {
//      throw new UnsupportedOperationException("Not yet implemented @ Map.");
//    }
//
//    default boolean complement(final Map<? extends K, ? extends V> map) {
//      throw new UnsupportedOperationException("Not yet implemented @ Map");
//    }

    Map.Immutable<K, V> freeze();

    static <K, V> Map.Transient<K, V> of() {
      return PersistentTrieMap.transientOf();
    }

    static <K, V> Map.Transient<K, V> of(K key0, V value0) {
      final Map.Transient<K, V> tmp = Map.Transient.of();

      tmp.__put(key0, value0);

      return tmp;
    }

    static <K, V> Map.Transient<K, V> of(K key0, V value0, K key1, V value1) {
      final Map.Transient<K, V> tmp = Map.Transient.of();

      tmp.__put(key0, value0);
      tmp.__put(key1, value1);

      return tmp;
    }

    static <K, V> Map.Transient<K, V> of(K key0, V value0, K key1, V value1, K key2,
        V value2) {
      final Map.Transient<K, V> tmp = Map.Transient.of();

      tmp.__put(key0, value0);
      tmp.__put(key1, value1);
      tmp.__put(key2, value2);

      return tmp;
    }

    static <K, V> Map.Transient<K, V> of(K key0, V value0, K key1, V value1, K key2,
        V value2, K key3, V value3) {
      final Map.Transient<K, V> tmp = Map.Transient.of();

      tmp.__put(key0, value0);
      tmp.__put(key1, value1);
      tmp.__put(key2, value2);
      tmp.__put(key3, value3);

      return tmp;
    }

    static <K, V> Map.Transient<K, V> of(K key0, V value0, K key1, V value1, K key2,
        V value2, K key3, V value3, K key4, V value4) {
      final Map.Transient<K, V> tmp = Map.Transient.of();

      tmp.__put(key0, value0);
      tmp.__put(key1, value1);
      tmp.__put(key2, value2);
      tmp.__put(key3, value3);
      tmp.__put(key4, value4);

      return tmp;
    }

    static <K, V> Map.Transient<K, V> of(K key0, V value0, K key1, V value1, K key2,
        V value2, K key3, V value3, K key4, V value4, K key5, V value5) {
      final Map.Transient<K, V> tmp = Map.Transient.of();

      tmp.__put(key0, value0);
      tmp.__put(key1, value1);
      tmp.__put(key2, value2);
      tmp.__put(key3, value3);
      tmp.__put(key4, value4);
      tmp.__put(key5, value5);

      return tmp;
    }

  }

}
