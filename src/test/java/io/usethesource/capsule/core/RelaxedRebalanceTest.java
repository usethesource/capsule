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
import static org.junit.Assert.assertTrue;

import io.usethesource.capsule.Vector;
import io.usethesource.capsule.core.PersistentRelaxedVector.AbstractVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.ContentVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.InnerVectorNode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import org.junit.Test;

public class RelaxedRebalanceTest {

  @Test
  public void prependGrowsAFullDenseRoot() {
    final int width = AbstractVectorNode.BIT_COUNT_OF_INDEX;
    final int treeSize = width * width * width;
    final Vector.Transient<Integer> builder = Vector.Transient.of();
    for (int i = 0; i <= treeSize; i++) {
      builder.pushBack(i);
    }
    final PersistentRelaxedVector<Integer> before =
        (PersistentRelaxedVector<Integer>) builder.freeze();
    assertEquals(2 * AbstractVectorNode.BIT_PARTITION_SIZE, before.shift);
    assertEquals(treeSize, before.size() - before.tail.length);
    Vector.Immutable<Integer> prepended = before;
    for (int i = 1; i <= width + 1; i++) {
      prepended = prepended.pushFront(-i);
    }
    final PersistentRelaxedVector<Integer> after = (PersistentRelaxedVector<Integer>) prepended;
    assertEquals(before.shift + AbstractVectorNode.BIT_PARTITION_SIZE, after.shift);
    before.checkInvariants();
    after.checkInvariants();
    assertEquals(treeSize + width + 2, after.size());
    for (int i = 0; i <= width; i++) {
      assertEquals(Integer.valueOf(-(width + 1) + i), after.get(i));
    }
    for (int i = 0; i <= treeSize; i++) {
      assertEquals(Integer.valueOf(i), before.get(i));
      assertEquals(Integer.valueOf(i), after.get(i + width + 1));
    }
  }

  @Test
  public void appendGrowsAFullRootWithARelaxedLastChild() {
    final int width = AbstractVectorNode.BIT_COUNT_OF_INDEX;
    final int treeSize = width * width * width;
    final List<Integer> oracle = new ArrayList<>();
    final Vector.Transient<Integer> builder = Vector.Transient.of();
    for (int i = 0; i < treeSize + width; i++) {
      builder.pushBack(i);
      oracle.add(i);
    }
    final PersistentRelaxedVector<Integer> dense =
        (PersistentRelaxedVector<Integer>) builder.freeze();
    final int deleted = treeSize - width * width / 2;
    final PersistentRelaxedVector<Integer> before =
        (PersistentRelaxedVector<Integer>) dense.delete(deleted);
    oracle.remove(deleted);
    assertEquals(2 * AbstractVectorNode.BIT_PARTITION_SIZE, before.shift);
    assertEquals(width, ((InnerVectorNode<?>) before.root).content.length);
    assertEquals(width, before.tail.length);
    oracle.add(-1);
    final Vector.Transient<Integer> transientBefore = before.asTransient();
    transientBefore.pushBack(-1);
    for (Vector.Immutable<Integer> vector :
        Arrays.asList(before.pushBack(-1), transientBefore.freeze())) {
      final PersistentRelaxedVector<Integer> after = (PersistentRelaxedVector<Integer>) vector;
      after.checkInvariants();
      assertEquals(before.shift + AbstractVectorNode.BIT_PARTITION_SIZE, after.shift);
      assertEquals(oracle.size(), after.size());
      for (int i = 0; i < oracle.size(); i++) {
        assertEquals(oracle.get(i), after.get(i));
      }
    }
  }

  private static final int M = AbstractVectorNode.BIT_COUNT_OF_INDEX;
  private static final int BITS = AbstractVectorNode.BIT_PARTITION_SIZE;

  private static PersistentRelaxedVector<Integer> tree(
      AbstractVectorNode<Integer> root, int depth) {
    return new PersistentRelaxedVector<>(
        root, depth * BITS, root.checkInvariants(depth), new Object[0]);
  }

  private static PersistentRelaxedVector<Integer> join(
      PersistentRelaxedVector<Integer> left, PersistentRelaxedVector<Integer> right) {
    PersistentRelaxedVectorOccupancy.check(left);
    PersistentRelaxedVectorOccupancy.check(right);
    List<Integer> expected = new ArrayList<>(left);
    expected.addAll(right);
    PersistentRelaxedVector<Integer> result =
        (PersistentRelaxedVector<Integer>) left.concatenate(right);
    PersistentRelaxedVectorOccupancy.check(result);
    assertEquals(expected, result);
    assertEquals(expected.subList(0, left.size()), left);
    assertEquals(expected.subList(left.size(), expected.size()), right);
    for (int i = 0; i < expected.size(); i++) assertEquals(expected.get(i), result.get(i));
    return result;
  }

  @Test
  public void fullRootsAreSharedAtEachDepth() {
    for (int depth = 1; depth <= 2; depth++) {
      int count = 1 << (BITS * (depth + 1));
      PersistentRelaxedVector<Integer> left =
          tree(depth == 1 ? leaves(0, widths(M, M)) : groups(0, M, M, M), depth);
      PersistentRelaxedVector<Integer> right =
          tree(depth == 1 ? leaves(count, widths(M, M)) : groups(count, M, M, M), depth);
      PersistentRelaxedVector<Integer> joined = join(left, right);
      assertEquals((depth + 1) * BITS, joined.shift);
      assertSame(left.root, RelaxedRebalance.innerChild(joined.root, 0));
      assertSame(right.root, RelaxedRebalance.innerChild(joined.root, 1));
    }
  }

  @Test
  public void alignedRowsShareLeavesOnEitherSideOfTheSplit() {
    for (int n = M - 1; n <= M + 1; n++) {
      int first = n / 2;
      PersistentRelaxedVector<Integer> left = tree(leaves(0, widths(first, M)), 1);
      PersistentRelaxedVector<Integer> right = tree(leaves(first * M, widths(n - first, M)), 1);
      PersistentRelaxedVector<Integer> result = join(left, right);
      assertEquals(n <= M ? BITS : 2 * BITS, result.shift);
      List<AbstractVectorNode<?>> original = new ArrayList<>();
      collect(left.root, 1, original);
      collect(right.root, 1, original);
      List<AbstractVectorNode<?>> joined = new ArrayList<>();
      collect(result.root, result.shift / BITS, joined);
      assertEquals(n, joined.size());
      for (int i = 0; i < n; i++) assertSame(original.get(i), joined.get(i));
    }
  }

  private static void collect(
      AbstractVectorNode<?> node, int depth, List<AbstractVectorNode<?>> nodes) {
    if (depth == 0) {
      nodes.add(node);
      return;
    }
    for (AbstractVectorNode<?> child : ((InnerVectorNode<?>) node).content) {
      collect(child, depth - 1, nodes);
    }
  }

  @Test
  public void denseRunAcceptsValuesOutsideTheTailArrayType() {
    Vector.Immutable<Number> values = Vector.Immutable.of();
    for (int i = 0; i <= M * M + M; i++) {
      values = values.pushBack(i);
    }
    PersistentRelaxedVector<Number> dense = (PersistentRelaxedVector<Number>) values;
    PersistentRelaxedVector<Number> left =
        new PersistentRelaxedVector<>(dense.root, dense.shift, dense.length, new Double[] {0.5});
    Vector.Immutable<Number> right = values.take(M * M / 2 + 1);
    List<Number> expected = new ArrayList<>(left);
    expected.addAll(right);
    Vector.Immutable<Number> result = left.concatenate(right);
    PersistentRelaxedVectorOccupancy.check(result);
    assertEquals(expected, result);
  }

  @Test
  public void fullRunJoinsAbsorbOnlyRowsThatFit() {
    PersistentRelaxedVector<Integer> right = tree(leaves(0, widths(M, M)), 1);
    for (int lastRowWidth : new int[] {M / 2, M - 1, M}) {
      AbstractVectorNode<Integer> first = leaves(0, widths(M, M));
      AbstractVectorNode<Integer> last = leaves(M * M, widths(lastRowWidth, M));
      for (int tailSize : new int[] {1, M / 2 - 1, M / 2, M}) {
        Object[] tail = new Object[tailSize];
        Arrays.fill(tail, -1);
        PersistentRelaxedVector<Integer> left =
            new PersistentRelaxedVector<>(
                parent(2, first, last), 2 * BITS, (M + lastRowWidth) * M + tailSize, tail);
        PersistentRelaxedVector<Integer> result = join(left, right);
        // The extra leaf makes a full last row impossible to absorb.
        InnerVectorNode<?> root = (InnerVectorNode<?>) result.root;
        assertEquals(lastRowWidth == M ? 4 : 3, root.content.length);
        assertSame(first, root.content[0]);
        if (lastRowWidth == M) assertSame(last, root.content[1]);
        if (tailSize >= M / 2) {
          List<AbstractVectorNode<?>> joined = new ArrayList<>();
          collect(result.root, 2, joined);
          assertSame(tail, ((ContentVectorNode<?>) joined.get(M + lastRowWidth)).content);
          for (int i = 0; i < M; i++) {
            assertSame(
                RelaxedRebalance.innerChild(right.root, i), joined.get(M + lastRowWidth + 1 + i));
          }
        }
      }
    }
  }

  @Test
  public void packingAcrossTheSplitStopsAtFourRows() {
    for (int window : new int[] {2, 3, 4, 5}) {
      AbstractVectorNode<Integer>[] rows = new AbstractVectorNode[M + 1];
      int base = 0;
      for (int i = 0; i < rows.length; i++) {
        // Exactly one row's worth of holes, spread across the join.
        int pos = i - (M / 2 - 1);
        int holes = pos < 0 || pos >= window ? 0 : M * (pos + 1) / window - M * pos / window;
        rows[i] = leaves(base, widths(M - holes, M));
        base += M * (M - holes);
      }
      int mid = M / 2;
      PersistentRelaxedVector<Integer> left = tree(parent(2, Arrays.copyOf(rows, mid)), 2);
      PersistentRelaxedVector<Integer> right =
          tree(parent(2, Arrays.copyOfRange(rows, mid, rows.length)), 2);
      PersistentRelaxedVector<Integer> result = join(left, right);
      assertEquals(M * M * M, result.size());
      assertEquals(window <= 4 ? 2 * BITS : 3 * BITS, result.shift);
      if (window <= 4) {
        assertSame(rows[0], RelaxedRebalance.innerChild(result.root, 0));
        assertSame(rows[M], RelaxedRebalance.innerChild(result.root, M - 1));
      } else {
        for (int i = 0; i <= M; i++) {
          int pivot = M + 1 - M / 2;
          AbstractVectorNode<?> parent =
              RelaxedRebalance.innerChild(result.root, i < pivot ? 0 : 1);
          assertSame(rows[i], RelaxedRebalance.innerChild(parent, i < pivot ? i : i - pivot));
        }
      }
    }
  }

  @Test
  public void preserveRowsWhenSavingOneCannotChangeHeight() {
    // All rows could be paired. Neither 32 nor 34 rows benefits in
    // height from a single merge, so the join should retain every row.
    int first = M / 2;
    for (int rowCount : new int[] {M, M + 2}) {
      PersistentRelaxedVector<Integer> left = tree(groups(0, first, M / 2, M), 2);
      PersistentRelaxedVector<Integer> right =
          tree(groups(left.size(), rowCount - first, M / 2, M), 2);
      PersistentRelaxedVector<Integer> result = join(left, right);
      List<AbstractVectorNode<?>> rows = new ArrayList<>();
      collect(result.root, result.shift / BITS - 1, rows);
      assertEquals(rowCount, rows.size());
      for (int i = 0; i < rowCount; i++) {
        assertSame(
            i < first
                ? RelaxedRebalance.innerChild(left.root, i)
                : RelaxedRebalance.innerChild(right.root, i - first),
            rows.get(i));
      }
    }
  }

  @Test
  public void mixedHeightsAndPartialRowsPreserveContents() {
    Random random = new Random(17);
    for (int trial = 0; trial < 64; trial++) {
      int[] widths = new int[2 + random.nextInt(M - 1)];
      for (int i = 0; i < widths.length; i++) widths[i] = M / 2 + random.nextInt(M / 2 + 1);
      PersistentRelaxedVector<Integer> shorter = tree(leaves(0, widths), 1);
      PersistentRelaxedVector<Integer> taller =
          tree(
              groups(
                  shorter.size(),
                  2 + random.nextInt(M - 1),
                  M / 2 + random.nextInt(M / 2 + 1),
                  M / 2 + random.nextInt(M / 2 + 1)),
              2);
      join(shorter, taller);
      join(taller, shorter);
    }
  }

  @Test
  public void joinsCoverBufferAndPacketBoundaries() {
    for (int size : new int[] {M - 1, M, M + 1, 255, 256, 257, 1023, 1024, 1025}) {
      Vector.Transient<Integer> builder = Vector.Transient.of();
      for (int i = 0; i < size; i++) builder.pushBack(i);
      PersistentRelaxedVector<Integer> small = (PersistentRelaxedVector<Integer>) builder.freeze();
      PersistentRelaxedVector<Integer> large = tree(groups(size, M, M, M), 2);
      join(small, large);
      join(large, small);
    }
  }

  @Test
  public void densePrefixesKeepOnlyTheRemainderInTheHead() {
    Vector.Immutable<Integer> right = Vector.Immutable.of();
    for (int i = 0; i <= M * M; i++) right = right.pushBack(i);
    Vector.Immutable<Integer> left = Vector.Immutable.of();
    for (int n = 1; n <= 256; n++) {
      left = left.pushBack(-n);
      if (n <= 2 * M) continue;
      PersistentRelaxedVector<Integer> result =
          (PersistentRelaxedVector<Integer>) left.concatenate(right);
      PersistentRelaxedVectorOccupancy.check(result);
      assertEquals(n % M, result.head.length);
      assertEquals(n + right.size(), result.size());
      for (int i = 0; i < result.size(); i++) {
        assertSame(i < n ? left.get(i) : right.get(i - n), result.get(i));
      }
    }
  }

  @Test
  public void appendChildAfterPartialLastChildBecomesRelaxed() {
    AbstractVectorNode<Integer> parent = leaves(0, 32, 16);
    assertTrue("Parent must be Regular", ((InnerVectorNode<?>) parent).isRegular());
    Object[] leaf = new Object[32];
    for (int i = 0; i < leaf.length; i++) {
      leaf[i] = 48 + i;
    }
    AbstractVectorNode<Integer> result =
        RelaxedRebalance.appendChild(parent, 48, 5, new ContentVectorNode<>(leaf));
    assertArrayEquals(new int[] {32, 48}, ((InnerVectorNode<?>) result).cumulativeSizes);
    assertEquals(80, result.checkInvariants(1));
    for (int i = 0; i < 80; i++) {
      assertEquals(Integer.valueOf(i), result.get(i, 5));
    }
  }

  private static int[] widths(int count, int width) {
    int[] widths = new int[count];
    Arrays.fill(widths, width);
    return widths;
  }

  private static AbstractVectorNode<Integer> leaves(int start, int... widths) {
    @SuppressWarnings("unchecked")
    AbstractVectorNode<Integer>[] children =
        (AbstractVectorNode<Integer>[]) new AbstractVectorNode<?>[widths.length];
    for (int i = 0; i < widths.length; i++) {
      Object[] leaf = new Object[widths[i]];
      for (int j = 0; j < leaf.length; j++) {
        leaf[j] = start++;
      }
      children[i] = new ContentVectorNode<>(leaf);
    }
    return parent(1, children);
  }

  private static AbstractVectorNode<Integer> groups(
      int start, int count, int leavesPerGroup, int leafWidth) {
    @SuppressWarnings("unchecked")
    AbstractVectorNode<Integer>[] children =
        (AbstractVectorNode<Integer>[]) new AbstractVectorNode<?>[count];
    for (int i = 0; i < count; i++) {
      children[i] = leaves(start, widths(leavesPerGroup, leafWidth));
      start += leavesPerGroup * leafWidth;
    }
    return parent(2, children);
  }

  @SafeVarargs
  private static AbstractVectorNode<Integer> parent(
      int depth, AbstractVectorNode<Integer>... children) {
    int[] ends = new int[children.length];
    int total = 0;
    boolean regular = true;
    for (int i = 0; i < children.length; i++) {
      int weight = children[i].checkInvariants(depth - 1);
      total += weight;
      ends[i] = total;
      if (i < children.length - 1 && weight != 1 << (5 * depth)) {
        regular = false;
      }
    }
    return new InnerVectorNode<>(children, regular ? InnerVectorNode.EMPTY_INT_ARRAY : ends);
  }
}
