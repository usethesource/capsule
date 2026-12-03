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
import static org.junit.Assert.assertNotEquals;

import io.usethesource.capsule.Vector;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Random;
import org.junit.Test;

/**
 * Validates relaxed-aware traversal in {@link PersistentRelaxedVector} against a hand-built
 * mixed-shape tree. Lives in the {@code core} package so the package-private constructor and {@link
 * PersistentRelaxedVector#relaxedInner} factory are reachable for hand-built fixtures.
 *
 * <p>Tree shape (depth 2, shift 10): three regular inner subtrees of 16, 24 and 32 full leaves hold
 * 512, 768 and 1024 elements. A relaxed {@code InnerVectorNode} root joins them, with the
 * cumulative-size table {@code [512, 1280, 2304]}. Element {@code i} carries value {@code i}, so
 * {@code get(i)} must equal {@code i}.
 */
public class PersistentRelaxedVectorMixedShapeTest {

  private static final int LEAF_SIZE = 32;
  private static final int TOTAL_SIZE = 2304;

  private static PersistentRelaxedVector<Integer> buildMixedShapeTree() {
    return buildMixedShapeTree(16, 24, 32);
  }

  private static PersistentRelaxedVector<Integer> buildMixedShapeTree(int... leavesPerChild) {
    final PersistentRelaxedVector.AbstractVectorNode<Integer>[] children =
        (PersistentRelaxedVector.AbstractVectorNode<Integer>[])
            new PersistentRelaxedVector.AbstractVectorNode[leavesPerChild.length];
    final int[] cumulativeSizes = new int[leavesPerChild.length];
    int size = 0;
    for (int child = 0; child < leavesPerChild.length; child++) {
      final PersistentRelaxedVector.AbstractVectorNode[] leaves =
          new PersistentRelaxedVector.AbstractVectorNode[leavesPerChild[child]];
      for (int leafIndex = 0; leafIndex < leaves.length; leafIndex++) {
        final Object[] content = new Object[LEAF_SIZE];
        for (int slot = 0; slot < LEAF_SIZE; slot++) {
          content[slot] = size++;
        }
        leaves[leafIndex] = new PersistentRelaxedVector.ContentVectorNode<>(content);
      }
      children[child] =
          new PersistentRelaxedVector.InnerVectorNode<>(
              leaves, PersistentRelaxedVector.InnerVectorNode.EMPTY_INT_ARRAY);
      cumulativeSizes[child] = size;
    }
    final PersistentRelaxedVector.AbstractVectorNode<Integer> root =
        PersistentRelaxedVector.relaxedInner(children, cumulativeSizes);

    final PersistentRelaxedVector<Integer> tree =
        new PersistentRelaxedVector<>(root, 10, size, new Object[0]);
    PersistentRelaxedVectorOccupancy.check(tree);
    return tree;
  }

  @Test
  public void mixedShapeGetMatchesArrayList() {
    final PersistentRelaxedVector<Integer> vector = buildMixedShapeTree();
    for (int i = 0; i < TOTAL_SIZE; i++) {
      assertEquals(Integer.valueOf(i), vector.get(i));
    }
  }

  @Test
  public void binaryRootUsesSecondChildAtTheCut() {
    final PersistentRelaxedVector<Integer> tree = buildMixedShapeTree(17, 32);
    final int cut = 17 * LEAF_SIZE;
    for (int i : new int[] {0, cut - 1, cut, cut + 1, tree.size() - 1}) {
      assertEquals(Integer.valueOf(i), tree.get(i));
      assertEquals(Integer.valueOf(-1), tree.update(i, -1).get(i));
      assertEquals(Integer.valueOf(i), tree.get(i));
    }
  }

  @Test
  public void radixCorrectionsCrossShortRowsAndReachTheImplicitLastInterval() {
    // At 4096 the radix slot is 4. Its base is 2048, so the second
    // estimate reaches 6. One more cut separates us from child 7.
    final PersistentRelaxedVector<Integer> vector =
        buildMixedShapeTree(16, 16, 16, 16, 16, 16, 16, 32);
    final Vector.Transient<Integer> builder = vector.asTransient();
    for (int i = 0; i < vector.size(); i++) {
      assertEquals(Integer.valueOf(i), vector.get(i));
      assertEquals(Integer.valueOf(i), builder.get(i));
    }
    for (int index : new int[] {1024, 2047, 2048, 3583, 3584, 4096, vector.size() - 1}) {
      assertEquals(Integer.valueOf(index), vector.listIterator(index).next());
      assertEquals(Integer.valueOf(-1), vector.update(index, -1).get(index));
      builder.update(index, -1);
      assertEquals(Integer.valueOf(index), vector.get(index));
    }
    final Vector.Immutable<Integer> snapshot = builder.freeze();
    assertEquals(Integer.valueOf(-1), snapshot.get(4096));
    assertEquals(Integer.valueOf(4095), snapshot.get(4095));
  }

  @Test
  public void mixedShapeRandomGetMatchesArrayList() {
    final PersistentRelaxedVector<Integer> vector = buildMixedShapeTree();
    final Random rng = new Random(42);
    for (int trial = 0; trial < 100_000; trial++) {
      final int index = rng.nextInt(TOTAL_SIZE);
      assertEquals(Integer.valueOf(index), vector.get(index));
    }
  }

  @Test
  public void mixedShapeIteratorYieldsAllElementsInOrder() {
    final PersistentRelaxedVector<Integer> vector = buildMixedShapeTree();
    int expected = 0;
    for (Integer item : vector) {
      assertEquals(Integer.valueOf(expected++), item);
    }
    assertEquals(TOTAL_SIZE, expected);
  }

  @Test
  public void scanFromBuffersAndTreeInBothDirections() {
    final PersistentRelaxedVector<Integer> tree = buildMixedShapeTree(16, 24, 16);
    final Vector.Immutable<Integer> vector = tree.pushFront(-1).pushBack(tree.size());
    checkScan(vector);
    // The builder uses the same path but has slack at both ends.
    checkScan(vector.asTransient());
  }

  private static void checkScan(Vector<Integer> vector) {
    for (int start : new int[] {0, 1, 2, vector.size() - 1, vector.size()}) {
      final java.util.ListIterator<Integer> iterator = vector.listIterator(start);
      for (int i = start; i < vector.size(); i++) {
        assertEquals(Integer.valueOf(i - 1), iterator.next());
      }
      assertFalse(iterator.hasNext());
      for (int i = vector.size() - 1; i >= 0; i--) {
        assertEquals(Integer.valueOf(i - 1), iterator.previous());
      }
      assertFalse(iterator.hasPrevious());
      for (int i = 0; i < vector.size(); i++) {
        assertEquals(Integer.valueOf(i - 1), iterator.next());
      }
    }
  }

  @Test
  public void mixedShapeListIteratorWalksBackwards() {
    final PersistentRelaxedVector<Integer> vector = buildMixedShapeTree();
    final java.util.ListIterator<Integer> iterator = vector.listIterator(TOTAL_SIZE);
    int expected = TOTAL_SIZE;
    while (iterator.hasPrevious()) {
      assertEquals(Integer.valueOf(--expected), iterator.previous());
    }
    assertEquals(0, expected);
  }

  @Test
  public void mixedShapeListIteratorMidpointSeek() {
    // Force a mid-tree seek so every relaxed slot gets exercised.
    final PersistentRelaxedVector<Integer> vector = buildMixedShapeTree();
    final int[] seekPoints = {0, 31, 32, 511, 512, 600, 1279, 1280, 1300, 2271, 2272, 2303};
    for (int seekTarget : seekPoints) {
      final java.util.ListIterator<Integer> iterator = vector.listIterator(seekTarget);
      assertEquals("hasNext at " + seekTarget, seekTarget < TOTAL_SIZE, iterator.hasNext());
      if (seekTarget < TOTAL_SIZE) {
        assertEquals("next from " + seekTarget, Integer.valueOf(seekTarget), iterator.next());
      }
    }
  }

  @Test
  public void mixedShapeUpdatePreservesOtherEntries() {
    final PersistentRelaxedVector<Integer> original = buildMixedShapeTree();
    // Pick one index per relaxed-slot to ensure the update path crosses each child boundary.
    final int[] indicesToUpdate = {5, 600, 1500};
    Vector.Immutable<Integer> updated = original;
    for (int index : indicesToUpdate) {
      updated = updated.update(index, -index);
    }
    PersistentRelaxedVectorOccupancy.check(updated);

    for (int i = 0; i < TOTAL_SIZE; i++) {
      final int expected = isUpdated(i, indicesToUpdate) ? -i : i;
      assertEquals("at index " + i, Integer.valueOf(expected), updated.get(i));
    }
    // Receiver unchanged.
    for (int i = 0; i < TOTAL_SIZE; i++) {
      assertEquals(Integer.valueOf(i), original.get(i));
    }
  }

  private static boolean isUpdated(int candidate, int[] indices) {
    for (int index : indices) {
      if (index == candidate) {
        return true;
      }
    }
    return false;
  }

  @Test
  public void mixedShapeEqualsArrayList() {
    final PersistentRelaxedVector<Integer> vector = buildMixedShapeTree();
    final List<Integer> reference = new ArrayList<>(TOTAL_SIZE);
    for (int i = 0; i < TOTAL_SIZE; i++) {
      reference.add(i);
    }
    assertEquals(reference, vector);
    assertEquals(reference.hashCode(), vector.hashCode());
  }

  @Test
  public void mixedShapeEqualsDensePushBack() {
    final PersistentRelaxedVector<Integer> mixed = buildMixedShapeTree();
    Vector.Immutable<Integer> dense = PersistentRelaxedVector.of();
    for (int i = 0; i < TOTAL_SIZE; i++) {
      dense = dense.pushBack(i);
    }
    assertEquals(dense, mixed);
    assertEquals(dense.hashCode(), mixed.hashCode());
  }

  @Test
  @SuppressWarnings({"unchecked", "rawtypes"})
  public void immutableUpdateChangesOneOccurrenceOfSharedLeaf() {
    final int half = LEAF_SIZE / 2;
    final Object[] items = new Object[half];
    Arrays.setAll(items, i -> i);
    final PersistentRelaxedVector.AbstractVectorNode<Integer> leaf =
        new PersistentRelaxedVector.ContentVectorNode<>(items);
    final PersistentRelaxedVector.AbstractVectorNode<Integer>[] leaves =
        new PersistentRelaxedVector.AbstractVectorNode[half];
    Arrays.fill(leaves, leaf);
    final int[] leafEnds = new int[half];
    Arrays.setAll(leafEnds, i -> (i + 1) * half);
    final PersistentRelaxedVector.AbstractVectorNode<Integer> shared =
        PersistentRelaxedVector.relaxedInner(leaves, leafEnds);
    final int size = 2 * half * half;
    final PersistentRelaxedVector.AbstractVectorNode<Integer> root =
        PersistentRelaxedVector.relaxedInner(
            new PersistentRelaxedVector.AbstractVectorNode[] {shared, shared},
            new int[] {size / 2, size});
    final PersistentRelaxedVector<Integer> source =
        new PersistentRelaxedVector<>(root, 10, size, new Object[0]);
    PersistentRelaxedVectorOccupancy.check(source);
    for (int edit = 0; edit < size; edit++) {
      final Vector.Immutable<Integer> result = source.update(edit, 99);
      PersistentRelaxedVectorOccupancy.check(result);
      for (int i = 0; i < size; i++) {
        final int original = i % half;
        assertEquals(Integer.valueOf(original), source.get(i));
        assertEquals(Integer.valueOf(i == edit ? 99 : original), result.get(i));
      }
    }
  }

  @Test
  public void mixedShapeUpdatedDiffersFromOriginal() {
    final PersistentRelaxedVector<Integer> original = buildMixedShapeTree();
    final Vector.Immutable<Integer> updated = original.update(50, -1);
    assertNotEquals(original, updated);
  }

  @Test
  public void mixedShapeIteratorThroughRelaxedBoundariesViaSubList() {
    final PersistentRelaxedVector<Integer> vector = buildMixedShapeTree();
    // The tree of the slice holds 70 leaves, more than one node holds, so its root stays at
    // shift 10.
    final List<Integer> slice = vector.subList(30, TOTAL_SIZE - 30);
    PersistentRelaxedVectorOccupancy.check((PersistentRelaxedVector<Integer>) slice);
    assertEquals(10, ((PersistentRelaxedVector<?>) slice).shift);
    assertFalse(
        ((PersistentRelaxedVector.InnerVectorNode<?>) ((PersistentRelaxedVector<?>) slice).root)
            .isRegular());
    final Iterator<Integer> iterator = slice.iterator();
    int expected = 30;
    while (iterator.hasNext()) {
      assertEquals(Integer.valueOf(expected++), iterator.next());
    }
    assertEquals(TOTAL_SIZE - 30, expected);
  }
}
