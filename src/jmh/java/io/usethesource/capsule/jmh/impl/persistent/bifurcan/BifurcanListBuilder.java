/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.jmh.impl.persistent.bifurcan;

import io.lacuna.bifurcan.List;
import io.usethesource.capsule.jmh.api.JmhList;
import io.usethesource.capsule.jmh.api.JmhValue;
import io.usethesource.capsule.jmh.impl.AbstractListBuilder;

final class BifurcanListBuilder extends AbstractListBuilder {

  private List<JmhValue> list = List.<JmhValue>empty().linear();

  @Override
  protected void append(JmhValue item) {
    final List<JmhValue> result = list.addLast(item);
    if (result != list) {
      list = result;
    }
  }

  @Override
  protected JmhList build() {
    return new BifurcanList(list.forked());
  }
}
