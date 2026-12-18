/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import io.usethesource.capsule.Vector;
import io.usethesource.capsule.core.PersistentRelaxedVector.AbstractVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.ContentVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.InnerVectorNode;

/** Checks the operands of an asymmetric concatenation before measurement. */
public final class PersistentRelaxedVectorConcatLayout {

  private PersistentRelaxedVectorConcatLayout() {}

  public static void check(Vector.Immutable<?> operand, int length, boolean nested) {
    final PersistentRelaxedVector<?> vector = checkTree(operand, length, nested);
    if (vector.head.length != 0 || vector.tail.length != 3) {
      throw new IllegalStateException("Unexpected buffers for length " + length);
    }
  }

  public static void checkOverflow(
      Vector.Immutable<?> small,
      Vector.Immutable<?> large,
      int length,
      boolean nested,
      boolean smallLeft) {
    final PersistentRelaxedVector<?> largeVector = checkTree(large, length, nested);
    final Object[] facing = smallLeft ? largeVector.head : largeVector.tail;
    if (facing.length != PersistentRelaxedVector.BIT_COUNT_OF_INDEX) {
      throw new IllegalStateException("The facing buffer is not full");
    }
    final PersistentRelaxedVector<?> smallVector = (PersistentRelaxedVector<?>) small;
    smallVector.checkInvariants();
    if (smallVector.length == 0
        || smallVector.head.length + smallVector.tail.length != smallVector.length) {
      throw new IllegalStateException("The short operand is empty or has a tree");
    }
  }

  private static PersistentRelaxedVector<?> checkTree(
      Vector.Immutable<?> operand, int length, boolean nested) {
    final PersistentRelaxedVector<?> vector = (PersistentRelaxedVector<?>) operand;
    vector.checkInvariants();
    if (vector.length != length || vector.shift != 2 * PersistentRelaxedVector.BIT_PARTITION_SIZE) {
      throw new IllegalStateException("Unexpected height for length " + length);
    }

    final int width = PersistentRelaxedVector.BIT_COUNT_OF_INDEX;
    int halfLeaves = 0;
    boolean previousHalf = false;
    for (AbstractVectorNode<?> row : ((InnerVectorNode<?>) vector.root).content) {
      for (AbstractVectorNode<?> leaf : ((InnerVectorNode<?>) row).content) {
        final int size = ((ContentVectorNode<?>) leaf).content.length;
        if (size == width / 2 && !previousHalf) {
          halfLeaves++;
        } else if (size != width) {
          throw new IllegalStateException("Unexpected or adjacent partial leaves");
        }
        previousHalf = size != width;
      }
    }
    if (halfLeaves != (nested ? 2 : 0)) {
      throw new IllegalStateException("Unexpected number of half-full leaves: " + halfLeaves);
    }
    return vector;
  }
}
