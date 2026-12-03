/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.jmh.api;

import java.util.Iterator;

public interface JmhList extends JmhValue, Iterable<JmhValue> {

  boolean isEmpty();

  int size();

  boolean contains(JmhValue element);

  /**
   * Element at {@code index}, for the indexed-read benchmarks ({@code timeHotRandomGet}, {@code
   * timeHotDependentRandomGet}, {@code timeHotSequentialGet}).
   */
  JmhValue get(int index);

  /**
   * Returns a list with the element at {@code index} replaced by {@code item}. Required for mutator
   * benchmarks ({@code timeUpdate}, {@code timeSequentialUpdateChain}).
   */
  JmhList update(int index, JmhValue item);

  /**
   * Returns a new list with {@code item} inserted at {@code index}. Adapters of libraries without
   * an insert at an index throw {@link UnsupportedOperationException}.
   */
  JmhList insertAt(int index, JmhValue item);

  /**
   * Returns a new list without the element at {@code index}. Adapters of libraries without a delete
   * at an index throw {@link UnsupportedOperationException}.
   */
  JmhList delete(int index);

  /**
   * Returns the first {@code count} elements, for {@code 0 <= count <= size()}. The result can be a
   * view that keeps this list reachable.
   */
  JmhList take(int count);

  /**
   * Returns the elements after the first {@code count}, for {@code 0 <= count <= size()}. The
   * result can be a view that keeps this list reachable.
   */
  JmhList drop(int count);

  /**
   * Returns the elements from {@code fromIndex}, inclusive, to {@code toIndex}, exclusive, for
   * {@code 0 <= fromIndex <= toIndex <= size()}. The result can be a view that keeps this list
   * reachable.
   */
  JmhList slice(int fromIndex, int toIndex);

  JmhList pushFront(JmhValue item);

  JmhList pushBack(JmhValue item);

  JmhList concatenate(JmhList that);

  @Override
  Iterator<JmhValue> iterator();

  interface Builder extends JmhBuilder {

    void pushBack(JmhValue item);

    void pushBackAll(Iterable<? extends JmhValue> collection);

    @Override
    JmhList done();
  }
}
