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
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import io.usethesource.capsule.Vector;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.ConcurrentModificationException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Spliterator;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.junit.Test;

public class PersistentRelaxedVectorLeafLoopTest {

  // At this size the last leaf and the last group below the root also hold at least HALF entries.
  private static final int SMALL_LEAF_SIZE = 41_000;
  private static final int HALF = PersistentRelaxedVector.BIT_COUNT_OF_INDEX / 2;

  private static Vector.Immutable<Integer> appended(int from, int size) {
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    for (int i = 0; i < size; i++) {
      vector = vector.pushBack(from + i);
    }
    return vector;
  }

  // Concatenation repacks small leaves at the seam, so this fixture builds its tree directly.
  private static Vector.Immutable<Integer> smallLeavesInRelaxedGroups(int size) {
    List<PersistentRelaxedVector.AbstractVectorNode<Integer>> nodes = new ArrayList<>();
    List<Integer> sizes = new ArrayList<>();
    for (int next = 0, k = 0; next < size; k++) {
      final int length = Math.min(size - next, HALF + k % HALF);
      final Object[] elements = new Object[length];
      for (int i = 0; i < length; i++) {
        elements[i] = next + i;
      }
      nodes.add(new PersistentRelaxedVector.ContentVectorNode<>(elements));
      sizes.add(length);
      next += length;
    }
    int shift = 0;
    while (nodes.size() > 1) {
      shift += PersistentRelaxedVector.AbstractVectorNode.BIT_PARTITION_SIZE;
      final List<PersistentRelaxedVector.AbstractVectorNode<Integer>> parents = new ArrayList<>();
      final List<Integer> parentSizes = new ArrayList<>();
      final int[] groupWidths = {32, HALF, 27, 32, HALF};
      for (int from = 0, group = 0; from < nodes.size(); group++) {
        final int to = Math.min(nodes.size(), from + groupWidths[group % groupWidths.length]);
        final PersistentRelaxedVector.AbstractVectorNode<Integer>[] children =
            nodes.subList(from, to).toArray(new PersistentRelaxedVector.AbstractVectorNode[0]);
        final int[] cumulative = new int[to - from];
        int running = 0;
        for (int i = from; i < to; i++) {
          running += sizes.get(i);
          cumulative[i - from] = running;
        }
        parents.add(RelaxedRebalance.wrapChildren(children, cumulative, shift));
        parentSizes.add(running);
        from = to;
      }
      nodes = parents;
      sizes = parentSizes;
    }
    final PersistentRelaxedVector<Integer> tree =
        new PersistentRelaxedVector<>(nodes.get(0), shift, size, new Object[0]);
    PersistentRelaxedVectorOccupancy.check(tree);
    return tree;
  }

  private static Vector.Transient<Integer> builtInPlace(int size) {
    final Vector.Transient<Integer> builder = Vector.Transient.of();
    for (int i = 0; i < size; i++) {
      builder.pushBack(i);
    }
    return builder;
  }

  private static final class Leaf {
    final int base;
    final int length;
    final boolean lastInGroup;

    Leaf(int base, int length, boolean lastInGroup) {
      this.base = base;
      this.length = length;
      this.lastInGroup = lastInGroup;
    }
  }

  private static void collectLeaves(
      PersistentRelaxedVector.AbstractVectorNode<?> node, boolean lastInGroup, List<Leaf> leaves) {
    if (node instanceof PersistentRelaxedVector.ContentVectorNode) {
      final int base =
          leaves.isEmpty()
              ? 0
              : leaves.get(leaves.size() - 1).base + leaves.get(leaves.size() - 1).length;
      leaves.add(
          new Leaf(
              base,
              ((PersistentRelaxedVector.ContentVectorNode<?>) node).content.length,
              lastInGroup));
      return;
    }
    final PersistentRelaxedVector.AbstractVectorNode<?>[] children =
        ((PersistentRelaxedVector.InnerVectorNode<?>) node).content;
    for (int i = 0; i < children.length; i++) {
      collectLeaves(children[i], i == children.length - 1, leaves);
    }
  }

  private static List<Leaf> leaves(Vector.Immutable<?> input) {
    final PersistentRelaxedVector<?> vector = (PersistentRelaxedVector<?>) input;
    final List<Leaf> leaves = new ArrayList<>();
    if (vector.length > vector.tail.length) {
      collectLeaves(vector.root, true, leaves);
    }
    return leaves;
  }

  private static void collectRelaxedLevels(
      PersistentRelaxedVector.AbstractVectorNode<?> node, int level, TreeSet<Integer> levels) {
    if (node instanceof PersistentRelaxedVector.InnerVectorNode) {
      final PersistentRelaxedVector.InnerVectorNode<?> inner =
          (PersistentRelaxedVector.InnerVectorNode<?>) node;
      if (inner.cumulativeSizes.length > 0) {
        levels.add(level);
      }
      for (PersistentRelaxedVector.AbstractVectorNode<?> child : inner.content) {
        collectRelaxedLevels(child, level + 1, levels);
      }
    }
  }

  private static void collectLevelsWithNarrowNodeBeforeTheLast(
      PersistentRelaxedVector.AbstractVectorNode<?> node, int level, TreeSet<Integer> levels) {
    if (node instanceof PersistentRelaxedVector.InnerVectorNode) {
      final PersistentRelaxedVector.AbstractVectorNode<?>[] children =
          ((PersistentRelaxedVector.InnerVectorNode<?>) node).content;
      for (int i = 0; i < children.length; i++) {
        if (i < children.length - 1
            && children[i] instanceof PersistentRelaxedVector.InnerVectorNode
            && ((PersistentRelaxedVector.InnerVectorNode<?>) children[i]).content.length < 32) {
          levels.add(level + 1);
        }
        collectLevelsWithNarrowNodeBeforeTheLast(children[i], level + 1, levels);
      }
    }
  }

  private static List<Integer> expected(Vector.Immutable<Integer> vector) {
    final List<Integer> expected = new ArrayList<>();
    for (int i = 0; i < vector.size(); i++) {
      expected.add(vector.get(i));
    }
    return expected;
  }

  private static List<Integer> boundaryPositions(List<Leaf> leaves) {
    final TreeSet<Integer> positions = new TreeSet<>();
    for (int i = 0; i < leaves.size(); i++) {
      final Leaf leaf = leaves.get(i);
      if (i < 3 || leaf.lastInGroup || i == leaves.size() - 1) {
        positions.add(leaf.base + leaf.length - 1);
        positions.add(leaf.base + leaf.length);
      }
    }
    return new ArrayList<>(positions);
  }

  @Test
  public void smallLeafFixtureHasRelaxedGroupsOnEveryLevel() {
    final Vector.Immutable<Integer> fixture = smallLeavesInRelaxedGroups(SMALL_LEAF_SIZE);
    final PersistentRelaxedVector<?> vector = (PersistentRelaxedVector<?>) fixture;
    assertEquals(SMALL_LEAF_SIZE, fixture.size());
    final List<Leaf> leaves = leaves(fixture);
    final long shortLeaves = leaves.stream().filter(leaf -> leaf.length < 32).count();
    assertEquals("short leaves", leaves.size(), shortLeaves);
    final TreeSet<Integer> relaxedLevels = new TreeSet<>();
    collectRelaxedLevels(vector.root, 0, relaxedLevels);
    final int innerLevels =
        vector.shift / PersistentRelaxedVector.AbstractVectorNode.BIT_PARTITION_SIZE;
    assertTrue("inner levels " + innerLevels, innerLevels >= 3);
    final TreeSet<Integer> allInnerLevels = new TreeSet<>();
    for (int level = 0; level < innerLevels; level++) {
      allInnerLevels.add(level);
    }
    assertEquals(allInnerLevels, relaxedLevels);
    final TreeSet<Integer> levelsWithNarrowInnerNodes = new TreeSet<>();
    collectLevelsWithNarrowNodeBeforeTheLast(vector.root, 0, levelsWithNarrowInnerNodes);
    assertEquals(allInnerLevels.tailSet(1), levelsWithNarrowInnerNodes);
    final int rootChildren =
        ((PersistentRelaxedVector.InnerVectorNode<?>) vector.root).content.length;
    assertTrue(rootChildren + " root children", rootChildren >= 3);
    final long groups = leaves.stream().filter(leaf -> leaf.lastInGroup).count();
    assertTrue(groups + " leaf groups", groups >= 20);
  }

  @Test
  public void forEachRemainingFromLeafAndGroupBoundariesOfSmallRelaxedLeaves() {
    final Vector.Immutable<Integer> vector = smallLeavesInRelaxedGroups(SMALL_LEAF_SIZE);
    final List<Integer> expected = expected(vector);
    for (String source : Arrays.asList("immutable", "transient")) {
      for (int start : boundaryPositions(leaves(vector))) {
        final Spliterator<Integer> spliterator =
            source.equals("immutable") ? vector.spliterator() : vector.asTransient().spliterator();
        final List<Integer> sink = new ArrayList<>();
        for (int i = 0; i < start; i++) {
          assertTrue(spliterator.tryAdvance(sink::add));
        }
        final Spliterator<Integer> prefix = spliterator.trySplit();
        if (prefix != null) {
          prefix.forEachRemaining(sink::add);
        }
        spliterator.forEachRemaining(sink::add);
        assertEquals(source + " from " + start, expected, sink);
        assertEquals(0, spliterator.estimateSize());
        assertFalse(spliterator.tryAdvance(sink::add));
      }
    }
  }

  @Test
  public void transientForEachRemainingStopsAtStructuralChangesOnLeafBoundaries() {
    final Map<String, Supplier<Vector.Transient<Integer>>> sources = new LinkedHashMap<>();
    final Vector.Immutable<Integer> appended = appended(0, 5000);
    final Vector.Immutable<Integer> smallLeaves = smallLeavesInRelaxedGroups(SMALL_LEAF_SIZE);
    sources.put("appended", appended::asTransient);
    sources.put("built in place", () -> builtInPlace(5000));
    sources.put("small leaves", smallLeaves::asTransient);
    final Map<String, Consumer<Vector.Transient<Integer>>> changes = new LinkedHashMap<>();
    changes.put(
        "pushBack with flush",
        builder -> {
          for (int i = 0; i < 33; i++) {
            builder.pushBack(-1);
          }
        });
    changes.put("pushFront", builder -> builder.pushFront(-1));
    changes.put("delete first", builder -> builder.delete(0));
    changes.put("insertAt middle", builder -> builder.insertAt(builder.size() / 2, -1));
    changes.put("delete last", builder -> builder.delete(builder.size() - 1));
    for (Map.Entry<String, Supplier<Vector.Transient<Integer>>> source : sources.entrySet()) {
      final Vector.Immutable<Integer> snapshot = source.getValue().get().freeze();
      final List<Integer> expected = expected(snapshot);
      final List<Integer> positions = boundaryPositions(leaves(snapshot));
      positions.removeIf(position -> position >= snapshot.size());
      for (Map.Entry<String, Consumer<Vector.Transient<Integer>>> change : changes.entrySet()) {
        for (int at : positions) {
          final Vector.Transient<Integer> builder = source.getValue().get();
          final List<Integer> delivered = new ArrayList<>();
          final String label = source.getKey() + ", " + change.getKey() + " after position " + at;
          assertThrows(
              label,
              ConcurrentModificationException.class,
              () ->
                  builder
                      .spliterator()
                      .forEachRemaining(item -> {
                        delivered.add(item);
                        if (delivered.size() == at + 1) {
                          change.getValue().accept(builder);
                        }
                      }));
          assertEquals(label, expected.subList(0, at + 1), delivered);
        }
      }
    }
  }
}
