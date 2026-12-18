/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import io.usethesource.capsule.Vector;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.Timeout;

/**
 * Mixed-operation traces against an {@link ArrayList} oracle. The shorter traces check structural
 * invariants after each operation and periodically check the whole sequence. All traces check the
 * neighbourhood of each edit. Concatenation draws from independently constructed side vectors to
 * exercise merges between different shapes.
 */
public class PersistentRelaxedVectorRandomTraceTest {

  private static final long[] SEEDS = {0xC0FFEEL, 0xFEEDFACEL};
  private static final int TRACE_OPS = 100_000;
  private static final int MAX_VECTOR_SIZE = 5_000;
  private static final int SIDE_VECTOR_POOL = 4;

  @Rule public final Timeout timeout = Timeout.seconds(300);

  private enum Op {
    PUSH_BACK,
    PUSH_FRONT,
    UPDATE,
    TAKE,
    DROP,
    INSERT_AT,
    DELETE,
    CONCATENATE_OTHER
  }

  @Test
  public void randomTraceMatchesArrayListAndPreservesInvariants() {
    for (long seed : SEEDS) {
      final int[] stepsByDepth = runTrace(seed, TRACE_OPS, MAX_VECTOR_SIZE);
      assertTrue(
          "steps on trees of depth three (seed=" + seed + "): " + stepsByDepth[3],
          stepsByDepth[3] >= TRACE_OPS / 4);
    }
  }

  /**
   * Runs a trace on a vector of 32^3 + 65 to 80,000 elements, so that its tree has depth four at
   * every step. The checks after each operation grow with the vector size, so this trace has fewer
   * operations than {@link #randomTraceMatchesArrayListAndPreservesInvariants}.
   */
  @Test
  public void largeTraceCoversDepthFour() {
    final int traceOps = 5_000;
    final int[] stepsByDepth =
        runTrace(0xBEEF_BAEEL, traceOps, 80_000, 50_000, minimalSizeForDepth(4));
    assertEquals("steps on trees of depth four", traceOps, stepsByDepth[4]);
  }

  /**
   * Keeps a tree of depth five at every step and checks the final structure and element order.
   * Checking every intermediate tree would traverse the full fixture on each step.
   */
  @Test
  public void depthFiveStressTrace() {
    final int traceOps = 1_000;
    final int[] stepsByDepth =
        runDeepTrace(0xCAFE_F00DL, traceOps, 1_500_000, 1_100_000, minimalSizeForDepth(5));
    assertEquals("steps on trees of depth five", traceOps, stepsByDepth[5]);
  }

  private static int minimalSizeForDepth(int depth) {
    final int lowerDepthCapacity = 1 << (PersistentRelaxedVector.BIT_PARTITION_SIZE * (depth - 1));
    final int headAndTailCapacity = 2 * PersistentRelaxedVector.BIT_COUNT_OF_INDEX;
    return lowerDepthCapacity + headAndTailCapacity + 1;
  }

  private static int[] runTrace(long seed, int traceOps, int maxSize) {
    return runTrace(seed, traceOps, maxSize, 0, 0);
  }

  private static int[] runTrace(
      long seed, int traceOps, int maxSize, int initialSize, int minSize) {
    return runTrace(seed, traceOps, maxSize, initialSize, minSize, true);
  }

  private static int[] runDeepTrace(
      long seed, int traceOps, int maxSize, int initialSize, int minSize) {
    return runTrace(seed, traceOps, maxSize, initialSize, minSize, false);
  }

  private static int[] runTrace(
      long seed,
      int traceOps,
      int maxSize,
      int initialSize,
      int minSize,
      boolean checkInvariantsPerStep) {
    final Random rng = new Random(seed);
    Vector.Immutable<Integer> primary = PersistentRelaxedVector.of();
    final List<Integer> oracle = new ArrayList<>();
    for (int i = 0; i < initialSize; i++) {
      primary = primary.pushBack(i);
      oracle.add(i);
    }

    final int sideSizeCap = 1 + maxSize / 16;
    final SideVector[] sides = new SideVector[SIDE_VECTOR_POOL];
    for (int i = 0; i < sides.length; i++) {
      sides[i] = new SideVector(rng, sideSizeCap);
    }

    final int[] stepsByDepth = new int[8];
    for (int step = 0; step < traceOps; step++) {
      final Op op = pickOp(rng, oracle.size(), maxSize, minSize);
      final int editIndex;
      switch (op) {
        case PUSH_BACK:
          {
            editIndex = oracle.size();
            final int value = rng.nextInt();
            primary = primary.pushBack(value);
            oracle.add(value);
            break;
          }
        case PUSH_FRONT:
          {
            editIndex = 0;
            final int value = rng.nextInt();
            primary = primary.pushFront(value);
            oracle.add(0, value);
            break;
          }
        case UPDATE:
          {
            editIndex = rng.nextInt(oracle.size());
            final int value = rng.nextInt();
            primary = primary.update(editIndex, value);
            oracle.set(editIndex, value);
            break;
          }
        case TAKE:
          {
            final int count = oracle.size() - removalCount(rng, oracle.size() - minSize);
            editIndex = count - 1;
            primary = primary.take(count);
            while (oracle.size() > count) {
              oracle.remove(oracle.size() - 1);
            }
            break;
          }
        case DROP:
          {
            editIndex = 0;
            final int count = removalCount(rng, oracle.size() - minSize);
            primary = primary.drop(count);
            oracle.subList(0, count).clear();
            break;
          }
        case INSERT_AT:
          {
            editIndex = rng.nextInt(oracle.size() + 1);
            final int value = rng.nextInt();
            primary = primary.insertAt(editIndex, value);
            oracle.add(editIndex, value);
            break;
          }
        case DELETE:
          {
            editIndex = rng.nextInt(oracle.size());
            primary = primary.delete(editIndex);
            oracle.remove(editIndex);
            break;
          }
        case CONCATENATE_OTHER:
          {
            // Cross-vector concat: pull a side vector with an independent history. After the merge,
            // refresh that slot so subsequent picks see fresh shapes.
            final int slot = rng.nextInt(SIDE_VECTOR_POOL);
            editIndex = oracle.size();
            primary = primary.concatenate(sides[slot].vector);
            oracle.addAll(sides[slot].oracle);
            sides[slot] = new SideVector(rng, sideSizeCap);
            break;
          }
        default:
          throw new AssertionError(op);
      }

      final PersistentRelaxedVector<Integer> vector = (PersistentRelaxedVector<Integer>) primary;
      if (vector.length > vector.head.length + vector.tail.length) {
        stepsByDepth[vector.shift / PersistentRelaxedVector.BIT_PARTITION_SIZE + 1]++;
      }
      final String context = "step " + step + " op " + op + " (seed=" + seed + ")";
      assertEquals(context, oracle.size(), primary.size());
      for (int i = Math.max(0, editIndex - 1); i < oracle.size() && i <= editIndex + 1; i++) {
        assertEquals(context + " index " + i, oracle.get(i), primary.get(i));
      }
      if (checkInvariantsPerStep) {
        PersistentRelaxedVectorOccupancy.check(primary);
        if (step % 128 == 0) {
          assertEquals(context, oracle, primary);
        }
      }
    }

    int idx = 0;
    for (Integer element : primary) {
      assertEquals("element " + idx + " (seed=" + seed + ")", oracle.get(idx++), element);
    }
    assertEquals("final size (seed=" + seed + ")", oracle.size(), idx);
    if (!checkInvariantsPerStep) {
      PersistentRelaxedVectorOccupancy.check(primary);
    }
    return stepsByDepth;
  }

  // With uniform counts alone, a cut removes half of the removable elements on average, and the
  // vector stays far below its size bound. A short count of up to 64 can still pass a full head
  // or tail of 32 elements and cut into the tree.
  private static int removalCount(Random rng, int removable) {
    return rng.nextInt(16) == 0
        ? rng.nextInt(removable + 1)
        : rng.nextInt(Math.min(removable, 2 * PersistentRelaxedVector.BIT_COUNT_OF_INDEX) + 1);
  }

  private static Op pickOp(Random rng, int currentSize, int maxSize, int minSize) {
    while (true) {
      final Op op = Op.values()[rng.nextInt(Op.values().length)];
      switch (op) {
        case PUSH_BACK:
        case PUSH_FRONT:
        case INSERT_AT:
          if (currentSize < maxSize) {
            return op;
          }
          continue;
        case UPDATE:
          if (currentSize > 0) {
            return op;
          }
          continue;
        case TAKE:
        case DELETE:
          if (currentSize > minSize) {
            return op;
          }
          continue;
        case DROP:
          return op; // valid for any size including 0.
        case CONCATENATE_OTHER:
          // A side vector has at most maxSize / 16 elements, so the result stays within maxSize.
          if (currentSize + maxSize / 16 <= maxSize) {
            return op;
          }
          continue;
        default:
          throw new AssertionError(op);
      }
    }
  }

  private static final class SideVector {
    final Vector.Immutable<Integer> vector;
    final List<Integer> oracle;

    SideVector(Random rng, int sizeCap) {
      final int size = rng.nextInt(sizeCap);
      Vector.Immutable<Integer> built = PersistentRelaxedVector.of();
      oracle = new ArrayList<>(size);
      for (int i = 0; i < size; i++) {
        final int value = rng.nextInt();
        built = built.pushBack(value);
        oracle.add(value);
      }
      if (size > 4 && rng.nextBoolean()) {
        final int frontPad = rng.nextInt(Math.min(size, 32) + 1);
        final int targetSize = size - frontPad - rng.nextInt(Math.min(size - frontPad, 32) + 1);
        if (targetSize > 0) {
          built = built.drop(frontPad).take(targetSize);
          oracle.subList(frontPad + targetSize, size).clear();
          oracle.subList(0, frontPad).clear();
        }
      }
      vector = built;
    }
  }
}
