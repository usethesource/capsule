/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule;

import io.usethesource.capsule.annotation.Experimental;

/**
 * An indexed sequence of elements with persistent and transient (single-thread builder) variants.
 * {@code Vector} exposes the read-only operations. The edit operations of {@link Immutable} return
 * the result as a vector, and those of {@link Transient} change the builder.
 *
 * <p>{@code null} elements are permitted. The maximum size is {@link Integer#MAX_VALUE}. Operations
 * that would exceed it throw {@link ArithmeticException} and leave the vector unchanged.
 *
 * <p>No vector supports the {@link java.util.List} mutators, such as {@code add}, {@code set},
 * {@code remove}, {@code addAll}, {@code clear}, {@code sort} and {@code replaceAll}. They throw
 * {@link UnsupportedOperationException}, also on a {@link Transient} and on {@code subList} views.
 * So do {@code remove} on an iterator and {@code set}, {@code add} and {@code remove} on a list
 * iterator. Some Java runtimes add {@code removeFirst} and {@code removeLast} to {@code
 * java.util.List}. On an empty vector or view, these two methods can throw {@link
 * java.util.NoSuchElementException} instead, as {@code java.util.List} permits. Use the operations
 * of {@link Immutable} and {@link Transient} instead.
 *
 * <p>The API is {@link Experimental} and may change without notice.
 */
@Experimental
public interface Vector<K> extends java.util.List<K> {

  /** Returns the number of elements. */
  @Override
  int size();

  /** Returns whether this vector has no elements. */
  @Override
  boolean isEmpty();

  /**
   * Returns whether this vector holds an element {@code e} with {@code Objects.equals(object, e)}.
   */
  @Override
  boolean contains(Object object);

  /**
   * Returns the element at {@code index}.
   *
   * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
   */
  @Override
  K get(int index);

  /**
   * Returns the index of the first element {@code e} with {@code Objects.equals(object, e)}, or
   * {@code -1} if there is none.
   */
  @Override
  int indexOf(Object object);

  /**
   * Returns the index of the last element {@code e} with {@code Objects.equals(object, e)}, or
   * {@code -1} if there is none.
   */
  @Override
  int lastIndexOf(Object object);

  @Override
  default K set(int index, K element) {
    throw new UnsupportedOperationException();
  }

  @Override
  default void add(int index, K element) {
    throw new UnsupportedOperationException();
  }

  @Override
  default K remove(int index) {
    throw new UnsupportedOperationException();
  }

  @Override
  default boolean add(K element) {
    throw new UnsupportedOperationException();
  }

  @Override
  default boolean remove(Object object) {
    throw new UnsupportedOperationException();
  }

  @Override
  default boolean addAll(java.util.Collection<? extends K> collection) {
    throw new UnsupportedOperationException();
  }

  @Override
  default boolean addAll(int index, java.util.Collection<? extends K> collection) {
    throw new UnsupportedOperationException();
  }

  @Override
  default boolean removeAll(java.util.Collection<?> collection) {
    throw new UnsupportedOperationException();
  }

  @Override
  default boolean retainAll(java.util.Collection<?> collection) {
    throw new UnsupportedOperationException();
  }

  @Override
  default void clear() {
    throw new UnsupportedOperationException();
  }

  @Override
  default void sort(java.util.Comparator<? super K> comparator) {
    throw new UnsupportedOperationException();
  }

  @Override
  default void replaceAll(java.util.function.UnaryOperator<K> operator) {
    throw new UnsupportedOperationException();
  }

  @Override
  default boolean removeIf(java.util.function.Predicate<? super K> filter) {
    throw new UnsupportedOperationException();
  }

  /**
   * A persistent vector. Its edit operations leave the receiver unchanged and return the result as
   * a vector. A result with the same elements as the receiver or as an operand can be that vector
   * itself. Instances are safe to publish across threads.
   *
   * <p>Equality follows {@link java.util.List#equals(Object)} semantics; {@code hashCode} follows
   * {@link java.util.List#hashCode()}.
   */
  @Experimental
  interface Immutable<K> extends Vector<K> {

    /**
     * Returns a vector with {@code item} inserted at {@code index}.
     *
     * @throws IndexOutOfBoundsException if {@code index < 0 || index > size()}
     * @throws ArithmeticException if the size of the result would exceed {@link Integer#MAX_VALUE}
     */
    Vector.Immutable<K> insertAt(int index, K item);

    /**
     * Returns a vector with the element at {@code index} replaced by {@code item}.
     *
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     */
    Vector.Immutable<K> update(int index, K item);

    /**
     * Returns a vector with the element at {@code index} removed.
     *
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     */
    Vector.Immutable<K> delete(int index);

    /**
     * Returns a vector with {@code item} prepended.
     *
     * @throws ArithmeticException if the size of the result would exceed {@link Integer#MAX_VALUE}
     */
    Vector.Immutable<K> pushFront(K item);

    /**
     * Returns a vector with {@code item} appended.
     *
     * @throws ArithmeticException if the size of the result would exceed {@link Integer#MAX_VALUE}
     */
    Vector.Immutable<K> pushBack(K item);

    /** Returns the prefix of length {@code count}, clamped to {@code [0, size()]}. */
    Vector.Immutable<K> take(int count);

    /** Returns the suffix after skipping {@code count} elements, clamped to {@code [0, size()]}. */
    Vector.Immutable<K> drop(int count);

    /**
     * Returns the concatenation of {@code this} followed by {@code that}.
     *
     * @throws ArithmeticException if the size of the result would exceed {@link Integer#MAX_VALUE}
     */
    Vector.Immutable<K> concatenate(Vector.Immutable<K> that);

    /** Returns whether this implementation can produce a {@link Transient} builder. */
    boolean isTransientSupported();

    /**
     * Returns a transient builder seeded from this vector. The returned builder is owned by the
     * calling thread.
     *
     * @throws UnsupportedOperationException if {@link #isTransientSupported()} returns {@code
     *     false}
     */
    Vector.Transient<K> asTransient();

    /** Returns the empty vector. */
    static <K> Vector.Immutable<K> of() {
      return io.usethesource.capsule.core.PersistentRelaxedVector.<K>of();
    }

    /** Returns a vector of the given element. */
    static <K> Vector.Immutable<K> of(K item) {
      return io.usethesource.capsule.core.PersistentRelaxedVector.of(item);
    }

    /** Returns a vector of the given elements. */
    static <K> Vector.Immutable<K> of(K item0, K item1) {
      return io.usethesource.capsule.core.PersistentRelaxedVector.of(item0, item1);
    }

    /** Returns a vector of the given elements. */
    static <K> Vector.Immutable<K> of(K item0, K item1, K item2) {
      return io.usethesource.capsule.core.PersistentRelaxedVector.of(item0, item1, item2);
    }

    /** Returns a vector of the given elements. */
    static <K> Vector.Immutable<K> of(K item0, K item1, K item2, K item3) {
      return io.usethesource.capsule.core.PersistentRelaxedVector.of(item0, item1, item2, item3);
    }

    /** Returns a vector of the given elements. */
    static <K> Vector.Immutable<K> of(K item0, K item1, K item2, K item3, K item4) {
      return io.usethesource.capsule.core.PersistentRelaxedVector.of(
          item0, item1, item2, item3, item4);
    }
  }

  /**
   * A transient (single-thread mutable) vector builder. Mutators always return {@code true}.
   * Read-only operations are inherited from {@link Vector}.
   *
   * <p>Equality follows {@link java.util.List#equals(Object)} semantics; {@code hashCode} follows
   * {@link java.util.List#hashCode()}.
   *
   * <p>The builder's write capability is owned by the creating thread. Mutating it from any other
   * thread, or after {@link #freeze()}, throws {@link IllegalStateException}.
   *
   * <p>Iterators, spliterators and {@code subList} views of a builder see later {@code update}
   * calls. After a structural change ({@code pushBack}, {@code pushFront}, {@code insertAt} or
   * {@code delete}), advancing a bound iterator or spliterator, and reading a {@code subList} view,
   * throw {@link java.util.ConcurrentModificationException}. As on {@link java.util.ArrayList},
   * {@code hasNext}, {@code hasPrevious}, {@code nextIndex} and {@code previousIndex} do not check
   * for changes.
   *
   * <p>When traversing the builder directly, {@code forEach}, {@code forEachRemaining} and {@code
   * tryAdvance} also throw {@link java.util.ConcurrentModificationException} if the last action
   * makes a structural change. This check is not guaranteed when traversing a {@code subList} view.
   */
  @Experimental
  interface Transient<K> extends Vector<K> {

    /**
     * Inserts {@code item} at {@code index}.
     *
     * @throws IndexOutOfBoundsException if {@code index < 0 || index > size()}
     * @throws IllegalStateException if the builder is frozen or used from another thread
     * @throws ArithmeticException if the new size would exceed {@link Integer#MAX_VALUE}
     */
    boolean insertAt(int index, K item);

    /**
     * Replaces the element at {@code index} with {@code item}.
     *
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     * @throws IllegalStateException if the builder is frozen or used from another thread
     */
    boolean update(int index, K item);

    /**
     * Removes the element at {@code index}.
     *
     * @throws IndexOutOfBoundsException if {@code index < 0 || index >= size()}
     * @throws IllegalStateException if the builder is frozen or used from another thread
     */
    boolean delete(int index);

    /**
     * Prepends {@code item}.
     *
     * @throws IllegalStateException if the builder is frozen or used from another thread
     * @throws ArithmeticException if the new size would exceed {@link Integer#MAX_VALUE}
     */
    boolean pushFront(K item);

    /**
     * Appends {@code item}.
     *
     * @throws IllegalStateException if the builder is frozen or used from another thread
     * @throws ArithmeticException if the new size would exceed {@link Integer#MAX_VALUE}
     */
    boolean pushBack(K item);

    /**
     * Freezes this builder and returns an immutable snapshot. After {@code freeze()}, {@code
     * insertAt}, {@code update}, {@code delete}, {@code pushFront}, {@code pushBack} and {@code
     * freeze} throw {@link IllegalStateException}. To edit the snapshot again, call {@link
     * Immutable#asTransient()} on it.
     *
     * @throws IllegalStateException if the builder is frozen or used from another thread
     */
    Vector.Immutable<K> freeze();

    /** Returns an empty builder owned by the calling thread. */
    static <K> Vector.Transient<K> of() {
      return Vector.Immutable.<K>of().asTransient();
    }

    /** Returns a builder of the given element, owned by the calling thread. */
    static <K> Vector.Transient<K> of(K item) {
      return Vector.Immutable.of(item).asTransient();
    }

    /** Returns a builder of the given elements, owned by the calling thread. */
    static <K> Vector.Transient<K> of(K item0, K item1) {
      return Vector.Immutable.of(item0, item1).asTransient();
    }

    /** Returns a builder of the given elements, owned by the calling thread. */
    static <K> Vector.Transient<K> of(K item0, K item1, K item2) {
      return Vector.Immutable.of(item0, item1, item2).asTransient();
    }

    /** Returns a builder of the given elements, owned by the calling thread. */
    static <K> Vector.Transient<K> of(K item0, K item1, K item2, K item3) {
      return Vector.Immutable.of(item0, item1, item2, item3).asTransient();
    }

    /** Returns a builder of the given elements, owned by the calling thread. */
    static <K> Vector.Transient<K> of(K item0, K item1, K item2, K item3, K item4) {
      return Vector.Immutable.of(item0, item1, item2, item3, item4).asTransient();
    }
  }
}
