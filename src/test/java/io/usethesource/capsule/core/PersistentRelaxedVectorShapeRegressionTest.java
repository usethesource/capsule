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
import org.junit.Test;

public class PersistentRelaxedVectorShapeRegressionTest {

  private static final int N = 10_000;

  static int countLeaves(PersistentRelaxedVector.AbstractVectorNode<?> node) {
    if (node instanceof PersistentRelaxedVector.ContentVectorNode) {
      return 1;
    }
    int count = 0;
    for (Object child : ((PersistentRelaxedVector.InnerVectorNode<?>) node).content) {
      count += countLeaves((PersistentRelaxedVector.AbstractVectorNode<?>) child);
    }
    return count;
  }

  static int treeLength(PersistentRelaxedVector<?> vector) {
    return vector.length - vector.head.length - vector.tail.length;
  }

  static int leafCount(PersistentRelaxedVector<?> vector) {
    return treeLength(vector) == 0 ? 0 : countLeaves(vector.root);
  }

  static void assertDenseLeaves(String history, Vector.Immutable<?> input) {
    final PersistentRelaxedVector<?> vector = (PersistentRelaxedVector<?>) input;
    PersistentRelaxedVectorOccupancy.check(vector);
    final int treeLength = treeLength(vector);
    final int bound = (treeLength + 31) / 32 + 1;
    final int leaves = leafCount(vector);
    assertTrue(
        history
            + ": "
            + leaves
            + " leaves hold "
            + treeLength
            + " tree elements (bound "
            + bound
            + ")",
        leaves <= bound);
    final int minimalShift = minimalShift(treeLength);
    assertTrue(
        history
            + ": shift "
            + vector.shift
            + " for "
            + treeLength
            + " tree elements (minimal shift "
            + minimalShift
            + ")",
        vector.shift <= minimalShift);
    if (treeLength > 0) {
      final int[] nodes = new int[vector.shift / PersistentRelaxedVector.BIT_PARTITION_SIZE + 1];
      countNodesPerLevel(vector.root, 0, nodes);
      for (int level = nodes.length - 2; level >= 0; level--) {
        final int children = nodes[level + 1];
        final int levelBound = (children + 31) / 32 + 1;
        assertTrue(
            history
                + ": "
                + nodes[level]
                + " inner nodes at level "
                + level
                + " hold "
                + children
                + " children (bound "
                + levelBound
                + ")",
            nodes[level] <= levelBound);
      }
    }
  }

  private static int minimalShift(int treeLength) {
    int shift = 0;
    while (treeLength > 1L << (shift + PersistentRelaxedVector.BIT_PARTITION_SIZE)) {
      shift += PersistentRelaxedVector.BIT_PARTITION_SIZE;
    }
    return shift;
  }

  private static void countNodesPerLevel(Object node, int level, int[] nodesPerLevel) {
    nodesPerLevel[level]++;
    if (node instanceof PersistentRelaxedVector.InnerVectorNode) {
      for (Object child : ((PersistentRelaxedVector.InnerVectorNode<?>) node).content) {
        countNodesPerLevel(child, level + 1, nodesPerLevel);
      }
    }
  }

  private static void countRelaxedNodes(Object node, int shift, int[] relaxedAndRegularSized) {
    if (!(node instanceof PersistentRelaxedVector.InnerVectorNode)) {
      return;
    }
    final PersistentRelaxedVector.InnerVectorNode<?> inner =
        (PersistentRelaxedVector.InnerVectorNode<?>) node;
    if (!inner.isRegular()) {
      boolean regularChildSizes = true;
      for (int i = 0; i < inner.cumulativeSizes.length; i++) {
        final int childSize =
            inner.cumulativeSizes[i] - (i == 0 ? 0 : inner.cumulativeSizes[i - 1]);
        regularChildSizes &= childSize == PersistentRelaxedVector.childCapacity(shift);
      }
      relaxedAndRegularSized[0]++;
      relaxedAndRegularSized[1] += regularChildSizes ? 1 : 0;
    }
    for (Object child : inner.content) {
      countRelaxedNodes(
          child, shift - PersistentRelaxedVector.BIT_PARTITION_SIZE, relaxedAndRegularSized);
    }
  }

  private static Vector.Immutable<Integer> chunk(int from, int size) {
    Vector.Immutable<Integer> chunk = Vector.Immutable.of();
    for (int i = 0; i < size; i++) {
      chunk = chunk.pushBack(from + i);
    }
    return chunk;
  }

  private static boolean allInnerNodesRegular(PersistentRelaxedVector.AbstractVectorNode<?> node) {
    if (node instanceof PersistentRelaxedVector.ContentVectorNode) {
      return true;
    }
    final PersistentRelaxedVector.InnerVectorNode<?> inner =
        (PersistentRelaxedVector.InnerVectorNode<?>) node;
    if (!inner.isRegular()) {
      return false;
    }
    for (Object child : inner.content) {
      if (!allInnerNodesRegular((PersistentRelaxedVector.AbstractVectorNode<?>) child)) {
        return false;
      }
    }
    return true;
  }

  private static void collectLeavesParentWaste(
      PersistentRelaxedVector.AbstractVectorNode<?> node,
      int shift,
      java.util.List<Integer> waste) {
    if (shift == PersistentRelaxedVector.AbstractVectorNode.BIT_PARTITION_SIZE) {
      int width = PersistentRelaxedVector.BIT_COUNT_OF_INDEX;
      int size = RelaxedRebalance.subtreeBranchCount(node);
      waste.add(RelaxedRebalance.slotCount(node) - (size + width - 1) / width);
      return;
    }
    for (Object child : ((PersistentRelaxedVector.InnerVectorNode<?>) node).content) {
      collectLeavesParentWaste(
          (PersistentRelaxedVector.AbstractVectorNode<?>) child,
          shift - PersistentRelaxedVector.AbstractVectorNode.BIT_PARTITION_SIZE,
          waste);
    }
  }

  @Test
  public void splitAndRejoinOfAFullRootTreeKeepsTheDenseShape() {
    final int size = 32 * 32 * 32;
    final Vector.Transient<Integer> builder = Vector.Transient.of();
    for (int i = 0; i < size; i++) {
      builder.pushBack(i);
    }
    final PersistentRelaxedVector<Integer> dense =
        (PersistentRelaxedVector<Integer>) builder.freeze();
    assertEquals(32, ((PersistentRelaxedVector.InnerVectorNode<?>) dense.root).content.length);
    final java.util.Random random = new java.util.Random(3);
    Vector.Immutable<Integer> vector = dense;
    for (int round = 0; round < 100; round++) {
      final int cut = random.nextInt(size + 1);
      vector = vector.take(cut).concatenate(vector.drop(cut));
      final PersistentRelaxedVector<Integer> rejoined = (PersistentRelaxedVector<Integer>) vector;
      PersistentRelaxedVectorOccupancy.check(rejoined);
      assertEquals("shift after rejoin at " + cut, dense.shift, rejoined.shift);
      assertTrue("relaxed node after rejoin at " + cut, allInnerNodesRegular(rejoined.root));
      assertDenseLeaves("rejoin at " + cut, rejoined);
    }
    assertEquals(dense, vector);
  }

  @Test
  public void smallChunkConcatenationKeepsLeavesDense() {
    for (int chunkSize : new int[] {1, 5, 31, 32}) {
      Vector.Immutable<Integer> accumulator = Vector.Immutable.of();
      int next = 0;
      while (next < N) {
        accumulator = accumulator.concatenate(chunk(next, chunkSize));
        next += chunkSize;
      }
      assertEquals(next, accumulator.size());
      for (int i = 0; i < next; i++) {
        assertEquals(Integer.valueOf(i), accumulator.get(i));
      }
      assertDenseLeaves("concatenate chunks of " + chunkSize, accumulator);
    }
  }

  @Test
  public void concatenationOfRandomChunksMakesNoRelaxedNodeWithRegularChildSizes() {
    for (long seed = 1; seed <= 3; seed++) {
      final java.util.Random random = new java.util.Random(seed);
      Vector.Immutable<Integer> accumulator = Vector.Immutable.of();
      int next = 0;
      for (int round = 0; round < 300; round++) {
        final int chunkSize = 1 + random.nextInt(2_000);
        accumulator = accumulator.concatenate(chunk(next, chunkSize));
        next += chunkSize;
      }
      final PersistentRelaxedVector<Integer> vector =
          (PersistentRelaxedVector<Integer>) accumulator;
      PersistentRelaxedVectorOccupancy.check(vector);
      for (int i = 0; i < next; i++) {
        assertEquals(Integer.valueOf(i), vector.get(i));
      }
      final int[] relaxedAndRegularSized = new int[2];
      countRelaxedNodes(vector.root, vector.shift, relaxedAndRegularSized);
      assertTrue("relaxed nodes, seed " + seed, relaxedAndRegularSized[0] > 0);
      assertEquals(
          "relaxed nodes with regular child sizes, seed " + seed, 0, relaxedAndRegularSized[1]);
    }
  }

  @Test
  public void smallChunkConcatenationOntoTreeKeepsLeavesDense() {
    Vector.Immutable<Integer> accumulator = chunk(0, 1000);
    int next = 1000;
    for (int round = 0; round < 300; round++) {
      final int chunkSize = 1 + round % 32;
      final Vector.Immutable<Integer> before = accumulator;
      accumulator = accumulator.concatenate(chunk(next, chunkSize));
      next += chunkSize;
      assertEquals(next - chunkSize, before.size());
    }
    for (int i = 0; i < next; i++) {
      assertEquals(Integer.valueOf(i), accumulator.get(i));
    }
    assertDenseLeaves("concatenate mixed small chunks onto a tree", accumulator);
  }

  @Test
  public void appendingChunksOf33To250ElementsLeavesNoWastedSlotInLeavesParents() {
    for (int[] chunkSizes : new int[][] {{33}, {33, 47, 64, 100, 129, 250}}) {
      Vector.Immutable<Integer> accumulator = Vector.Immutable.of();
      int next = 0;
      for (int round = 0; next < N; round++) {
        final int chunkSize = chunkSizes[round % chunkSizes.length];
        final Vector.Immutable<Integer> chunk = chunk(next, chunkSize);
        assertTrue(
            "tree of a chunk of " + chunkSize, treeLength((PersistentRelaxedVector<?>) chunk) > 0);
        accumulator = accumulator.concatenate(chunk);
        next += chunkSize;
      }
      final PersistentRelaxedVector<Integer> vector =
          (PersistentRelaxedVector<Integer>) accumulator;
      PersistentRelaxedVectorOccupancy.check(vector);
      for (int i = 0; i < next; i++) {
        assertEquals(Integer.valueOf(i), vector.get(i));
      }
      final java.util.List<Integer> waste = new java.util.ArrayList<>();
      collectLeavesParentWaste(vector.root, vector.shift, waste);
      assertTrue("leaves-parents " + waste.size(), waste.size() > 1);
      for (int i = 0; i < waste.size(); i++) {
        assertEquals(
            "wasted slots of leaves-parent "
                + i
                + " after appending chunks of "
                + java.util.Arrays.toString(chunkSizes),
            0,
            (int) waste.get(i));
      }
    }
  }

  @Test
  public void pushFrontKeepsLeavesDense() {
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    for (int i = 0; i < N; i++) {
      vector = vector.pushFront(i);
    }
    for (int i = 0; i < N; i++) {
      assertEquals(Integer.valueOf(N - 1 - i), vector.get(i));
    }
    assertDenseLeaves("pushFront x " + N, vector);
  }

  @Test
  public void transientPushFrontKeepsLeavesDense() {
    final Vector.Transient<Integer> builder = Vector.Transient.of();
    for (int i = 0; i < N; i++) {
      builder.pushFront(i);
    }
    assertDenseLeaves("Transient.pushFront x " + N, builder.freeze());
  }

  @Test
  public void pushFrontKeepsADepthFourTreeDense() {
    final int size = 40_000;
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    final Vector.Transient<Integer> builder = Vector.Transient.of();
    for (int i = 0; i < size; i++) {
      vector = vector.pushFront(i);
      builder.pushFront(i);
    }
    final Vector.Immutable<Integer> frozen = builder.freeze();
    for (int i = 0; i < size; i++) {
      assertEquals(Integer.valueOf(size - 1 - i), vector.get(i));
      assertEquals(Integer.valueOf(size - 1 - i), frozen.get(i));
    }
    final int treeLength = treeLength((PersistentRelaxedVector<?>) vector);
    assertTrue(treeLength + " tree elements fit a tree of depth three", treeLength > 1 << 15);
    assertDenseLeaves("pushFront x " + size, vector);
    assertDenseLeaves("Transient.pushFront x " + size, frozen);
  }

  @Test
  public void smallChunkPrependConcatenationKeepsLeavesDense() {
    for (int chunkSize : new int[] {1, 5, 31, 64}) {
      Vector.Immutable<Integer> accumulator = Vector.Immutable.of();
      int next = 0;
      while (next < N) {
        Vector.Immutable<Integer> chunk = Vector.Immutable.of();
        for (int i = 0; i < chunkSize; i++) {
          chunk = chunk.pushBack(next++);
        }
        accumulator = chunk.concatenate(accumulator);
      }
      final int size = accumulator.size();
      for (int i = 0; i < size; i++) {
        final int chunk = i / chunkSize;
        final int expected = (size / chunkSize - 1 - chunk) * chunkSize + i % chunkSize;
        assertEquals(Integer.valueOf(expected), accumulator.get(i));
      }
      assertDenseLeaves("prepend chunks of " + chunkSize, accumulator);
    }
  }

  @Test
  public void alternatingPushFrontAndPushBackKeepsLeavesDense() {
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    final Vector.Transient<Integer> builder = Vector.Transient.of();
    for (int i = 0; i < N; i++) {
      if (i % 2 == 0) {
        vector = vector.pushFront(i);
        builder.pushFront(i);
      } else {
        vector = vector.pushBack(i);
        builder.pushBack(i);
      }
    }
    final Vector.Immutable<Integer> frozen = builder.freeze();
    for (int i = 0; i < N; i++) {
      final int expected = i < N / 2 ? N - 2 - 2 * i : 2 * (i - N / 2) + 1;
      assertEquals(Integer.valueOf(expected), vector.get(i));
      assertEquals(Integer.valueOf(expected), frozen.get(i));
    }
    assertDenseLeaves("alternating pushFront/pushBack x " + N, vector);
    assertDenseLeaves("Transient alternating pushFront/pushBack x " + N, frozen);
  }

  @Test
  public void frontStackKeepsLeavesDense() {
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    final java.util.ArrayDeque<Integer> oracle = new java.util.ArrayDeque<>();
    int next = 0;
    for (int round = 0; round < 2_000; round++) {
      for (int i = 0; i < 40; i++) {
        vector = vector.pushFront(next);
        oracle.addFirst(next++);
      }
      vector = vector.drop(39);
      for (int i = 0; i < 39; i++) {
        oracle.removeFirst();
      }
    }
    assertEquals(new java.util.ArrayList<>(oracle), vector);
    assertDenseLeaves("pushFront 40, drop 39, x 2000", vector);
  }
}
