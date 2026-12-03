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
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import io.usethesource.capsule.Vector;
import io.usethesource.capsule.core.PersistentRelaxedVector.AbstractVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.ContentVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.InnerVectorNode;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.ConcurrentModificationException;
import java.util.Date;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.Timeout;

public class PersistentRelaxedVectorEqualityTest {

  @Rule public final Timeout timeout = Timeout.seconds(10);

  private static final class ChangesBuilderOnEquals {
    private final Vector.Transient<Object> builder;
    private final Consumer<Vector.Transient<Object>> change;
    private final boolean verdict;

    ChangesBuilderOnEquals(
        Vector.Transient<Object> builder,
        Consumer<Vector.Transient<Object>> change,
        boolean verdict) {
      this.builder = builder;
      this.change = change;
      this.verdict = verdict;
    }

    @Override
    public boolean equals(Object other) {
      change.accept(builder);
      return verdict;
    }

    @Override
    public int hashCode() {
      return 0;
    }
  }

  @SuppressWarnings({"deprecation", "removal"})
  private static Integer distinctCopy(Integer value) {
    return new Integer(value);
  }

  private static PersistentRelaxedVector<Integer> denseOfSize2To30() {
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    for (int i = 0; i < 1024; i++) {
      vector = vector.pushBack(i);
    }
    for (int i = 0; i < 20; i++) {
      vector = vector.concatenate(vector);
    }
    assertEquals(1 << 30, vector.size());
    return (PersistentRelaxedVector<Integer>) vector;
  }

  private static Set<AbstractVectorNode<?>> nodesInTopTwoLevelsBelowRoot(
      Vector.Immutable<?> vector) {
    final Set<AbstractVectorNode<?>> nodes = Collections.newSetFromMap(new IdentityHashMap<>());
    for (AbstractVectorNode<?> child :
        ((InnerVectorNode<?>) ((PersistentRelaxedVector<?>) vector).root).content) {
      nodes.add(child);
      if (child instanceof InnerVectorNode) {
        for (AbstractVectorNode<?> grandchild : ((InnerVectorNode<?>) child).content) {
          nodes.add(grandchild);
        }
      }
    }
    return nodes;
  }

  private static boolean sharesASubtreeButNotTheRoot(
      Vector.Immutable<Integer> left, Vector.Immutable<Integer> right) {
    if (((PersistentRelaxedVector<?>) left).root == ((PersistentRelaxedVector<?>) right).root) {
      return false;
    }
    final Set<AbstractVectorNode<?>> shared = nodesInTopTwoLevelsBelowRoot(left);
    shared.retainAll(nodesInTopTwoLevelsBelowRoot(right));
    return !shared.isEmpty();
  }

  @Test
  public void versionsThatShareSubtreesCompareInTimeIndependentOfTheirSize() {
    final PersistentRelaxedVector<Integer> vector = denseOfSize2To30();
    final int samples = 16;
    for (int i = 0; i < samples; i++) {
      final int index = 1024 + (int) ((long) i * (vector.size() - 2048) / (samples - 1));
      final Vector.Immutable<Integer> sameValue =
          vector.update(index, distinctCopy(vector.get(index)));
      assertTrue("update at " + index, sharesASubtreeButNotTheRoot(vector, sameValue));
      assertTrue("update at " + index, vector.equals(sameValue) && sameValue.equals(vector));

      final Vector.Immutable<Integer> rejoined = vector.take(index).concatenate(vector.drop(index));
      assertTrue("rejoin at " + index, sharesASubtreeButNotTheRoot(vector, rejoined));
      assertTrue("rejoin at " + index, vector.equals(rejoined) && rejoined.equals(vector));

      final Vector.Transient<Integer> builder = vector.asTransient();
      builder.update(index, distinctCopy(vector.get(index)));
      assertTrue("builder update at " + index, vector.equals(builder) && builder.equals(vector));
      final Vector.Transient<Integer> other = vector.asTransient();
      other.update(index, distinctCopy(vector.get(index)));
      assertTrue("builders updated at " + index, builder.equals(other) && other.equals(builder));
      assertTrue(
          "frozen update at " + index, sharesASubtreeButNotTheRoot(vector, builder.freeze()));

      final Vector.Immutable<Integer> changed = vector.update(index, -1);
      assertFalse("changed at " + index, vector.equals(changed) || changed.equals(vector));
      assertFalse("changed at " + index, rejoined.equals(changed) || changed.equals(rejoined));
    }
    final Vector.Immutable<Integer> grown = vector.pushBack(-1);
    final Vector.Immutable<Integer> grownToo = vector.pushBack(-1);
    assertTrue("pushBack", sharesASubtreeButNotTheRoot(grown, grownToo));
    assertTrue("pushBack", grown.equals(grownToo) && grownToo.equals(grown));
  }

  @Test
  public void equalityResumesParentsAcrossMisalignedLeaves() {
    final int width = PersistentRelaxedVector.BIT_COUNT_OF_INDEX;
    final int appendedCount = width * (width + 2) + 3;
    Vector.Immutable<Integer> withHead = Vector.Immutable.of();
    Vector.Immutable<Integer> withoutHead = Vector.Immutable.of(-1);
    for (int i = 0; i < appendedCount; i++) {
      withHead = withHead.pushBack(i);
      withoutHead = withoutHead.pushBack(i);
    }
    withHead = withHead.pushFront(-1);
    assertEquals(1, ((PersistentRelaxedVector<?>) withHead).head.length);
    assertEquals(0, ((PersistentRelaxedVector<?>) withoutHead).head.length);
    assertEquals(withHead, withoutHead);
    assertEquals(withoutHead.asTransient(), withHead.asTransient());
    for (int boundary = width; boundary < appendedCount; boundary += width) {
      for (int i = boundary - 1; i <= boundary + 1; i++) {
        final Vector.Immutable<Integer> changed = withoutHead.update(i, -2);
        assertFalse(withHead.equals(changed));
        assertFalse(changed.equals(withHead));
      }
    }
    assertFalse(withHead.equals(withoutHead.update(appendedCount, -2)));
  }

  @Test
  public void sameLeafAtShiftedPositionsIsCompared() {
    final int width = PersistentRelaxedVector.BIT_COUNT_OF_INDEX;
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    for (int i = 0; i < 3 * width; i++) {
      final boolean middleLeaf = i > width && i < 2 * width - 1;
      vector = vector.pushBack(middleLeaf ? i : 0);
    }
    final Vector.Immutable<Integer> shifted = vector.drop(1).pushBack(0);
    final AbstractVectorNode<?> middle =
        ((InnerVectorNode<?>) ((PersistentRelaxedVector<?>) vector).root).content[1];
    final AbstractVectorNode<?> shiftedFirst =
        ((InnerVectorNode<?>) ((PersistentRelaxedVector<?>) shifted).root).content[0];
    assertSame(middle, shiftedFirst);
    assertNotSame(
        ((PersistentRelaxedVector<?>) vector).root, ((PersistentRelaxedVector<?>) shifted).root);
    assertEquals(0, ((PersistentRelaxedVector<?>) vector).head.length);
    assertEquals(width - 1, ((PersistentRelaxedVector<?>) shifted).head.length);
    assertFalse(new ArrayList<>(vector).equals(new ArrayList<>(shifted)));

    assertFalse("vector equals shifted", vector.equals(shifted));
    assertFalse("shifted equals vector", shifted.equals(vector));
    assertFalse("builder equals shifted", vector.asTransient().equals(shifted));
    assertFalse("shifted equals builder", shifted.equals(vector.asTransient()));
  }

  private static ContentVectorNode<Integer> leafEndingWith(int last) {
    final Object[] content = new Object[PersistentRelaxedVector.BIT_COUNT_OF_INDEX];
    for (int i = 0; i < content.length - 1; i++) {
      content[i] = i;
    }
    content[content.length - 1] = last;
    return new ContentVectorNode<>(content);
  }

  // This fixture breaks the half-full rule. The tests that use it check only behaviour that does
  // not depend on node occupancy.
  private static PersistentRelaxedVector<Integer> sharedSubtreeThen(
      InnerVectorNode<Integer> shared, ContentVectorNode<Integer> leaf) {
    final InnerVectorNode<Integer> unshared =
        new InnerVectorNode<>(new ContentVectorNode[] {leaf}, InnerVectorNode.EMPTY_INT_ARRAY);
    final InnerVectorNode<Integer> root =
        new InnerVectorNode<>(new InnerVectorNode[] {shared, unshared}, new int[] {64, 96});
    return new PersistentRelaxedVector<>(root, 10, 96, new Object[0]);
  }

  private static void assertEqualityWithoutReadingTheSharedSubtree(
      String operands, boolean expected, Object left, Object right) {
    try {
      assertEquals(operands, expected, left.equals(right));
      assertEquals(operands + ", reversed", expected, right.equals(left));
    } catch (NullPointerException e) {
      throw new AssertionError(
          operands + ": equals read the shared subtree, which has no leaves", e);
    }
  }

  @Test
  public void sharedPrefixCanEndBeforeDifferentlyPartitionedLeaves() {
    int width = AbstractVectorNode.BIT_COUNT_OF_INDEX;
    int half = width / 2;
    int size = half + width;
    ContentVectorNode<Integer> shared = new ContentVectorNode<>(new Object[half]);
    Object[] data = new Object[width];
    Arrays.setAll(data, i -> i);
    ContentVectorNode<Integer> whole = new ContentVectorNode<>(data);
    ContentVectorNode<Integer> first = new ContentVectorNode<>(Arrays.copyOf(data, half));
    ContentVectorNode<Integer> last =
        new ContentVectorNode<>(Arrays.copyOfRange(data, half, width));
    InnerVectorNode<Integer> leftRoot =
        new InnerVectorNode<>(new AbstractVectorNode<?>[] {shared, whole}, new int[] {half, size});
    InnerVectorNode<Integer> rightRoot =
        new InnerVectorNode<>(
            new AbstractVectorNode<?>[] {shared, first, last}, new int[] {half, width, size});
    int bits = AbstractVectorNode.BIT_PARTITION_SIZE;
    Vector.Immutable<Integer> left =
        new PersistentRelaxedVector<>(leftRoot, bits, size, new Object[0]);
    Vector.Immutable<Integer> right =
        new PersistentRelaxedVector<>(rightRoot, bits, size, new Object[0]);
    PersistentRelaxedVectorOccupancy.check(left);
    PersistentRelaxedVectorOccupancy.check(right);
    assertEquals(left, right);
    assertEquals(right, left);
    for (int i : new int[] {half, width - 1, width, size - 1}) {
      Vector.Transient<Integer> changed = right.asTransient();
      changed.update(i, -1);
      assertFalse(left.equals(changed));
      assertFalse(changed.equals(left));
    }
  }

  @Test
  public void sharedSubtreeAtTheSameIndexIsNotRead() {
    final InnerVectorNode<Integer> sharedWithoutLeaves =
        new InnerVectorNode<>(new ContentVectorNode[2], InnerVectorNode.EMPTY_INT_ARRAY);
    final PersistentRelaxedVector<Integer> vector =
        sharedSubtreeThen(sharedWithoutLeaves, leafEndingWith(31));
    final PersistentRelaxedVector<Integer> same =
        sharedSubtreeThen(sharedWithoutLeaves, leafEndingWith(31));
    final PersistentRelaxedVector<Integer> changed =
        sharedSubtreeThen(sharedWithoutLeaves, leafEndingWith(-1));
    assertNotSame(vector.root, same.root);
    assertNotSame(
        ((InnerVectorNode<?>) vector.root).content[1], ((InnerVectorNode<?>) same.root).content[1]);

    assertEqualityWithoutReadingTheSharedSubtree("vector and same", true, vector, same);
    assertEqualityWithoutReadingTheSharedSubtree("vector and changed", false, vector, changed);
    final Vector.Transient<Integer> builder = vector.asTransient();
    assertEqualityWithoutReadingTheSharedSubtree("builder and same", true, builder, same);
    assertEqualityWithoutReadingTheSharedSubtree("builder and changed", false, builder, changed);
  }

  @Test
  public void sameRootComparisonCallsEqualsOnTheElementsOfTheReceiver() {
    Vector.Immutable<Object> base = Vector.Immutable.of();
    for (int i = 0; i < 100; i++) {
      base = base.pushBack(i);
    }
    final List<Vector.Immutable<Object>> dates =
        Arrays.asList(base.pushFront(new Date(-1)), base.pushBack(new Date(100)));
    final List<Vector.Immutable<Object>> stamps =
        Arrays.asList(base.pushFront(new Timestamp(-1)), base.pushBack(new Timestamp(100)));
    for (int i = 0; i < dates.size(); i++) {
      final PersistentRelaxedVector<?> date = (PersistentRelaxedVector<?>) dates.get(i);
      final PersistentRelaxedVector<?> stamp = (PersistentRelaxedVector<?>) stamps.get(i);
      assertSame(date.root, stamp.root);
      assertEquals(date.head.length, stamp.head.length);
      assertTrue(new ArrayList<>(date).equals(new ArrayList<>(stamp)));
      assertTrue("dates equal timestamps, case " + i, date.equals(stamp));
      assertFalse("timestamps differ from dates, case " + i, stamp.equals(date));
    }
  }

  @Test
  public void comparisonStopsBeforeAnInPlaceShiftRepeatsThePair() {
    Vector.Transient<Object> left = Vector.Transient.of();
    Vector.Transient<Object> right = Vector.Transient.of();
    int[] calls = {0};
    Object trigger =
        new ChangesBuilderOnEquals(
            left,
            builder -> {
              if (++calls[0] == 1) {
                builder.delete(2);
                right.delete(2);
              }
            },
            true);
    for (int i = 2 * AbstractVectorNode.BIT_COUNT_OF_INDEX; i >= 0; i--) {
      left.pushFront(i == 1 ? trigger : null);
      right.pushFront(i == 1 ? new Object() : null);
    }
    assertThrows(ConcurrentModificationException.class, () -> left.equals(right));
    assertEquals(1, calls[0]);
  }

  @Test
  public void searchStopsWhenTheProbeMovesTheRemainingElements() {
    int last = 2 * AbstractVectorNode.BIT_COUNT_OF_INDEX;
    for (boolean reverse : new boolean[] {false, true}) {
      Vector.Transient<Object> builder = Vector.Transient.of();
      Object probe =
          new ChangesBuilderOnEquals(builder, b -> b.insertAt(reverse ? last - 1 : 2, null), false);
      for (int i = 0; i <= last; i++) {
        Object value = i == 1 ? probe : null;
        if (reverse) builder.pushFront(value);
        else builder.pushBack(value);
      }
      if (reverse) {
        assertThrows(ConcurrentModificationException.class, () -> builder.lastIndexOf(probe));
      } else {
        assertThrows(ConcurrentModificationException.class, () -> builder.indexOf(probe));
      }
      assertSame(probe, builder.get(reverse ? last : 1));
    }
  }

  @Test
  public void builderChangedByAnElementComparisonFailsFast() {
    final List<Consumer<Vector.Transient<Object>>> changes =
        Arrays.asList(
            builder -> {
              for (int i = 0; i < 1280; i++) {
                builder.pushBack(i);
              }
            },
            builder -> builder.update(1100, -1));
    for (Consumer<Vector.Transient<Object>> change : changes) {
      for (boolean verdict : new boolean[] {true, false}) {
        for (boolean builderIsReceiver : new boolean[] {true, false}) {
          Vector.Immutable<Object> source = Vector.Immutable.of();
          Vector.Immutable<Object> other = Vector.Immutable.of();
          for (int i = 0; i < 1205; i++) {
            source = source.pushBack(i);
            other = other.pushFront(1204 - i);
          }
          final Vector.Transient<Object> builder = source.asTransient();
          builder.update(1000, new ChangesBuilderOnEquals(builder, change, verdict));
          final Vector.Immutable<Object> compared =
              other.update(1000, new ChangesBuilderOnEquals(builder, change, verdict));
          assertThrows(
              "verdict " + verdict + ", builder is receiver " + builderIsReceiver,
              ConcurrentModificationException.class,
              () -> {
                if (builderIsReceiver) {
                  builder.equals(compared);
                } else {
                  compared.equals(builder);
                }
              });
        }
      }
    }
  }
}
