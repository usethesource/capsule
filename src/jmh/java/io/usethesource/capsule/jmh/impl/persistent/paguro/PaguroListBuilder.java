/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.jmh.impl.persistent.paguro;

import io.usethesource.capsule.jmh.api.JmhList;
import io.usethesource.capsule.jmh.api.JmhValue;
import io.usethesource.capsule.jmh.impl.AbstractListBuilder;
import org.organicdesign.fp.collections.RrbTree;

final class PaguroListBuilder extends AbstractListBuilder {

  private RrbTree.MutRrbt<JmhValue> tree = RrbTree.emptyMutable();

  @Override
  protected void append(JmhValue item) {
    final RrbTree.MutRrbt<JmhValue> result = tree.append(item);
    if (result != tree) {
      tree = result;
    }
  }

  @Override
  protected JmhList build() {
    return new PaguroList(tree.immutable());
  }
}
