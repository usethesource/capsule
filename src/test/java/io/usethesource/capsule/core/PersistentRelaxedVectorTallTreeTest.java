/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import static io.usethesource.capsule.core.PersistentRelaxedVector.BIT_COUNT_OF_INDEX;
import static io.usethesource.capsule.core.PersistentRelaxedVector.BIT_PARTITION_SIZE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertTrue;

import io.usethesource.capsule.Vector;
import io.usethesource.capsule.core.PersistentRelaxedVector.AbstractVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.ContentVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.InnerVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.TransientRelaxedVector;
import java.util.Arrays;
import java.util.ListIterator;
import org.junit.Test;

public class PersistentRelaxedVectorTallTreeTest {

  private static final int HALF = BIT_COUNT_OF_INDEX / 2;
  private static final int TALL_SHIFT = 7 * BIT_PARTITION_SIZE;

  // Every non-root node holds HALF entries, the fewest that the half-full rule allows, so no tree
  // of the same size is taller. Shared subtrees keep the fixture small. Element i is i % HALF.
  // Self-concatenation stays within the index width (selfConcatenationStaysWithinTheIndexWidth),
  // so the tests build taller trees directly.
  private static PersistentRelaxedVector<Integer> sparsestTree(int shift, int rootChildren) {
    final Object[] items = new Object[HALF];
    Arrays.setAll(items, i -> i);
    AbstractVectorNode<Integer> node = new ContentVectorNode<>(items);
    int size = HALF;
    for (int level = BIT_PARTITION_SIZE; level < shift; level += BIT_PARTITION_SIZE) {
      node = repeat(node, size, HALF, level);
      size *= HALF;
    }
    final PersistentRelaxedVector<Integer> tree =
        new PersistentRelaxedVector<>(
            repeat(node, size, rootChildren, shift), shift, rootChildren * size, new Object[0]);
    PersistentRelaxedVectorOccupancy.check(tree);
    return tree;
  }

  private static AbstractVectorNode<Integer> repeat(
      AbstractVectorNode<Integer> child, int childSize, int count, int shift) {
    final AbstractVectorNode<Integer>[] children = new AbstractVectorNode[count];
    Arrays.fill(children, child);
    final int[] ends = new int[count];
    Arrays.setAll(ends, i -> (i + 1) * childSize);
    return RelaxedRebalance.wrapChildren(children, ends, shift);
  }

  private static int[] probes(PersistentRelaxedVector<?> vector) {
    final int child = vector.size() / ((InnerVectorNode<?>) vector.root).content.length;
    return new int[] {
      0,
      8,
      HALF,
      HALF + 1,
      child - 1,
      child,
      vector.size() / 2,
      vector.size() - HALF - 1,
      vector.size() - 2,
      vector.size() - 1
    };
  }

  @SuppressWarnings({"deprecation", "removal"})
  private static Integer distinctCopy(int value) {
    return new Integer(value);
  }

  @Test
  public void selfConcatenationStaysWithinTheIndexWidth() {
    final PersistentRelaxedVector<Integer> block = sparsestTree(2 * BIT_PARTITION_SIZE, 2);
    Vector.Immutable<Integer> vector = block;
    while (vector.size() < 1 << 30) {
      vector = vector.concatenate(vector);
      final int shift = ((PersistentRelaxedVector<Integer>) vector).shift;
      assertTrue("shift " + shift + " at size " + vector.size(), shift < Integer.SIZE);
    }
    final PersistentRelaxedVector<Integer> doubled = (PersistentRelaxedVector<Integer>) vector;
    PersistentRelaxedVectorOccupancy.check(doubled);
    assertEquals(1 << 30, doubled.size());
    for (int index :
        new int[] {0, block.size() - 1, block.size(), doubled.size() / 2, doubled.size() - 1}) {
      assertEquals(Integer.valueOf(index % HALF), doubled.get(index));
    }
  }

  @Test
  public void navigateRelaxedTreeTallerThanTheIndexWidth() {
    // get treats a root with two children apart; three children take the general loop.
    for (int rootChildren = 2; rootChildren <= 3; rootChildren++) {
      final PersistentRelaxedVector<Integer> vector = sparsestTree(TALL_SHIFT, rootChildren);
      assertTrue(vector.shift >= Integer.SIZE);
      for (int index : probes(vector)) {
        final Integer expected = index % HALF;
        final String at = rootChildren + " root children, index " + index;
        assertEquals(at, expected, vector.get(index));
        final ListIterator<Integer> cursor = vector.listIterator(index);
        assertEquals(at, expected, cursor.next());
        assertEquals(at, expected, cursor.previous());
        assertEquals(at, expected, vector.take(index + 1).get(index));
        assertEquals(at, expected, vector.drop(index).get(0));
      }
      final Vector.Immutable<Integer> updated = vector.update(8, -1);
      final Vector.Transient<Integer> builder = updated.asTransient();
      assertEquals(-1, builder.get(8).intValue());
      builder.update(8, -2);
      assertEquals(-2, builder.freeze().get(8).intValue());
      assertEquals(-1, updated.get(8).intValue());
      assertEquals(8, vector.get(8).intValue());
    }
  }

  @Test
  public void versionsOfATreeTallerThanTheIndexWidthCompareByElements() {
    for (int rootChildren = 2; rootChildren <= 3; rootChildren++) {
      final PersistentRelaxedVector<Integer> vector = sparsestTree(TALL_SHIFT, rootChildren);
      assertTrue(vector.shift >= Integer.SIZE);
      for (int index : new int[] {8, HALF + 1, vector.size() / 2, vector.size() - 2}) {
        final String at = rootChildren + " root children, index " + index;
        final Vector.Immutable<Integer> same = vector.update(index, distinctCopy(index % HALF));
        assertNotSame(at, vector.root, ((PersistentRelaxedVector<Integer>) same).root);
        assertTrue("update, " + at, vector.equals(same) && same.equals(vector));
        final Vector.Immutable<Integer> rejoined =
            vector.take(index).concatenate(vector.drop(index));
        assertTrue("rejoin, " + at, vector.equals(rejoined) && rejoined.equals(vector));
        final Vector.Transient<Integer> builder = vector.asTransient();
        builder.update(index, distinctCopy(index % HALF));
        assertNotSame(
            "builder, " + at, vector.root, ((TransientRelaxedVector<Integer>) builder).peekRoot());
        assertTrue("builder, " + at, vector.equals(builder) && builder.equals(vector));
        final Vector.Immutable<Integer> changed = vector.update(index, -1);
        assertFalse("changed, " + at, vector.equals(changed) || changed.equals(vector));
        assertFalse("changed rejoin, " + at, rejoined.equals(changed) || changed.equals(rejoined));
      }
    }
  }

  @Test
  public void childrenOfARootAboveTheIndexWidthNeverCountAsFull() {
    // HALF + 1 flushes per end. The first HALF extend the edge row. The last one starts a new row,
    // which tests whether the last child of the root is full.
    final int pushes = BIT_COUNT_OF_INDEX * (HALF + 1) + 1;
    for (int rootChildren = 2; rootChildren <= 3; rootChildren++) {
      final PersistentRelaxedVector<Integer> vector = sparsestTree(TALL_SHIFT, rootChildren);
      final TransientRelaxedVector<Integer> builder =
          (TransientRelaxedVector<Integer>) vector.asTransient();
      Vector.Immutable<Integer> pushed = vector;
      for (int i = 0; i < pushes; i++) {
        builder.pushBack(-1);
        pushed = pushed.pushBack(-1);
      }
      assertEquals(
          "root children after builder pushBack",
          rootChildren,
          ((InnerVectorNode<?>) builder.peekRoot()).content.length);
      for (int i = 0; i < pushes; i++) {
        builder.pushFront(-2);
        pushed = pushed.pushFront(-2);
      }
      assertEquals(
          "root children after builder pushFront",
          rootChildren,
          ((InnerVectorNode<?>) builder.peekRoot()).content.length);
      for (Vector.Immutable<Integer> each : Arrays.asList(vector, pushed, builder.freeze())) {
        final PersistentRelaxedVector<Integer> tree = (PersistentRelaxedVector<Integer>) each;
        final String shape = rootChildren + " root children, size " + tree.size();
        PersistentRelaxedVectorOccupancy.check(tree);
        assertEquals(shape, TALL_SHIFT, tree.shift);
        assertFalse("regular root, " + shape, ((InnerVectorNode<?>) tree.root).isRegular());
        final int pad = (tree.size() - vector.size()) / 2;
        for (int index : probes(vector)) {
          assertEquals(
              shape + ", index " + index, Integer.valueOf(index % HALF), tree.get(pad + index));
        }
        assertEquals(shape, Integer.valueOf(pad == 0 ? 0 : -2), tree.get(0));
        assertEquals(shape, Integer.valueOf(pad == 0 ? HALF - 1 : -1), tree.get(tree.size() - 1));
      }
    }
  }
}
