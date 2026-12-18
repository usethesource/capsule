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
import static org.junit.Assert.assertTrue;

import io.usethesource.capsule.Vector;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public class PersistentRelaxedVectorSlicedBoundaryTest {
  private static final int PREFIX = 5;

  private static List<Integer> range() {
    final List<Integer> values = new ArrayList<>();
    for (int i = 0; i < 100; i++) {
      values.add(i);
    }
    return values;
  }

  // A short first child followed by two full children and a tail: drop puts its partial first
  // leaf into the head, so the fixture folds that head back into the tree.
  private static PersistentRelaxedVector<Integer> sliced(List<Integer> values) {
    Vector.Immutable<Integer> dense = PersistentRelaxedVector.of();
    for (Integer value : values) {
      dense = dense.pushBack(value);
    }
    final PersistentRelaxedVector<Integer> dropped =
        (PersistentRelaxedVector<Integer>) dense.drop(PREFIX);
    final int treeLength = dropped.length - dropped.head.length - dropped.tail.length;
    final RelaxedRebalance.ShiftRoot<Integer> folded =
        RelaxedRebalance.insertLeafAtLeft(
            null,
            dropped.root,
            treeLength,
            dropped.shift,
            new PersistentRelaxedVector.ContentVectorNode<>(dropped.head),
            dropped.head.length);
    final PersistentRelaxedVector<Integer> slice =
        new PersistentRelaxedVector<>(folded.root, folded.shift, dropped.length, dropped.tail);
    PersistentRelaxedVectorOccupancy.check(slice);
    assertFalse(((PersistentRelaxedVector.InnerVectorNode<?>) slice.root).isRegular());
    return slice;
  }

  @Test
  public void dropIntoPartialLastSubtreeOfRegularTree() {
    final int subtree = 1 << (2 * PersistentRelaxedVector.BIT_PARTITION_SIZE);
    final int size = 2 * subtree + 3 * 1024 + 500 + 20;
    final Vector.Transient<Integer> builder = Vector.Transient.of();
    for (int i = 0; i < size; i++) {
      builder.pushBack(i);
    }
    final PersistentRelaxedVector<Integer> dense =
        (PersistentRelaxedVector<Integer>) builder.freeze();
    assertEquals(2 * PersistentRelaxedVector.BIT_PARTITION_SIZE, dense.shift);
    assertTrue(((PersistentRelaxedVector.InnerVectorNode<?>) dense.root).isRegular());
    for (int count = 2 * subtree - 1; count < size; count += 61) {
      final PersistentRelaxedVector<Integer> dropped =
          (PersistentRelaxedVector<Integer>) dense.drop(count);
      PersistentRelaxedVectorOccupancy.check(dropped);
      assertTrue(
          "single-child root at shift " + dropped.shift,
          dropped.shift == 0
              || ((PersistentRelaxedVector.InnerVectorNode<?>) dropped.root).content.length > 1);
      assertEquals(size - count, dropped.size());
      for (int i = 0; i < dropped.size(); i += 31) {
        assertEquals(count + i, dropped.get(i).intValue());
      }
      assertEquals(size - 1, dropped.get(dropped.size() - 1).intValue());
    }
  }

  @Test
  public void searchAcrossRelaxedChildrenAndTail() {
    final List<Integer> values = range();
    values.set(PREFIX, null);
    values.set(99, null);
    values.set(31, -1); // Last of the first child and first of the second.
    values.set(32, -1);
    values.set(95, -2); // Last of the tree and first of the tail.
    values.set(96, -2);
    final PersistentRelaxedVector<Integer> vector = sliced(values);
    final Vector.Transient<Integer> builder = vector.asTransient();
    final List<Integer> expected = values.subList(PREFIX, values.size());
    final List<Integer> probes = new ArrayList<>(expected);
    probes.add(-3);
    for (Integer probe : probes) {
      assertEquals("contains " + probe, expected.contains(probe), vector.contains(probe));
      assertEquals("first " + probe, expected.indexOf(probe), vector.indexOf(probe));
      assertEquals("last " + probe, expected.lastIndexOf(probe), vector.lastIndexOf(probe));
      assertEquals(
          "transient last " + probe, expected.lastIndexOf(probe), builder.lastIndexOf(probe));
    }
    // The builder has spare null slots beyond its live tail. Only the tree match remains.
    builder.update(builder.size() - 1, -3);
    assertEquals(0, builder.lastIndexOf(null));
    builder.update(0, -3);
    assertEquals(-1, builder.lastIndexOf(null));
  }

  @Test
  public void updateOnBothSidesOfActualTreeTailBoundary() {
    final List<Integer> values = range();
    final List<Integer> original = values.subList(PREFIX, values.size());
    final PersistentRelaxedVector<Integer> source = sliced(values);
    final int split = source.size() - source.tail.length;
    assertTrue(split > 0 && split < source.size());
    assertTrue(
        "fixture must not have a dense split",
        split % PersistentRelaxedVector.BIT_COUNT_OF_INDEX != 0);

    for (int index : new int[] {split - 1, split}) {
      final List<Integer> expected = new ArrayList<>(original);
      expected.set(index, -1);
      final Vector.Immutable<Integer> updated = source.update(index, -1);
      assertEquals(expected, updated);
      assertEquals(expected.get(index), updated.get(index));
      assertEquals(original, source);

      final Vector.Transient<Integer> builder = source.asTransient();
      builder.update(index, -1);
      assertEquals(expected.get(index), builder.get(index));
      assertEquals(expected, builder.freeze());
      assertEquals(original, source);
    }
  }
}
