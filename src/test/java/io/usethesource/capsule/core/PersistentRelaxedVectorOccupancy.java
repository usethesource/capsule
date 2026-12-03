/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import static org.junit.Assert.assertTrue;

import io.usethesource.capsule.Vector;
import io.usethesource.capsule.core.PersistentRelaxedVector.AbstractVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.ContentVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.InnerVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.TransientRelaxedVector;
import java.lang.reflect.Field;

/** Every non-root node is half full, except inner nodes on a builder's pending edge. */
final class PersistentRelaxedVectorOccupancy {
  private static final Field PENDING = pendingField();

  private PersistentRelaxedVectorOccupancy() {}

  private static Field pendingField() {
    try {
      final Field pending = TransientRelaxedVector.class.getDeclaredField("pending");
      pending.setAccessible(true);
      return pending;
    } catch (NoSuchFieldException e) {
      throw new IllegalStateException(e);
    }
  }

  static void check(Vector.Immutable<?> value) {
    PersistentRelaxedVector<?> vector = (PersistentRelaxedVector<?>) value;
    vector.checkInvariants();
    check(vector.root, true, null);
  }

  static void check(Vector.Transient<?> value) {
    final TransientRelaxedVector<?> builder = (TransientRelaxedVector<?>) value;
    check(builder.peekRoot(), true, String.valueOf(pendingOf(builder)));
  }

  static Object pendingOf(TransientRelaxedVector<?> builder) {
    try {
      return PENDING.get(builder);
    } catch (IllegalAccessException e) {
      throw new IllegalStateException(e);
    }
  }

  static void check(AbstractVectorNode<?> node, boolean root, String pending) {
    int half = PersistentRelaxedVector.BIT_COUNT_OF_INDEX / 2;
    if (node instanceof ContentVectorNode) {
      if (!root) assertTrue("short leaf", ((ContentVectorNode<?>) node).content.length >= half);
      return;
    }
    AbstractVectorNode<?>[] cs = ((InnerVectorNode<?>) node).content;
    int edge = "HEAD".equals(pending) ? 0 : "TAIL".equals(pending) ? cs.length - 1 : -1;
    int min = root ? 2 : edge < 0 ? half : 1;
    if (cs.length < min) throw new AssertionError("inner arity " + cs.length + " below " + min);
    for (int i = 0; i < cs.length; i++) {
      check(cs[i], false, i == edge ? pending : null);
    }
  }
}
