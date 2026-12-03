/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.jmh.impl.persistent.clojure;

import clojure.lang.AFn;
import clojure.lang.IEditableCollection;
import clojure.lang.IFn;
import clojure.lang.IPersistentVector;
import clojure.lang.IReduceInit;
import clojure.lang.ITransientCollection;
import clojure.lang.PersistentVector;
import clojure.lang.RT;
import io.usethesource.capsule.jmh.api.JmhList;
import io.usethesource.capsule.jmh.api.JmhValue;
import java.util.Iterator;

class ClojureList implements JmhList {

  private static final IFn TRANSIENT_CONJ =
      new AFn() {
        @Override
        public Object invoke(Object result, Object item) {
          return ((ITransientCollection) result).conj(item);
        }
      };

  protected final IPersistentVector xs;

  protected ClojureList(IPersistentVector xs) {
    this.xs = xs;
  }

  protected ClojureList() {
    this(PersistentVector.EMPTY);
  }

  protected ClojureList(JmhValue... values) {
    this(PersistentVector.create((Object[]) values));
  }

  @SuppressWarnings("unchecked")
  @Override
  public Iterator<JmhValue> iterator() {
    return ((Iterable<JmhValue>) xs).iterator();
  }

  @Override
  public boolean isEmpty() {
    return size() == 0;
  }

  @Override
  public int size() {
    return xs.count();
  }

  @Override
  public boolean contains(JmhValue element) {
    for (JmhValue candidate : this) {
      if (candidate.equals(element)) {
        return true;
      }
    }
    return false;
  }

  @Override
  public JmhValue get(int index) {
    return (JmhValue) xs.nth(index);
  }

  @Override
  public JmhList update(int index, JmhValue item) {
    return new ClojureList(xs.assocN(index, item));
  }

  @Override
  public JmhList insertAt(int index, JmhValue item) {
    throw new UnsupportedOperationException(
        "Clojure's PersistentVector has no insert at an index.");
  }

  @Override
  public JmhList delete(int index) {
    throw new UnsupportedOperationException(
        "Clojure's PersistentVector has no delete at an index.");
  }

  // take, drop and slice return RT.subvec views in O(1). A view keeps the whole source vector
  // reachable.
  @Override
  public JmhList take(int count) {
    return new ClojureList(RT.subvec(xs, 0, count));
  }

  @Override
  public JmhList drop(int count) {
    return new ClojureList(RT.subvec(xs, count, xs.count()));
  }

  @Override
  public JmhList slice(int fromIndex, int toIndex) {
    return new ClojureList(RT.subvec(xs, fromIndex, toIndex));
  }

  // PersistentVector has no prepend, so this copies the vector as (vec (cons item xs)) does.
  @Override
  public JmhList pushFront(JmhValue item) {
    return new ClojureList(PersistentVector.create(RT.cons(item, xs)));
  }

  @Override
  public JmhList pushBack(JmhValue item) {
    return new ClojureList(xs.cons(item));
  }

  // The first branch does the work of (into xs ys). The SubVector that take returns has neither a
  // transient form nor reduce, so it takes the second branch.
  @Override
  public JmhList concatenate(JmhList that) {
    final Object ys = that.unwrap();
    if (xs instanceof IEditableCollection && ys instanceof IReduceInit) {
      final Object result =
          ((IReduceInit) ys).reduce(TRANSIENT_CONJ, ((IEditableCollection) xs).asTransient());
      return new ClojureList((IPersistentVector) ((ITransientCollection) result).persistent());
    }
    IPersistentVector result = xs;
    for (Object y : (Iterable<?>) ys) {
      result = result.cons(y);
    }
    return new ClojureList(result);
  }

  @Override
  public int hashCode() {
    return xs.hashCode();
  }

  @Override
  public boolean equals(Object other) {
    if (other == this) {
      return true;
    }
    if (other == null) {
      return false;
    }

    if (other instanceof ClojureList) {
      ClojureList that = (ClojureList) other;

      return xs.equals(that.xs);
    }

    return false;
  }

  @Override
  public Object unwrap() {
    return xs;
  }
}
