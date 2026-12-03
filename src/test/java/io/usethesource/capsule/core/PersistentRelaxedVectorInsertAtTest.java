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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import io.usethesource.capsule.Vector;
import io.usethesource.capsule.core.PersistentRelaxedVector.AbstractVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.ContentVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.InnerVectorNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.Test;

public class PersistentRelaxedVectorInsertAtTest {

  private static final int M = AbstractVectorNode.BIT_COUNT_OF_INDEX;
  private static final int LEAF_SHIFT = AbstractVectorNode.BIT_PARTITION_SIZE;

  @Test
  public void edgeTransferAcceptsValuesOutsideTheSourceArrayType() {
    ContentVectorNode<Number> leaf = new ContentVectorNode<>(new Integer[M / 2]);
    InnerVectorNode<Number> root =
        new InnerVectorNode<>(new AbstractVectorNode<?>[] {leaf, leaf}, new int[] {M / 2, M});
    PersistentRelaxedVector<Number> source =
        new PersistentRelaxedVector<>(root, LEAF_SHIFT, M, new Object[0]);
    List<Number> expected = new ArrayList<>(source);
    expected.add(1, 0.5);
    assertEquals(expected, source.insertAt(1, 0.5));
    expected.remove(0);
    assertEquals(expected, source.pushFront(0.5).delete(1));
    assertEquals(java.util.Collections.nCopies(M, null), source);
  }

  @Test
  public void tailInsertWithRoomKeepsTree() {
    final PersistentRelaxedVector<Integer> before = dense(M + 8);
    final PersistentRelaxedVector<Integer> after = insert(before, M + 3, -1);
    assertSame(before.root, after.root);
    assertEquals(9, after.tail.length);
    assertMatches(oracle(before, M + 3, -1), after);
  }

  @Test
  public void fullTailFlushesItsFirstLeaf() {
    for (int tailIndex = 0; tailIndex < M; tailIndex++) {
      final PersistentRelaxedVector<Integer> before = dense(2 * M);
      assertEquals(M, before.tail.length);
      final PersistentRelaxedVector<Integer> after = insert(before, M + tailIndex, -1);
      assertArrayEquals(new Object[] {2 * M - 1}, after.tail);
      assertEquals(2 * M, after.length - after.tail.length);
      assertMatches(oracle(before, M + tailIndex, -1), after);
    }
  }

  @Test
  public void insertAtTreeTailBoundaryGoesToTail() {
    final PersistentRelaxedVector<Integer> before = dense(3 * M + 5);
    final int treeLength = before.length - before.tail.length;
    final PersistentRelaxedVector<Integer> atBoundary = insert(before, treeLength, -1);
    assertSame(before.root, atBoundary.root);
    assertEquals(-1, atBoundary.tail[0]);
    assertMatches(oracle(before, treeLength, -1), atBoundary);

    final PersistentRelaxedVector<Integer> beforeBoundary = insert(before, treeLength - 1, -1);
    assertNotSame(before.root, beforeBoundary.root);
    // The final tree element moves into the tail, avoiding a split.
    assertEquals(before.tail.length + 1, beforeBoundary.tail.length);
    assertSame(before.get(treeLength - 1), beforeBoundary.tail[0]);
    assertSame(
        RelaxedRebalance.innerChild(before.root, 0),
        RelaxedRebalance.innerChild(beforeBoundary.root, 0));
    assertMatches(oracle(before, treeLength - 1, -1), beforeBoundary);
  }

  @Test
  public void fullLeafRootSplitsIntoTwoLeaves() {
    final PersistentRelaxedVector<Integer> before = dense(M + 1);
    assertEquals(0, before.shift);
    final PersistentRelaxedVector<Integer> after = insert(before, 5, -1);
    assertEquals(LEAF_SHIFT, after.shift);
    assertEquals(List.of(17, 16), leafSizes(after));
    assertMatches(oracle(before, 5, -1), after);
  }

  @Test
  public void fullLeafSharesWithNeighbourThatHasRoom() {
    final AbstractVectorNode<Integer> root = relaxed(new int[] {M, 20}, 0);
    final PersistentRelaxedVector<Integer> before = saturated(root, M + 20);
    final PersistentRelaxedVector<Integer> after = insert(before, M + 3, -1);
    assertEquals(List.of(27, 26), leafSizes(after));
    assertMatches(oracle(before, M + 3, -1), after);
  }

  @Test
  public void fullLeafSplitsWhenNeighboursAreFull() {
    final int last = M / 2;
    final AbstractVectorNode<Integer> root = relaxed(new int[] {M, M, M, last}, 0);
    final PersistentRelaxedVector<Integer> before = saturated(root, 3 * M + last);
    final PersistentRelaxedVector<Integer> after = insert(before, 2 * M + 7, -1);
    assertEquals(List.of(M, 17, 16, M, last), leafSizes(after));
    assertMatches(oracle(before, 2 * M + 7, -1), after);
  }

  @Test
  public void fullLeafParentSplitsUnderItsParent() {
    final PersistentRelaxedVector<Integer> before = dense(2 * M * M + 1);
    assertEquals(2 * LEAF_SHIFT, before.shift);
    assertEquals(2, RelaxedRebalance.slotCount(before.root));
    final PersistentRelaxedVector<Integer> after = insert(before, 100, -1);
    assertEquals(2 * LEAF_SHIFT, after.shift);
    assertEquals(3, RelaxedRebalance.slotCount(after.root));
    assertEquals(17, RelaxedRebalance.slotCount(RelaxedRebalance.innerChild(after.root, 0)));
    assertEquals(16, RelaxedRebalance.slotCount(RelaxedRebalance.innerChild(after.root, 1)));
    assertMatches(oracle(before, 100, -1), after);
  }

  @Test
  public void splitChildSharesWithNeighbourInnerThatHasRoom() {
    final int neighbor = M / 2;
    final PersistentRelaxedVector<Integer> before =
        (PersistentRelaxedVector<Integer>) dense(2 * M * M + 1).take(M * M + neighbor * M + 1);
    assertEquals(2 * LEAF_SHIFT, before.shift);
    assertEquals(M, RelaxedRebalance.slotCount(RelaxedRebalance.innerChild(before.root, 0)));
    assertEquals(neighbor, RelaxedRebalance.slotCount(RelaxedRebalance.innerChild(before.root, 1)));
    final PersistentRelaxedVector<Integer> after = insert(before, 100, -1);
    assertEquals(2, RelaxedRebalance.slotCount(after.root));
    assertEquals(
        (M + neighbor + 2) / 2,
        RelaxedRebalance.slotCount(RelaxedRebalance.innerChild(after.root, 0)));
    assertEquals(
        (M + neighbor + 1) / 2,
        RelaxedRebalance.slotCount(RelaxedRebalance.innerChild(after.root, 1)));
    assertMatches(oracle(before, 100, -1), after);
  }

  @Test
  public void fullRootGrowsANewRoot() {
    final PersistentRelaxedVector<Integer> before = dense(M * M + 1);
    assertEquals(LEAF_SHIFT, before.shift);
    assertEquals(M, RelaxedRebalance.slotCount(before.root));
    final PersistentRelaxedVector<Integer> after = insert(before, 100, -1);
    assertEquals(2 * LEAF_SHIFT, after.shift);
    assertEquals(2, RelaxedRebalance.slotCount(after.root));
    assertMatches(oracle(before, 100, -1), after);
  }

  @Test
  public void regularRootStaysRegularWhenItsPartialLastLeafGrows() {
    final int last = M / 2;
    final AbstractVectorNode<Integer> root =
        new InnerVectorNode<>(
            new AbstractVectorNode[] {leaf(0, M), leaf(M, last)}, InnerVectorNode.EMPTY_INT_ARRAY);
    final PersistentRelaxedVector<Integer> before = saturated(root, M + last);
    final PersistentRelaxedVector<Integer> after = insert(before, 2 * M + 4, -1);
    assertTrue(((InnerVectorNode<?>) after.root).isRegular());
    assertEquals(List.of(M, last + 1), leafSizes(after));
    assertMatches(oracle(before, 2 * M + 4, -1), after);
  }

  @Test
  public void regularRootTurnsRelaxedWhenAFullLeafSplits() {
    final PersistentRelaxedVector<Integer> before = dense(6 * M + 1);
    assertTrue(((InnerVectorNode<?>) before.root).isRegular());
    final PersistentRelaxedVector<Integer> after = insert(before, 2 * M + 1, -1);
    assertFalse(((InnerVectorNode<?>) after.root).isRegular());
    assertMatches(oracle(before, 2 * M + 1, -1), after);
  }

  @Test
  public void relaxedRootTurnsRegularWhenItsLeavesFillUp() {
    final AbstractVectorNode<Integer> root = relaxed(new int[] {M - 1, M}, 0);
    final PersistentRelaxedVector<Integer> before = saturated(root, 2 * M - 1);
    final PersistentRelaxedVector<Integer> after = insert(before, M + 4, -1);
    assertTrue(((InnerVectorNode<?>) after.root).isRegular());
    assertMatches(oracle(before, M + 4, -1), after);
  }

  @Test
  public void insertAtZeroDelegatesToPushFront() {
    final PersistentRelaxedVector<Integer> before = dense(4 * M + 1);
    final PersistentRelaxedVector<Integer> after = insert(before, 0, -1);
    assertEquals(1, after.head.length);
    assertEquals(leafSizes(before), leafSizes(after));
    assertSame(before.root, after.root);
    assertMatches(oracle(before, 0, -1), after);
  }

  @Test
  public void repeatedInsertsAtSameIndexKeepLeavesFull() {
    PersistentRelaxedVector<Integer> vector = dense(2000);
    final List<Integer> expected = new ArrayList<>(vector);
    for (int i = 0; i < 5000; i++) {
      vector = insert(vector, 1000, -i);
      expected.add(1000, -i);
    }
    assertMatches(expected, vector);
    assertTrue("average leaf fill " + averageLeafFill(vector), averageLeafFill(vector) > M - 1);
  }

  @Test
  public void sustainedRandomInsertsMatchArrayList() {
    for (long seed = 0; seed < 8; seed++) {
      final Random random = new Random(seed);
      Vector.Immutable<Integer> vector = seed % 2 == 0 ? Vector.Immutable.of() : dense(3000);
      final List<Integer> expected = new ArrayList<>(vector);
      for (int i = 0; i < 6000; i++) {
        final int index = random.nextInt(expected.size() + 1);
        vector = vector.insertAt(index, i);
        expected.add(index, i);
        if (i % 97 == 0) {
          PersistentRelaxedVectorOccupancy.check(vector);
        }
      }
      assertMatches(expected, (PersistentRelaxedVector<Integer>) vector);
    }
  }

  @Test
  public void sustainedRandomInsertsKeepNodesDense() {
    final Random random = new Random(11);
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    for (int i = 0; i < 100_000; i++) {
      vector = vector.insertAt(random.nextInt(vector.size() + 1), i);
    }
    final PersistentRelaxedVector<Integer> result = (PersistentRelaxedVector<Integer>) vector;
    PersistentRelaxedVectorOccupancy.check(result);
    assertTrue("average leaf fill " + averageLeafFill(result), averageLeafFill(result) > 26);
    assertTrue(
        "average leaves-parent arity " + averageLeavesParentArity(result),
        averageLeavesParentArity(result) > 26);
  }

  @Test
  public void insertsIntoSplicedShapesMatchArrayList() {
    final Random random = new Random(3);
    Vector.Immutable<Integer> vector = dense(5000);
    final List<Integer> expected = new ArrayList<>(vector);
    for (int i = 0; i < 4000; i++) {
      final int op = random.nextInt(10);
      if (op == 0 && expected.size() > 2) {
        final int cut = random.nextInt(expected.size());
        vector = vector.drop(cut).concatenate(vector.take(cut));
        final List<Integer> rotated = new ArrayList<>(expected.subList(cut, expected.size()));
        rotated.addAll(expected.subList(0, cut));
        expected.clear();
        expected.addAll(rotated);
      } else if (op == 1) {
        vector = vector.pushFront(i);
        expected.add(0, i);
      } else if (op == 2 && !expected.isEmpty()) {
        final int index = random.nextInt(expected.size());
        vector = vector.delete(index);
        expected.remove(index);
      } else {
        final int index = random.nextInt(expected.size() + 1);
        vector = vector.insertAt(index, i);
        expected.add(index, i);
      }
      if (i % 53 == 0) {
        PersistentRelaxedVectorOccupancy.check(vector);
      }
    }
    assertMatches(expected, (PersistentRelaxedVector<Integer>) vector);
  }

  // Force a tree edit even when an end buffer is within transfer distance.
  private static PersistentRelaxedVector<Integer> saturated(
      AbstractVectorNode<Integer> root, int size) {
    return new PersistentRelaxedVector<>(
        new Object[M], root, LEAF_SHIFT, size + 2 * M, new Object[M]);
  }

  private static PersistentRelaxedVector<Integer> dense(int size) {
    final Vector.Transient<Integer> builder = Vector.Transient.of();
    for (int i = 0; i < size; i++) {
      builder.pushBack(i);
    }
    return (PersistentRelaxedVector<Integer>) builder.freeze();
  }

  private static PersistentRelaxedVector<Integer> insert(
      PersistentRelaxedVector<Integer> vector, int index, int item) {
    return (PersistentRelaxedVector<Integer>) vector.insertAt(index, item);
  }

  private static List<Integer> oracle(
      PersistentRelaxedVector<Integer> vector, int index, int item) {
    final List<Integer> expected = new ArrayList<>(vector);
    expected.add(index, item);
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

  private static List<Integer> leafSizes(PersistentRelaxedVector<?> vector) {
    final List<Integer> sizes = new ArrayList<>();
    collectLeafSizes(vector.root, vector.shift, sizes);
    return sizes;
  }

  private static void collectLeafSizes(AbstractVectorNode<?> node, int shift, List<Integer> sizes) {
    if (shift == 0) {
      sizes.add(((ContentVectorNode<?>) node).content.length);
      return;
    }
    for (AbstractVectorNode<?> child : ((InnerVectorNode<?>) node).content) {
      collectLeafSizes(child, shift - LEAF_SHIFT, sizes);
    }
  }

  private static double averageLeafFill(PersistentRelaxedVector<?> vector) {
    return leafSizes(vector).stream().mapToInt(Integer::intValue).average().orElse(0);
  }

  private static double averageLeavesParentArity(PersistentRelaxedVector<?> vector) {
    final List<Integer> arities = new ArrayList<>();
    collectLeavesParentArities(vector.root, vector.shift, arities);
    return arities.stream().mapToInt(Integer::intValue).average().orElse(0);
  }

  private static void collectLeavesParentArities(
      AbstractVectorNode<?> node, int shift, List<Integer> arities) {
    final InnerVectorNode<?> inner = (InnerVectorNode<?>) node;
    if (shift == LEAF_SHIFT) {
      arities.add(inner.content.length);
      return;
    }
    for (AbstractVectorNode<?> child : inner.content) {
      collectLeavesParentArities(child, shift - LEAF_SHIFT, arities);
    }
  }
}
