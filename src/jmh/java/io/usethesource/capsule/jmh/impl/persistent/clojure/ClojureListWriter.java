/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.jmh.impl.persistent.clojure;

import clojure.lang.IPersistentVector;
import clojure.lang.ITransientVector;
import clojure.lang.PersistentVector;
import io.usethesource.capsule.jmh.api.JmhList;
import io.usethesource.capsule.jmh.api.JmhValue;
import io.usethesource.capsule.jmh.impl.AbstractListBuilder;

final class ClojureListWriter extends AbstractListBuilder {

  private ITransientVector vector = PersistentVector.EMPTY.asTransient();

  @Override
  protected void append(JmhValue item) {
    final ITransientVector result = (ITransientVector) vector.conj(item);
    if (result != vector) {
      vector = result;
    }
  }

  @Override
  protected JmhList build() {
    return new ClojureList((IPersistentVector) vector.persistent());
  }
}
