/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.jmh.impl.persistent.clojure;

import io.usethesource.capsule.jmh.api.JmhList;
import io.usethesource.capsule.jmh.api.JmhValueFactory;

public class ClojureRrbValueFactory implements JmhValueFactory {

  @Override
  public JmhList.Builder listBuilder() {
    return new ClojureRrbListWriter();
  }

  @Override
  public String toString() {
    return "VF_CLOJURE_RRB";
  }
}
