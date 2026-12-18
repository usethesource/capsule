/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import com.pholser.junit.quickcheck.runner.JUnitQuickcheck;
import io.usethesource.capsule.AbstractVectorProperties;
import io.usethesource.capsule.Vector;
import org.junit.Rule;
import org.junit.rules.Timeout;
import org.junit.runner.RunWith;

@RunWith(JUnitQuickcheck.class)
public class PersistentRelaxedVectorPropertiesTest
    extends AbstractVectorProperties<Integer, PersistentRelaxedVector<Integer>> {

  @Rule public final Timeout timeout = Timeout.seconds(300);

  @Override
  protected Vector.Immutable<Integer> emptyVector() {
    return PersistentRelaxedVector.of();
  }

  @Override
  protected void checkInvariants(Vector.Immutable<?> vector) {
    PersistentRelaxedVectorOccupancy.check(vector);
  }
}
