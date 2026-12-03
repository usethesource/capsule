/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.jmh.impl.persistent.clojure;

import clojure.java.api.Clojure;
import clojure.lang.IFn;
import clojure.lang.IPersistentVector;
import io.usethesource.capsule.jmh.api.JmhList;
import io.usethesource.capsule.jmh.api.JmhValue;
import java.util.Iterator;

final class ClojureRrbList implements JmhList {

  private static final String NAMESPACE = "clojure.core.rrb-vector";

  // The vars of a namespace resolve only after the namespace is loaded.
  static {
    Clojure.var("clojure.core", "require").invoke(Clojure.read(NAMESPACE));
  }

  static final IFn VECTOR = Clojure.var(NAMESPACE, "vector");
  private static final IFn CATVEC = Clojure.var(NAMESPACE, "catvec");
  private static final IFn SUBVEC = Clojure.var(NAMESPACE, "subvec");

  private final IPersistentVector xs;

  ClojureRrbList(IPersistentVector xs) {
    this.xs = xs;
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
    return new ClojureRrbList(xs.assocN(index, item));
  }

  @Override
  public JmhList insertAt(int index, JmhValue item) {
    throw new UnsupportedOperationException("core.rrb-vector has no insert at an index.");
  }

  @Override
  public JmhList delete(int index) {
    throw new UnsupportedOperationException("core.rrb-vector has no delete at an index.");
  }

  // core.rrb-vector's subvec is a structural slice in O(log n). Unlike RT.subvec, it keeps no
  // element outside the range reachable.
  @Override
  public JmhList take(int count) {
    return new ClojureRrbList((IPersistentVector) SUBVEC.invoke(xs, 0, count));
  }

  @Override
  public JmhList drop(int count) {
    return new ClojureRrbList((IPersistentVector) SUBVEC.invoke(xs, count, xs.count()));
  }

  @Override
  public JmhList slice(int fromIndex, int toIndex) {
    return new ClojureRrbList((IPersistentVector) SUBVEC.invoke(xs, fromIndex, toIndex));
  }

  // core.rrb-vector has no prepend; catvec with a one-element vector is its O(log n) form.
  @Override
  public JmhList pushFront(JmhValue item) {
    return new ClojureRrbList((IPersistentVector) CATVEC.invoke(VECTOR.invoke(item), xs));
  }

  // In 0.2.1, conj on a vector built by catvec can write into the input's size table; see
  // JmhListBenchmarks.setUp for the benchmark it rules out.
  @Override
  public JmhList pushBack(JmhValue item) {
    return new ClojureRrbList(xs.cons(item));
  }

  @Override
  public JmhList concatenate(JmhList that) {
    return new ClojureRrbList((IPersistentVector) CATVEC.invoke(xs, that.unwrap()));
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

    if (other instanceof ClojureRrbList) {
      ClojureRrbList that = (ClojureRrbList) other;

      return xs.equals(that.xs);
    }

    return false;
  }

  @Override
  public Object unwrap() {
    return xs;
  }
}
