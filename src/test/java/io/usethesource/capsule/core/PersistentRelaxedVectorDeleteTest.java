/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import io.usethesource.capsule.Vector;
import io.usethesource.capsule.core.PersistentRelaxedVector.AbstractVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.ContentVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.InnerVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.TransientRelaxedVector;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import org.junit.Test;

public class PersistentRelaxedVectorDeleteTest {

  private static final int M = AbstractVectorNode.BIT_COUNT_OF_INDEX;
  private static final int LEAF_SHIFT = AbstractVectorNode.BIT_PARTITION_SIZE;
  private static final int ROUNDS = 100;
  private static final int[] FULL_BUFFER_SIZES = {3 * M, 64 * M};

  @Test
  public void leafDeleteCopiesOnlyItsPath() {
    final PersistentRelaxedVector<Integer> before = dense(3 * M + 5);
    final PersistentRelaxedVector<Integer> after = delete(before, M + 3);
    assertEquals(List.of(M, M - 1, M), leafSizes(after));
    assertSame(leafAt(before, 0), leafAt(after, 0));
    assertSame(leafAt(before, 2), leafAt(after, 2));
    assertSame(before.tail, after.tail);
    assertMatches(oracle(before, M + 3), after);
  }

  @Test
  public void tailDeleteKeepsTree() {
    final PersistentRelaxedVector<Integer> before = dense(M + 8);
    final PersistentRelaxedVector<Integer> after = delete(before, M + 3);
    assertSame(before.root, after.root);
    assertEquals(7, after.tail.length);
    assertMatches(oracle(before, M + 3), after);
  }

  @Test
  public void deletingTheOnlyTailElementLeavesTheTailEmpty() {
    final PersistentRelaxedVector<Integer> before = dense(2 * M + 1);
    assertEquals(1, before.tail.length);
    final PersistentRelaxedVector<Integer> after = checkedDelete(before, 2 * M);
    assertEquals(0, after.tail.length);
    assertSame(before.root, after.root);
    assertEquals(before.shift, after.shift);
  }

  @Test
  public void deletingAtAnEmptyTailMovesTheLastLeafIntoTheTail() {
    final PersistentRelaxedVector<Integer> before = delete(dense(2 * M + 1), 2 * M);
    assertEquals(0, before.tail.length);
    final PersistentRelaxedVector<Integer> after = checkedDelete(before, 2 * M - 1);
    assertEquals(M - 1, after.tail.length);
    assertEquals(0, after.shift);
    assertEquals(M, after.length - after.tail.length);
  }

  @Test
  public void alternatingPushBackAndDeleteAtAFullTailKeepsTheRoot() {
    for (int size : FULL_BUFFER_SIZES) {
      final PersistentRelaxedVector<Integer> full = pushed(size, false);
      assertEquals(M, full.tail.length);
      alternate(full, false);
    }
  }

  @Test
  public void alternatingPushFrontAndDeleteAtAFullHeadKeepsTheRoot() {
    for (int size : FULL_BUFFER_SIZES) {
      final PersistentRelaxedVector<Integer> full = pushed(size, true);
      assertEquals(M, full.head.length);
      alternate(full, true);
    }
  }

  @Test
  public void builderAlternatingPushBackAndDeleteAtAFullTailKeepsTheRoot() {
    for (int size : FULL_BUFFER_SIZES) {
      final PersistentRelaxedVector<Integer> full = pushed(size, false);
      assertEquals(M, full.tail.length);
      alternateInBuilder(full, false);
    }
  }

  @Test
  public void builderAlternatingPushFrontAndDeleteAtAFullHeadKeepsTheRoot() {
    for (int size : FULL_BUFFER_SIZES) {
      final PersistentRelaxedVector<Integer> full = pushed(size, true);
      assertEquals(M, full.head.length);
      alternateInBuilder(full, true);
    }
  }

  @Test
  public void builderAlternatingPushAndDeleteAtAFullBufferKeepsThePendingEdgeOpen() {
    for (boolean front : new boolean[] {false, true}) {
      final PersistentRelaxedVector<Integer> full = pushed(M * M * M + M, front);
      assertEquals(M, front ? full.head.length : full.tail.length);
      assertEquals(front ? "HEAD" : "TAIL", String.valueOf(alternateInBuilder(full, front)));
    }
  }

  @Test
  public void refillingTheOppositeEndClosesTheShortRow() {
    for (boolean front : new boolean[] {false, true}) {
      final PersistentRelaxedVector<Integer> full = pushed(M * M + M, front);
      final TransientRelaxedVector<Integer> builder =
          (TransientRelaxedVector<Integer>) full.asTransient();
      push(builder, front, -1);
      final InnerVectorNode<?> root = (InnerVectorNode<?>) builder.peekRoot();
      final InnerVectorNode<?> row = (InnerVectorNode<?>) root.content[front ? 0 : 1];
      assertEquals(1, row.content.length);
      assertEquals(
          front ? "HEAD" : "TAIL",
          String.valueOf(PersistentRelaxedVectorOccupancy.pendingOf(builder)));

      final List<Integer> expected = new ArrayList<>(builder);
      final int index = front ? builder.size() - 1 : 0;
      expected.remove(index);
      builder.delete(index);
      assertNull(PersistentRelaxedVectorOccupancy.pendingOf(builder));
      assertBuilderMatches(expected, builder);
      assertMatches(expected, (PersistentRelaxedVector<Integer>) builder.freeze());
    }
  }

  private static void alternate(PersistentRelaxedVector<Integer> full, boolean front) {
    final List<Integer> expected = new ArrayList<>(full);
    expected.add(front ? 0 : expected.size(), -1);
    PersistentRelaxedVector<Integer> vector = push(full, front, -1);
    assertEquals(1, front ? vector.head.length : vector.tail.length);
    final AbstractVectorNode<Integer> root = vector.root;
    assertNotSame(full.root, root);
    for (int i = 0; i < ROUNDS; i++) {
      final int end = front ? 0 : vector.size() - 1;
      expected.remove(end);
      vector = delete(vector, end);
      assertSame("root after delete " + i, root, vector.root);
      assertMatches(expected, vector);
      expected.add(front ? 0 : expected.size(), i);
      vector = push(vector, front, i);
      assertSame("root after push " + i, root, vector.root);
      assertMatches(expected, vector);
    }
  }

  private static Object alternateInBuilder(PersistentRelaxedVector<Integer> full, boolean front) {
    final List<Integer> expected = new ArrayList<>(full);
    final TransientRelaxedVector<Integer> builder =
        (TransientRelaxedVector<Integer>) full.asTransient();
    expected.add(front ? 0 : expected.size(), -1);
    push(builder, front, -1);
    final AbstractVectorNode<Integer> root = builder.peekRoot();
    final Object pending = PersistentRelaxedVectorOccupancy.pendingOf(builder);
    assertNotSame(full.root, root);
    for (int i = 0; i < ROUNDS; i++) {
      final int end = front ? 0 : builder.size() - 1;
      expected.remove(end);
      builder.delete(end);
      assertSame("builder root after delete " + i, root, builder.peekRoot());
      assertSame(
          "pending edge after delete " + i,
          pending,
          PersistentRelaxedVectorOccupancy.pendingOf(builder));
      assertBuilderMatches(expected, builder);
      expected.add(front ? 0 : expected.size(), i);
      push(builder, front, i);
      assertSame("builder root after push " + i, root, builder.peekRoot());
      assertSame(
          "pending edge after push " + i,
          pending,
          PersistentRelaxedVectorOccupancy.pendingOf(builder));
      assertBuilderMatches(expected, builder);
    }
    assertMatches(expected, (PersistentRelaxedVector<Integer>) builder.freeze());
    return pending;
  }

  private static PersistentRelaxedVector<Integer> pushed(int size, boolean front) {
    final Vector.Transient<Integer> builder = Vector.Transient.of();
    for (int i = 0; i < size; i++) {
      push(builder, front, i);
    }
    return (PersistentRelaxedVector<Integer>) builder.freeze();
  }

  private static PersistentRelaxedVector<Integer> push(
      PersistentRelaxedVector<Integer> vector, boolean front, int item) {
    return (PersistentRelaxedVector<Integer>)
        (front ? vector.pushFront(item) : vector.pushBack(item));
  }

  private static void push(Vector.Transient<Integer> builder, boolean front, int item) {
    if (front) {
      builder.pushFront(item);
    } else {
      builder.pushBack(item);
    }
  }

  private static void assertBuilderMatches(
      List<Integer> expected, TransientRelaxedVector<Integer> actual) {
    PersistentRelaxedVectorOccupancy.check(actual);
    assertEquals(expected.size(), actual.size());
    for (int i = 0; i < expected.size(); i++) {
      assertEquals("element " + i, expected.get(i), actual.get(i));
    }
    assertEquals(expected, new ArrayList<>(actual));
  }

  @Test
  public void deleteAtZeroDoesNotRepack() {
    final int halfWidth = M / 2;
    final PersistentRelaxedVector<Integer> before =
        relaxedVector(halfWidth, halfWidth, halfWidth, halfWidth, halfWidth);
    final PersistentRelaxedVector<Integer> after = delete(before, 0);
    assertEquals(halfWidth - 1, after.head.length);
    assertEquals(List.of(halfWidth, halfWidth, halfWidth, halfWidth), leafSizes(after));
    assertMatches(oracle(before, 0), after);
  }

  @Test
  public void mergingTheOnlyTwoLeavesLowersTheRoot() {
    int half = M / 2;
    for (int extra = 0; extra <= 1; extra++) {
      PersistentRelaxedVector<Integer> before = relaxedVector(half, half + extra);
      PersistentRelaxedVector<Integer> after = checkedDelete(before, half - 1);
      assertEquals(0, after.shift);
      assertEquals(List.of(M - 1 + extra), leafSizes(after));
    }
  }

  @Test
  public void leafRootShrinksUntilDeleteAtZeroLeavesOnlyTheTail() {
    final PersistentRelaxedVector<Integer> before =
        new PersistentRelaxedVector<>(leaf(0, 3), 0, 5, new Object[] {3, 4});
    final PersistentRelaxedVector<Integer> once = delete(before, 1);
    assertEquals(0, once.shift);
    assertEquals(2, ((ContentVectorNode<?>) once.root).content.length);
    assertSame(before.tail, once.tail);
    assertMatches(oracle(before, 1), once);
    final PersistentRelaxedVector<Integer> twice = delete(once, 1);
    assertEquals(1, ((ContentVectorNode<?>) twice.root).content.length);
    assertSame(before.tail, twice.tail);
    assertMatches(oracle(once, 1), twice);
    final PersistentRelaxedVector<Integer> empty = delete(twice, 0);
    assertSame(PersistentRelaxedVector.EMPTY_NODE, empty.root);
    assertMatches(List.of(3, 4), empty);
  }

  @Test
  public void repairTakesOnlyTheNecessaryNeighbour() {
    int half = M / 2;
    for (int n = half; n <= M; n++) {
      for (int offset : new int[] {0, 1, half - 2, half - 1}) {
        PersistentRelaxedVector<Integer> right = relaxedVector(M, half, n, M);
        PersistentRelaxedVector<Integer> fromRight = checkedDelete(right, M + offset);
        int combined = half - 1 + n;
        assertEquals(
            combined <= M ? List.of(M, combined, M) : List.of(M, n - 1, half, M),
            leafSizes(fromRight));
        assertSame(leafAt(right, 0), leafAt(fromRight, 0));
        assertSame(leafAt(right, 3), leafAt(fromRight, combined <= M ? 2 : 3));

        PersistentRelaxedVector<Integer> left = relaxedVector(M, n, half);
        PersistentRelaxedVector<Integer> fromLeft = checkedDelete(left, M + n + offset);
        if (offset == half - 1) {
          // Removing the final element refills the empty tail instead of borrowing.
          assertEquals(List.of(M, n), leafSizes(fromLeft));
          assertEquals(half - 1, fromLeft.tail.length);
          assertSame(leafAt(left, 1), leafAt(fromLeft, 1));
        } else {
          assertEquals(
              combined <= M ? List.of(M, combined) : List.of(M, n - 1, half), leafSizes(fromLeft));
        }
        assertSame(leafAt(left, 0), leafAt(fromLeft, 0));
        assertEquals(
            n == half + 1, combined <= M && ((InnerVectorNode<?>) fromRight.root).isRegular());
      }
    }
  }

  @Test
  public void mergingTheLastPairDropsRedundantOffsets() {
    int half = M / 2;
    for (int rows = half + 1; rows <= M; rows++) {
      int[] widths = full(rows);
      widths[rows - 1] = widths[rows - 2] = half;
      PersistentRelaxedVector<Integer> before = relaxedVector(widths);
      PersistentRelaxedVector<Integer> after = checkedDelete(before, before.size() - 2);
      assertTrue(((InnerVectorNode<?>) after.root).isRegular());
      assertEquals(rows - 1, RelaxedRebalance.slotCount(after.root));
      for (int i = 0; i < rows - 2; i++) assertSame(leafAt(before, i), leafAt(after, i));
    }
  }

  @Test
  public void twoWastedSlotsDoNotTriggerPacking() {
    PersistentRelaxedVector<Integer> before = relaxedVector(20, 20, 20, 20, 16);
    PersistentRelaxedVector<Integer> after = checkedDelete(before, 3);
    assertEquals(List.of(19, 20, 20, 20, 16), leafSizes(after));
    for (int i = 1; i < 5; i++) assertSame(leafAt(before, i), leafAt(after, i));
  }

  @Test
  public void thirdWastedSlotTriggersPacking() {
    PersistentRelaxedVector<Integer> before = relaxedVector(17, 16, 16, 16, 16, 16);
    PersistentRelaxedVector<Integer> after = checkedDelete(before, 3);
    assertEquals(List.of(M, M, M), leafSizes(after));
    assertTrue(((InnerVectorNode<?>) after.root).isRegular());
  }

  @Test
  public void repairUnderflowImmediatelyButPackOnlyFullLeaves() {
    PersistentRelaxedVector<Integer> before = relaxedVector(18, 16, 16, 16, 16, 16, 16, 16);
    PersistentRelaxedVector<Integer> after = checkedDelete(before, 45);
    assertEquals(List.of(18, 16, 31, 16, 16, 16, 16), leafSizes(after));
    assertSame(leafAt(before, 0), leafAt(after, 0));
    assertSame(leafAt(before, 7), leafAt(after, 6));

    PersistentRelaxedVector<Integer> packed = checkedDelete(after, 3);
    assertEquals(List.of(M, M, M, M), leafSizes(packed));
    assertTrue(((InnerVectorNode<?>) packed.root).isRegular());
  }

  @Test
  public void insertionAfterDeletionRestoresRegularOffsets() {
    PersistentRelaxedVector<Integer> dense = dense(7 * M + 1);
    // Stay past the transfer window on both sides. A full target
    // redistributes with the short neighbor instead of growing itself.
    int index = 2 * M + 1;
    for (int erased : new int[] {index, index + M}) {
      PersistentRelaxedVector<Integer> source = checkedDelete(dense, erased);
      PersistentRelaxedVector<Integer> result = checkedInsert(source, index);
      assertTrue(((InnerVectorNode<?>) result.root).isRegular());
      assertSame(leafAt(source, 1), leafAt(result, 1));
      assertSame(leafAt(source, 4), leafAt(result, 4));
    }
  }

  @Test
  public void insertionTranslatesOnlyCutsBeyondTheChangedPair() {
    int half = M / 2;
    for (int width = half; width < M; width++) {
      for (boolean left : new boolean[] {true, false}) {
        int[] widths = full(8);
        widths[left ? 2 : 4] = width;
        PersistentRelaxedVector<Integer> source = relaxedVector(widths);
        int index = 2 * M + widths[2] + 1;
        PersistentRelaxedVector<Integer> result = checkedInsert(source, index);
        int start = left ? 2 : 3;
        int sum = M + width + 1;
        widths[start] = (sum + 1) / 2;
        widths[start + 1] = sum / 2;
        assertEquals(List.of(M, M, widths[2], widths[3], widths[4], M, M, M), leafSizes(result));
        for (int i = 0; i < widths.length; i++) {
          if (i < start || i > start + 1) assertSame(leafAt(source, i), leafAt(result, i));
        }
      }
    }
  }

  private static PersistentRelaxedVector<Integer> checkedInsert(
      PersistentRelaxedVector<Integer> source, int index) {
    List<Integer> original = new ArrayList<>(source);
    List<Integer> expected = new ArrayList<>(original);
    expected.add(index, null);
    Vector.Transient<Integer> builder = source.asTransient();
    builder.insertAt(index, null);
    PersistentRelaxedVector<Integer> result =
        (PersistentRelaxedVector<Integer>) source.insertAt(index, null);
    PersistentRelaxedVectorBuilderInPlaceTest.assertPublication(
        result, (PersistentRelaxedVector<Integer>) builder.freeze(), expected);
    assertMatches(expected, result);
    assertEquals(original, source);
    return result;
  }

  @Test
  public void regularParentTurnsRelaxedWhenANonLastLeafShrinks() {
    final PersistentRelaxedVector<Integer> before = dense(4 * M + 1);
    assertTrue(((InnerVectorNode<?>) before.root).isRegular());
    final PersistentRelaxedVector<Integer> after = delete(before, 5);
    assertFalse(((InnerVectorNode<?>) after.root).isRegular());
    assertMatches(oracle(before, 5), after);
  }

  @Test
  public void regularParentStaysRegularWhenItsLastLeafShrinks() {
    final int last = M / 2 + 1;
    final AbstractVectorNode<Integer> root =
        new InnerVectorNode<>(
            new AbstractVectorNode[] {leaf(0, M), leaf(M, M), leaf(2 * M, last)},
            InnerVectorNode.EMPTY_INT_ARRAY);
    final Object[] tail = new Object[0];
    final PersistentRelaxedVector<Integer> before =
        new PersistentRelaxedVector<>(root, LEAF_SHIFT, 2 * M + last + tail.length, tail);
    final PersistentRelaxedVector<Integer> after = delete(before, 2 * M + 4);
    assertTrue(((InnerVectorNode<?>) after.root).isRegular());
    assertEquals(List.of(M, M, last - 1), leafSizes(after));
    assertMatches(oracle(before, 2 * M + 4), after);
  }

  // A minimum-width child loses a slot. With a minimum sibling it merges,
  // otherwise both rows can survive. Exercise both directions and both APIs.
  @Test
  public void underfullChildRepairsWithAdjacentRow() {
    int half = M / 2;
    for (int width = half; width <= M; width++) {
      for (boolean first : new boolean[] {true, false}) {
        int[] tight = full(half);
        tight[0] = tight[1] = half;
        int[][] rows = first ? new int[][] {tight, full(width)} : new int[][] {full(width), tight};
        int size = M * (width + half - 1);
        PersistentRelaxedVector<Integer> before =
            new PersistentRelaxedVector<>(
                relaxedInners(rows, 0), 2 * LEAF_SHIFT, size, new Object[0]);
        PersistentRelaxedVector<Integer> after = checkedDelete(before, (first ? 0 : width * M) + 1);
        assertEquals(width <= half + 1 ? LEAF_SHIFT : 2 * LEAF_SHIFT, after.shift);
        assertEquals(width + half - 1, leafSizes(after).size());
      }
    }
  }

  @Test
  public void packingPreservesOrderAcrossThreeLevels() {
    int half = M / 2;
    int[][][] rows = new int[2][half][];
    for (int i = 0; i < rows.length; i++) {
      for (int j = 0; j < half; j++) rows[i][j] = full(half);
    }
    for (int i = 0; i < half; i++) rows[0][half - 1][i] = half;
    AbstractVectorNode<Integer> root = relaxedInnersOfInners(rows, 0);
    int size = root.checkInvariants(3);
    PersistentRelaxedVector<Integer> before =
        new PersistentRelaxedVector<>(root, 3 * LEAF_SHIFT, size, new Object[0]);
    int start = (half - 1) * half * M;
    for (int at : new int[] {start - 1, start, start + half * half - 1, start + half * half}) {
      checkedDelete(before, at);
    }
  }

  @Test
  public void boundaryIndicesMatchArrayList() {
    final List<PersistentRelaxedVector<Integer>> shapes =
        List.of(
            dense(1),
            dense(2),
            dense(M),
            dense(M + 1),
            dense(2 * M + 1),
            dense(M * M + 7),
            relaxedVector(M, M / 2, M),
            withTail(relaxedVector(M / 2 + 1, M, M / 2), 4),
            (PersistentRelaxedVector<Integer>) dense(3000).drop(17).concatenate(dense(500)));
    for (PersistentRelaxedVector<Integer> shape : shapes) {
      final int treeLength = shape.length - shape.tail.length;
      for (int index :
          new int[] {
            0,
            1,
            treeLength - 2,
            treeLength - 1,
            treeLength,
            treeLength + 1,
            shape.length - 2,
            shape.length - 1
          }) {
        if (index >= 0 && index < shape.length) {
          assertMatches(oracle(shape, index), delete(shape, index));
        }
      }
    }
  }

  @Test
  public void sustainedRandomDeletesMatchArrayList() {
    for (long seed = 0; seed < 8; seed++) {
      final Random random = new Random(seed);
      Vector.Immutable<Integer> vector = startShape(seed, 4000);
      final List<Integer> expected = new ArrayList<>(vector);
      while (!expected.isEmpty()) {
        final int index = random.nextInt(expected.size());
        vector = vector.delete(index);
        expected.remove(index);
        if (expected.size() % 89 == 0 || expected.size() < 70) {
          assertMatches(expected, (PersistentRelaxedVector<Integer>) vector);
        }
      }
      assertTrue(vector.isEmpty());
    }
  }

  @Test
  public void alternatingInsertsAndDeletesMatchArrayList() {
    for (long seed = 0; seed < 8; seed++) {
      final Random random = new Random(seed);
      Vector.Immutable<Integer> vector = startShape(seed, 3000);
      final List<Integer> expected = new ArrayList<>(vector);
      for (int i = 0; i < 6000; i++) {
        final int insertAt = random.nextInt(expected.size() + 1);
        vector = vector.insertAt(insertAt, -i);
        expected.add(insertAt, -i);
        final int deleteAt = random.nextInt(expected.size());
        vector = vector.delete(deleteAt);
        expected.remove(deleteAt);
        if (random.nextInt(4) == 0) {
          final int extra = random.nextInt(expected.size());
          vector = vector.delete(extra);
          expected.remove(extra);
        }
        if (i % 97 == 0) {
          PersistentRelaxedVectorOccupancy.check(vector);
        }
      }
      assertMatches(expected, (PersistentRelaxedVector<Integer>) vector);
    }
  }

  @Test
  public void sustainedRandomDeletesKeepNodesDense() {
    for (long seed = 0; seed < 3; seed++) {
      final Random random = new Random(seed);
      Vector.Immutable<Integer> vector = startShape(seed, 100_000);
      final List<Integer> expected = new ArrayList<>(vector);
      while (vector.size() > 10_000) {
        final int index = random.nextInt(vector.size());
        vector = vector.delete(index);
        expected.remove(index);
        if (expected.size() % 30_000 == 0) {
          assertMatches(expected, (PersistentRelaxedVector<Integer>) vector);
        }
      }
      final PersistentRelaxedVector<Integer> result = (PersistentRelaxedVector<Integer>) vector;
      assertMatches(expected, result);
      assertTrue("average leaf fill " + averageLeafFill(result), averageLeafFill(result) > 29);
      assertTrue("shift " + result.shift, result.shift > LEAF_SHIFT);
      assertNodesAboveLeavesParentsWithinDeletionTolerance(result.root, result.shift);
    }
  }

  private static Vector.Immutable<Integer> startShape(long seed, int size) {
    final Random random = new Random(~seed);
    switch ((int) (seed % 4)) {
      case 0:
        return dense(size);
      case 1:
        {
          Vector.Immutable<Integer> vector = Vector.Immutable.of();
          for (int i = 0; i < size; i++) {
            vector = vector.insertAt(random.nextInt(vector.size() + 1), i);
          }
          return vector;
        }
      case 2:
        {
          Vector.Immutable<Integer> vector = Vector.Immutable.of();
          int next = 0;
          while (next < size) {
            final int chunk = Math.min(size - next, 1 + random.nextInt(2 * M));
            final Vector.Transient<Integer> builder = Vector.Transient.of();
            for (int i = 0; i < chunk; i++) {
              builder.pushBack(next++);
            }
            vector = vector.concatenate(builder.freeze());
          }
          return vector;
        }
      default:
        {
          Vector.Immutable<Integer> vector = Vector.Immutable.of();
          for (int i = 0; i < size; i++) {
            vector = vector.pushFront(i);
          }
          return vector;
        }
    }
  }

  private static PersistentRelaxedVector<Integer> dense(int size) {
    final Vector.Transient<Integer> builder = Vector.Transient.of();
    for (int i = 0; i < size; i++) {
      builder.pushBack(i);
    }
    return (PersistentRelaxedVector<Integer>) builder.freeze();
  }

  private static PersistentRelaxedVector<Integer> checkedDelete(
      PersistentRelaxedVector<Integer> before, int index) {
    PersistentRelaxedVectorOccupancy.check(before);
    List<Integer> original = new ArrayList<>(before);
    List<Integer> expected = oracle(before, index);
    Vector.Transient<Integer> builder = before.asTransient();
    builder.delete(index);
    PersistentRelaxedVector<Integer> result = delete(before, index);
    PersistentRelaxedVectorBuilderInPlaceTest.assertPublication(
        result, (PersistentRelaxedVector<Integer>) builder.freeze(), expected);
    assertMatches(expected, result);
    assertEquals(original, before);
    return result;
  }

  private static PersistentRelaxedVector<Integer> delete(
      PersistentRelaxedVector<Integer> vector, int index) {
    return (PersistentRelaxedVector<Integer>) vector.delete(index);
  }

  private static List<Integer> oracle(PersistentRelaxedVector<Integer> vector, int index) {
    vector.checkInvariants();
    final List<Integer> expected = new ArrayList<>(vector);
    expected.remove(index);
    return expected;
  }

  private static void assertMatches(
      List<Integer> expected, PersistentRelaxedVector<Integer> actual) {
    PersistentRelaxedVectorOccupancy.check(actual);
    assertEquals(expected.size(), actual.size());
    for (int i = 0; i < expected.size(); i++) {
      assertEquals("element " + i, expected.get(i), actual.get(i));
    }
    assertEquals(expected, new ArrayList<>(actual));
  }

  private static PersistentRelaxedVector<Integer> relaxedVector(int... leafLengths) {
    final int treeLength = Arrays.stream(leafLengths).sum();
    return new PersistentRelaxedVector<>(
        relaxed(leafLengths, 0), LEAF_SHIFT, treeLength, new Object[0]);
  }

  private static PersistentRelaxedVector<Integer> withTail(
      PersistentRelaxedVector<Integer> vector, int tailLength) {
    final Object[] tail = new Object[tailLength];
    for (int i = 0; i < tailLength; i++) {
      tail[i] = -1 - i;
    }
    return new PersistentRelaxedVector<>(
        vector.root, vector.shift, vector.length + tailLength, tail);
  }

  private static int[] full(int leafCount) {
    final int[] lengths = new int[leafCount];
    Arrays.fill(lengths, M);
    return lengths;
  }

  private static ContentVectorNode<Integer> leaf(int start, int length) {
    final Object[] content = new Object[length];
    for (int i = 0; i < length; i++) {
      content[i] = start + i;
    }
    return new ContentVectorNode<>(content);
  }

  private static AbstractVectorNode<Integer> relaxed(int[] leafLengths, int start) {
    final AbstractVectorNode<Integer>[] leaves = new AbstractVectorNode[leafLengths.length];
    final int[] cumulative = new int[leafLengths.length];
    int running = 0;
    for (int i = 0; i < leafLengths.length; i++) {
      leaves[i] = leaf(start + running, leafLengths[i]);
      running += leafLengths[i];
      cumulative[i] = running;
    }
    return PersistentRelaxedVector.relaxedInner(leaves, cumulative);
  }

  private static AbstractVectorNode<Integer> relaxedInners(int[][] leafLengths, int start) {
    final AbstractVectorNode<Integer>[] children = new AbstractVectorNode[leafLengths.length];
    final int[] cumulative = new int[leafLengths.length];
    int running = 0;
    for (int i = 0; i < leafLengths.length; i++) {
      children[i] = relaxed(leafLengths[i], start + running);
      running += Arrays.stream(leafLengths[i]).sum();
      cumulative[i] = running;
    }
    return PersistentRelaxedVector.relaxedInner(children, cumulative);
  }

  private static AbstractVectorNode<Integer> relaxedInnersOfInners(
      int[][][] leafLengths, int start) {
    final AbstractVectorNode<Integer>[] children = new AbstractVectorNode[leafLengths.length];
    final int[] cumulative = new int[leafLengths.length];
    int running = 0;
    for (int i = 0; i < leafLengths.length; i++) {
      children[i] = relaxedInners(leafLengths[i], start + running);
      running += Arrays.stream(leafLengths[i]).flatMapToInt(Arrays::stream).sum();
      cumulative[i] = running;
    }
    return PersistentRelaxedVector.relaxedInner(children, cumulative);
  }

  private static ContentVectorNode<?> leafAt(PersistentRelaxedVector<?> vector, int position) {
    final List<ContentVectorNode<?>> leaves = new ArrayList<>();
    collectLeaves(vector.root, vector.shift, leaves);
    return leaves.get(position);
  }

  private static List<Integer> leafSizes(PersistentRelaxedVector<?> vector) {
    final List<ContentVectorNode<?>> leaves = new ArrayList<>();
    collectLeaves(vector.root, vector.shift, leaves);
    final List<Integer> sizes = new ArrayList<>();
    for (ContentVectorNode<?> leaf : leaves) {
      sizes.add(leaf.content.length);
    }
    return sizes;
  }

  private static void collectLeaves(
      AbstractVectorNode<?> node, int shift, List<ContentVectorNode<?>> leaves) {
    if (shift == 0) {
      leaves.add((ContentVectorNode<?>) node);
      return;
    }
    for (AbstractVectorNode<?> child : ((InnerVectorNode<?>) node).content) {
      collectLeaves(child, shift - LEAF_SHIFT, leaves);
    }
  }

  private static double averageLeafFill(PersistentRelaxedVector<?> vector) {
    return leafSizes(vector).stream().mapToInt(Integer::intValue).average().orElse(0);
  }

  private static void assertNodesAboveLeavesParentsWithinDeletionTolerance(
      AbstractVectorNode<?> node, int shift) {
    if (shift <= LEAF_SHIFT) {
      return;
    }
    int branches = RelaxedRebalance.subtreeBranchCount(node);
    int wasted = RelaxedRebalance.slotCount(node) - (branches + M - 1) / M;
    assertTrue("node at shift " + shift + " wastes " + wasted + " slots", wasted <= 2);
    for (AbstractVectorNode<?> child : ((InnerVectorNode<?>) node).content) {
      assertNodesAboveLeavesParentsWithinDeletionTolerance(child, shift - LEAF_SHIFT);
    }
  }
}
