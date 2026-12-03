/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.jmh.impl;

import io.usethesource.capsule.jmh.api.JmhList;
import io.usethesource.capsule.jmh.api.JmhValue;

public abstract class AbstractListBuilder implements JmhList.Builder {

  private JmhList constructedList;

  protected abstract void append(JmhValue item);

  protected abstract JmhList build();

  @Override
  public final void pushBack(JmhValue item) {
    checkMutation();
    append(item);
  }

  @Override
  public final void pushBackAll(Iterable<? extends JmhValue> collection) {
    checkMutation();
    for (JmhValue item : collection) {
      append(item);
    }
  }

  private void checkMutation() {
    if (constructedList != null) {
      throw new UnsupportedOperationException("Mutation of a finalized builder is not supported.");
    }
  }

  @Override
  public final JmhList done() {
    if (constructedList == null) {
      constructedList = build();
    }

    return constructedList;
  }
}
