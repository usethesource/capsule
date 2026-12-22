/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule;

import static io.usethesource.capsule.factory.DefaultSetFactory.FACTORY;

import java.util.Collection;
import java.util.Iterator;
import java.util.Optional;

/**
 * A set with persistent and transient (single-thread builder) variants. The edit operations of
 * {@link Immutable} return the result as a set, and those of {@link Transient} change the builder.
 *
 * <p>Elements can be {@code null}, with hash code 0.
 */
public interface Set<K> extends java.util.Set<K> {

  @Override
  int size();

  @Override
  boolean isEmpty();

  @Override
  boolean contains(Object o);

  @Override
  boolean containsAll(Collection<?> c);

  K get(Object o);

  /**
   * Returns the first element in iteration order, or an empty {@link Optional} for an empty set.
   *
   * @return the first element, or an empty {@code Optional}
   * @throws NullPointerException if the first element is {@code null}, as
   *     {@link java.util.stream.Stream#findFirst()} does
   */
  default Optional<K> findFirst() {
    if (isEmpty()) {
      return Optional.empty();
    } else {
      return Optional.of(iterator().next());
    }
  }

  Iterator<K> keyIterator();

  @Override
  boolean equals(Object o);

  @Override
  int hashCode();

  interface Immutable<K> extends Set<K> {

    Set.Immutable<K> __insert(final K key);

    Set.Immutable<K> __remove(final K key);

    /**
     * Returns the union of this set and {@code set}. For equal elements, the result keeps the
     * member of this set. Returns this set if no member is added.
     *
     * @param set the elements to add
     * @return the union of this set and {@code set}
     */
    Set.Immutable<K> __insertAll(final java.util.Set<? extends K> set);

    /**
     * Returns this set without the members that equal an element of {@code set}. Returns this
     * set itself if no member is removed.
     *
     * @param set the elements to remove
     * @return the difference of this set and {@code set}
     */
    Set.Immutable<K> __removeAll(final java.util.Set<? extends K> set);

    /**
     * Returns the members of this set for which {@code set.contains} returns {@code true}.
     * Returns this set if {@code set} contains every member of this set.
     *
     * @param set the elements to keep
     * @return the members of this set that {@code set} contains
     */
    Set.Immutable<K> __retainAll(final java.util.Set<? extends K> set);

    /**
     * Returns the union of this set and {@code other}. For equal members, the result keeps the
     * member of the larger set, or of {@code other} if the sets have the same size.
     *
     * @param other the set to combine with this set
     * @return the union of this set and {@code other}
     */
    default Set.Immutable<K> union(Set.Immutable<K> other) {
      return union(this, other);
    }

    /**
     * Returns the members of this set that have no equal in {@code other}.
     *
     * @param other the set whose members to remove
     * @return the difference of this set and {@code other}
     */
    default Set.Immutable<K> subtract(Set.Immutable<K> other) {
      return subtract(this, other);
    }

    /**
     * Returns the intersection of this set and {@code other}. The result keeps the members of
     * the smaller set, or of this set if the sets have the same size.
     *
     * @param other the set to intersect with this set
     * @return the intersection of this set and {@code other}
     */
    default Set.Immutable<K> intersect(Set.Immutable<K> other) {
      return intersect(this, other);
    }

    boolean isTransientSupported();

    Set.Transient<K> asTransient();

    static <K> Set.Immutable<K> of() {
      return FACTORY.of();
    }

    static <K> Set.Immutable<K> of(K item) {
      return FACTORY.of(item);
    }

    static <K> Set.Immutable<K> of(K item0, K item1) {
      return FACTORY.of(item0, item1);
    }

    static <T> Set.Immutable<T> union(final Set.Immutable<T> set1, final Set.Immutable<T> set2) {

      if (set1 == null && set2 == null) {
        return Set.Immutable.of();
      }
      if (set1 == null) {
        return set2;
      }
      if (set2 == null) {
        return set1;
      }

      if (set1 == set2) {
        return set1;
      }

      final Set.Immutable<T> smaller;
      final Set.Immutable<T> bigger;

      final Set.Immutable<T> unmodified;

      if (set2.size() >= set1.size()) {
        unmodified = set2;
        smaller = set1;
        bigger = set2;
      } else {
        unmodified = set1;
        smaller = set2;
        bigger = set1;
      }

      final Set.Transient<T> tmp = bigger.asTransient();
      boolean modified = false;

      for (T key : smaller) {
        if (tmp.__insert(key)) {
          modified = true;
        }
      }

      if (modified) {
        return tmp.freeze();
      } else {
        return unmodified;
      }
    }

    static <K> Set.Immutable<K> subtract(final Set.Immutable<K> set1, final Set.Immutable<K> set2) {

      if (set1 == null && set2 == null) {
        return Set.Immutable.of();
      }
      if (set1 == set2) {
        return Set.Immutable.of();
      }
      if (set1 == null) {
        return Set.Immutable.of();
      }
      if (set2 == null) {
        return set1;
      }

      final Set.Transient<K> tmp = set1.asTransient();
      boolean modified = false;

      for (K key : set2) {
        if (tmp.__remove(key)) {
          modified = true;
        }
      }

      if (!modified) {
        return set1;
      }
      if (tmp.isEmpty()) {
        return Set.Immutable.of();
      }
      return tmp.freeze();
    }

    static <K> Set.Immutable<K> intersect(final Set.Immutable<K> set1,
        final Set.Immutable<K> set2) {

      if (set1 == null || set1.isEmpty()) {
        return Set.Immutable.of();
      }
      if (set2 == null || set2.isEmpty()) {
        return Set.Immutable.of();
      }

      if (set1 == set2) {
        return set1;
      }

      final Set.Immutable<K> smaller;
      final Set.Immutable<K> bigger;

      final Set.Immutable<K> unmodified;

      if (set2.size() >= set1.size()) {
        unmodified = set1;
        smaller = set1;
        bigger = set2;
      } else {
        unmodified = set2;
        smaller = set2;
        bigger = set1;
      }

      final Set.Transient<K> tmp = smaller.asTransient();
      boolean modified = false;

      for (Iterator<K> it = tmp.iterator(); it.hasNext(); ) {
        final K key = it.next();
        if (!bigger.contains(key)) {
          it.remove();
          modified = true;
        }
      }

      if (!modified) {
        return unmodified;
      }
      if (tmp.isEmpty()) {
        return Set.Immutable.of();
      }
      return tmp.freeze();
    }
  }

  interface Transient<K> extends Set<K> {

    boolean __insert(final K key);

    boolean __remove(final K key);

    boolean __insertAll(final java.util.Set<? extends K> set);

    boolean __removeAll(final java.util.Set<? extends K> set);

    boolean __retainAll(final java.util.Set<? extends K> set);

    Set.Immutable<K> freeze();

    static <K> Set.Transient<K> of() {
      return FACTORY.transientOf();
    }

    static <K> Set.Transient<K> of(K key0) {
      final Set.Transient<K> tmp = Set.Transient.of();

      tmp.__insert(key0);

      return tmp;
    }

    static <K> Set.Transient<K> of(K key0, K key1) {
      final Set.Transient<K> tmp = Set.Transient.of();

      tmp.__insert(key0);
      tmp.__insert(key1);

      return tmp;
    }

    static <K> Set.Transient<K> of(K key0, K key1, K key2) {
      final Set.Transient<K> tmp = Set.Transient.of();

      tmp.__insert(key0);
      tmp.__insert(key1);
      tmp.__insert(key2);

      return tmp;
    }

    static <K> Set.Transient<K> of(K key0, K key1, K key2, K key3) {
      final Set.Transient<K> tmp = Set.Transient.of();

      tmp.__insert(key0);
      tmp.__insert(key1);
      tmp.__insert(key2);
      tmp.__insert(key3);

      return tmp;
    }

    static <K> Set.Transient<K> of(K key0, K key1, K key2, K key3, K key4) {
      final Set.Transient<K> tmp = Set.Transient.of();

      tmp.__insert(key0);
      tmp.__insert(key1);
      tmp.__insert(key2);
      tmp.__insert(key3);
      tmp.__insert(key4);

      return tmp;
    }

    static <K> Set.Transient<K> of(K key0, K key1, K key2, K key3, K key4, K key5) {
      final Set.Transient<K> tmp = Set.Transient.of();

      tmp.__insert(key0);
      tmp.__insert(key1);
      tmp.__insert(key2);
      tmp.__insert(key3);
      tmp.__insert(key4);
      tmp.__insert(key5);

      return tmp;
    }

  }

}
