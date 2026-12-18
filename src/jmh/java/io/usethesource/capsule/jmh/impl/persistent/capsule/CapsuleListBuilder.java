/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.jmh.impl.persistent.capsule;

import io.usethesource.capsule.Vector;
import io.usethesource.capsule.jmh.api.JmhList;
import io.usethesource.capsule.jmh.api.JmhValue;
import io.usethesource.capsule.jmh.impl.AbstractListBuilder;

/**
 * Appends through one {@link Vector.Transient}, which writes in place, instead of creating a {@link
 * Vector.Immutable} per element. {@link #done()} freezes it once.
 */
final class CapsuleListBuilder extends AbstractListBuilder {

  private final Vector.Transient<JmhValue> transientVector =
      Vector.Immutable.<JmhValue>of().asTransient();

  @Override
  protected void append(JmhValue item) {
    transientVector.pushBack(item);
  }

  @Override
  protected JmhList build() {
    return new CapsuleList(transientVector.freeze());
  }
}
