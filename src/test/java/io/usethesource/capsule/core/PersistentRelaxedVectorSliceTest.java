/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

import io.usethesource.capsule.Vector;
import io.usethesource.capsule.core.PersistentRelaxedVector.AbstractVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.ContentVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.InnerVectorNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.Test;

public class PersistentRelaxedVectorSliceTest {
  private static final int WIDTH = PersistentRelaxedVector.BIT_COUNT_OF_INDEX;
  private static final int HALF = WIDTH / 2;

  // Minimize the available reserve at every level. Any partial cut can
  // propagate all the way up to the root.
  private static AbstractVectorNode<Integer> subtree(int depth, List<Integer> values) {
    if (depth == 0) {
      Object[] items = new Object[HALF];
      for (int i = 0; i < HALF; i++) {
        items[i] = values.size();
        values.add(values.size());
      }
      return new ContentVectorNode<>(items);
    }
    return branch(depth, HALF, values);
  }

  private static InnerVectorNode<Integer> branch(int depth, int arity, List<Integer> values) {
    AbstractVectorNode<?>[] children = new AbstractVectorNode<?>[arity];
    int base = values.size();
    int[] ends = new int[arity];
    for (int i = 0; i < arity; i++) {
      children[i] = subtree(depth - 1, values);
      ends[i] = values.size() - base;
    }
    return new InnerVectorNode<>(children, ends);
  }

  private static PersistentRelaxedVector<Integer> check(
      PersistentRelaxedVector<Integer> source, List<Integer> values, int from, int to) {
    PersistentRelaxedVector<Integer> result =
        (PersistentRelaxedVector<Integer>) source.subList(from, to);
    PersistentRelaxedVectorOccupancy.check(result);
    assertEquals(values.subList(from, to), result);
    if (from != to) {
      assertEquals(values.get(from), result.get(0));
      assertEquals(values.get(to - 1), result.get(to - from - 1));
    }
    return result;
  }

  @Test
  public void independentAndOverlappingRepairs() {
    for (int depth = 1; depth <= 3; depth++) {
      List<Integer> values = new ArrayList<>();
      InnerVectorNode<Integer> root = branch(depth, 5, values);
      int span = values.size() / 5;
      PersistentRelaxedVector<Integer> source =
          new PersistentRelaxedVector<>(
              root,
              depth * PersistentRelaxedVector.BIT_PARTITION_SIZE,
              values.size(),
              new Object[0]);
      PersistentRelaxedVectorOccupancy.check(source);
      int[] offsets = {1, HALF - 1, HALF, span / 2, span - HALF, span - 1};
      for (int from : offsets) {
        for (int end : offsets) {
          for (int slots = 3; slots <= 5; slots++) {
            check(source, values, from, slots * span - end);
          }
        }
      }
      PersistentRelaxedVector<Integer> middle = check(source, values, 1, values.size() - 1);
      assertArrayEquals(values.subList(1, HALF).toArray(), middle.head);
      assertArrayEquals(
          values.subList(values.size() - HALF, values.size() - 1).toArray(), middle.tail);
      assertSame(root.content[2], ((InnerVectorNode<?>) middle.root).content[1]);
      assertEquals(values, source);
    }
  }

  @Test
  public void nestedSlicesAcrossBuffersAndRows() {
    List<Integer> values = new ArrayList<>();
    Vector.Transient<Integer> builder = Vector.Transient.of();
    for (int i = 0; i < 7 * WIDTH * WIDTH + 1; i++) {
      values.add(i);
      builder.pushBack(i);
    }
    PersistentRelaxedVector<Integer> source = (PersistentRelaxedVector<Integer>) builder.freeze();
    PersistentRelaxedVectorOccupancy.check(source);
    Random rng = new Random(17);
    for (int run = 0; run < 50; run++) {
      PersistentRelaxedVector<Integer> slice = source;
      int start = 0;
      while (!slice.isEmpty()) {
        int from = rng.nextInt(Math.min(slice.size(), WIDTH * WIDTH));
        int to = slice.size() - 1 - rng.nextInt(Math.min(slice.size() - from, WIDTH * WIDTH));
        slice = check(slice, values.subList(start, start + slice.size()), from, to);
        start += from;
      }
    }
    assertEquals(values, source);
  }
}
