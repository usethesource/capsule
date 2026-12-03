/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import static io.usethesource.capsule.core.PersistentRelaxedVector.AbstractVectorNode.BIT_PARTITION_SIZE;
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
import io.usethesource.capsule.core.PersistentRelaxedVector.TransientRelaxedVector;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.Test;

public class PersistentRelaxedVectorSpineSharingTest {

  private static final int[] STAGE_SIZES = {
    1000, 1024, 1057, 1089, 2000, 32768, 32801, 32833, 33000, 40000
  };

  private static PersistentRelaxedVector<Integer> withHeadTreeAndTail() {
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    for (int i = 0; i < 1000; i++) {
      vector = vector.pushBack(i);
    }
    for (int i = 1; i <= 5; i++) {
      vector = vector.pushFront(-i);
    }
    final PersistentRelaxedVector<Integer> result = (PersistentRelaxedVector<Integer>) vector;
    assertTrue(
        result.head.length > 0
            && result.tail.length > 0
            && result.length > result.head.length + result.tail.length);
    return result;
  }

  @Test
  public void updateWithTheIdenticalElementReturnsTheSameVector() {
    final PersistentRelaxedVector<Integer> vector = withHeadTreeAndTail();
    for (int index : new int[] {0, vector.head.length, vector.length / 2, vector.length - 1}) {
      assertSame("update at " + index, vector, vector.update(index, vector.get(index)));
    }
  }

  @Test
  @SuppressWarnings({"deprecation", "removal"})
  public void updateWithAnEqualButDistinctElementReplacesIt() {
    final PersistentRelaxedVector<Integer> vector = withHeadTreeAndTail();
    for (int index : new int[] {0, vector.head.length, vector.length / 2, vector.length - 1}) {
      final Integer copy = new Integer(vector.get(index));
      final Vector.Immutable<Integer> updated = vector.update(index, copy);
      assertNotSame("update at " + index, vector, updated);
      assertSame("element at " + index, copy, updated.get(index));
      assertEquals(vector, updated);
    }
  }

  @Test
  @SuppressWarnings({"deprecation", "removal"})
  public void freezeReturnsTheSourceWhileTheBuilderIsUnchanged() {
    final PersistentRelaxedVector<Integer> vector = withHeadTreeAndTail();
    final int[] indices = {0, vector.head.length, vector.length / 2, vector.length - 1};
    assertSame(vector, vector.asTransient().freeze());
    final Vector.Transient<Integer> identical = vector.asTransient();
    for (int index : indices) {
      identical.update(index, vector.get(index));
    }
    assertSame(vector, identical.freeze());
    for (int index : indices) {
      final Vector.Transient<Integer> changed = vector.asTransient();
      changed.update(index, new Integer(vector.get(index)));
      final Vector.Immutable<Integer> frozen = changed.freeze();
      assertNotSame("update at " + index, vector, frozen);
      assertEquals(vector, frozen);
    }
    final int middle = vector.length / 2;
    final Map<String, Consumer<Vector.Transient<Integer>>> changes = new LinkedHashMap<>();
    final Map<String, Vector.Immutable<Integer>> expected = new LinkedHashMap<>();
    changes.put("pushBack", builder -> builder.pushBack(7));
    expected.put("pushBack", vector.pushBack(7));
    changes.put("pushFront", builder -> builder.pushFront(7));
    expected.put("pushFront", vector.pushFront(7));
    changes.put("insertAt", builder -> builder.insertAt(middle, 7));
    expected.put("insertAt", vector.insertAt(middle, 7));
    changes.put("delete", builder -> builder.delete(middle));
    expected.put("delete", vector.delete(middle));
    changes.put(
        "pushBack, then delete",
        builder -> {
          builder.pushBack(7);
          builder.delete(builder.size() - 1);
        });
    expected.put("pushBack, then delete", vector);
    for (Map.Entry<String, Consumer<Vector.Transient<Integer>>> change : changes.entrySet()) {
      final Vector.Transient<Integer> builder = vector.asTransient();
      change.getValue().accept(builder);
      final Vector.Immutable<Integer> frozen = builder.freeze();
      assertNotSame(change.getKey(), vector, frozen);
      assertEquals(change.getKey(), expected.get(change.getKey()), frozen);
    }
  }

  @Test
  public void immutablePushBackLeavesEarlierVersionsUnchanged() {
    final List<PersistentRelaxedVector<Integer>> versions = new ArrayList<>();
    final List<Fingerprint> fingerprints = new ArrayList<>();
    Vector.Immutable<Integer> current = PersistentRelaxedVector.of();
    int stage = 0;
    for (int i = 0; i < STAGE_SIZES[STAGE_SIZES.length - 1]; i++) {
      current = current.pushBack(i);
      if (current.size() == STAGE_SIZES[stage]) {
        retain(versions, fingerprints, current);
        stage++;
      }
    }
    assertAllUnchanged(versions, fingerprints);
  }

  @Test
  public void reopenedTransientsLeaveFrozenSnapshotsUnchanged() {
    final List<PersistentRelaxedVector<Integer>> versions = new ArrayList<>();
    final List<Fingerprint> fingerprints = new ArrayList<>();
    Vector.Immutable<Integer> current = PersistentRelaxedVector.of();
    for (int i = 0; i < STAGE_SIZES[0]; i++) {
      current = current.pushBack(i);
    }
    retain(versions, fingerprints, current);
    for (int stage = 1; stage < STAGE_SIZES.length; stage++) {
      final Vector.Transient<Integer> builder = current.asTransient();
      for (int i = current.size(); i < STAGE_SIZES[stage]; i++) {
        builder.pushBack(i);
      }
      current = builder.freeze();
      retain(versions, fingerprints, current);
    }
    assertAllUnchanged(versions, fingerprints);
  }

  @Test
  public void siblingTransientsLeaveSharedSourceUnchanged() {
    final Vector.Transient<Integer> seed = PersistentRelaxedVector.<Integer>of().asTransient();
    for (int i = 0; i < 1100; i++) {
      seed.pushBack(i);
    }
    final PersistentRelaxedVector<Integer> source =
        (PersistentRelaxedVector<Integer>) seed.freeze();
    assertEquals(2 * BIT_PARTITION_SIZE, source.shift);
    final Fingerprint sourceFingerprint = new Fingerprint(source);

    final Vector.Transient<Integer> first = source.asTransient();
    final Vector.Transient<Integer> second = source.asTransient();
    for (int i = 1100; i < 40000; i++) {
      first.pushBack(i);
      second.pushBack(-i);
    }
    final PersistentRelaxedVector<Integer> firstFrozen =
        (PersistentRelaxedVector<Integer>) first.freeze();
    final PersistentRelaxedVector<Integer> secondFrozen =
        (PersistentRelaxedVector<Integer>) second.freeze();

    sourceFingerprint.assertUnchanged("source", source);
    assertValues(source, 1100);
    assertEquals(3 * BIT_PARTITION_SIZE, firstFrozen.shift);
    PersistentRelaxedVectorOccupancy.check(firstFrozen);
    PersistentRelaxedVectorOccupancy.check(secondFrozen);
    for (int i = 0; i < 40000; i++) {
      assertEquals(Integer.valueOf(i), firstFrozen.get(i));
      assertEquals(Integer.valueOf(i < 1100 ? i : -i), secondFrozen.get(i));
    }
  }

  @Test
  public void immutableFlushSharesOnlyUnchangedBoundaries() {
    final int width = PersistentRelaxedVector.BIT_COUNT_OF_INDEX;
    final int end = 2 * width * width - width;
    // Leave one free slot in each row, with both buffers full.
    Vector.Immutable<Integer> vector = range(-width, end).drop(width);
    for (int i = 1; i <= width; i++) {
      vector = vector.pushFront(-i);
    }
    final PersistentRelaxedVector<Integer> source = (PersistentRelaxedVector<Integer>) vector;
    final Fingerprint before = new Fingerprint(source);
    final InnerVectorNode<Integer> root = (InnerVectorNode<Integer>) source.root;
    assertArrayEquals(new int[] {(width - 1) * width}, root.cumulativeSizes);

    final PersistentRelaxedVector<Integer> right =
        (PersistentRelaxedVector<Integer>) source.pushBack(end);
    final InnerVectorNode<Integer> rightRoot = (InnerVectorNode<Integer>) right.root;
    assertSame(root.content[0], rightRoot.content[0]);
    assertSame(root.cumulativeSizes, rightRoot.cumulativeSizes);
    PersistentRelaxedVectorOccupancy.check(right);
    assertEquals(range(-width, end + 1), right);

    final PersistentRelaxedVector<Integer> left =
        (PersistentRelaxedVector<Integer>) source.pushFront(-width - 1);
    final InnerVectorNode<Integer> leftRoot = (InnerVectorNode<Integer>) left.root;
    assertSame(root.content[1], leftRoot.content[1]);
    assertTrue(leftRoot.isRegular());
    PersistentRelaxedVectorOccupancy.check(left);
    assertEquals(range(-width - 1, end), left);
    before.assertUnchanged("source", source);
  }

  @Test
  public void transientFlushLeavesPublishedRelaxedTablesUnchanged() {
    final PersistentRelaxedVector<Integer> source =
        (PersistentRelaxedVector<Integer>) range(0, 1000).concatenate(range(1000, 2000));
    final InnerVectorNode<Integer> sourceRoot = (InnerVectorNode<Integer>) source.root;
    assertFalse(sourceRoot.isRegular());
    final Fingerprint sourceFingerprint = new Fingerprint(source);

    final Vector.Transient<Integer> handle = source.asTransient();
    final int lastTreeIndex = source.size() - source.tail.length - 1;
    final PersistentRelaxedVector<Integer> updated =
        (PersistentRelaxedVector<Integer>) source.update(lastTreeIndex, -1);
    assertSame(sourceRoot.cumulativeSizes, ((InnerVectorNode<?>) updated.root).cumulativeSizes);

    handle.update(lastTreeIndex, -1);
    final InnerVectorNode<?> ownedRoot =
        (InnerVectorNode<?>) ((TransientRelaxedVector<Integer>) handle).peekRoot();
    assertNotSame(sourceRoot, ownedRoot);
    assertSame(sourceRoot.cumulativeSizes, ownedRoot.cumulativeSizes);

    for (int i = 2000; i < 5000; i++) {
      handle.pushBack(i);
    }
    final PersistentRelaxedVector<Integer> frozen =
        (PersistentRelaxedVector<Integer>) handle.freeze();

    sourceFingerprint.assertUnchanged("source", source);
    assertValues(source, 2000);
    PersistentRelaxedVectorOccupancy.check(updated);
    assertEquals(Integer.valueOf(-1), updated.get(lastTreeIndex));
    PersistentRelaxedVectorOccupancy.check(frozen);
    assertEquals(5000, frozen.size());
    for (int i = 0; i < 5000; i++) {
      assertEquals(Integer.valueOf(i == lastTreeIndex ? -1 : i), frozen.get(i));
    }
  }

  @Test
  public void takeSharesTheLeavesBeforeTheCut() {
    for (PersistentRelaxedVector<Integer> source : slicingSources()) {
      final List<ContentVectorNode<?>> sourceLeaves = leaves(source);
      for (int count : cutsInTheTree(source)) {
        // A cut on a boundary can leave the entire last leaf in the tree.
        final int cutTreeIndex = count - source.head.length;
        final List<ContentVectorNode<?>> expected = new ArrayList<>();
        int leafEnd = 0;
        for (ContentVectorNode<?> leaf : sourceLeaves) {
          leafEnd += leaf.content.length;
          if (leafEnd > cutTreeIndex) {
            break;
          }
          expected.add(leaf);
        }
        final PersistentRelaxedVector<Integer> taken =
            (PersistentRelaxedVector<Integer>) source.take(count);
        assertSameLeaves("take(" + count + ") of " + source.size(), expected, leaves(taken));
      }
    }
  }

  @Test
  public void dropSharesTheLeavesAfterTheCut() {
    for (PersistentRelaxedVector<Integer> source : slicingSources()) {
      final List<ContentVectorNode<?>> sourceLeaves = leaves(source);
      for (int count : cutsInTheTree(source)) {
        final int cutTreeIndex = count - source.head.length;
        final List<ContentVectorNode<?>> expected = new ArrayList<>();
        int leafStart = 0;
        for (ContentVectorNode<?> leaf : sourceLeaves) {
          if (leafStart >= cutTreeIndex) {
            expected.add(leaf);
          }
          leafStart += leaf.content.length;
        }
        final PersistentRelaxedVector<Integer> dropped =
            (PersistentRelaxedVector<Integer>) source.drop(count);
        assertSameLeaves("drop(" + count + ") of " + source.size(), expected, leaves(dropped));
      }
    }
  }

  private static List<PersistentRelaxedVector<Integer>> slicingSources() {
    final List<PersistentRelaxedVector<Integer>> sources = new ArrayList<>();
    sources.add(withHeadTreeAndTail());
    Vector.Immutable<Integer> deep = range(0, 40000);
    for (int i = 1; i <= 5; i++) {
      deep = deep.pushFront(-i);
    }
    sources.add((PersistentRelaxedVector<Integer>) deep);
    final PersistentRelaxedVector<Integer> relaxed =
        (PersistentRelaxedVector<Integer>) range(0, 1000).concatenate(range(1000, 2000));
    assertFalse(((InnerVectorNode<Integer>) relaxed.root).isRegular());
    sources.add(relaxed);
    assertEquals(3 * BIT_PARTITION_SIZE, sources.get(1).shift);
    return sources;
  }

  private static int[] cutsInTheTree(PersistentRelaxedVector<?> source) {
    final int headLength = source.head.length;
    final int treeLength = source.length - headLength - source.tail.length;
    return new int[] {
      headLength + 1,
      headLength + 32,
      headLength + 33,
      headLength + treeLength / 3,
      headLength + treeLength / 2 + 7,
      headLength + treeLength - 1
    };
  }

  private static List<ContentVectorNode<?>> leaves(PersistentRelaxedVector<?> vector) {
    final List<ContentVectorNode<?>> leaves = new ArrayList<>();
    if (vector.length > vector.head.length + vector.tail.length) {
      collectLeaves(vector.root, leaves);
    }
    return leaves;
  }

  private static void collectLeaves(AbstractVectorNode<?> node, List<ContentVectorNode<?>> leaves) {
    if (node instanceof ContentVectorNode) {
      leaves.add((ContentVectorNode<?>) node);
      return;
    }
    for (AbstractVectorNode<?> child : ((InnerVectorNode<?>) node).content) {
      collectLeaves(child, leaves);
    }
  }

  private static void assertSameLeaves(
      String label, List<ContentVectorNode<?>> expected, List<ContentVectorNode<?>> actual) {
    assertEquals(label + ": leaf count", expected.size(), actual.size());
    for (int i = 0; i < expected.size(); i++) {
      assertSame(label + ": leaf " + i, expected.get(i), actual.get(i));
    }
  }

  private static Vector.Immutable<Integer> range(int from, int to) {
    Vector.Immutable<Integer> result = PersistentRelaxedVector.of();
    for (int i = from; i < to; i++) {
      result = result.pushBack(i);
    }
    return result;
  }

  private static void retain(
      List<PersistentRelaxedVector<Integer>> versions,
      List<Fingerprint> fingerprints,
      Vector.Immutable<Integer> version) {
    final PersistentRelaxedVector<Integer> vector = (PersistentRelaxedVector<Integer>) version;
    versions.add(vector);
    fingerprints.add(new Fingerprint(vector));
  }

  private static void assertAllUnchanged(
      List<PersistentRelaxedVector<Integer>> versions, List<Fingerprint> fingerprints) {
    assertEquals(STAGE_SIZES.length, versions.size());
    assertEquals(BIT_PARTITION_SIZE, versions.get(0).shift);
    assertEquals(3 * BIT_PARTITION_SIZE, versions.get(versions.size() - 1).shift);
    for (int versionIndex = 0; versionIndex < versions.size(); versionIndex++) {
      final PersistentRelaxedVector<Integer> version = versions.get(versionIndex);
      fingerprints
          .get(versionIndex)
          .assertUnchanged("version of size " + STAGE_SIZES[versionIndex], version);
      assertValues(version, STAGE_SIZES[versionIndex]);
    }
  }

  private static void assertValues(PersistentRelaxedVector<Integer> version, int size) {
    PersistentRelaxedVectorOccupancy.check(version);
    assertEquals(size, version.size());
    for (int i = 0; i < size; i++) {
      assertEquals(Integer.valueOf(i), version.get(i));
    }
  }

  private static final class Fingerprint {
    private final List<AbstractVectorNode<?>> nodes = new ArrayList<>();
    private final List<Object[]> contents = new ArrayList<>();
    private final List<int[]> tables = new ArrayList<>();
    private final Object[] tail;

    Fingerprint(PersistentRelaxedVector<?> version) {
      visit(version.root);
      tail = version.tail.clone();
    }

    private void visit(AbstractVectorNode<?> node) {
      nodes.add(node);
      if (node instanceof ContentVectorNode) {
        contents.add(((ContentVectorNode<?>) node).content.clone());
        tables.add(new int[0]);
        return;
      }
      final InnerVectorNode<?> inner = (InnerVectorNode<?>) node;
      contents.add(inner.content.clone());
      tables.add(inner.cumulativeSizes.clone());
      for (AbstractVectorNode<?> child : inner.content) {
        visit(child);
      }
    }

    void assertUnchanged(String label, PersistentRelaxedVector<?> version) {
      final Fingerprint now = new Fingerprint(version);
      assertEquals(label + ": node count", nodes.size(), now.nodes.size());
      for (int i = 0; i < nodes.size(); i++) {
        assertSame(label + ": node " + i, nodes.get(i), now.nodes.get(i));
        final Object[] before = contents.get(i);
        final Object[] after = now.contents.get(i);
        assertEquals(label + ": arity of node " + i, before.length, after.length);
        for (int j = 0; j < before.length; j++) {
          assertSame(label + ": slot " + j + " of node " + i, before[j], after[j]);
        }
        assertArrayEquals(label + ": size table of node " + i, tables.get(i), now.tables.get(i));
      }
      assertArrayEquals(label + ": tail", tail, now.tail);
    }
  }
}
