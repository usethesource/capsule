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
import static org.junit.Assert.assertTrue;

import io.usethesource.capsule.Vector;
import io.usethesource.capsule.core.PersistentRelaxedVector.AbstractVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.ContentVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.InnerVectorNode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.Test;

public class PersistentRelaxedVectorBufferOperandConcatTest {

  private static final int WIDTH = BIT_COUNT_OF_INDEX;
  private static final int[] FACING = {1, WIDTH / 2, WIDTH - 1, WIDTH};

  private static final class Source {
    final String name;
    final PersistentRelaxedVector<Integer> vector;
    final List<Integer> expected;

    Source(String name, PersistentRelaxedVector<Integer> vector, List<Integer> expected) {
      this.name = name;
      this.vector = vector;
      this.expected = expected;
    }
  }

  private int next = 0;

  @Test
  public void appendingAnOverflowingBufferOnlyOperandMatchesPushBack() {
    final int extended = checkAllOperands(true);
    assertTrue("no case extends the right edge row", extended > 0);
  }

  @Test
  public void prependingAnOverflowingBufferOnlyOperandMatchesPushFront() {
    final int extended = checkAllOperands(false);
    assertTrue("no case extends the left edge row", extended > 0);
  }

  @Test
  public void oneFullLeafCanIncludeElementsFromTheShortOperandsTree() {
    for (boolean right : new boolean[] {false, true}) {
      final Source large = withFacing(dense(3 * WIDTH + 1, right), right, 1);
      for (int size = WIDTH + 1; size < 2 * WIDTH; size++) {
        final Source small = dense(size, right);
        assertEquals(WIDTH, treeLength(small.vector));
        assertTrue(check(large, small, right));
      }
    }
  }

  private int checkAllOperands(boolean right) {
    int extended = 0;
    for (Source source : sources()) {
      for (Source base : new Source[] {source, withEdgeRowOneShortOfFull(source, right)}) {
        for (int facing : FACING) {
          final Source large = withFacing(base, right, facing);
          for (int size = WIDTH - facing + 1; size <= WIDTH; size++) {
            if (check(large, operand(size), right)) {
              extended++;
            }
          }
        }
      }
    }
    return extended;
  }

  private boolean check(Source large, Source small, boolean right) {
    final String name = right ? large.name + " ++ " + small.name : small.name + " ++ " + large.name;
    final Vector.Immutable<Integer> joined =
        right ? large.vector.concatenate(small.vector) : small.vector.concatenate(large.vector);
    try {
      PersistentRelaxedVectorOccupancy.check(joined);
    } catch (IllegalStateException | AssertionError e) {
      throw new AssertionError(name + ": " + e.getMessage(), e);
    }
    final List<Integer> expected = new ArrayList<>(right ? large.expected : small.expected);
    expected.addAll(right ? small.expected : large.expected);
    assertEquals(name, expected, joined);
    assertEquals(name, large.expected, large.vector);
    assertEquals(name, small.expected, small.vector);
    Vector.Immutable<Integer> pushed = large.vector;
    for (int i = 0; i < small.expected.size(); i++) {
      pushed =
          right
              ? pushed.pushBack(small.expected.get(i))
              : pushed.pushFront(small.expected.get(small.expected.size() - 1 - i));
    }
    assertEquals(name, pushed, joined);
    if (!canExtendEdgeRow(large.vector, right)) {
      return false;
    }
    assertEquals(name, shape(pushed), shape(joined));
    assertEquals(
        name,
        large.vector.shift / BIT_PARTITION_SIZE + 1,
        freshNodes(large.vector, (PersistentRelaxedVector<?>) joined));
    return true;
  }

  private List<Source> sources() {
    final List<Source> sources = new ArrayList<>();
    for (long seed = 1; seed <= 4; seed++) {
      sources.add(fromChunks(seed));
    }
    for (int leaves : new int[] {3, 20, 31, 32, 33, 62, 63, 64, 3 * WIDTH + WIDTH - 1}) {
      sources.add(dense(leaves * WIDTH + 1, true));
    }
    for (int leaves : new int[] {20, 63, 2 * WIDTH + 5}) {
      sources.add(dense(leaves * WIDTH + 1, false));
    }
    return sources;
  }

  private Source fromChunks(long seed) {
    final Random random = new Random(seed);
    final int length = 2_000 + random.nextInt(50_000);
    final List<Integer> expected = new ArrayList<>();
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    while (expected.size() < length) {
      final int count = Math.min(length - expected.size(), 1 + random.nextInt(3_000));
      Vector.Immutable<Integer> chunk = Vector.Immutable.of();
      for (int i = 0; i < count; i++) {
        final int value = next++;
        chunk = chunk.pushBack(value);
        expected.add(value);
      }
      vector = vector.concatenate(chunk);
    }
    final PersistentRelaxedVector<Integer> result = (PersistentRelaxedVector<Integer>) vector;
    PersistentRelaxedVectorOccupancy.check(result);
    return new Source(
        "chunks(seed=" + seed + ", length=" + length + ", shift=" + result.shift + ")",
        result,
        expected);
  }

  private Source dense(int length, boolean back) {
    final List<Integer> expected = new ArrayList<>();
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    for (int i = 0; i < length; i++) {
      final int value = next++;
      if (back) {
        vector = vector.pushBack(value);
        expected.add(value);
      } else {
        vector = vector.pushFront(value);
        expected.add(0, value);
      }
    }
    final PersistentRelaxedVector<Integer> result = (PersistentRelaxedVector<Integer>) vector;
    PersistentRelaxedVectorOccupancy.check(result);
    return new Source((back ? "pushBack" : "pushFront") + "(" + length + ")", result, expected);
  }

  private Source operand(int size) {
    if (size == 1) {
      final Integer value = next++;
      return new Source(
          "of(x)",
          (PersistentRelaxedVector<Integer>) Vector.Immutable.of(value),
          Collections.singletonList(value));
    }
    final int front = size % 2 == 0 ? size / 2 : 0;
    final List<Integer> expected = new ArrayList<>();
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    for (int i = 0; i < size; i++) {
      final int value = next++;
      if (i < front) {
        vector = vector.pushFront(value);
        expected.add(0, value);
      } else {
        vector = vector.pushBack(value);
        expected.add(value);
      }
    }
    final PersistentRelaxedVector<Integer> result = (PersistentRelaxedVector<Integer>) vector;
    assertEquals(size, result.head.length + result.tail.length);
    return new Source(
        "buffers(" + result.head.length + "+" + result.tail.length + ")", result, expected);
  }

  private Source withFacing(Source source, boolean right, int facing) {
    final Pusher pusher = new Pusher(source, right);
    while (pusher.facing() != facing) {
      pusher.push();
    }
    return pusher.result((right ? " tail=" : " head=") + facing);
  }

  private Source withEdgeRowOneShortOfFull(Source source, boolean right) {
    final Pusher pusher = new Pusher(source, right);
    for (int i = 0;
        pusher.vector.shift == 0
            || edgeRow(pusher.vector, right).content.length != WIDTH - 1
            || pusher.facing() != WIDTH;
        i++) {
      assertTrue(source.name + ": edge row never reaches " + (WIDTH - 1), i < 4 * WIDTH * WIDTH);
      pusher.push();
    }
    return pusher.result(" edge row " + (WIDTH - 1));
  }

  private final class Pusher {
    final Source source;
    final boolean right;
    final List<Integer> pushed = new ArrayList<>();
    PersistentRelaxedVector<Integer> vector;

    Pusher(Source source, boolean right) {
      this.source = source;
      this.right = right;
      this.vector = source.vector;
    }

    int facing() {
      return (right ? vector.tail : vector.head).length;
    }

    void push() {
      final int value = next++;
      pushed.add(value);
      vector =
          (PersistentRelaxedVector<Integer>)
              (right ? vector.pushBack(value) : vector.pushFront(value));
    }

    Source result(String suffix) {
      final List<Integer> expected = new ArrayList<>(source.expected.size() + pushed.size());
      if (right) {
        expected.addAll(source.expected);
        expected.addAll(pushed);
      } else {
        for (int i = pushed.size() - 1; i >= 0; i--) {
          expected.add(pushed.get(i));
        }
        expected.addAll(source.expected);
      }
      return new Source(source.name + suffix, vector, expected);
    }
  }

  private static int treeLength(PersistentRelaxedVector<?> vector) {
    return vector.length - vector.head.length - vector.tail.length;
  }

  private static boolean canExtendEdgeRow(PersistentRelaxedVector<?> vector, boolean right) {
    if (vector.shift == 0) {
      return false;
    }
    final InnerVectorNode<?> row = edgeRow(vector, right);
    final int count = row.content.length;
    final ContentVectorNode<?> leaf = (ContentVectorNode<?>) row.content[right ? count - 1 : 0];
    return count < WIDTH && leaf.content.length == WIDTH;
  }

  private static InnerVectorNode<?> edgeRow(PersistentRelaxedVector<?> vector, boolean right) {
    InnerVectorNode<?> node = (InnerVectorNode<?>) vector.root;
    for (int level = vector.shift; level > BIT_PARTITION_SIZE; level -= BIT_PARTITION_SIZE) {
      node = (InnerVectorNode<?>) node.content[right ? node.content.length - 1 : 0];
    }
    return node;
  }

  private static String shape(Vector.Immutable<?> input) {
    final PersistentRelaxedVector<?> vector = (PersistentRelaxedVector<?>) input;
    final StringBuilder out = new StringBuilder();
    out.append("head=")
        .append(vector.head.length)
        .append(" tail=")
        .append(vector.tail.length)
        .append(" shift=")
        .append(vector.shift)
        .append(' ');
    if (treeLength(vector) > 0) {
      appendShape(vector.root, out);
    }
    return out.toString();
  }

  private static void appendShape(AbstractVectorNode<?> node, StringBuilder out) {
    if (node instanceof ContentVectorNode) {
      out.append(((ContentVectorNode<?>) node).content.length);
      return;
    }
    final InnerVectorNode<?> inner = (InnerVectorNode<?>) node;
    out.append(inner.isRegular() ? '[' : '(');
    for (int i = 0; i < inner.content.length; i++) {
      if (i > 0) {
        out.append(' ');
      }
      appendShape(inner.content[i], out);
    }
    out.append(inner.isRegular() ? ']' : ')');
  }

  private static int freshNodes(
      PersistentRelaxedVector<?> before, PersistentRelaxedVector<?> after) {
    final Set<AbstractVectorNode<?>> old = Collections.newSetFromMap(new IdentityHashMap<>());
    collect(before.root, old);
    return countFresh(after.root, old);
  }

  private static void collect(AbstractVectorNode<?> node, Set<AbstractVectorNode<?>> nodes) {
    nodes.add(node);
    if (node instanceof InnerVectorNode) {
      for (AbstractVectorNode<?> child : ((InnerVectorNode<?>) node).content) {
        collect(child, nodes);
      }
    }
  }

  private static int countFresh(AbstractVectorNode<?> node, Set<AbstractVectorNode<?>> old) {
    if (old.contains(node)) {
      return 0;
    }
    int fresh = 1;
    if (node instanceof InnerVectorNode) {
      for (AbstractVectorNode<?> child : ((InnerVectorNode<?>) node).content) {
        fresh += countFresh(child, old);
      }
    }
    return fresh;
  }
}
