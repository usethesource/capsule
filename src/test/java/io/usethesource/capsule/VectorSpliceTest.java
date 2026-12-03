/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule;

import static org.junit.Assert.assertEquals;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public class VectorSpliceTest {

  @Test
  public void takeDropConcatRoundTrip() {
    final int size = 256;
    final List<Integer> reference = new ArrayList<>();
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    for (int i = 0; i < size; i++) {
      reference.add(i);
      vector = vector.pushBack(i);
    }
    final int split = 100;
    final Vector.Immutable<Integer> rejoined = vector.take(split).concatenate(vector.drop(split));
    assertEquals(reference, rejoined);
    assertEquals(reference.hashCode(), rejoined.hashCode());
  }

  @Test
  public void takeAndDropEdgeCases() {
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    for (int i = 0; i < 1000; i++) {
      vector = vector.pushBack(i);
    }
    // Trivial bounds.
    assertEquals(0, vector.take(0).size());
    assertEquals(0, vector.take(-5).size());
    assertEquals(1000, vector.take(1000).size());
    assertEquals(1000, vector.take(2000).size());
    assertEquals(1000, vector.drop(0).size());
    assertEquals(1000, vector.drop(-1).size());
    assertEquals(0, vector.drop(1000).size());
    assertEquals(0, vector.drop(2000).size());
  }

  @Test
  public void takeAcrossTreeTailBoundaryAtEvery32() {
    final int size = 1024;
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    final List<Integer> reference = new ArrayList<>();
    for (int i = 0; i < size; i++) {
      vector = vector.pushBack(i);
      reference.add(i);
    }
    // Spot-check at every 32-multiple boundary plus a few off-boundary indices.
    for (int count = 1; count <= size; count++) {
      if (count != 1 && count != size && count % 32 != 0 && count % 32 != 1 && count % 32 != 31) {
        continue;
      }
      final Vector.Immutable<Integer> taken = vector.take(count);
      assertEquals("size for take " + count, count, taken.size());
      assertEquals("contents for take " + count, reference.subList(0, count), taken);
    }
  }

  @Test
  public void dropAcrossTreeTailBoundaryAtEvery32() {
    final int size = 1024;
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    final List<Integer> reference = new ArrayList<>();
    for (int i = 0; i < size; i++) {
      vector = vector.pushBack(i);
      reference.add(i);
    }
    for (int count = 0; count <= size; count++) {
      if (count != 0 && count != size && count % 32 != 0 && count % 32 != 1 && count % 32 != 31) {
        continue;
      }
      final Vector.Immutable<Integer> dropped = vector.drop(count);
      assertEquals("size for drop " + count, size - count, dropped.size());
      assertEquals("contents for drop " + count, reference.subList(count, size), dropped);
    }
  }

  @Test
  public void takeDropRoundTripPreservesElements() {
    final int size = 4097;
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    for (int i = 0; i < size; i++) {
      vector = vector.pushBack(i);
    }
    for (int split : new int[] {0, 1, 31, 32, 33, 1024, 1025, 4095, 4096, 4097}) {
      final Vector.Immutable<Integer> rejoined = vector.take(split).concatenate(vector.drop(split));
      assertEquals("size for split " + split, size, rejoined.size());
      for (int i = 0; i < size; i++) {
        assertEquals("at " + i + " for split " + split, Integer.valueOf(i), rejoined.get(i));
      }
    }
  }

  @Test
  public void concatLargeBalancedTreesPreservesElementOrder() {
    final int leftSize = 4096;
    final int rightSize = 4096;
    Vector.Immutable<Integer> left = Vector.Immutable.of();
    for (int i = 0; i < leftSize; i++) {
      left = left.pushBack(i);
    }
    Vector.Immutable<Integer> right = Vector.Immutable.of();
    for (int i = 0; i < rightSize; i++) {
      right = right.pushBack(leftSize + i);
    }
    final Vector.Immutable<Integer> joined = left.concatenate(right);
    assertEquals(leftSize + rightSize, joined.size());
    for (int i = 0; i < leftSize + rightSize; i++) {
      assertEquals(Integer.valueOf(i), joined.get(i));
    }
  }

  @Test
  public void concatShortAndLongVectors() {
    final int rightSize = 2048;
    Vector.Immutable<Integer> left = Vector.Immutable.of();
    for (int i = 0; i < 17; i++) {
      left = left.pushBack(i);
    }
    Vector.Immutable<Integer> right = Vector.Immutable.of();
    for (int i = 0; i < rightSize; i++) {
      right = right.pushBack(17 + i);
    }
    final Vector.Immutable<Integer> joined = left.concatenate(right);
    assertEquals(17 + rightSize, joined.size());
    for (int i = 0; i < joined.size(); i++) {
      assertEquals(Integer.valueOf(i), joined.get(i));
    }
  }

  @Test
  public void concatIntoNestedRightOperandPreservesIndexedOrder() {
    Vector.Immutable<Integer> right =
        Vector.Immutable.of(1).concatenate(range(2, 1025).concatenate(range(1027, 33)));
    Vector.Immutable<Integer> joined = Vector.Immutable.of(0).concatenate(right);
    assertEquals(1060, joined.size());
    assertEquals(1059, right.size());
    for (int i = 0; i < joined.size(); i++) {
      assertEquals(Integer.valueOf(i), joined.get(i));
      if (i > 0) {
        assertEquals(Integer.valueOf(i), right.get(i - 1));
      }
    }
  }

  private static Vector.Immutable<Integer> range(int start, int count) {
    Vector.Immutable<Integer> result = Vector.Immutable.of();
    for (int i = 0; i < count; i++) {
      result = result.pushBack(start + i);
    }
    return result;
  }

  @Test
  public void concatNonAlignedLengths() {
    final int leftSize = 100;
    final int rightSize = 73;
    Vector.Immutable<Integer> left = Vector.Immutable.of();
    for (int i = 0; i < leftSize; i++) {
      left = left.pushBack(i);
    }
    Vector.Immutable<Integer> right = Vector.Immutable.of();
    for (int i = 0; i < rightSize; i++) {
      right = right.pushBack(leftSize + i);
    }
    final Vector.Immutable<Integer> joined = left.concatenate(right);
    assertEquals(leftSize + rightSize, joined.size());
    for (int i = 0; i < joined.size(); i++) {
      assertEquals(Integer.valueOf(i), joined.get(i));
    }
  }

  @Test
  public void concatChainOfManySmallSegments() {
    // 32 segments of 100 elements each; element ordering must be preserved.
    final int segmentSize = 100;
    final int segmentCount = 32;
    Vector.Immutable<Integer> joined = Vector.Immutable.of();
    for (int s = 0; s < segmentCount; s++) {
      Vector.Immutable<Integer> segment = Vector.Immutable.of();
      for (int i = 0; i < segmentSize; i++) {
        segment = segment.pushBack(s * segmentSize + i);
      }
      joined = joined.concatenate(segment);
    }
    final int total = segmentSize * segmentCount;
    assertEquals(total, joined.size());
    for (int i = 0; i < total; i++) {
      assertEquals(Integer.valueOf(i), joined.get(i));
    }
  }

  @Test
  public void concatThenIterateEqualsConcatOfIterators() {
    final int leftSize = 1057;
    final int rightSize = 333;
    Vector.Immutable<Integer> left = Vector.Immutable.of();
    for (int i = 0; i < leftSize; i++) {
      left = left.pushBack(i);
    }
    Vector.Immutable<Integer> right = Vector.Immutable.of();
    for (int i = 0; i < rightSize; i++) {
      right = right.pushBack(leftSize + i);
    }
    final Vector.Immutable<Integer> joined = left.concatenate(right);
    int expected = 0;
    for (Integer element : joined) {
      assertEquals(Integer.valueOf(expected++), element);
    }
    assertEquals(leftSize + rightSize, expected);
  }

  @Test
  public void concatAfterTakeAndDrop() {
    final int size = 1024;
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    for (int i = 0; i < size; i++) {
      vector = vector.pushBack(i);
    }
    final Vector.Immutable<Integer> sliced = vector.take(1024).drop(7); // [7..1023]
    final Vector.Immutable<Integer> tail = vector.take(7); // [0..6]
    final Vector.Immutable<Integer> reordered = sliced.concatenate(tail);
    assertEquals(size, reordered.size());
    for (int i = 0; i < 1017; i++) {
      assertEquals(Integer.valueOf(7 + i), reordered.get(i));
    }
    for (int i = 0; i < 7; i++) {
      assertEquals(Integer.valueOf(i), reordered.get(1017 + i));
    }
  }
}
